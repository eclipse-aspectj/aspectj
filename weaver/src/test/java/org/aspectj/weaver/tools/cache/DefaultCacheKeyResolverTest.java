/*******************************************************************************
 * Copyright (c) 2012 Contributors.
 * All rights reserved.
 * This program and the accompanying materials are made available
 * under the terms of the Eclipse Public License v 2.0
 * which accompanies this distribution and is available at
 * https://www.eclipse.org/org/documents/epl-2.0/EPL-2.0.txt
 *
 * Contributors:
 *   John Kew (vmware)         initial implementation
 *******************************************************************************/

package org.aspectj.weaver.tools.cache;

import java.net.URL;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.CRC32;

import junit.framework.TestCase;

/**
 */
public class DefaultCacheKeyResolverTest extends TestCase {
	byte[] FAKE_BYTES = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9};
	String FAKE_CLASS = "com.example.foo.Bar";

	// Two different class bodies with the same CRC32 (3368671933). Aiming the CRC32 of a class file at a chosen value
	// takes a few bytes of padding, so a key built from one cannot keep two versions of a class name apart.
	byte[] CRC_TWIN_A = {72, 10, 76, 98, 24, 30, 1, 34, 23, 14};
	byte[] CRC_TWIN_B = {52, 79, 7, 16, 27, 16, 68, 37, 17, 53};

	DefaultCacheKeyResolver resolver = new DefaultCacheKeyResolver();

	class BasicTestCL extends ClassLoader {
		public BasicTestCL () {
			super();
		}
	}

	class URLTestCL extends URLClassLoader {
		public URLTestCL(URL... urls) {
			super(urls);
		}
	}


	public void testNonURLClassLoaderScope() throws Exception {
		String scope = resolver.createClassLoaderScope(new BasicTestCL(), Collections.<String>emptyList());
		assertTrue(scope.startsWith(BasicTestCL.class.getSimpleName()));
	}

	public void testCreateURLClassLoaderScope() throws Exception {
		URL testURLA = new URL("https://example.com");
		URL testURLB = new URL("file:///tmp");
		URL testURLC = new URL("ftp://ftp.example.com");
		URLTestCL A = new URLTestCL(testURLA);
		URLTestCL AB = new URLTestCL(testURLA, testURLB);
		URLTestCL BC = new URLTestCL(testURLB, testURLC);
		URLTestCL BC2 = new URLTestCL(testURLC, testURLB);
		String[] a = {"one", "two", "three", "four"};
		String[] a2 = {"one", "two", "three"};
		String scopeAa = resolver.createClassLoaderScope(A, Arrays.asList(a));
		String scopeABa = resolver.createClassLoaderScope(AB, Arrays.asList(a));
		String scopeBCa = resolver.createClassLoaderScope(BC, Arrays.asList(a));
		String scopeBC2a = resolver.createClassLoaderScope(BC2, Arrays.asList(a));
		String scopeAa2 = resolver.createClassLoaderScope(A, Arrays.asList(a2));
		String scopeABa2 = resolver.createClassLoaderScope(AB, Arrays.asList(a2));
		String scopeBCa2 = resolver.createClassLoaderScope(BC, Arrays.asList(a2));
		String scopeBC2a2 = resolver.createClassLoaderScope(BC2, Arrays.asList(a2));

		assertFalse(scopeAa.equals(scopeABa));
		assertFalse(scopeAa.equals(scopeBCa));
		assertFalse(scopeABa.equals(scopeBCa));
		assertTrue(scopeBC2a.equals(scopeBCa));
		assertFalse(scopeAa.equals(scopeAa2));
		assertFalse(scopeABa.equals(scopeABa2));
		assertFalse(scopeBCa.equals(scopeBCa2));
		assertFalse(scopeBC2a.equals(scopeBC2a2));


	}


	public void testCreateGeneratedCacheKey() throws Exception {
		CachedClassReference ref = resolver.generatedKey(FAKE_CLASS);
		assertTrue(ref.getKey().startsWith(FAKE_CLASS));
		assertTrue(ref.getKey().matches(resolver.getGeneratedRegex()));
		assertEquals(FAKE_CLASS, resolver.keyToClass(ref.getKey()));
	}

	public void testWeavedKeyTellsApartBytesWithTheSameCrc() throws Exception {
		CRC32 checksum = new CRC32();
		checksum.update(CRC_TWIN_A);
		long crcA = checksum.getValue();
		checksum.reset();
		checksum.update(CRC_TWIN_B);
		assertEquals("test data is not a CRC32 collision any more", crcA, checksum.getValue());
		assertFalse(Arrays.equals(CRC_TWIN_A, CRC_TWIN_B));

		String keyA = resolver.weavedKey(FAKE_CLASS, CRC_TWIN_A).getKey();
		String keyB = resolver.weavedKey(FAKE_CLASS, CRC_TWIN_B).getKey();
		assertFalse("different class bytes share the cache key " + keyA, keyA.equals(keyB));
		assertEquals(FAKE_CLASS, resolver.keyToClass(keyA));
		assertEquals(FAKE_CLASS, resolver.keyToClass(keyB));
	}

	public void testCreateCacheKey() throws Exception {
		CachedClassReference ref = resolver.weavedKey(FAKE_CLASS, FAKE_BYTES);
		assertTrue("key " + ref.getKey() + " does not match " + resolver.getWeavedRegex(), ref.getKey().matches(resolver.getWeavedRegex()));
		String className = resolver.keyToClass(ref.getKey());
		assertEquals("class " + FAKE_CLASS + " != " + className, FAKE_CLASS, className);
	}

}
