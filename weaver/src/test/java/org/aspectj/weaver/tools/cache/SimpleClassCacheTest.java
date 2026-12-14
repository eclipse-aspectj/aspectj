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
	// Stands for the rendering of one aop.xml configuration; see ClassLoaderWeavingAdaptor.getWeavingScope()
	private static final String SCOPE = "[com.foo.TracingAspect]";
	private static final String OTHER_SCOPE = "[com.bar.AuditAspect]";

	byte[] FAKE_BYTES_V1 = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };
	byte[] FAKE_BYTES_V2 = { 1, 1, 2, 3, 4, 5, 6, 7, 8, 9 };

	byte[] FAKE_WOVEN_BYTES_V1 = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
	byte[] FAKE_WOVEN_BYTES_V2 = { 1, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };

	private SimpleCache createCache() {
		return new SimpleCache(System.getProperty("java.io.tmpdir"), true);
	}

	public void testCache() {
		String classA = "com.generated.A";
		SimpleCache cache = createCache();
		cache.put(classA, FAKE_BYTES_V1, FAKE_WOVEN_BYTES_V1, SCOPE);

		// Returned woven bytes are the original ones
		byte[] result = cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null, SCOPE).orElse(null);
		assertNotNull(result);
		for (int i = 0; i < result.length; i++)
			assertEquals(
				"Cached version byte[" + i + "] should be equal to the original woven class",
				result[i], FAKE_WOVEN_BYTES_V1[i]
			);

		// Class is properly backed up, under a name that carries the CRC and the weaving configuration
		File[] backups = new File(System.getProperty("java.io.tmpdir"))
			.listFiles((dir, name) -> name.startsWith("com.generated.A-1164760902-"));
		assertNotNull(backups);
		assertTrue(
			"Class should be backed up with CRC 1164760902",
			backups.length > 0
		);
	}

	/**
	 * The cache is one static instance for the whole JVM over a directory that outlives it, so an entry written while
	 * weaving for one class loader must not be handed to a loader whose aop.xml configures the weaver differently.
	 */
	public void testWovenBytesAreNotSharedAcrossWeavingScopes() {
		String classA = "com.generated.Scoped";
		SimpleCache cache = createCache();
		cache.put(classA, FAKE_BYTES_V1, FAKE_WOVEN_BYTES_V1, SCOPE);

		assertNull(
			"Bytes woven for one configuration were served to another",
			cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null, OTHER_SCOPE)
		);
		assertNotNull(
			"Bytes woven for a configuration should still be served back to it",
			cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null, SCOPE)
		);
	}

	/**
	 * Same the other way round: a class that one configuration did not weave is stored as unwoven, and serving that to a
	 * configuration which does advise the class would silently drop its aspects.
	 */
	public void testUnwovenEntryIsNotSharedAcrossWeavingScopes() {
		String classA = "com.generated.ScopedUnwoven";
		SimpleCache cache = createCache();
		cache.put(classA, FAKE_BYTES_V1, null, SCOPE);

		assertNotNull("The configuration that stored it should get the unwoven entry",
			cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null, SCOPE));
		assertNull(
			"An unwoven entry from one configuration was served to another",
			cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null, OTHER_SCOPE)
		);
	}

	public void testDifferentVersionCache() {
		String classA = "com.generated.A";
		SimpleCache cache = createCache();
		cache.put(classA, FAKE_BYTES_V1, FAKE_WOVEN_BYTES_V1, SCOPE);
		cache.put(classA, FAKE_BYTES_V2, FAKE_WOVEN_BYTES_V2, SCOPE);

		// Returned woven bytes are the original ones for v1
		byte[] result = cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null, SCOPE).orElse(null);
		assertNotNull(result);
		for (int i = 0; i < result.length; i++)
			assertEquals(
				"Cached version v1 byte[" + i + "] should be equal to the original woven class",
				result[i], FAKE_WOVEN_BYTES_V1[i]
			);

		// Returned woven bytes are the original ones for v2
		result = cache.getAndInitialize(classA, FAKE_BYTES_V2, null, null, SCOPE).orElse(null);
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
		assertNull(cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null, SCOPE));
	}

	public void testCacheHitUnwoven() {
		String classA = "com.generated.A";
		SimpleCache cache = createCache();
		cache.put(classA, FAKE_BYTES_V1, SimpleCache.SAME_BYTES, SCOPE);

		// Returned woven bytes are null, indicating an unwoven class
		byte[] result = cache.getAndInitialize(classA, FAKE_BYTES_V1, null, null, SCOPE).orElse(null);
		assertNull(result);
	}
}
