package org.aspectj.weaver.tools.cache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InvalidClassException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.ProtectionDomain;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Optional;
import java.util.zip.CRC32;

import org.aspectj.weaver.Dump;
import org.aspectj.weaver.tools.Trace;
import org.aspectj.weaver.tools.TraceFactory;

/*******************************************************************************
 * Copyright (c) 2012 Contributors.
 * All rights reserved.
 * This program and the accompanying materials are made available
 * under the terms of the Eclipse Public License v 2.0
 * which accompanies this distribution and is available at
 * https://www.eclipse.org/org/documents/epl-2.0/EPL-2.0.txt
 *
 * Contributors:
 *   Abraham Nevado (lucierna) initial implementation
 ********************************************************************************/

public class SimpleCache {

	private static final String SAME_BYTES_STRING = "IDEM";
	static final byte[] SAME_BYTES = SAME_BYTES_STRING.getBytes(StandardCharsets.UTF_8);

	private final StoreableCachingMap cacheMap;
	private boolean enabled = false;

	// cache for generated classes
	private StoreableCachingMap generatedCache;
	private static final String GENERATED_CACHE_SUBFOLDER = "panenka.cache";
	private static final String GENERATED_CACHE_SEPARATOR = ";";

	public static final String IMPL_NAME = "shared";

	protected SimpleCache(String folder, boolean enabled) {
		this.enabled = enabled;

		cacheMap = StoreableCachingMap.init(folder);

		if (enabled) {
			String generatedCachePath = folder + File.separator + GENERATED_CACHE_SUBFOLDER;
			File f = new File(generatedCachePath);
			if (!f.exists()) {
				f.mkdir();
			}
			generatedCache = StoreableCachingMap.init(generatedCachePath, 0);
		}
	}

	/**
	 * Get bytes for given class from cache. If necessary, define and initialise the class first.
	 *
	 * @param classname        name of class to be retrieved from the cache
	 * @param bytes            class bytes (used to calculate cache key)
	 * @param loader           class loader
	 * @param protectionDomain protection domain
	 * @param weavingScope     the weaving configuration asking for the class, see
	 *                         {@link org.aspectj.weaver.tools.WeavingAdaptor#getWeavingScope()}
	 *
	 * @return {@code null}, if the cache is disabled or if it contains no entry for the given class. An
	 * {@code Optional<byte[]>} value, if the cache knows about the class. The optional will be empty, if the cache entry
	 * represents and unwoven class, i.e. its bytes are identical to the original bytes.
	 */
	public Optional<byte[]> getAndInitialize(
		String classname,
		byte[] bytes,
		ClassLoader loader,
		ProtectionDomain protectionDomain,
		String weavingScope
	)
	{
		if (!enabled) {
			// Cache disabled
			return null;
		}
		byte[] res = get(classname, bytes, weavingScope);
		if (Arrays.equals(SAME_BYTES, res)) {
			// Cache hit: unwoven class
			return Optional.empty();
		}
		if (res != null) {
			// Cache hit: woven class
			initializeClass(classname, res, loader, protectionDomain, weavingScope);
			return Optional.of(res);
		}
		// Cache miss
		return null;
	}

	private byte[] get(String classname, byte[] bytes, String weavingScope) {
		String key = generateKey(classname, bytes, weavingScope);
		return cacheMap.getBytes(key);
	}

	public void put(String classname, byte[] origbytes, byte[] wovenbytes, String weavingScope) {
		if (!enabled) {
			return;
		}

		String key = generateKey(classname, origbytes, weavingScope);

		if (wovenbytes == null || Arrays.equals(origbytes, wovenbytes)) {
			cacheMap.putBytes(key, SAME_BYTES);
			return;
		}
		cacheMap.putBytes(key, wovenbytes);
	}

	private String generateKey(String classname, byte[] bytes, String weavingScope) {
		CRC32 checksum = new CRC32();
		checksum.update(bytes);
		long crc = checksum.getValue();
		classname = classname.replace("/", ".");
		return classname + "-" + crc + "-" + scopeToken(weavingScope);

	}

	/**
	 * Reduces a weaving configuration to a short token that is safe to use in a file name. An entry written under one
	 * configuration must never be served to a class loader with another one, so this hashes rather than checksums.
	 */
	private static String scopeToken(String weavingScope) {
		if (weavingScope == null || weavingScope.isEmpty()) {
			return "unscoped";
		}
		byte[] digest;
		try {
			digest = MessageDigest.getInstance("SHA-256").digest(weavingScope.getBytes(StandardCharsets.UTF_8));
		}
		catch (NoSuchAlgorithmException e) {
			// Every JRE has to provide SHA-256
			throw new IllegalStateException("SHA-256 is not available", e);
		}
		StringBuilder token = new StringBuilder(16);
		for (int i = 0; i < 8; i++) {
			token.append(Character.forDigit((digest[i] >> 4) & 0xF, 16));
			token.append(Character.forDigit(digest[i] & 0xF, 16));
		}
		return token.toString();
	}

	/**
	 * Maps the key of a cached class to the path of the file holding its bytes (or to {@link #SAME_BYTES_STRING}), and writes
	 * itself to the cache directory as the index of the cache. It is a {@code HashMap<String, String>}: the bytes are not
	 * in the map, which is why {@link #getBytes} and {@link #putBytes} are not called {@code get} and {@code put}.
	 */
	private static class StoreableCachingMap extends HashMap<String, String> {

		// Pinned to the value that was computed for the class when its get/put had a different signature, so that index
		// files that were written by earlier versions can still be read. Do not change it.
		private static final long serialVersionUID = -5700439274427193966L;

		private final String folder;
		private static final String CACHENAMEIDX = "cache.idx";

		private long lastStored = System.currentTimeMillis();
		private static final int DEF_STORING_TIMER = 60000; //ms
		private final int storingTimer;

		private transient Trace trace;

		private void initTrace() {
			trace = TraceFactory.getTraceFactory().getTrace(StoreableCachingMap.class);
		}

		private StoreableCachingMap(String folder, int storingTimer) {
			this.folder = folder;
			initTrace();
			this.storingTimer = storingTimer;
		}

		public static StoreableCachingMap init(String folder) {
			return init(folder, DEF_STORING_TIMER);
		}

		public static StoreableCachingMap init(String folder, int storingTimer) {
			File file = new File(folder + File.separator + CACHENAMEIDX);
			if (file.exists()) {
				try (ObjectInputStream in = new CacheMapInputStream(Files.newInputStream(file.toPath()))) {
					// Deserialize the object
					StoreableCachingMap sm = (StoreableCachingMap) in.readObject();
					if (!folder.equals(sm.folder)) {
						// The cache records absolute paths and the folder it belongs to. If it names another folder it was
						// copied or tampered with, and its paths cannot be trusted.
						Trace trace = TraceFactory.getTraceFactory().getTrace(StoreableCachingMap.class);
						trace.error("Ignoring cache index that belongs to folder " + sm.folder + " instead of " + folder);
						return new StoreableCachingMap(folder, storingTimer);
					}
					sm.initTrace();
					return sm;
				}
				catch (Exception e) {
					Trace trace = TraceFactory.getTraceFactory().getTrace(StoreableCachingMap.class);
					trace.error("Error reading Storable Cache", e);
				}
			}

			return new StoreableCachingMap(folder, storingTimer);

		}

		synchronized byte[] getBytes(String key) {
			try {
				String path = get(key);
				if (path == null) {
					return null;
				}
				if (path.equals(SAME_BYTES_STRING)) {
					return SAME_BYTES;
				}
				if (!isInsideFolder(path)) {
					// The bytes read here end up in defineClass, so never follow a path out of the cache folder
					trace.error("Ignoring cache entry outside the cache folder " + folder + ": " + path);
					return null;
				}
				return readFromPath(path);
			}
			catch (IOException e) {
				trace.error("Error reading key:" + key, e);
				Dump.dumpWithException(e);
			}
			return null;
		}

		synchronized void putBytes(String key, byte[] valueBytes) {
			try {
				String path;
				if (Arrays.equals(valueBytes, SAME_BYTES)) {
					path = SAME_BYTES_STRING;
				}
				else {
					path = writeToPath(key, valueBytes);
				}
				put(key, path);
				storeMap();
			}
			catch (IOException e) {
				trace.error("Error inserting in cache: key:" + key + "; value:" + valueBytes, e);
				Dump.dumpWithException(e);
			}
		}

		synchronized void storeMap() {
			long now = System.currentTimeMillis();
			if ((now - lastStored) < storingTimer) {
				return;
			}
			File file = new File(folder + File.separator + CACHENAMEIDX);
			try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(file.toPath()))) {
				// Deserialize the object
				out.writeObject(this);
				lastStored = now;
			}
			catch (Exception e) {
				trace.error("Error storing cache; cache file:" + file.getAbsolutePath(), e);
				Dump.dumpWithException(e);
			}
		}

		private boolean isInsideFolder(String path) {
			try {
				return Paths.get(path).toAbsolutePath().normalize().startsWith(Paths.get(folder).toAbsolutePath().normalize());
			}
			catch (RuntimeException e) { // e.g. InvalidPathException
				return false;
			}
		}

		/**
		 * The index file is only ever written as a {@link StoreableCachingMap} (a {@link HashMap} of strings), but it
		 * lives in a directory that may be shared via the {@code aj.weaving.cache.dir} property. Do not let a tampered
		 * file turn {@link ObjectInputStream#readObject()} into an arbitrary deserialization sink.
		 */
		private static final class CacheMapInputStream extends ObjectInputStream {
			CacheMapInputStream(InputStream in) throws IOException {
				super(in);
			}

			@Override
			protected Class<?> resolveClass(ObjectStreamClass desc) throws IOException, ClassNotFoundException {
				String name = desc.getName();
				if (StoreableCachingMap.class.getName().equals(name) || HashMap.class.getName().equals(name)) {
					return super.resolveClass(desc);
				}
				throw new InvalidClassException(name, "unexpected class in cache index file");
			}

			@Override
			protected Class<?> resolveProxyClass(String[] interfaces) throws IOException, ClassNotFoundException {
				throw new InvalidClassException("proxy", "unexpected proxy class in cache index file");
			}
		}

		private byte[] readFromPath(String fullPath) throws IOException {
			try (
				FileInputStream is = new FileInputStream(fullPath);
				ByteArrayOutputStream buffer = new ByteArrayOutputStream()
			) {
				int nRead;
				byte[] data = new byte[16384];
				while ((nRead = is.read(data, 0, data.length)) != -1) {
					buffer.write(data, 0, nRead);
				}
				buffer.flush();
				return buffer.toByteArray();
			}
			catch (FileNotFoundException e) {
				// May be caused by a generated class that has been stored in generated cache but not saved in cache folder
				System.out.println("FileNotFoundExceptions: The aspectj cache is corrupt. Please clean it and reboot the server. Cache path:" + this.folder);
				e.printStackTrace();
				return null;
			}
		}

		private String writeToPath(String key, byte[] bytes) throws IOException {
			String fullPath = folder + File.separator + key;
			try (FileOutputStream fos = new FileOutputStream(fullPath)) {
				fos.write(bytes);
				fos.flush();
			}
			return fullPath;
		}

	}

	private void initializeClass(
		String className, byte[] bytes,
		ClassLoader loader, ProtectionDomain protectionDomain, String weavingScope
	)
	{
		String[] generatedClassesNames = getGeneratedClassesNames(className, bytes, weavingScope);
		if (generatedClassesNames == null) {
			return;
		}
		for (String generatedClassName : generatedClassesNames) {
			byte[] generatedBytes = get(generatedClassName, bytes, weavingScope);
			if (protectionDomain == null) {
				defineClass(loader, generatedClassName, generatedBytes);
			}
			else {
				defineClass(loader, generatedClassName, generatedBytes, protectionDomain);
			}
		}
	}

	private String[] getGeneratedClassesNames(String className, byte[] bytes, String weavingScope) {
		String key = generateKey(className, bytes, weavingScope);

		byte[] readBytes = generatedCache.getBytes(key);
		if (readBytes == null) {
			return null;
		}
		String readString = new String(readBytes);
		return readString.split(GENERATED_CACHE_SEPARATOR);
	}

	public void addGeneratedClassesNames(
		String parentClassName, byte[] parentBytes, String generatedClassName, String weavingScope
	)
	{
		if (!enabled) {
			return;
		}
		String key = generateKey(parentClassName, parentBytes, weavingScope);

		byte[] storedBytes = generatedCache.getBytes(key);
		if (storedBytes == null) {
			generatedCache.putBytes(key, generatedClassName.getBytes());
		}
		else {
			String storedClasses = new String(storedBytes);
			storedClasses += GENERATED_CACHE_SEPARATOR + generatedClassName;
			generatedCache.putBytes(key, storedClasses.getBytes());
		}
	}

	private Method defineClassMethod = null;
	private Method defineClassWithProtectionDomainMethod = null;

	private void defineClass(ClassLoader loader, String name, byte[] bytes) {
		try {
			if (defineClassMethod == null) {
				// TODO: Replace by class definition strategy used in ClassLoaderWeavingAdaptor
				defineClassMethod = ClassLoader.class.getDeclaredMethod(
					"defineClass",
					String.class, bytes.getClass(), int.class, int.class
				);
				defineClassMethod.setAccessible(true);
			}
			defineClassMethod.invoke(loader, name, bytes, 0, bytes.length);
		}
		catch (InvocationTargetException e) {
			if (e.getTargetException() instanceof LinkageError) {
				e.printStackTrace();
			}
			else {
				System.out.println("define generated class failed" + e.getTargetException());
			}
		}
		catch (Exception e) {
			e.printStackTrace();
			Dump.dumpWithException(e);
		}
	}

	private void defineClass(ClassLoader loader, String name, byte[] bytes, ProtectionDomain protectionDomain) {
		try {
			if (defineClassWithProtectionDomainMethod == null) {
				// TODO: Replace by class definition strategy used in ClassLoaderWeavingAdaptor
				defineClassWithProtectionDomainMethod = ClassLoader.class.getDeclaredMethod(
					"defineClass",
					String.class, bytes.getClass(), int.class, int.class, ProtectionDomain.class
				);
				defineClassWithProtectionDomainMethod.setAccessible(true);
			}
			defineClassWithProtectionDomainMethod.invoke(loader, name, bytes, 0, bytes.length, protectionDomain);
		}
		catch (InvocationTargetException e) {
			if (e.getTargetException() instanceof LinkageError) {
				e.printStackTrace();
				// is already defined (happens for X$ajcMightHaveAspect
				// interfaces since aspects are reweaved)
				// TODO maw I don't think this is OK and
			}
			else {
				e.printStackTrace();
			}
		}
		catch (NullPointerException e) {
			System.out.println("NullPointerException loading class:" + name + ".  Probabily caused by a corruput cache. Please clean it and reboot the server");
		}
		catch (Exception e) {
			e.printStackTrace();
			Dump.dumpWithException(e);
		}

	}

}
