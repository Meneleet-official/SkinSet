package dev.skinset.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** R3: after the index is gone, an empty library (an account merge that found nothing) must not wipe the backup. */
class BackupRecoveryTest {
	private static final String LIST = "[{\"id\":\"00000000-0000-0000-0000-000000000001\",\"name\":\"Kept\",\"model\":\"wide\"}]";

	@Test
	void anEmptyIndexIsNotWrittenOverALiveBackup(@TempDir Path dir) throws IOException {
		Path index = dir.resolve("presets.json");
		Files.writeString(SafeFiles.backupOf(index), LIST, StandardCharsets.UTF_8); // the index was deleted, the backup lives
		SafeFiles.writeKeepingBackup(index, "[]");
		assertEquals(LIST, Files.readString(SafeFiles.backupOf(index), StandardCharsets.UTF_8));
	}

	@Test
	void anEmptyIndexOverAFullOneKeepsTheFullOneAsBackup(@TempDir Path dir) throws IOException {
		Path index = dir.resolve("presets.json");
		SafeFiles.writeKeepingBackup(index, LIST);
		SafeFiles.writeKeepingBackup(index, "[]"); // the full list becomes the backup
		SafeFiles.writeKeepingBackup(index, "[]"); // a second empty write must not replace it with the empty one
		assertEquals(LIST, Files.readString(SafeFiles.backupOf(index), StandardCharsets.UTF_8));
		assertTrue(Files.readString(index, StandardCharsets.UTF_8).contains("[]"));
	}

	@Test
	void aRealChangeStillUpdatesTheBackup(@TempDir Path dir) throws IOException {
		Path index = dir.resolve("presets.json");
		SafeFiles.writeKeepingBackup(index, LIST);
		SafeFiles.writeKeepingBackup(index, LIST.replace("Kept", "Renamed"));
		assertEquals(LIST, Files.readString(SafeFiles.backupOf(index), StandardCharsets.UTF_8));
	}
}
