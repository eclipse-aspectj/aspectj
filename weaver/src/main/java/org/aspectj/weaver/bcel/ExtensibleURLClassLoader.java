/* *******************************************************************
 * Copyright (c) 2004 IBM Corporation
 * All rights reserved.
 * This program and the accompanying materials are made available
 * under the terms of the Eclipse Public License v 2.0
 * which accompanies this distribution and is available at
 * https://www.eclipse.org/org/documents/epl-2.0/EPL-2.0.txt
 *
 * Contributors:
 *     Matthew Webster, Adrian Colyer,
 *     Martin Lippert     initial implementation
 *     Andy Clement
 *     Roy Varghese - Bug 473555
 * ******************************************************************/

package org.aspectj.weaver.bcel;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.security.CodeSource;
import java.security.cert.Certificate;
import java.util.jar.Attributes;
import java.util.jar.Manifest;

import org.aspectj.util.FileUtil;
import org.aspectj.weaver.BCException;
import org.aspectj.weaver.UnresolvedType;

public abstract class ExtensibleURLClassLoader extends URLClassLoader {

	private ClassPathManager classPath;

	public ExtensibleURLClassLoader(URL[] urls, ClassLoader parent) {
		super(urls, parent);

		// System.err.println("? ExtensibleURLClassLoader.<init>() path=" + WeavingAdaptor.makeClasspath(urls));
		try {
			classPath = new ClassPathManager(FileUtil.makeClasspath(urls), null);
		} catch (ExceptionInInitializerError ex) {
			ex.printStackTrace(System.out);
			throw ex;
		}
	}

	protected void addURL(URL url) {
		super.addURL(url); // amc - this call was missing and is needed in
		// WeavingURLClassLoader chains
		classPath.addPath(url.getPath(), null);
	}

	protected Class<?> findClass(String name) throws ClassNotFoundException {
		// System.err.println("? ExtensibleURLClassLoader.findClass(" + name + ")");
		try {
			ClassSource source = findOnClassPath(name);
			byte[] bytes = (source == null) ? getBytes(name) : source.bytes;
			if (bytes != null) {
				return defineClass(name, bytes, source);
			} else {
				throw new ClassNotFoundException(name);
			}
		} catch (IOException ex) {
			throw new ClassNotFoundException(name, ex);
		}
	}

	protected Class<?> defineClass(String name, byte[] b, CodeSource cs) throws IOException {
		// System.err.println("? ExtensibleURLClassLoader.defineClass(" + name + ",[" + b.length + "])");
		return defineClass(name, b, 0, b.length, cs);
	}

	protected byte[] getBytes(String name) throws IOException {
		byte[] b = null;
		UnresolvedType unresolvedType = null;
		try {
			unresolvedType = UnresolvedType.forName(name);
		} catch (BCException bce) {
			if (!bce.getMessage().contains("nameToSignature")) {
				bce.printStackTrace(System.err);
			}
			return null;
		}
		ClassPathManager.ClassFile classFile = classPath.find(unresolvedType);
		if (classFile != null) {
			try {
				b = FileUtil.readAsByteArray(classFile.getInputStream());
			} finally {
				classFile.close();
			}
		}
		return b;
	}

	/**
	 * Read a class through this loader's own URLs. Reading the bytes this way is what runs the jar verifier, so an
	 * entry that does not match the signature of the jar holding it is rejected, and it tells us which class path
	 * entry the class came from, which certificates it was signed with and what the jar's manifest says. Returns
	 * null when the class is not on the class path, as is the case for the classes the weaver generates; those
	 * still come from {@link #getBytes(String)}.
	 */
	private ClassSource findOnClassPath(String name) throws IOException {
		String path = name.replace('.', '/') + ".class";
		URL resource = findResource(path);
		if (resource == null) {
			return null;
		}
		URLConnection connection = resource.openConnection();
		byte[] bytes;
		try (InputStream stream = connection.getInputStream()) {
			bytes = FileUtil.readAsByteArray(stream);
		}
		if (connection instanceof JarURLConnection) {
			JarURLConnection jarConnection = (JarURLConnection) connection;
			return new ClassSource(bytes, jarConnection.getJarFileURL(), jarConnection.getCertificates(),
					jarConnection.getManifest());
		}
		return new ClassSource(bytes, classPathEntryOf(resource, path), null, null);
	}

	private Class<?> defineClass(String name, byte[] bytes, ClassSource source) throws IOException {
		String packageName = getPackageName(name);
		if (packageName != null) {
			definePackageFor(packageName, source);
		}

		return defineClass(name, bytes, (source == null) ? null : source.codeSource());
	}

	/**
	 * Define the package a class belongs to, keeping to the sealing rules of the jar the class came from: a sealed
	 * package only accepts classes from the jar that sealed it, and a package that is already loaded cannot be
	 * sealed afterwards. This is the check {@link URLClassLoader} makes when it defines a class itself.
	 */
	@SuppressWarnings("deprecation")
	private void definePackageFor(String packageName, ClassSource source) {
		Manifest manifest = (source == null) ? null : source.manifest;
		URL sealBase = (source == null) ? null : source.location;

		Package pakkage = getPackage(packageName);
		if (pakkage == null) {
			try {
				if (manifest != null) {
					definePackage(packageName, manifest, sealBase);
				} else {
					definePackage(packageName, null, null, null, null, null, null, null);
				}
				return;
			} catch (IllegalArgumentException alreadyDefined) {
				// another thread defined it first, so check its sealing below
				pakkage = getPackage(packageName);
			}
			if (pakkage == null) {
				return;
			}
		}

		if (pakkage.isSealed()) {
			if (sealBase == null || !pakkage.isSealed(sealBase)) {
				throw new SecurityException("sealing violation: package " + packageName + " is sealed");
			}
		} else if (isSealed(packageName, manifest)) {
			throw new SecurityException("sealing violation: can't seal package " + packageName + ": already loaded");
		}
	}

	private static boolean isSealed(String packageName, Manifest manifest) {
		if (manifest == null) {
			return false;
		}
		Attributes attributes = manifest.getAttributes(packageName.replace('.', '/') + "/");
		String sealed = (attributes == null) ? null : attributes.getValue(Attributes.Name.SEALED);
		if (sealed == null) {
			sealed = manifest.getMainAttributes().getValue(Attributes.Name.SEALED);
		}
		return "true".equalsIgnoreCase(sealed);
	}

	/**
	 * The class path entry a class was found in, which is its resource URL with the class's own path removed. A code
	 * source should name that entry rather than the single class file inside it.
	 */
	private static URL classPathEntryOf(URL resource, String path) {
		String url = resource.toExternalForm();
		if (url.endsWith(path)) {
			try {
				return new URI(url.substring(0, url.length() - path.length())).toURL();
			} catch (URISyntaxException | MalformedURLException ex) {
				// cannot shorten it, so name the class file itself
			}
		}
		return resource;
	}

	private String getPackageName(String className) {
		int offset = className.lastIndexOf('.');
		return (offset == -1) ? null : className.substring(0, offset);
	}

	@Override
	public void close() throws IOException {
		super.close();
		classPath.closeArchives();
	}

	/**
	 * A class read from this loader's class path: its bytes, the class path entry holding it and, when that entry is
	 * a jar, the certificates the class was signed with and the jar's manifest.
	 */
	private static final class ClassSource {

		private final byte[] bytes;
		private final URL location;
		private final Certificate[] certificates;
		private final Manifest manifest;

		ClassSource(byte[] bytes, URL location, Certificate[] certificates, Manifest manifest) {
			this.bytes = bytes;
			this.location = location;
			this.certificates = certificates;
			this.manifest = manifest;
		}

		CodeSource codeSource() {
			return new CodeSource(location, certificates);
		}
	}

}
