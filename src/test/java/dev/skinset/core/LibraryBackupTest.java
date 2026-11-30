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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LibraryBackupTest {
	private static final String LOOK = "00000000-0000-0000-0000-000000000001";
	private static final String OTHER = "00000000-0000-0000-0000-000000000002";
	private static final String CAPE = "00000000-0000-0000-0000-00000000000c";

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

	private static LibraryBackup.OutLook look(String id, String cape, String folder, byte[] png) {
		return new LibraryBackup.OutLook(new LibraryBackup.Look(id, "Name " + id, "slim", cape, List.of("hat", "jacket"), List.of("red"),
				folder, true, null), () -> png);
	}

	/** A zip with these entries, in this order. */
	private static Path zip(Path file, Map<String, byte[]> entries) throws IOException {
		try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
			for (Map.Entry<String, byte[]> e : entries.entrySet()) {
				out.putNextEntry(new ZipEntry(e.getKey()));
				out.write(e.getValue());
				out.closeEntry();
			}
		}
		return file;
	}

	private static byte[] text(String s) {
		return s.getBytes(StandardCharsets.UTF_8);
	}

	private static String manifest(String looks, String capes) {
		return "{\"format\":1,\"looks\":[" + looks + "],\"folders\":[],\"order\":{},\"capes\":[" + capes + "]}";
	}

	private static LibraryBackup.Problem problemOf(Path file, LibraryBackup.Limits limits) {
		return assertThrows(LibraryBackup.BackupException.class, () -> LibraryBackup.read(file, Set.of(), Map.of(), limits)).problem();
	}

	@Test
	void aLibraryComesBackAsItWas(@TempDir Path dir) throws Exception {
		byte[] a = skin(0xFF102030);
		byte[] b = skin(0x80405060);
		byte[] cape = picture(64, 32, 0xFF000000);
		Map<String, List<String>> order = new LinkedHashMap<>();
		order.put("", List.of("f:Anime", "s:" + OTHER));
		order.put("Anime/Girls", List.of("s:" + LOOK));
		Path file = dir.resolve("out").resolve("library.zip");
		LibraryBackup.Written written = LibraryBackup.write(new LibraryBackup.Snapshot(
				List.of(look(LOOK, "local:" + CAPE, "Anime/Girls", a), look(OTHER, "mojang:abc", null, b)),
				List.of("Anime", "Anime/Girls", "Empty"), order, List.of(new LibraryBackup.OutCape(CAPE, "My cape", () -> cape))), file);
		assertEquals(2, written.looks());
		assertEquals(1, written.capes());
		assertEquals(0, written.skipped());
		assertTrue(LibraryBackup.isBackup(file));

		LibraryBackup.Plan plan = LibraryBackup.read(file, Set.of(), Map.of());
		assertEquals(2, plan.newLooks());
		assertEquals(0, plan.duplicates());
		assertEquals(1, plan.newCapes());
		assertEquals(0, plan.skipped());
		assertEquals(List.of("Anime", "Empty", "Anime/Girls"), plan.folders());
		assertEquals(order, plan.order());
		LibraryBackup.PlanLook first = plan.looks().get(0);
		assertEquals("Name " + LOOK, first.look().name());
		assertEquals("slim", first.look().model());
		assertEquals("local:" + CAPE, first.look().cape());
		assertEquals(List.of("hat", "jacket"), first.look().layersOn());
		assertEquals(List.of("red"), first.look().tags());
		assertEquals("Anime/Girls", first.look().folder());
		assertTrue(first.look().favorite());
		assertArrayEquals(a, first.skin().png());
		assertEquals(LibraryBackup.hash(a), first.hash());
		assertEquals("mojang:abc", plan.looks().get(1).look().cape());
		assertArrayEquals(cape, plan.capes().get(0).png());
		try (var names = Files.list(file.getParent())) {
			assertEquals(1, names.count(), "no temporary file stays behind");
		}
	}

	@Test
	void onlyNamedThingsGoIn(@TempDir Path dir) throws Exception {
		byte[] a = skin(0xFF102030);
		byte[] cape = picture(64, 32, 0xFF000000);
		Files.writeString(dir.resolve("crafty.key"), "secret-key");
		Files.writeString(dir.resolve("state.json"), "{}");
		Path file = dir.resolve("library.zip");
		LibraryBackup.Written written = LibraryBackup.write(new LibraryBackup.Snapshot(
				List.of(look(LOOK, null, null, a),
						new LibraryBackup.OutLook(new LibraryBackup.Look(OTHER, "gone", "wide", null, null, null, null, false, null), () -> {
							throw new IOException("gone");
						})),
				List.of(), Map.of(), List.of(new LibraryBackup.OutCape(CAPE, "c", () -> cape))), file);
		assertEquals(1, written.skipped());
		try (ZipFile z = new ZipFile(file.toFile())) {
			List<String> names = new ArrayList<>(z.stream().map(ZipEntry::getName).toList());
			Collections.sort(names);
			assertEquals(List.of("capes/" + CAPE + ".png", "skins/" + LOOK + ".png", "skinset-library.json"), names);
			String json = new String(z.getInputStream(z.getEntry("skinset-library.json")).readAllBytes(), StandardCharsets.UTF_8);
			assertFalse(json.contains("watchPath"));
			assertFalse(json.contains("crafty"));
			assertFalse(json.contains("secret-key"));
			assertFalse(json.contains(OTHER), "a look without its picture is not listed");
		}
	}

	@Test
	void normalizingAgainChangesNothing() throws Exception {
		for (byte[] source : List.of(picture(64, 64, 0x01020304), picture(64, 64, 0x7F808080), picture(64, 32, 0xFF112233))) {
			byte[] once = SkinImages.normalize(source).png();
			byte[] twice = SkinImages.normalize(once).png();
			assertArrayEquals(once, twice);
		}
	}

	@Test
	void aStoredCapeAddedAgainKeepsItsHash(@TempDir Path dir) throws Exception {
		CapeStore one = new CapeStore(dir.resolve("a"), dir.resolve("a"));
		CapeStore two = new CapeStore(dir.resolve("b"), dir.resolve("b"));
		for (byte[] source : List.of(picture(64, 32, 0x40102030), picture(46, 22, 0xFF102030))) {
			byte[] stored = one.read(one.add("c", source));
			assertArrayEquals(stored, two.read(two.add("c", stored)));
		}
	}

	@Test
	void whatTheLibraryHasIsKnown(@TempDir Path dir) throws Exception {
		byte[] a = skin(0xFF102030);
		byte[] b = skin(0xFF405060);
		byte[] cape = picture(64, 32, 0xFF000000);
		Path file = dir.resolve("library.zip");
		LibraryBackup.write(new LibraryBackup.Snapshot(List.of(look(LOOK, null, null, a), look(OTHER, null, null, b)), List.of(), Map.of(),
				List.of(new LibraryBackup.OutCape(CAPE, "c", () -> cape))), file);
		LibraryBackup.Plan plan = LibraryBackup.read(file, Set.of(LibraryBackup.hash(a)), Map.of(LibraryBackup.hash(cape), "mine"));
		assertEquals(1, plan.duplicates());
		assertEquals(1, plan.newLooks());
		assertTrue(plan.looks().get(0).duplicate());
		assertEquals(0, plan.newCapes());
		assertEquals("mine", plan.capes().get(0).existingId());
	}

	@Test
	void capeReferencesFollowTheNewIds() {
		Map<String, String> ids = Map.of("old", "new");
		assertEquals("local:new", LibraryBackup.remapCape("local:old", ids));
		assertNull(LibraryBackup.remapCape("local:unknown", ids));
		assertEquals("mojang:old", LibraryBackup.remapCape("mojang:old", ids));
		assertEquals(SkinPreset.NO_CAPE, LibraryBackup.remapCape(SkinPreset.NO_CAPE, ids));
		assertNull(LibraryBackup.remapCape(null, ids));
	}

	@Test
	void tagsAreOnlyAdded() {
		assertEquals(List.of("a", "b"), LibraryBackup.unionTags(List.of("a"), List.of("#B", "a")));
		assertNull(LibraryBackup.unionTags(null, null));
		List<String> many = Collections.nCopies(1, "x");
		List<String> full = java.util.stream.IntStream.range(0, 14).mapToObj(i -> "t" + i).toList();
		assertEquals(full, LibraryBackup.unionTags(full, many), "none of the tags a look has is lost");
	}

	@Test
	void hostileNamesAndValuesAreIgnored(@TempDir Path dir) throws Exception {
		byte[] a = skin(0xFF102030);
		String bad = "{\"id\":\"../x\",\"name\":\"x\"},{\"id\":\"..\\\\x\",\"name\":\"y\"},null";
		String good = "{\"id\":\"ok\",\"name\":\"ok\",\"model\":\"huge\",\"cape\":\"http://evil/../x\",\"layersOn\":[\"hat\",\"nose\",null],"
				+ "\"tags\":[\"#Red\",null],\"folder\":\" A // B \",\"watchPath\":\"C:/secret.png\"}";
		Map<String, byte[]> entries = new LinkedHashMap<>();
		entries.put("skinset-library.json", text(manifest(bad + "," + good, "")));
		for (String name : List.of("../x.png", "skins/../../x.png", "/abs.png", "skins\\x.png", "..\\x.png", "skins/a/b.png")) {
			entries.put(name, a);
		}
		entries.put("skins/ok.png", a);
		Path file = zip(dir.resolve("hostile.zip"), entries);
		LibraryBackup.Plan plan = LibraryBackup.read(file, Set.of(), Map.of());
		assertEquals(1, plan.looks().size());
		assertEquals(3, plan.skipped());
		LibraryBackup.Look l = plan.looks().get(0).look();
		assertNull(l.model());
		assertNull(l.cape());
		assertEquals(List.of("hat"), l.layersOn());
		assertEquals(List.of("red"), l.tags());
		assertEquals("A/B", l.folder());
		assertEquals(List.of("A", "A/B"), plan.folders());
		try (var names = Files.list(dir)) {
			assertEquals(1, names.count(), "reading writes nothing");
		}
	}

	@Test
	void damagedFilesAreBad(@TempDir Path dir) throws Exception {
		Path junk = dir.resolve("junk.zip");
		Files.write(junk, text("not a zip at all"));
		assertFalse(LibraryBackup.isBackup(junk));
		assertEquals(LibraryBackup.Problem.BAD, problemOf(junk, LibraryBackup.Limits.NORMAL));
		Path none = zip(dir.resolve("other.zip"), Map.of("pack.mcmeta", text("{}")));
		assertFalse(LibraryBackup.isBackup(none));
		assertEquals(LibraryBackup.Problem.BAD, problemOf(none, LibraryBackup.Limits.NORMAL));
		for (String json : List.of("{", "[]", "", "{\"format\":2}", "{\"format\":1,\"looks\":5}")) {
			Path broken = zip(dir.resolve("broken.zip"), Map.of("skinset-library.json", text(json)));
			assertEquals(LibraryBackup.Problem.BAD, problemOf(broken, LibraryBackup.Limits.NORMAL), json);
		}
	}

	@Test
	void unusablePicturesAreSkipped(@TempDir Path dir) throws Exception {
		Map<String, byte[]> entries = new LinkedHashMap<>();
		entries.put("skinset-library.json", text(manifest(
				"{\"id\":\"big\"},{\"id\":\"junk\"},{\"id\":\"missing\"},{\"id\":\"changed\",\"sha256\":\"00\"}",
				"{\"id\":\"odd\"}")));
		entries.put("skins/big.png", picture(128, 128, 0xFF000000));
		entries.put("skins/junk.png", text("junk"));
		entries.put("skins/changed.png", skin(0xFF000000));
		entries.put("capes/odd.png", picture(100, 100, 0xFF000000));
		LibraryBackup.Plan plan = LibraryBackup.read(zip(dir.resolve("a.zip"), entries), Set.of(), Map.of());
		assertTrue(plan.looks().isEmpty());
		assertTrue(plan.capes().isEmpty());
		assertEquals(5, plan.skipped());
	}

	@Test
	void whatIsTooBigToBeReadIsNotWritten(@TempDir Path dir) {
		assertEquals(128L * 1024 * 1024, LibraryBackup.Limits.NORMAL.totalBytes(), "a read backup is held in memory whole");
		byte[] full = new byte[4 * 1024 * 1024];
		List<LibraryBackup.OutCape> capes = java.util.stream.IntStream.range(0, 33)
				.mapToObj(i -> new LibraryBackup.OutCape("c" + i, "c", () -> full)).toList();
		Path file = dir.resolve("library.zip");
		LibraryBackup.BackupException refused = assertThrows(LibraryBackup.BackupException.class,
				() -> LibraryBackup.write(new LibraryBackup.Snapshot(List.of(), List.of(), Map.of(), capes), file));
		assertEquals(LibraryBackup.Problem.TOO_BIG, refused.problem());
		assertFalse(Files.exists(file));
	}

	@Test
	void aSavedOrderIsPutBack() {
		List<String> order = new ArrayList<>(List.of("f:x", "s:a", "s:b", "s:c"));
		assertTrue(LibraryPaths.arrange(order, List.of("s:c", "s:gone", "s:a", "s:a", "f:x")));
		assertEquals(List.of("s:b", "s:c", "s:a", "f:x"), order);
		assertFalse(LibraryPaths.arrange(order, List.of("s:c", "s:a", "f:x")));
		assertFalse(LibraryPaths.arrange(order, List.of("s:gone")));
	}

	@Test
	void tooMuchIsRefused(@TempDir Path dir) throws Exception {
		Map<String, byte[]> big = new LinkedHashMap<>();
		big.put("skinset-library.json", text(manifest("{\"id\":\"a\"}", "")));
		big.put("skins/a.png", new byte[SkinImages.MAX_BYTES + 1]);
		assertEquals(LibraryBackup.Problem.TOO_BIG, problemOf(zip(dir.resolve("skin.zip"), big), LibraryBackup.Limits.NORMAL));

		Map<String, byte[]> cape = new LinkedHashMap<>();
		cape.put("skinset-library.json", text(manifest("", "{\"id\":\"a\"}")));
		cape.put("capes/a.png", new byte[4 * 1024 * 1024 + 1]);
		assertEquals(LibraryBackup.Problem.TOO_BIG, problemOf(zip(dir.resolve("cape.zip"), cape), LibraryBackup.Limits.NORMAL));

		Map<String, byte[]> many = new LinkedHashMap<>();
		many.put("skinset-library.json", text(manifest("", "")));
		for (int i = 0; i < 6000; i++) {
			many.put("x" + i, new byte[0]);
		}
		assertEquals(LibraryBackup.Problem.TOO_BIG, problemOf(zip(dir.resolve("many.zip"), many), LibraryBackup.Limits.NORMAL));

		// Small in the file, big once unpacked: each entry is allowed, all of them together are not.
		Map<String, byte[]> bomb = new LinkedHashMap<>();
		StringBuilder capes = new StringBuilder();
		for (int i = 0; i < 4; i++) {
			capes.append(i == 0 ? "" : ",").append("{\"id\":\"c").append(i).append("\"}");
			bomb.put("capes/c" + i + ".png", new byte[1024 * 1024]);
		}
		bomb.put("skinset-library.json", text(manifest("", capes.toString())));
		LibraryBackup.Limits small = new LibraryBackup.Limits(6000, 5000, 500, 5000, 8 * 1024 * 1024, 3L * 1024 * 1024);
		assertEquals(LibraryBackup.Problem.TOO_BIG, problemOf(zip(dir.resolve("bomb.zip"), bomb), small));

		LibraryBackup.Limits one = new LibraryBackup.Limits(6000, 1, 1, 2, 8 * 1024 * 1024, 1024 * 1024);
		for (String json : List.of(manifest("{\"id\":\"a\"},{\"id\":\"b\"}", ""), manifest("", "{\"id\":\"a\"},{\"id\":\"b\"}"),
				"{\"format\":1,\"folders\":[\"a/b/c\"]}")) {
			assertEquals(LibraryBackup.Problem.TOO_BIG, problemOf(zip(dir.resolve("count.zip"), Map.of("skinset-library.json", text(json))), one), json);
		}
	}
}
