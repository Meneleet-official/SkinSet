package dev.skinset.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The logic that needs no running game. Screens and the library on disk are covered by the client game test. */
class CoreLogicTest {
	private static byte[] png(BufferedImage image) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	private static BufferedImage read(byte[] png) throws IOException {
		return ImageIO.read(new ByteArrayInputStream(png));
	}

	@Test
	void pathsAreTidied() {
		assertEquals("Anime/Girls", LibraryPaths.cleanPath(" Anime // Girls /"));
		assertNull(LibraryPaths.cleanPath(" / "));
		assertEquals("a/b/c/d/e/f", LibraryPaths.cleanPath("a/b/c/d/e/f/g/h"));
		assertEquals(32, LibraryPaths.cleanPath("x".repeat(50)).length());
	}

	@Test
	void formatCharactersAreStrippedFromPathsButNotTheJoiners() {
		assertEquals("abc/d", LibraryPaths.cleanPath("a\u202Eb\u200Bc\uFEFF/\u2066d\u2069"));
		assertNull(LibraryPaths.cleanPath("\u202E/\u200E"));
		String family = "\uD83D\uDC68\u200D\uD83D\uDC69";
		String persian = "\u0645\u06CC\u200C\u062E";
		assertEquals(family + "/" + persian, LibraryPaths.cleanPath(family + "/" + persian));
	}

	@Test
	void pathsKnowWhereTheyAre() {
		assertEquals("Anime", LibraryPaths.parentOf("Anime/Girls"));
		assertNull(LibraryPaths.parentOf("Anime"));
		assertEquals("Girls", LibraryPaths.leafOf("Anime/Girls"));
		assertTrue(LibraryPaths.within("anime/girls", "Anime"));
		assertTrue(LibraryPaths.within("Anime", "anime"));
		assertFalse(LibraryPaths.within("Animals", "Anim"));
		assertFalse(LibraryPaths.within(null, "Anime"));
	}

	@Test
	void innerFoldersFollowAMove() {
		assertEquals("New/Girls", LibraryPaths.relocated("Anime/Girls", "Anime", "New"));
		assertEquals("Girls", LibraryPaths.relocated("Anime/Girls", "Anime", null));
		assertNull(LibraryPaths.relocated("Anime", "Anime", null));
		assertEquals("Other", LibraryPaths.relocated("Other", "Anime", "New"));
	}

	@Test
	void tagsAreCleaned() {
		assertEquals(List.of("anime", "red", "cool"), SkinPreset.parseTags("#anime, red  #Cool"));
		assertNull(SkinPreset.parseTags("  #  "));
		assertEquals(12, SkinPreset.parseTags("a b c d e f g h i j k l m n o").size());
	}

	@Test
	void searchLooksAtNamesAndTags() {
		SkinPreset p = new SkinPreset("id", "Red Knight", "wide");
		p.tags = List.of("anime", "cool");
		assertTrue(p.matches(""));
		assertTrue(p.matches("knight"));
		assertTrue(p.matches("nim"));
		assertTrue(p.matches("#an"));
		assertFalse(p.matches("#nim"));
		assertFalse(p.matches("blue"));
	}

	private static SkinPreset look(String name, boolean favorite, long lastWorn) {
		SkinPreset p = new SkinPreset(name, name, "wide");
		p.favorite = favorite;
		p.lastWorn = lastWorn;
		return p;
	}

	private static List<String> names(List<SkinPreset> looks) {
		return looks.stream().map(p -> p.name).toList();
	}

	@Test
	void shortListsPutFavouritesFirstThenTheLatestWorn() {
		List<SkinPreset> all = List.of(look("a", false, 0), look("b", true, 10), look("c", false, 30), look("d", true, 0), look("e", false, 20));
		assertEquals(List.of("b", "d"), names(LookLists.favorites(all)));
		assertEquals(List.of("c", "e", "b"), names(LookLists.recent(all, 9)));
		assertEquals(List.of("c", "e"), names(LookLists.recent(all, 2)));
		assertEquals(List.of("b", "d", "c", "e", "a"), names(LookLists.quick(all, 9)), "favourites, then recent, then the rest, each once");
		assertEquals(List.of("b", "d", "c"), names(LookLists.quick(all, 3)));
		assertEquals(List.of(), LookLists.quick(List.of(), 9));
	}

	@Test
	void aRandomLookIsNeverTheWornOne() {
		SkinPreset a = look("a", true, 0);
		SkinPreset b = look("b", true, 0);
		SkinPreset c = look("c", false, 0);
		java.util.Random random = new java.util.Random(1);
		for (int i = 0; i < 50; i++) {
			assertEquals(b, LookLists.random(List.of(a, b, c), a, random), "two favourites: the other one");
			SkinPreset fromAll = LookLists.random(List.of(a, c), a, random);
			assertEquals(c, fromAll, "one favourite is not a choice: the whole library is used");
		}
		assertNull(LookLists.random(List.of(a), a, random));
		assertNull(LookLists.random(List.of(), null, random));
		assertEquals(a, LookLists.random(List.of(a), null, random));
	}

	@Test
	void theStarIsKeptInTheIndexFileAndTheLastWearIsNot() {
		com.google.gson.Gson gson = new com.google.gson.Gson();
		String json = gson.toJson(look("a", true, 1234));
		SkinPreset back = gson.fromJson(json, SkinPreset.class);
		assertTrue(back.favorite);
		assertFalse(json.contains("lastWorn"), "when a look was worn belongs to the account, not to the shared library");
		SkinPreset old = gson.fromJson("{\"id\":\"x\",\"name\":\"Old\",\"model\":\"slim\"}", SkinPreset.class);
		assertFalse(old.favorite, "an index written before favourites existed");
		assertEquals(0, old.lastWorn);
	}

	private static FileWatch.Stamp stamp(long modified, long size) {
		return new FileWatch.Stamp(modified, size);
	}

	@Test
	void aFollowedFileIsReadOnlyWhenItHasSettled() {
		FileWatch w = new FileWatch();
		assertFalse(w.poll(stamp(1, 100), 0), "the first look only takes note of the file");
		assertFalse(w.poll(stamp(1, 100), 1_000), "unchanged");
		assertFalse(w.poll(stamp(2, 100), 2_000), "changed: wait to see that it is still");
		assertFalse(w.poll(stamp(3, 150), 3_000), "still being written");
		assertFalse(w.poll(null, 4_000), "gone for a moment (a program saving by replacing the file)");
		assertFalse(w.poll(stamp(3, 150), 5_000), "back, but not yet seen twice in a row");
		assertTrue(w.poll(stamp(3, 150), 6_000), "the same twice in a row: read it");
		w.done(stamp(3, 150), 6_000);
		assertFalse(w.poll(stamp(3, 150), 7_000), "taken");
	}

	@Test
	void savingOftenCostsOneUpdateAndTheLastSaveStillComes() {
		FileWatch w = new FileWatch();
		w.poll(stamp(1, 10), 0);
		w.poll(stamp(2, 10), 1_000);
		assertTrue(w.poll(stamp(2, 10), 2_000));
		w.done(stamp(2, 10), 2_000);
		w.poll(stamp(3, 10), 3_000);
		assertFalse(w.poll(stamp(3, 10), 4_000), "less than " + FileWatch.MIN_GAP_MS + " ms after the last reading");
		assertTrue(w.poll(stamp(3, 10), 5_000), "the wait is over: the last save is read");
	}

	@Test
	void aFileThatCannotBeUsedIsLeftAloneUntilItChanges() {
		FileWatch w = new FileWatch();
		w.poll(stamp(1, 10), 0);
		w.poll(stamp(2, 10), 1_000);
		assertTrue(w.poll(stamp(2, 10), 2_000));
		w.failed(stamp(2, 10));
		assertFalse(w.poll(stamp(2, 10), 10_000), "not tried again");
		w.poll(stamp(3, 10), 11_000);
		assertTrue(w.poll(stamp(3, 10), 12_000), "changed once more: tried again");
	}

	@Test
	void anOldCardsPerRowSettingChoosesACardSize() {
		assertEquals(0, CardSizes.fromColumns(0));
		assertEquals(4, CardSizes.fromColumns(2));
		assertEquals(3, CardSizes.fromColumns(4));
		assertEquals(2, CardSizes.fromColumns(6));
		assertEquals(1, CardSizes.fromColumns(16));
		for (int size = 1; size <= CardSizes.MAX; size++) {
			assertEquals(1, CardSizes.columns(size, 10, 6), "a narrow panel still has one column");
			if (size > 1) {
				assertTrue(CardSizes.columns(size, 700, 6) <= CardSizes.columns(size - 1, 700, 6), "a bigger size never has more cards in a row");
			}
		}
		assertTrue(CardSizes.columns(1, 900, 6) > CardSizes.columns(4, 900, 6), "wide panel: small cards fit more to a row");
	}

	@Test
	void packIdsAreTransliterated() {
		assertEquals("test-pak", SkinPacks.slug("Тест пак", "skinpack"));
		assertEquals("my-skins-2", SkinPacks.slug("  My Skins! 2 ", "skinpack"));
		assertEquals("skinpack", SkinPacks.slug("!!!", "skinpack"));
	}

	@Test
	void anOrdinarySkinPassesAndTransparentColourIsDropped() throws Exception {
		BufferedImage skin = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
		skin.setRGB(8, 8, 0xFF102030);
		skin.setRGB(9, 9, 0x00ABCDEF); // fully transparent, with a colour that must not count
		SkinImages.Normalized n = SkinImages.normalize(png(skin));
		BufferedImage out = read(n.png());
		assertEquals(0xFF102030, out.getRGB(8, 8));
		assertEquals(0, out.getRGB(9, 9));
		assertTrue(n.slimGuess(), "an unpainted last arm column means slim");
	}

	@Test
	void anOldSkinGetsItsMirroredLimbs() throws Exception {
		BufferedImage old = new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB);
		old.setRGB(4, 20, 0xFF112233); // right leg, front, its left column
		BufferedImage out = read(SkinImages.normalize(png(old)).png());
		assertEquals(64, out.getHeight());
		assertEquals(0xFF112233, out.getRGB(23, 52), "left leg, front, mirrored");
	}

	@Test
	void wrongSizesAreRefusedFromTheHeader() throws Exception {
		byte[] wrong = png(new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB));
		assertEquals("skinset.error.bad_size", assertThrows(SkinException.class, () -> SkinImages.normalize(wrong)).key());
		byte[] huge = png(new BufferedImage(8000, 8000, BufferedImage.TYPE_BYTE_BINARY));
		assertEquals("too.big", assertThrows(SkinException.class, () -> SkinImages.decode(huge, 1000, "too.big")).key());
		assertNull(SkinImages.decode(new byte[] { 1, 2, 3 }, 1000, "too.big"));
		assertEquals("skinset.error.not_png", assertThrows(SkinException.class, () -> SkinImages.normalize(new byte[] { 1, 2, 3 })).key());
	}

	@Test
	void writesReplaceWholeAndKeepTheLastVersion(@TempDir Path dir) throws Exception {
		Path file = dir.resolve("sub").resolve("a.json");
		SafeFiles.writeKeepingBackup(file, "one");
		SafeFiles.writeKeepingBackup(file, "two");
		assertEquals("two", Files.readString(file));
		assertEquals("one", Files.readString(SafeFiles.backupOf(file)));
		try (var left = Files.list(file.getParent())) {
			assertEquals(2, left.count(), "no temporary file stays behind");
		}
		SafeFiles.quarantine(file);
		assertFalse(Files.exists(file));
		assertArrayEquals("two".getBytes(), Files.readAllBytes(file.resolveSibling("a.json.broken")));
	}

	private static final SkinSources.Fetched CURRENT = new SkinSources.Fetched("current", "wide", new byte[] { 1 });

	@Test
	void aCraftyAnswerIsUsedWithoutAskingMinecraft() {
		AtomicInteger asked = new AtomicInteger();
		var history = new CraftyApi.History(List.of(CURRENT, CURRENT), true);
		var found = SkinLookup.find(() -> CompletableFuture.completedFuture(history), () -> {
			asked.incrementAndGet();
			return CURRENT;
		}).join();
		assertEquals(2, found.skins().size());
		assertEquals(SkinLookup.Note.NONE, found.note());
		assertEquals(0, asked.get());
	}

	@Test
	void aSilentCraftyDoesNotKeepThePlayerWaiting() {
		CompletableFuture<CraftyApi.History> never = new CompletableFuture<>();
		var found = SkinLookup.find(() -> never, () -> CURRENT, () -> false, 20).orTimeout(5, TimeUnit.SECONDS).join();
		assertEquals(List.of(CURRENT), found.skins());
		assertEquals(SkinLookup.Note.CRAFTY_FAILED, found.note());
	}

	@Test
	void aCraftyThatHasAnsweredIsWaitedFor() throws Exception {
		CompletableFuture<CraftyApi.History> slow = new CompletableFuture<>();
		AtomicBoolean answered = new AtomicBoolean(true);
		AtomicInteger asked = new AtomicInteger();
		var found = SkinLookup.find(() -> slow, () -> {
			asked.incrementAndGet();
			return CURRENT;
		}, answered::get, 10);
		Thread.sleep(100);
		assertFalse(found.isDone());
		slow.complete(new CraftyApi.History(List.of(CURRENT), true));
		assertEquals(SkinLookup.Note.NONE, found.orTimeout(5, TimeUnit.SECONDS).join().note());
		assertEquals(0, asked.get());
	}

	@Test
	void minecraftIsAskedOnlyOnce() {
		CompletableFuture<CraftyApi.History> failing = new CompletableFuture<>();
		AtomicInteger asked = new AtomicInteger();
		var found = SkinLookup.find(() -> failing, () -> {
			asked.incrementAndGet();
			return CURRENT;
		}, () -> false, 5);
		found.orTimeout(5, TimeUnit.SECONDS).join();
		failing.completeExceptionally(new CompletionException(new SkinException("skinset.error.network")));
		assertEquals(1, asked.get());
	}

	@Test
	void theReasonFromMinecraftReachesThePlayer() {
		CompletableFuture<CraftyApi.History> failing = CompletableFuture.failedFuture(new CompletionException(new SkinException("skinset.error.network")));
		CompletionException e = assertThrows(CompletionException.class, () -> SkinLookup.find(() -> failing, () -> {
			throw new CompletionException(new SkinException("skinset.error.no_player"));
		}).join());
		assertEquals("skinset.error.no_player", ((SkinException) e.getCause()).key());
	}
}
