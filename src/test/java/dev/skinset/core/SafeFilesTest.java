package dev.skinset.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SafeFilesTest {
	@Test
	void writeReplacesAnExistingFileAndLeavesNoTemporaryOne(@TempDir Path dir) throws IOException {
		Path f = dir.resolve("a.json");
		SafeFiles.write(f, "one");
		SafeFiles.write(f, "two");
		assertEquals("two", Files.readString(f, StandardCharsets.UTF_8));
		try (var files = Files.list(dir)) {
			assertEquals(1, files.count());
		}
	}

	@Test
	void ownerOnlyWriteKeepsTheContent(@TempDir Path dir) throws IOException {
		Path f = dir.resolve("secret");
		SafeFiles.writeBytes(f, "key".getBytes(StandardCharsets.UTF_8), true);
		SafeFiles.writeBytes(f, "key2".getBytes(StandardCharsets.UTF_8), true);
		assertEquals("key2", Files.readString(f, StandardCharsets.UTF_8));
	}

	@Test
	void aLockHeldElsewhereGivesNullQuicklyAndCanBeTakenAfterwards(@TempDir Path dir) {
		Path lockFile = dir.resolve("x.lock");
		try (SafeFiles.Held first = SafeFiles.lock(lockFile, 100)) {
			assertNotNull(first);
			long t = System.nanoTime();
			assertNull(SafeFiles.lock(lockFile, 100));
			assertTrue((System.nanoTime() - t) / 1_000_000 < 2000);
		}
		try (SafeFiles.Held again = SafeFiles.lock(lockFile, 100)) {
			assertNotNull(again);
		}
	}
}
