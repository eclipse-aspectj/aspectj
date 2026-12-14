/*******************************************************************************
 * Copyright (c) 2024 Contributors.
 * All rights reserved.
 * This program and the accompanying materials are made available
 * under the terms of the Eclipse Public License v 2.0
 * which accompanies this distribution and is available at
 * https://www.eclipse.org/org/documents/epl-2.0/EPL-2.0.txt
 ********************************************************************************/

package org.aspectj.weaver.tools.cache;

import java.io.File;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;

import org.aspectj.weaver.WeaverTestCase;

import junit.framework.TestCase;

/**
 * Tests how {@link SimpleCache} treats the index file ({@code cache.idx}) it finds in its folder, which may have
 * been tampered with if the folder is shared.
 */
public class SimpleCacheIndexTest extends TestCase {

	private static final byte[] ORIGINAL = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };
	private static final byte[] WOVEN = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };

	/** The (private) cache map, opened with a storing timer of 0 so that every put writes the index straight away. */
	private static final class Index {
		/** The map itself, which maps keys to paths */
		final Map<String, String> paths;
		private final Object map;
		private final Method getBytes;
		private final Method putBytes;

		@SuppressWarnings("unchecked")
		Index(Path folder) throws Exception {
			Class<?> mapClass = Class.forName(SimpleCache.class.getName() + "$StoreableCachingMap");
			Method init = mapClass.getDeclaredMethod("init", String.class, int.class);
			init.setAccessible(true);
			getBytes = mapClass.getDeclaredMethod("getBytes", String.class);
			getBytes.setAccessible(true);
			putBytes = mapClass.getDeclaredMethod("putBytes", String.class, byte[].class);
			putBytes.setAccessible(true);
			map = init.invoke(null, folder.toString(), 0);
			paths = (Map<String, String>) map;
		}

		byte[] getBytes(String key) throws Exception {
			return (byte[]) getBytes.invoke(map, key);
		}

		void putBytes(String key, byte[] bytes) throws Exception {
			putBytes.invoke(map, key, bytes);
		}
	}

	private static Index openIndex(Path folder) throws Exception {
		return new Index(folder);
	}

	public void testIndexIsReadBack() throws Exception {
		Path folder = Files.createTempDirectory("ajSimpleCache");
		Index index = openIndex(folder);
		index.putBytes("key", WOVEN);

		assertTrue("index file should have been written", new File(folder.toFile(), "cache.idx").exists());
		assertEquals(WOVEN.length, openIndex(folder).getBytes("key").length);
	}

	public void testSerialVersionUidIsPinned() throws Exception {
		Class<?> mapClass = Class.forName(SimpleCache.class.getName() + "$StoreableCachingMap");
		// This is the value computed for the class before get/put became getBytes/putBytes. Changing it makes index files
		// that earlier versions wrote unreadable, so the cache would start empty.
		assertEquals(-5700439274427193966L, ObjectStreamClass.lookup(mapClass).getSerialVersionUID());
	}

	/**
	 * testdata/simplecache/cache.idx was written by the StoreableCachingMap that predates its generic typing (see the
	 * README next to it). Reading it with the current class definition must still work, or users upgrading would find
	 * their cache silently emptied.
	 */
	public void testIndexWrittenByEarlierVersionCanBeRead() throws Exception {
		File fixture = new File(WeaverTestCase.TESTDATA_PATH + "/simplecache/cache.idx");
		Map<?, ?> map;
		try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(fixture.toPath()))) {
			map = (Map<?, ?>) in.readObject();
		}

		assertEquals(2, map.size());
		assertEquals("/tmp/aj-cache-fixture/a.B", map.get("a.B"));
		assertEquals("IDEM", map.get("c.D"));
		Field folder = map.getClass().getDeclaredField("folder");
		folder.setAccessible(true);
		assertEquals("/tmp/aj-cache-fixture", folder.get(map));
	}

	public void testIndexRejectsUnexpectedClass() throws Exception {
		Path folder = Files.createTempDirectory("ajSimpleCache");
		Gadget.deserialized = false;
		try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(folder.resolve("cache.idx")))) {
			out.writeObject(new Gadget());
		}

		SimpleCache cache = new SimpleCache(folder.toString(), true);

		assertFalse("Disallowed class was deserialized from the cache index", Gadget.deserialized);
		assertNull("a rejected index leaves an empty cache", cache.getAndInitialize("a.B", ORIGINAL, null, null, ""));
	}

	public void testIndexForAnotherFolderIsIgnored() throws Exception {
		Path original = Files.createTempDirectory("ajSimpleCache");
		openIndex(original).putBytes("key", WOVEN);

		// The index stores absolute paths into the folder it was written for; copying it elsewhere must not
		// make the new cache read those files
		Path copy = Files.createTempDirectory("ajSimpleCache");
		Files.copy(original.resolve("cache.idx"), copy.resolve("cache.idx"));

		assertNull("entries of an index that belongs to another folder must be ignored", openIndex(copy).getBytes("key"));
	}

	public void testEntryPointingOutsideTheFolderIsNotRead() throws Exception {
		Path folder = Files.createTempDirectory("ajSimpleCache");
		Path outside = Files.createTempFile("ajOutside", ".class");
		Files.write(outside, WOVEN);
		Index index = openIndex(folder);

		// Going to the map directly, instead of through putBytes(), makes it hold a path of our choosing
		index.paths.putAll(Collections.singletonMap("key", outside.toString()));

		assertNull("bytes outside the cache folder must not be returned", index.getBytes("key"));
	}

	private static class Gadget implements Serializable {
		private static final long serialVersionUID = 1L;
		static boolean deserialized;

		private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
			in.defaultReadObject();
			deserialized = true;
		}
	}
}
