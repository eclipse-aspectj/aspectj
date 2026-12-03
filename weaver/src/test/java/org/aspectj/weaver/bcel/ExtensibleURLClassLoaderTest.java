/* *******************************************************************
 * Copyright (c) 2023 Contributors
 * All rights reserved.
 * This program and the accompanying materials are made available
 * under the terms of the Eclipse Public License v 2.0
 * which accompanies this distribution and is available at
 * https://www.eclipse.org/org/documents/epl-2.0/EPL-2.0.txt
 * ******************************************************************/
package org.aspectj.weaver.bcel;

import junit.framework.TestCase;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.security.CodeSource;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.aspectj.apache.bcel.Constants;
import org.aspectj.apache.bcel.generic.ClassGen;

public class ExtensibleURLClassLoaderTest extends TestCase {

	private File tempDir;

	@Override
	protected void setUp() throws Exception {
		tempDir = File.createTempFile("ExtensibleURLClassLoaderTest", ".dir");
		assertTrue(tempDir.delete());
		assertTrue(tempDir.mkdir());
	}

	@Override
	protected void tearDown() throws Exception {
		File[] contents = tempDir.listFiles();
		if (contents != null) {
			for (File file : contents) {
				file.delete();
			}
		}
		tempDir.delete();
	}

  	/**
	 * Simple regression test for
	 * <a href="https://github.com/eclipse-aspectj/aspectj/issues/266">GitHub issue
	 * 266</a>
  	 * @throws IOException 
	 */
	public void testClassNotFoundExceptionHasRootCauseOnIOException() throws URISyntaxException, IOException {
		ClassNotFoundException classNotFoundException = null;
		try (ExtensibleURLClassLoader extensibleURLClassLoader = new MockExtensibleURLClassLoader(
				new URL[] { new URI("file://dummy").toURL() }, null)) {
			extensibleURLClassLoader.findClass(getClass().getName().replace('.', '/'));
		} catch (ClassNotFoundException e) {
			classNotFoundException = e;
		}
		assertNotNull(classNotFoundException);
		Throwable cause = classNotFoundException.getCause();
		assertNotNull(cause);
		assertTrue(cause instanceof IOException);
		assertEquals("uh-oh", cause.getMessage());
	}

	/**
	 * A class has to be given the code source of the class path entry it was loaded from, otherwise nothing can tell
	 * where it came from or who signed it.
	 */
	public void testClassIsGivenTheCodeSourceOfItsJar() throws Exception {
		File jar = writeJar("one.jar", null, "sealedtest.First");

		try (ExtensibleURLClassLoader loader = new TestClassLoader(new URL[] { jar.toURI().toURL() }, null)) {
			CodeSource codeSource = loader.loadClass("sealedtest.First").getProtectionDomain().getCodeSource();
			assertNotNull("no code source for a class loaded from " + jar, codeSource);
			assertEquals(jar.toURI().toURL(), codeSource.getLocation());
		}
	}

	/**
	 * A sealed package only accepts classes from the jar that sealed it, so the second jar's class must be refused.
	 */
	public void testSealedPackageRefusesAClassFromAnotherJar() throws Exception {
		Manifest sealed = new Manifest();
		sealed.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
		sealed.getMainAttributes().putValue("Sealed", "true");
		File sealedJar = writeJar("sealed.jar", sealed, "sealedtest.Sealed");
		File otherJar = writeJar("other.jar", null, "sealedtest.Other");

		URL[] urls = { sealedJar.toURI().toURL(), otherJar.toURI().toURL() };
		try (ExtensibleURLClassLoader loader = new TestClassLoader(urls, null)) {
			Class<?> sealedClass = loader.loadClass("sealedtest.Sealed");
			assertTrue("package not sealed", sealedClass.getPackage().isSealed());
			try {
				loader.loadClass("sealedtest.Other");
				fail("sealing violation not reported for a class from " + otherJar);
			} catch (SecurityException expected) {
				assertTrue(expected.getMessage(), expected.getMessage().contains("sealed"));
			}
		}
	}

	private File writeJar(String jarName, Manifest manifest, String className) throws IOException {
		File jar = new File(tempDir, jarName);
		ClassGen classGen = new ClassGen(className, "java.lang.Object", className + ".java", Constants.ACC_PUBLIC
				| Constants.ACC_SUPER, null);
		byte[] bytes = classGen.getJavaClass().getBytes();
		try (
			OutputStream out = new FileOutputStream(jar);
			JarOutputStream jarOut = (manifest == null) ? new JarOutputStream(out) : new JarOutputStream(out, manifest)
		) {
			jarOut.putNextEntry(new JarEntry(className.replace('.', '/') + ".class"));
			jarOut.write(bytes);
			jarOut.closeEntry();
		}
		return jar;
	}

	static class TestClassLoader extends ExtensibleURLClassLoader {
		public TestClassLoader(URL[] urls, ClassLoader parent) {
			super(urls, parent);
		}
	}

  static class MockExtensibleURLClassLoader extends ExtensibleURLClassLoader {
    public MockExtensibleURLClassLoader(URL[] urls, ClassLoader parent) {
      super(urls, parent);
    }

    @Override
    protected byte[] getBytes(String name) throws IOException {
      throw new IOException("uh-oh");
    }
  }
}
