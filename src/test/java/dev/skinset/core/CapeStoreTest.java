package dev.skinset.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CapeStoreTest {
	private static String entry(String id, String name) {
		return "{\"id\":\"" + id + "\",\"name\":\"" + name + "\"}";
	}

	@Test
	void aCapeWhosePictureIsGoneSurvivesASave(@TempDir Path dir) throws IOException {
		String here = UUID.randomUUID().toString();
		String away = UUID.randomUUID().toString();
		Files.createDirectories(dir.resolve("capes"));
		Files.write(dir.resolve("capes").resolve(here + ".png"), new byte[] { 1 });
		Files.writeString(dir.resolve("capes.json"), "[" + entry(here, "Here") + "," + entry(away, "Away") + "]", StandardCharsets.UTF_8);

		CapeStore store = new CapeStore(dir, dir);
		assertEquals(1, store.all().size());
		assertTrue(store.save());

		String written = Files.readString(dir.resolve("capes.json"), StandardCharsets.UTF_8);
		assertTrue(written.contains(away), "the cape of a drive that is gone must stay in the index");
		assertTrue(written.contains(here));
	}

	@Test
	void removingOneCapeKeepsTheUnavailableOnes(@TempDir Path dir) throws IOException {
		String here = UUID.randomUUID().toString();
		String away = UUID.randomUUID().toString();
		Files.createDirectories(dir.resolve("capes"));
		Path png = dir.resolve("capes").resolve(here + ".png");
		Files.write(png, new byte[] { 1 });
		Files.writeString(dir.resolve("capes.json"), "[" + entry(here, "Here") + "," + entry(away, "Away") + "]", StandardCharsets.UTF_8);

		CapeStore store = new CapeStore(dir, dir);
		store.remove(store.byId(here));

		assertFalse(Files.exists(png));
		String written = Files.readString(dir.resolve("capes.json"), StandardCharsets.UTF_8);
		assertTrue(written.contains(away));
		assertFalse(written.contains(here));
	}

	@Test
	void aDamagedIndexIsMovedAside(@TempDir Path dir) throws IOException {
		Files.writeString(dir.resolve("capes.json"), "{ not json", StandardCharsets.UTF_8);
		CapeStore store = new CapeStore(dir, dir);
		assertTrue(store.all().isEmpty());
		assertTrue(Files.exists(dir.resolve("capes.json.broken")));
	}

	@Test
	void aCapeAddedByAnotherGameIsKeptBySave(@TempDir Path dir) throws IOException {
		String mine = UUID.randomUUID().toString();
		String theirs = UUID.randomUUID().toString();
		Files.createDirectories(dir.resolve("capes"));
		Files.write(dir.resolve("capes").resolve(mine + ".png"), new byte[] { 1 });
		Files.write(dir.resolve("capes").resolve(theirs + ".png"), new byte[] { 1 });
		Path index = dir.resolve("capes.json");
		Files.writeString(index, "[" + entry(mine, "Mine") + "]", StandardCharsets.UTF_8);
		CapeStore store = new CapeStore(dir, dir);

		Files.writeString(index, "[" + entry(mine, "Mine") + "," + entry(theirs, "Theirs") + "]", StandardCharsets.UTF_8);
		Files.setLastModifiedTime(index, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000));
		assertTrue(store.save());

		assertNotNull(store.byId(theirs));
		assertTrue(Files.readString(index, StandardCharsets.UTF_8).contains(theirs));
	}
}
