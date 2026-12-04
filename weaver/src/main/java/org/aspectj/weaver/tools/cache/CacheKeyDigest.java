/*******************************************************************************
 * Copyright (c) 2026 Contributors.
 * All rights reserved.
 * This program and the accompanying materials are made available
 * under the terms of the Eclipse Public License v 2.0
 * which accompanies this distribution and is available at
 * https://www.eclipse.org/org/documents/epl-2.0/EPL-2.0.txt
 *******************************************************************************/

package org.aspectj.weaver.tools.cache;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Hash used to tell cache keys apart. A cache key is what binds the bytes the cache hands back to the class being
 * defined, and the cache directory may be shared between JVMs via {@code aj.weaving.cache.dir}, so the hash has to be
 * one that cannot be aimed at a value of someone else's choosing. Truncating SHA-256 keeps the keys, which are also
 * file names, about as short as a decimal checksum was.
 */
final class CacheKeyDigest {
	private static final String ALGORITHM = "SHA-256";

	/**
	 * Length of the hex form of the digest. 128 bits is plenty for telling class files apart and short enough to leave
	 * room for the class name in a file name.
	 */
	private static final int HEX_LENGTH = 32;

	private CacheKeyDigest() {
		// utility class
	}

	/**
	 * @param bytes the bytes to hash
	 * @return the first 32 hex digits of the SHA-256 digest of the bytes
	 */
	static String of(byte[] bytes) {
		MessageDigest digest;
		try {
			digest = MessageDigest.getInstance(ALGORITHM);
		} catch (NoSuchAlgorithmException e) {
			// every Java SE implementation has to provide SHA-256
			throw new IllegalStateException(ALGORITHM + " is not available", e);
		}
		byte[] hash = digest.digest(bytes);
		StringBuilder text = new StringBuilder(HEX_LENGTH);
		for (int i = 0; i < HEX_LENGTH / 2; i++) {
			text.append(Character.forDigit((hash[i] >> 4) & 0x0f, 16));
			text.append(Character.forDigit(hash[i] & 0x0f, 16));
		}
		return text.toString();
	}
}
