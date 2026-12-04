/* *******************************************************************
 * Copyright (c) 2026 Contributors.
 * All rights reserved.
 * This program and the accompanying materials are made available
 * under the terms of the Eclipse Public License v 2.0
 * which accompanies this distribution and is available at
 * https://www.eclipse.org/org/documents/epl-2.0/EPL-2.0.txt
 * ******************************************************************/
package org.aspectj.weaver;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

import org.aspectj.util.FileUtil;

import junit.framework.TestCase;

/**
 * An ajcore dump holds this JVM's system properties, so it must not be left readable by other users, and because its name is
 * built only from the clock it must never be written through whatever already sits at that name.
 */
public class DumpFileCreationTest extends TestCase {

	private File directory;

	@Override
	protected void setUp() throws Exception {
		directory = Files.createTempDirectory("ajcoretest").toFile();
	}

	@Override
	protected void tearDown() throws Exception {
		if (directory != null) {
			FileUtil.deleteContents(directory);
			directory.delete();
		}
	}

	private static boolean hasPosixPermissions() {
		return FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
	}

	public void testDumpIsReadableByItsOwnerOnly() throws IOException {
		if (!hasPosixPermissions()) {
			return;
		}
		File dumpFile = new File(directory, "ajcore.owner.txt");
		try (OutputStream out = Dump.openDumpStream(dumpFile)) {
			out.write("javax.net.ssl.keyStorePassword=secret".getBytes(StandardCharsets.UTF_8));
		}
		Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(dumpFile.toPath());
		assertEquals("dump must not be readable by group or other: " + permissions, 2, permissions.size());
		assertTrue(permissions.contains(PosixFilePermission.OWNER_READ));
		assertTrue(permissions.contains(PosixFilePermission.OWNER_WRITE));
	}

	public void testDumpWrittenByDumpIsReadableByItsOwnerOnly() throws IOException {
		if (!hasPosixPermissions()) {
			return;
		}
		assertTrue("could not point Dump at " + directory, Dump.setDumpDirectory(directory.getPath()));
		try {
			String fileName = Dump.dump("testDumpWrittenByDumpIsReadableByItsOwnerOnly()");
			File dumpFile = new File(directory, fileName);
			assertTrue("expected a dump at " + dumpFile, dumpFile.isFile());
			Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(dumpFile.toPath());
			assertEquals("dump holds the system properties, so group and other must not read it: " + permissions, 2,
					permissions.size());
		} finally {
			Dump.setDumpDirectory(".");
		}
	}

	public void testDumpDoesNotFollowASymlinkPlantedAtItsName() throws IOException {
		if (!hasPosixPermissions()) {
			return;
		}
		File victim = new File(directory, "victim.txt");
		Files.write(victim.toPath(), "keep me".getBytes(StandardCharsets.UTF_8));
		File dumpFile = new File(directory, "ajcore.symlink.txt");
		Files.createSymbolicLink(dumpFile.toPath(), victim.toPath());

		assertDumpRefused(dumpFile);
		assertEquals("keep me", new String(Files.readAllBytes(victim.toPath()), StandardCharsets.UTF_8));
	}

	public void testDumpDoesNotTruncateAnExistingFileOfTheSameName() throws IOException {
		File dumpFile = new File(directory, "ajcore.existing.txt");
		Files.write(dumpFile.toPath(), "keep me".getBytes(StandardCharsets.UTF_8));

		assertDumpRefused(dumpFile);
		assertEquals("keep me", new String(Files.readAllBytes(dumpFile.toPath()), StandardCharsets.UTF_8));
	}

	private void assertDumpRefused(File dumpFile) {
		try (OutputStream out = Dump.openDumpStream(dumpFile)) {
			out.write("clobbered".getBytes(StandardCharsets.UTF_8));
			fail("expected no dump to be written to " + dumpFile);
		} catch (IOException expected) {
			// the dump is abandoned and openDump() falls back to stderr
		}
	}
}
