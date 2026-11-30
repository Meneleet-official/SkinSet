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
	void capesAddedUnsavedAreWrittenByOneSave(@TempDir Path dir) throws Exception {
		java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
		javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(64, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB), "png", png);
		CapeStore store = new CapeStore(dir, dir);
		String first = store.addUnsaved("One", png.toByteArray()).id;
		String second = store.addUnsaved("Two", png.toByteArray()).id;
		assertFalse(Files.exists(dir.resolve("capes.json")));

		assertTrue(store.save());
		String written = Files.readString(dir.resolve("capes.json"), StandardCharsets.UTF_8);
		assertTrue(written.contains(first) && written.contains(second));
	}

	private static byte[] cape() throws IOException {
		return cape(1);
	}

	private static byte[] cape(int blue) throws IOException {
		java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(64, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		image.setRGB(0, 0, 0xFF000000 | blue);
		java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
		javax.imageio.ImageIO.write(image, "png", png);
		return png.toByteArray();
	}

	@Test
	void whileTheLockIsHeldNothingIsWrittenAndTheChangeIsSavedLater(@TempDir Path dir) throws Exception {
		Path index = dir.resolve("capes.json");
		CapeStore restoring = new CapeStore(dir, dir);
		CapeStore other = new CapeStore(dir, dir);
		String restored = restoring.add("Restored", cape()).id; // not seen by "other" yet
		String before = Files.readString(index, StandardCharsets.UTF_8);
		Files.setLastModifiedTime(index, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 5000));
		String added = other.addUnsaved("Added", cape()).id;

		try (SafeFiles.Held held = SafeFiles.lock(dir.resolve("capes.json.lock"), 100)) {
			assertNotNull(held);
			assertFalse(other.save());
			tick();
			assertEquals(before, Files.readString(index, StandardCharsets.UTF_8), "nothing is written without the lock");
		}
		tick();

		assertNotNull(other.byId(restored));
		assertTrue(restoring.save()); // the first game must not take the other's cape, or its own, for removed
		CapeStore read = new CapeStore(dir, dir);
		assertNotNull(read.byId(restored));
		assertNotNull(read.byId(added));
	}

	@Test
	void namesFromABackupLoseFormatCharacters(@TempDir Path dir) throws Exception {
		byte[] picture = cape();
		String override = String.valueOf((char) 0x202E);
		Path file = dir.resolve("library.zip");
		LibraryBackup.write(new LibraryBackup.Snapshot(java.util.List.of(), java.util.List.of(), java.util.Map.of(),
				java.util.List.of(new LibraryBackup.OutCape(UUID.randomUUID().toString(), "a" + override + "b", () -> picture),
						new LibraryBackup.OutCape(UUID.randomUUID().toString(), override, () -> cape(2)))), file);

		LibraryBackup.Plan plan = LibraryBackup.read(file, java.util.Set.of(), java.util.Map.of());

		assertEquals(java.util.List.of("ab", "Cape"), plan.capes().stream().map(LibraryBackup.PlanCape::name).toList());
	}

	/** A second of client ticks. */
	private static void tick() {
		for (int i = 0; i < 20; i++) {
			PendingSaves.tick();
		}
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
