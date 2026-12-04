package dev.skinset.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LibrarySyncTest {
	private static byte[] picture(int w, int h, int argb) throws IOException {
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		for (int x = 0; x < w; x++) {
			for (int y = 0; y < h; y++) {
				img.setRGB(x, y, argb + x * 3 + y * 256);
			}
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(img, "png", out);
		return out.toByteArray();
	}

	private static byte[] skin(int argb) throws Exception {
		return SkinImages.normalize(picture(64, 64, argb)).png();
	}

	/**
	 * A library in memory: pictures by their hash. It adds as {@code LibraryTransfer} does, only what it lacks, so a look
	 * that is there twice would show as a duplicate here.
	 */
	private static class Memory implements LibrarySync.Local {
		final Map<String, byte[]> looks = new LinkedHashMap<>();
		final Map<String, byte[]> capes = new LinkedHashMap<>();
		int imports;

		Memory look(byte[] png) {
			looks.put(LibraryBackup.hash(png), png);
			return this;
		}

		Memory cape(byte[] png) {
			capes.put(LibraryBackup.hash(png), png);
			return this;
		}

		@Override
		public LibrarySync.Have have() {
			Map<String, String> byHash = new HashMap<>();
			capes.keySet().forEach(h -> byHash.put(h, id(h)));
			return new LibrarySync.Have(Set.copyOf(looks.keySet()), byHash);
		}

		@Override
		public LibrarySync.Added add(LibraryBackup.Plan plan) {
			imports++;
			int newLooks = 0;
			int newCapes = 0;
			for (LibraryBackup.PlanCape c : plan.capes()) {
				if (c.existingId() == null && capes.putIfAbsent(c.hash(), c.png()) == null) {
					newCapes++;
				}
			}
			for (LibraryBackup.PlanLook l : plan.looks()) {
				if (!l.duplicate() && looks.putIfAbsent(l.hash(), l.skin().png()) == null) {
					newLooks++;
				}
			}
			return new LibrarySync.Added(newLooks, newCapes);
		}

		@Override
		public LibraryBackup.Snapshot snapshot() {
			List<LibraryBackup.OutLook> out = new ArrayList<>();
			looks.forEach((h, png) -> out.add(new LibraryBackup.OutLook(
					new LibraryBackup.Look(id(h), "Look", "wide", null, null, null, null, false, null), () -> png)));
			List<LibraryBackup.OutCape> outCapes = new ArrayList<>();
			capes.forEach((h, png) -> outCapes.add(new LibraryBackup.OutCape(id(h), "Cape", () -> png)));
			return new LibraryBackup.Snapshot(out, List.of(), Map.of(), outCapes);
		}

		private static String id(String hash) {
			return hash.substring(0, 32);
		}
	}

	private static LibraryBackup.Plan readZip(Path folder) throws IOException {
		return LibraryBackup.read(folder.resolve(LibrarySync.ZIP), Set.of(), Map.of());
	}

	@Test
	void aMissingFolderIsNotMade(@TempDir Path dir) throws Exception {
		Path folder = dir.resolve("stick");
		LibrarySync.Result r = LibrarySync.sync(folder, new Memory().look(skin(0xFF102030)));
		assertEquals(LibrarySync.Outcome.FOLDER_MISSING, r.outcome());
		assertFalse(Files.exists(folder), "a folder that is not there is never created");
	}

	@Test
	void theFirstSyncWritesTheZip(@TempDir Path dir) throws Exception {
		Memory game = new Memory().look(skin(0xFF102030)).look(skin(0xFF405060)).cape(picture(64, 32, 0xFF000000));
		LibrarySync.Result first = LibrarySync.sync(dir, game);
		assertEquals(LibrarySync.Outcome.SYNCED, first.outcome());
		assertEquals(3, first.addedRemote());
		assertEquals(0, first.addedLocal());
		LibraryBackup.Plan plan = readZip(dir);
		assertEquals(2, plan.looks().size());
		assertEquals(1, plan.capes().size());

		LibrarySync.Result again = LibrarySync.sync(dir, game);
		assertEquals(LibrarySync.Outcome.UNCHANGED, again.outcome());
		assertEquals(0, game.imports, "nothing new in the zip: the library is not touched");
	}

	@Test
	void anEmptyLibraryStillMakesTheZip(@TempDir Path dir) {
		assertEquals(LibrarySync.Outcome.SYNCED, LibrarySync.sync(dir, new Memory()).outcome());
		assertTrue(Files.isRegularFile(dir.resolve(LibrarySync.ZIP)));
	}

	@Test
	void twoGamesEndUpWithTheSameLooksOnce(@TempDir Path dir) throws Exception {
		byte[] a = skin(0xFF102030);
		byte[] b = skin(0xFF405060);
		byte[] c = skin(0xFF708090);
		byte[] cape = picture(64, 32, 0xFF000000);
		Memory one = new Memory().look(a).look(b);
		Memory two = new Memory().look(b).look(c).cape(cape);

		assertEquals(new LibrarySync.Result(LibrarySync.Outcome.SYNCED, 0, 2), LibrarySync.sync(dir, one));
		// The second game takes a, gives c and the cape.
		assertEquals(new LibrarySync.Result(LibrarySync.Outcome.SYNCED, 1, 2), LibrarySync.sync(dir, two));
		assertTrue(Files.isRegularFile(dir.resolve(LibrarySync.ZIP + ".bak")), "the zip before is kept");
		// The first game takes c and the cape; it has nothing the zip lacks.
		assertEquals(new LibrarySync.Result(LibrarySync.Outcome.SYNCED, 2, 0), LibrarySync.sync(dir, one));
		assertEquals(LibrarySync.Outcome.UNCHANGED, LibrarySync.sync(dir, two).outcome());
		assertEquals(LibrarySync.Outcome.UNCHANGED, LibrarySync.sync(dir, one).outcome());

		assertEquals(one.looks.keySet(), two.looks.keySet());
		assertEquals(3, one.looks.size());
		assertEquals(one.capes.keySet(), two.capes.keySet());
		assertEquals(1, one.capes.size());
		LibraryBackup.Plan plan = readZip(dir);
		assertEquals(3, plan.looks().size(), "every look is in the zip once");
		assertEquals(1, plan.capes().size());
	}

	@Test
	void aLookDeletedHereComesBack(@TempDir Path dir) throws Exception {
		byte[] a = skin(0xFF102030);
		Memory game = new Memory().look(a).look(skin(0xFF405060));
		LibrarySync.sync(dir, game);
		game.looks.remove(LibraryBackup.hash(a));
		LibrarySync.Result r = LibrarySync.sync(dir, game);
		assertEquals(new LibrarySync.Result(LibrarySync.Outcome.SYNCED, 1, 0), r, "syncing only adds: a deletion does not travel");
		assertTrue(game.looks.containsKey(LibraryBackup.hash(a)));
	}

	@Test
	void aDamagedZipIsKeptAsideOnce(@TempDir Path dir) throws Exception {
		byte[] junk = "not a zip at all".getBytes(StandardCharsets.UTF_8);
		Path zip = dir.resolve(LibrarySync.ZIP);
		Path broken = dir.resolve(LibrarySync.ZIP + ".broken");
		Files.write(zip, junk);
		Memory game = new Memory().look(skin(0xFF102030));
		assertEquals(LibrarySync.Outcome.DAMAGED, LibrarySync.sync(dir, game).outcome());
		assertArrayEquals(junk, Files.readAllBytes(broken));
		assertEquals(1, readZip(dir).looks().size(), "a good zip takes its place");

		// Damaged again while the first one is still kept aside: nothing is touched.
		byte[] other = "damaged again".getBytes(StandardCharsets.UTF_8);
		Files.write(zip, other);
		assertEquals(LibrarySync.Outcome.DAMAGED, LibrarySync.sync(dir, game).outcome());
		assertArrayEquals(other, Files.readAllBytes(zip));
		assertArrayEquals(junk, Files.readAllBytes(broken));
	}

	@Test
	void anotherGameSyncingMeansBusy(@TempDir Path dir) throws Exception {
		try (SafeFiles.Held held = SafeFiles.lock(dir.resolve(LibrarySync.LOCK), 0)) {
			assertTrue(held != null);
			assertEquals(LibrarySync.Outcome.BUSY, LibrarySync.sync(dir, new Memory().look(skin(0xFF102030)), 100).outcome());
		}
		assertFalse(Files.exists(dir.resolve(LibrarySync.ZIP)), "nothing is written without the lock");
		assertEquals(LibrarySync.Outcome.SYNCED, LibrarySync.sync(dir, new Memory(), 100).outcome(), "free again once let go");
	}

	@Test
	void aFolderThatCannotBeWrittenIsSaid(@TempDir Path dir) throws Exception {
		Path lock = dir.resolve(LibrarySync.LOCK);
		Files.createFile(lock);
		assumeTrue(lock.toFile().setWritable(false), "read-only files are not supported here");
		try {
			assumeTrue(!Files.isWritable(lock), "this user may write read-only files");
			assertEquals(LibrarySync.Outcome.NOT_WRITABLE, LibrarySync.sync(dir, new Memory().look(skin(0xFF102030))).outcome());
			assertFalse(Files.exists(dir.resolve(LibrarySync.ZIP)));
		} finally {
			lock.toFile().setWritable(true);
		}
	}

	@Test
	void anImportThatFailsWritesNothing(@TempDir Path dir) throws Exception {
		LibrarySync.sync(dir, new Memory().look(skin(0xFF102030)));
		byte[] before = Files.readAllBytes(dir.resolve(LibrarySync.ZIP));
		Memory failing = new Memory() {
			@Override
			public LibrarySync.Added add(LibraryBackup.Plan plan) {
				throw new IllegalStateException("the library could not be saved");
			}
		}.look(skin(0xFF405060));
		assertEquals(LibrarySync.Outcome.FAILED, LibrarySync.sync(dir, failing).outcome());
		assertArrayEquals(before, Files.readAllBytes(dir.resolve(LibrarySync.ZIP)));
	}
}
