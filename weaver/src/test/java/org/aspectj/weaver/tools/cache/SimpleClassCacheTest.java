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

package org.aspectj.weaver.tools.cache;

import junit.framework.TestCase;

import java.io.File;

public class SimpleClassCacheTest extends TestCase {
	byte[] FAKE_BYTES_V1 = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };
	byte[] FAKE_BYTES_V2 = { 1, 1, 2, 3, 4, 5, 6, 7, 8, 9 };

	byte[] FAKE_WOVEN_BYTES_V1 = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
	byte[] FAKE_WOVEN_BYTES_V2 = { 1, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };

	// Two different class bodies with the same CRC32 (3368671933). Aiming the CRC32 of a class file at a chosen value
	// takes a few bytes of padding, so a key built from one cannot keep two versions of a class name apart.
	byte[] CRC_TWIN_BYTES_A = { 72, 10, 76, 98, 24, 30, 1, 34, 23, 14 };
	byte[] CRC_TWIN_BYTES_B = { 52, 79, 7, 16, 27, 16, 68, 37, 17, 53 };
	byte[] CRC_TWIN_WOVEN_A = { 72, 10, 76, 98, 24, 30, 1, 34, 23, 14, 10 };

	private SimpleCache createCache() {
		return new SimpleCache(System.getProperty("java.io.tmpdir"), true);
	}

	public void testCache() {
		String classA = "com.generated.A";
		SimpleCache cache = createCache();
		cache.put(classA, FAKE_BYTES_V1, FAKE_WOVEN_BYTES_V1);

		// Returned woven bytes are the original ones
		byte[] result = cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null).orElse(null);
		assertNotNull(result);
		for (int i = 0; i < result.length; i++)
			assertEquals(
				"Cached version byte[" + i + "] should be equal to the original woven class",
				result[i], FAKE_WOVEN_BYTES_V1[i]
			);

		// Class is properly backed up
		File f = new File(
			System.getProperty("java.io.tmpdir") + File.separator + "com.generated.A-1f825aa2f0020ef7cf91dfa30da4668d"
		);
		assertTrue(
			"Class should be backed up under the hash of its bytes",
			f.exists()
		);
	}

	/**
	 * The cache key is the only thing tying the bytes handed back here to the class the JVM is about to define, and the
	 * cache directory can be shared between JVMs, so bytes that merely share a checksum must not share an entry.
	 */
	public void testBytesWithTheSameCrcDoNotShareAnEntry() {
		String classA = "com.generated.CrcTwin";
		SimpleCache cache = createCache();
		cache.put(classA, CRC_TWIN_BYTES_A, CRC_TWIN_WOVEN_A);

		assertNull(
			"A class body that only shares a CRC32 with a cached one must be a cache miss",
			cache.getAndInitialize(classA, CRC_TWIN_BYTES_B, null, null)
		);
	}

	public void testDifferentVersionCache() {
		String classA = "com.generated.A";
		SimpleCache cache = createCache();
		cache.put(classA, FAKE_BYTES_V1, FAKE_WOVEN_BYTES_V1);
		cache.put(classA, FAKE_BYTES_V2, FAKE_WOVEN_BYTES_V2);

		// Returned woven bytes are the original ones for v1
		byte[] result = cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null).orElse(null);
		assertNotNull(result);
		for (int i = 0; i < result.length; i++)
			assertEquals(
				"Cached version v1 byte[" + i + "] should be equal to the original woven class",
				result[i], FAKE_WOVEN_BYTES_V1[i]
			);

		// Returned woven bytes are the original ones for v2
		result = cache.getAndInitialize(classA, FAKE_BYTES_V2, null, null).orElse(null);
		assertNotNull(result);
		for (int i = 0; i < result.length; i++)
			assertEquals(
				"Cached version v2 byte[" + i + "] should be equal to the original woven class",
				result[i], FAKE_WOVEN_BYTES_V2[i]
			);
	}

	public void testCacheMiss() {
		String classA = "com.generated.A";
		SimpleCache cache = createCache();

		// Woven bytes not found in cache
		assertNull(cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null));
	}

	public void testCacheHitUnwoven() {
		String classA = "com.generated.A";
		SimpleCache cache = createCache();
		cache.put(classA, FAKE_BYTES_V1, SimpleCache.SAME_BYTES);

		// Returned woven bytes are null, indicating an unwoven class
		byte[] result = cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null).orElse(null);
		assertNull(result);
	}
}
