package dev.skinset.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretsTest {
	@Test
	void theKeyMovesOutOfTheOldSettingsFile(@TempDir Path dir) throws IOException {
		Path settings = dir.resolve("config").resolve("settings.json");
		Path keyFile = dir.resolve("shared").resolve("crafty.key");
		Files.createDirectories(settings.getParent());
		Files.writeString(settings, "{\"craftyHistory\":true,\"craftyKey\":\"crafty_secret123\",\"accent\":\"locator\"}", StandardCharsets.UTF_8);

		assertTrue(Secrets.migrate(settings, keyFile));

		String json = Files.readString(settings, StandardCharsets.UTF_8);
		assertFalse(json.contains("craftyKey"));
		assertFalse(json.contains("crafty_secret123"));
		assertTrue(json.contains("craftyHistory")); // the rest of the settings stays
		assertEquals("crafty_secret123", Secrets.read(keyFile));
		assertFalse(Secrets.migrate(settings, keyFile)); // nothing left to move
	}

	@Test
	void anExistingKeyIsNotReplacedByAnOldOne(@TempDir Path dir) throws IOException {
		Path settings = dir.resolve("settings.json");
		Path keyFile = dir.resolve("crafty.key");
		Files.writeString(keyFile, "crafty_new", StandardCharsets.UTF_8);
		Files.writeString(settings, "{\"craftyKey\":\"crafty_old\"}", StandardCharsets.UTF_8);
		Secrets.migrate(settings, keyFile);
		assertEquals("crafty_new", Secrets.read(keyFile));
		assertFalse(Files.readString(settings, StandardCharsets.UTF_8).contains("crafty_old"));
	}

	@Test
	void anEmptyOldKeyIsJustDropped(@TempDir Path dir) throws IOException {
		Path settings = dir.resolve("settings.json");
		Path keyFile = dir.resolve("crafty.key");
		Files.writeString(settings, "{\"craftyKey\":\"\"}", StandardCharsets.UTF_8);
		assertTrue(Secrets.migrate(settings, keyFile));
		assertFalse(Files.exists(keyFile));
	}

	@Test
	void writeReplacesTheKeyThroughATemporaryFile(@TempDir Path dir) throws IOException {
		Path keyFile = dir.resolve("shared").resolve("crafty.key");
		Secrets.write(keyFile, "crafty_a");
		Secrets.write(keyFile, "crafty_b");
		assertEquals("crafty_b", Secrets.read(keyFile));
		try (var files = Files.list(keyFile.getParent())) {
			assertEquals(1, files.count()); // no temporary file left
		}
	}
}
