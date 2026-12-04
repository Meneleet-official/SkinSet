package dev.skinset.gametest;

import dev.skinset.client.LocalAppearance;
import dev.skinset.core.PresetStore;
import dev.skinset.core.Settings;
import dev.skinset.gui.AppearanceScreen;
import dev.skinset.gui.CapesScreen;
import dev.skinset.gui.SkinSetScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.util.function.Supplier;

/**
 * Opens every SkinSet screen with a few sample looks and saves a screenshot of each, for visual review:
 * in Russian (the longest labels) unless SKINSET_GAMETEST_LANG names another language (en_us, de_de...), from the title
 * screen and from inside a world.
 */
public class ScreenshotTest implements FabricClientGameTest {
	private static final String[][] SAMPLES = {
			{ "Steve", "wide" }, { "Alex", "slim" }, { "Ari", "wide" }, { "Efe", "slim" },
			{ "Kai", "wide" }, { "Makena", "slim" }, { "Noor", "wide" }, { "Sunny", "slim" }, { "Zuri", "wide" },
	};
	/** The language of the run. */
	private static final String LANG = java.util.Optional.ofNullable(System.getenv("SKINSET_GAMETEST_LANG"))
			.map(v -> v.trim().toLowerCase(java.util.Locale.ROOT)).filter(v -> !v.isEmpty()).orElse("ru_ru");

	@Override
	public void runTest(ClientGameTestContext context) {
		// The translation files must be valid JSON (a stray comma makes the game drop the whole language) and have the
		// same keys in English and Russian.
		context.runOnClient(mc -> {
			java.util.Set<String> en = langKeys(mc, "en_us");
			java.util.Set<String> ru = langKeys(mc, "ru_ru");
			if (!en.equals(ru)) {
				java.util.Set<String> only = new java.util.TreeSet<>(en);
				only.removeAll(ru);
				java.util.Set<String> other = new java.util.TreeSet<>(ru);
				other.removeAll(en);
				throw new AssertionError("Lang keys differ. Only in en_us: " + only + "; only in ru_ru: " + other);
			}
		});
		context.runOnClient(mc -> {
			PresetStore store = PresetStore.get();
			if (store.all().isEmpty()) {
				for (String[] s : SAMPLES) {
					Identifier tex = Identifier.fromNamespaceAndPath("minecraft",
							"textures/entity/player/" + s[1] + "/" + s[0].toLowerCase() + ".png");
					try (InputStream in = mc.getResourceManager().getResourceOrThrow(tex).open()) {
						store.add(s[0], s[1], in.readAllBytes());
					} catch (Exception e) {
						throw new RuntimeException(e);
					}
				}
			}
			// Two drawn capes, so cape thumbnails can be checked without an account.
			if (dev.skinset.core.CapeStore.get().all().isEmpty()) {
				for (int c = 0; c < 2; c++) {
					java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(64, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB);
					for (int x = 0; x < 64; x++) {
						for (int y = 0; y < 32; y++) {
							int r = c == 0 ? 180 : 40 + y * 5;
							int gr = c == 0 ? 30 + y * 6 : 90;
							int b = c == 0 ? 60 : 200 - x;
							// The second cape is laid out like a real Mojang cape: paint only the cape (0..22 x 0..17)
							// and the elytra wing (34..46 x 0..22); everything else stays transparent.
							boolean used = c == 0 || (x < 22 && y < 17) || (x >= 34 && x < 46 && y < 22);
							if (used) {
								img.setRGB(x, y, 0xFF000000 | (r << 16) | (gr << 8) | (b & 0xFF));
							}
						}
					}
					try {
						var out = new java.io.ByteArrayOutputStream();
						javax.imageio.ImageIO.write(img, "png", out);
						dev.skinset.core.CapeStore.get().add(c == 0 ? "Закат" : "Океан", out.toByteArray());
					} catch (Exception e) {
						throw new RuntimeException(e);
					}
				}
			}
			expect(mc.getLanguageManager().getLanguage(LANG) != null, "Unknown SKINSET_GAMETEST_LANG: " + LANG);
			mc.options.languageCode = LANG;
			mc.getLanguageManager().setSelected(LANG);
			// Fresh Animations + its player extension (EMF/ETF are on the test classpath), when the packs are present.
			var repo = mc.getResourcePackRepository();
			repo.reload();
			for (String id : new String[] { "file/FreshAnimations.zip", "file/FA+Player.zip" }) {
				if (repo.getAvailableIds().contains(id)) {
					repo.addPack(id);
				}
			}
			System.out.println("SKINSET-TEST packs: " + repo.getSelectedIds());
			mc.options.updateResourcePacks(repo);
		});
		context.waitTicks(100); // resource reload for the language switch

		context.runOnClient(mc -> {
			try {
				checkLibraryRecovery(PresetStore.get());
				checkImageLimits();
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
			checkRetryDelays();
		});
		// Only one part of the test, for a change that touches one screen: SKINSET_GAMETEST_ONLY=appearance (also sizes, stage,
		// cape, feedback, search, editor, sections, import, wheel, sharing, a11y, menu, cards, backup; the environment of the gradle run reaches the game).
		String only = System.getenv("SKINSET_GAMETEST_ONLY");
		if (only != null && !only.isBlank()) {
			runOnly(context, only.trim());
			return;
		}
		// The first opening asks about other players' capes, and nothing is looked up before the answer.
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(5);
		context.runOnClient(mc -> {
			if (!(mc.gui.screen() instanceof net.minecraft.client.gui.screens.ConfirmScreen) || Settings.get().otherPlayersOptifineCapes) {
				throw new AssertionError("Expected the cape question first, got " + mc.gui.screen());
			}
		});
		context.takeScreenshot("ask_other_capes");
		context.clickScreenButton("gui.no");
		context.waitTicks(2);
		context.runOnClient(mc -> {
			if (!(mc.gui.screen() instanceof SkinSetScreen) || !Settings.get().otherCapesAsked || Settings.get().otherPlayersOptifineCapes) {
				throw new AssertionError("Cape question answer: " + mc.gui.screen());
			}
		});

		context.runOnClient(mc -> {
			var set = mc.getEntityModels();
			var a1 = set.bakeLayer(net.minecraft.client.model.geom.ModelLayers.PLAYER);
			var a2 = set.bakeLayer(net.minecraft.client.model.geom.ModelLayers.PLAYER);
			System.out.println("SKINSET-TEST bake same root: " + (a1 == a2) + " " + a1.getClass().getName()
					+ " child same: " + (a1.getChild("head") == a2.getChild("head")));
		});
		shot(context, "skins", () -> new SkinSetScreen(new TitleScreen()));
		// A cape set for one skin hangs behind its figure on the card (and on the big preview when selected).
		context.runOnClient(mc -> dev.skinset.core.PresetStore.get().all().get(0).cape =
				"local:" + dev.skinset.core.CapeStore.get().all().get(0).id);
		shot(context, "skins_cape", () -> new SkinSetScreen(new TitleScreen()));
		context.runOnClient(mc -> dev.skinset.core.PresetStore.get().all().get(0).cape = null);
		// Cursor level with the figure's face: the head should look straight ahead and the body shows its own angle.
		double[] face = context.computeOnClient(mc -> {
			for (var w : net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen())) {
				if (w.getClass().getSimpleName().equals("LookPreview")) {
					double k = mc.getWindow().getGuiScale();
					return new double[] { (w.getX() + w.getWidth() / 2.0) * k, (w.getY() + w.getHeight() * 0.25) * k };
				}
			}
			return new double[] { 0, 0 };
		});
		context.getInput().setCursorPos(face[0], face[1]);
		context.waitTicks(3);
		context.takeScreenshot("skins_face_cursor");
		// Cursor over the second card (hover bar), then a later frame to compare: cards must not shake.
		context.getInput().setCursorPos(face[0] + 350, face[1] + 60);
		context.waitTicks(3);
		context.takeScreenshot("cards_hover_a");
		context.waitTicks(7);
		context.takeScreenshot("cards_hover_b");
		// Same with the big preview hidden: are the cards still moving?
		context.runOnClient(mc -> {
			for (var w : net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen())) {
				if (w.getClass().getSimpleName().equals("LookPreview")) {
					w.visible = false;
				}
			}
		});
		context.waitTicks(3);
		context.takeScreenshot("cards_nopreview_a");
		context.waitTicks(7);
		context.takeScreenshot("cards_nopreview_b");
		context.getInput().setCursorPos(face[0] + 300, face[1]);
		context.waitTicks(3);
		context.takeScreenshot("skins_cursor_right");
		// Two more frames shortly after, to see whether the figure holds still.
		context.waitTick();
		context.takeScreenshot("skins_b");
		context.waitTicks(3);
		context.takeScreenshot("skins_c");
		// Big window: all cards, including the trailing "+" card.
		context.getInput().resizeWindow(1920, 1080);
		context.waitTicks(10);
		shot(context, "skins_big", () -> new SkinSetScreen(new TitleScreen()));
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
		shot(context, "editor", () -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.EDIT_ACTIVE));
		shot(context, "import", () -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.IMPORT));
		// The first import by name asks before anything is sent to Crafty.gg; "no" means only Minecraft is asked.
		context.runOnClient(mc -> {
			((net.minecraft.client.gui.components.EditBox) field(mc.gui.screen(), "input")).setValue("Notch");
			call(mc.gui.screen(), "submit", new Class<?>[0]);
		});
		context.waitTicks(3);
		context.runOnClient(mc -> {
			if (!(mc.gui.screen() instanceof net.minecraft.client.gui.screens.ConfirmScreen) || Settings.get().craftyHistory) {
				throw new AssertionError("Expected the Crafty question first, got " + mc.gui.screen());
			}
		});
		context.takeScreenshot("ask_crafty");
		context.clickScreenButton("gui.no");
		context.waitTicks(2);
		context.runOnClient(mc -> {
			if (!Settings.get().craftyAsked || Settings.get().craftyHistory) {
				throw new AssertionError("Crafty question answer was not kept");
			}
		});
		// The longest message on a narrow stage: a plate cut off with "...", and the whole of it under the mouse.
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(10);
		context.runOnClient(mc -> call(mc.gui.screen(), "notice", new Class<?>[] { net.minecraft.network.chat.Component.class },
				net.minecraft.network.chat.Component.translatable("skinset.status.local_only", net.minecraft.network.chat.Component.translatable("skinset.error.auth"))));
		context.waitTicks(10);
		double[] statusAt = context.computeOnClient(mc -> {
			double k = mc.getWindow().getGuiScale();
			var bounds = (java.util.List<int[]>) call(field(mc.gui.screen(), "toasts"), "bounds", new Class<?>[0]);
			expect(!bounds.isEmpty(), "the long message is on a plate");
			int[] r = bounds.get(0);
			return new double[] { (r[0] + r[2]) / 2.0 * k, (r[1] + r[3]) / 2.0 * k };
		});
		context.getInput().setCursorPos(statusAt[0], statusAt[1]);
		context.waitTicks(3);
		context.takeScreenshot("status_long_tooltip");
		shot(context, "catalog", () -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.CATALOG));
		context.waitTicks(7);
		context.takeScreenshot("catalog_b");
		// A section from a resource pack (the test mod ships one): its tab appears, the broken entry is skipped.
		context.runOnClient(mc -> {
			try {
				var f = Class.forName("dev.skinset.gui.CatalogScreen").getDeclaredField("section");
				f.setAccessible(true);
				f.setInt(null, 1);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		shot(context, "catalog_pack_section", () -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.CATALOG));
		// A collection in the NCL Skins layout (assets/<collection>/textures/entity/{player/wide|slim,cape}/...).
		context.runOnClient(mc -> {
			var skins = dev.skinset.client.PackCollections.skins();
			var capes = dev.skinset.client.PackCollections.capes();
			if (skins.size() != 2 || capes.size() != 1) {
				throw new AssertionError("NCL layout collections: skins " + skins + " capes " + capes);
			}
			if (!"Named Hero".equals(dev.skinset.client.PackCollections.skinName(skins.stream().filter(s -> s.id().equals("hero")).findFirst().get()))
					|| !"Guard Captain".equals(dev.skinset.client.PackCollections.skinName(skins.stream().filter(s -> s.id().equals("guard-captain")).findFirst().get()))
					|| !"Test collection".equals(dev.skinset.client.PackCollections.collectionName("ncltest"))
					|| !"Wave cape".equals(dev.skinset.client.CapeChoices.label("pack:ncltest:wave").getString())) {
				throw new AssertionError("NCL layout names");
			}
			if (dev.skinset.client.LocalAppearance.capeTexture("pack:ncltest:wave") == null) {
				throw new AssertionError("NCL layout cape texture");
			}
			try {
				var f = Class.forName("dev.skinset.gui.CatalogScreen").getDeclaredField("section");
				f.setAccessible(true);
				f.setInt(null, 2);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		shot(context, "catalog_ncl_section", () -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.CATALOG));
		// A skin pack made from a folder with folders inside it, read back: names, models and the nesting survive.
		context.runOnClient(mc -> {
			try {
				var store = dev.skinset.core.PresetStore.get();
				var three = new java.util.ArrayList<>(store.all().subList(0, 3));
				store.move(java.util.List.of(three.get(0)), "Корень");
				store.move(java.util.List.of(three.get(1)), "Корень/Внутри");
				store.move(java.util.List.of(three.get(2)), "Корень/Внутри/Глубже");
				int before = store.all().size();
				var inside = store.all().stream().filter(p -> dev.skinset.core.PresetStore.within(p.folder, "Корень")).toList();
				java.nio.file.Path zip = dev.skinset.core.SkinPacks.export(store, "Тест пак", inside, "Корень");
				var back = dev.skinset.core.SkinPacks.importPack(store, zip);
				if (back == null || back.added() != 3 || !"Тест пак".equals(back.folder()) || store.all().size() != before + 3) {
					throw new AssertionError("skin pack round trip: " + back);
				}
				var imported = new java.util.ArrayList<>(store.all().subList(before, store.all().size()));
				java.util.Set<String> want = new java.util.HashSet<>(java.util.List.of("Тест пак", "Тест пак/Внутри", "Тест пак/Внутри/Глубже"));
				for (var p : imported) {
					if (!want.remove(p.folder) || three.stream().noneMatch(o -> o.name.equals(p.name) && o.model.equals(p.model))) {
						throw new AssertionError("imported skin differs: " + p.name + " " + p.model + " " + p.folder);
					}
					store.remove(p);
				}
				store.move(three, null);
				store.deleteFolder("Тест пак/Внутри/Глубже");
				store.deleteFolder("Тест пак/Внутри");
				store.deleteFolder("Тест пак");
				store.deleteFolder("Корень/Внутри/Глубже");
				store.deleteFolder("Корень/Внутри");
				store.deleteFolder("Корень");
				java.nio.file.Files.deleteIfExists(zip);
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
		craftyPaging();
		skinLookupChoice();
		craftyLive();
		// A pack the mod made, switched on like a player would: it is found after the resources reload (the catalog
		// and the cape list must notice packs that came later than the first look).
		context.runOnClient(mc -> {
			try {
				var store = dev.skinset.core.PresetStore.get();
				java.nio.file.Path zip = dev.skinset.core.SkinPacks.export(store, "Realpack", new java.util.ArrayList<>(store.all().subList(0, 2)), null);
				if (!dev.skinset.client.PackCollections.skins().stream().noneMatch(s -> s.collection().equals("realpack"))) {
					throw new AssertionError("realpack should not be there yet");
				}
				java.nio.file.Path target = mc.gameDirectory.toPath().resolve("resourcepacks").resolve("realpack.zip");
				java.nio.file.Files.createDirectories(target.getParent());
				java.nio.file.Files.copy(zip, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				var repo = mc.getResourcePackRepository();
				repo.reload();
				var ids = new java.util.ArrayList<>(repo.getSelectedIds());
				ids.add("file/realpack.zip");
				repo.setSelected(ids);
				mc.reloadResourcePacks();
			} catch (java.io.IOException e) {
				throw new RuntimeException(e);
			}
		});
		context.waitTicks(80);
		context.runOnClient(mc -> {
			long found = dev.skinset.client.PackCollections.skins().stream().filter(s -> s.collection().equals("realpack")).count();
			if (found != 2) {
				throw new AssertionError("a pack switched on later must be found: " + found + " skins, selected " + mc.getResourcePackRepository().getSelectedIds());
			}
			var repo = mc.getResourcePackRepository();
			var ids = new java.util.ArrayList<>(repo.getSelectedIds());
			ids.remove("file/realpack.zip");
			repo.setSelected(ids);
			mc.reloadResourcePacks();
		});
		context.waitTicks(80);
		context.runOnClient(mc -> {
			try {
				java.nio.file.Files.deleteIfExists(mc.gameDirectory.toPath().resolve("resourcepacks").resolve("realpack.zip"));
				java.nio.file.Files.deleteIfExists(dev.skinset.core.SkinPacks.folder(dev.skinset.core.PresetStore.get()).resolve("realpack.zip"));
			} catch (java.io.IOException e) {
				throw new RuntimeException(e);
			}
		});
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(5);
		context.runOnClient(mc -> {
			try {
				var f = SkinSetScreen.class.getDeclaredField("marked");
				f.setAccessible(true);
				var set = (java.util.Set<dev.skinset.core.SkinPreset>) f.get(mc.gui.screen());
				set.addAll(dev.skinset.core.PresetStore.get().all().subList(0, 2));
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		context.waitTicks(5);
		context.takeScreenshot("skins_marked_pack_button");
		context.setScreen(() -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.CATALOG));
		context.waitTicks(7);
		context.runOnClient(mc -> {
			try {
				var f = Class.forName("dev.skinset.gui.CatalogScreen").getDeclaredField("section");
				f.setAccessible(true);
				f.setInt(null, -1);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		context.runOnClient(mc -> {
			Object sections = field(mc.gui.screen(), "shown");
			if (((java.util.List<?>) sections).size() != 2) {
				throw new AssertionError("The pack section should show 2 skins, got " + ((java.util.List<?>) sections).size());
			}
		});
		context.runOnClient(mc -> {
			try {
				var f = Class.forName("dev.skinset.gui.CatalogScreen").getDeclaredField("section");
				f.setAccessible(true);
				f.setInt(null, -1);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		keyboard(context);
		shot(context, "capes", () -> new CapesScreen(new TitleScreen()));
		shot(context, "appearance", () -> new AppearanceScreen(new TitleScreen()));
		shot(context, "settings", () -> new dev.skinset.gui.SettingsScreen(new TitleScreen()));
		// Capes tab wearing a drawn cape, then the same with elytra; and the OptiFine dialog.
		context.setScreen(() -> {
			CapesScreen s = new CapesScreen(new TitleScreen());
			try {
				var sel = CapesScreen.class.getDeclaredField("selected");
				sel.setAccessible(true);
				sel.set(s, "local:" + dev.skinset.core.CapeStore.get().all().get(0).id);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
			return s;
		});
		context.waitTicks(20);
		context.takeScreenshot("capes_worn");
		context.runOnClient(mc -> Settings.get().layers3d = false);
		context.waitTicks(5);
		context.takeScreenshot("capes_worn_no3d");
		context.runOnClient(mc -> Settings.get().layers3d = true);
		context.waitTicks(3);
		context.runOnClient(mc -> {
			try {
				var f = CapesScreen.class.getDeclaredField("elytra");
				f.setAccessible(true);
				f.set(mc.gui.screen(), true);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		context.waitTicks(10);
		context.takeScreenshot("capes_elytra");
		// Capes tab: elytra on, crouching (Shift+click is simulated by the field): the spread wings must not be clipped.
		context.setScreen(() -> new CapesScreen(new TitleScreen()));
		context.waitTicks(10);
		context.runOnClient(mc -> {
			try {
				var f = CapesScreen.class.getDeclaredField("elytra");
				f.setAccessible(true);
				f.set(mc.gui.screen(), true);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		previewField(context, "crouching", true);
		context.waitTicks(15);
		context.takeScreenshot("elytra_crouch");
		context.setScreen(TitleScreen::new);
		context.waitTicks(10);
		context.takeScreenshot("title");
		// The menu player must follow the mouse without twisting its head: mouse far left, then far right.
		context.getInput().resizeWindow(1920, 1080);
		context.waitTicks(10);
		context.setScreen(TitleScreen::new);
		context.waitTicks(10);
		context.getInput().setCursorPos(100, 540);
		context.waitTicks(3);
		context.takeScreenshot("head_mouse_left");
		context.getInput().setCursorPos(1800, 300);
		context.waitTicks(3);
		context.takeScreenshot("head_mouse_right");
		// Resource-pack animations in the preview: crouch, then a jump (mid-air frames).
		previewField(context, "crouching", true);
		context.waitTicks(15);
		context.takeScreenshot("preview_crouch");
		previewField(context, "crouching", false);
		previewField(context, "jumpStart", System.currentTimeMillis());
		context.waitTicks(4);
		context.takeScreenshot("preview_jump");
		context.waitTicks(20);
		// The menu player wearing a cape, in the air: the cape must hang, not fly up over the head (frames while jumping).
		context.runOnClient(mc -> dev.skinset.client.LocalAppearance.setCape("local:" + dev.skinset.core.CapeStore.get().all().get(0).id));
		context.setScreen(TitleScreen::new);
		context.waitTicks(10);
		previewField(context, "jumpStart", System.currentTimeMillis());
		for (int i = 0; i < 6; i++) {
			context.waitTicks(2);
			context.takeScreenshot("title_cape_jump_" + i);
		}
		context.waitTicks(20);
		// The cape after a jump: it must settle, not keep hopping (frames at growing delays after the jump).
		context.runOnClient(mc -> dev.skinset.client.LocalAppearance.setCape("local:" + dev.skinset.core.CapeStore.get().all().get(0).id));
		context.setScreen(() -> new CapesScreen(new TitleScreen()));
		context.waitTicks(10);
		previewField(context, "jumpStart", System.currentTimeMillis());
		for (int t : new int[] {6, 12, 20, 40, 80}) {
			context.waitTicks(t == 6 ? 6 : t / 2);
			context.takeScreenshot("cape_after_jump_" + t);
		}
		context.runOnClient(mc -> dev.skinset.client.LocalAppearance.setCape(null));
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
		// A wide window, like a full-HD screen: the player stands beside the main buttons.
		context.getInput().resizeWindow(1920, 1080);
		context.waitTicks(10);
		context.setScreen(TitleScreen::new);
		context.waitTicks(10);
		context.takeScreenshot("title_wide");
		// A narrow window: no room for the player, so the button joins the row of small square buttons.
		context.getInput().resizeWindow(420, 300);
		context.waitTicks(10);
		context.setScreen(TitleScreen::new);
		context.waitTicks(10);
		context.takeScreenshot("title_narrow");
		// "None (icon only)" in settings: no player, the icon button in the row even in a roomy window.
		context.getInput().resizeWindow(1920, 1080);
		context.waitTicks(10);
		dev.skinset.core.Settings.get().titlePreview = "off";
		context.setScreen(TitleScreen::new);
		context.waitTicks(10);
		context.takeScreenshot("title_icon_only");
		dev.skinset.core.Settings.get().titlePreview = "right";
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
		// Options: the vanilla appearance button now opens SkinSet's settings.
		context.setScreen(() -> new net.minecraft.client.gui.screens.options.OptionsScreen(new TitleScreen(), net.minecraft.client.Minecraft.getInstance().options));
		context.waitTicks(10);
		context.takeScreenshot("options");
		context.clickScreenButton("options.skinCustomisation");
		context.waitTicks(5);
		String opened = context.computeOnClient(mc -> mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
		if (!"AppearanceScreen".equals(opened)) {
			throw new AssertionError("Options > appearance should open SkinSet settings, got " + opened);
		}

		// Inside a world: in-world backgrounds, the pause menu preview, and the PlayerInfo mixin.
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			context.waitTicks(40);
			context.setScreen(() -> new PauseScreen(true));
			context.waitTicks(10);
			context.takeScreenshot("pause");
			shot(context, "world_skins", () -> new SkinSetScreen(new PauseScreen(true)));
			shot(context, "world_capes", () -> new CapesScreen(new PauseScreen(true)));
			context.runOnClient(mc -> {
				try {
					var sel = CapesScreen.class.getDeclaredField("selected");
					sel.setAccessible(true);
					sel.set(mc.gui.screen(), "local:" + dev.skinset.core.CapeStore.get().all().get(1).id);
					var f = CapesScreen.class.getDeclaredField("elytra");
					f.setAccessible(true);
					f.set(mc.gui.screen(), true);
				} catch (ReflectiveOperationException e) {
					throw new RuntimeException(e);
				}
			});
			context.waitTicks(10);
			context.takeScreenshot("world_capes_elytra");
			context.setScreen(() -> null);
			context.waitTicks(10);
		}
		conveniences(context);
		watching(context);
		library(context);
		sharedLooks(context);
		otherLanguages(context);
	}

	/**
	 * What a server with SkinSet sends: a frame about another player replaces the skin Mojang gave, a forged frame does
	 * not, and the look is gone when the player leaves or the connection ends.
	 */
	private static void sharedLooks(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			try {
				java.util.UUID other = java.util.UUID.fromString("00000000-0000-4000-8000-0000000000aa");
				var info = new net.minecraft.client.multiplayer.PlayerInfo(new com.mojang.authlib.GameProfile(other, "Shared"), false);
				var before = info.getSkin();
				expect(dev.skinset.client.RemoteLooks.get(other) == null, "no look yet");

				byte[] png;
				try (InputStream in = mc.getResourceManager().getResource(Identifier.fromNamespaceAndPath("minecraft",
						"textures/entity/player/slim/alex.png")).orElseThrow().open()) {
					var image = javax.imageio.ImageIO.read(in);
					var out = new java.io.ByteArrayOutputStream();
					javax.imageio.ImageIO.write(image, "png", out);
					png = out.toByteArray();
				}
				var look = new dev.skinset.protocol.Look(png, true, null, false);
				dev.skinset.client.RemoteLooks.receive(dev.skinset.protocol.Frames.remote(other, look));
				var shared = dev.skinset.client.RemoteLooks.get(other);
				expect(shared != null && shared.slim(), "the shared look is kept");
				var after = info.getSkin();
				expect(after.body().texturePath().equals(shared.skin()), "the player wears the shared skin");
				expect(after.model() == net.minecraft.world.entity.player.PlayerModelType.SLIM, "the shared model is used");
				expect(!after.body().texturePath().equals(before.body().texturePath()), "the skin changed");

				// A frame that is not valid is dropped without touching what is shown.
				dev.skinset.client.RemoteLooks.receive(new byte[]{1, 4, 0, 0, 0});
				expect(dev.skinset.client.RemoteLooks.get(other) == shared, "a bad frame changes nothing");

				dev.skinset.client.RemoteLooks.receive(dev.skinset.protocol.Frames.gone(other));
				expect(dev.skinset.client.RemoteLooks.get(other) == null, "gone removes the look");
				expect(info.getSkin().body().texturePath().equals(before.body().texturePath()), "the account skin is back");

				dev.skinset.client.RemoteLooks.receive(dev.skinset.protocol.Frames.remote(other, look));
				dev.skinset.client.RemoteLooks.clear();
				expect(dev.skinset.client.RemoteLooks.get(other) == null, "a disconnect clears every look");

				// What this player would send: the worn look, as a frame the server accepts.
				var worn = PresetStore.get().all().get(0);
				var built = dev.skinset.client.LookSharing.build(worn, null);
				expect(built != null && built.problem() == null, "the worn look fits the wire limits");
				expect(dev.skinset.protocol.Frames.share(built).length < dev.skinset.protocol.Protocol.MAX_FRAME, "a frame fits one packet");
			} catch (Exception e) {
				throw new AssertionError(e);
			}
		});
	}

	/** Folders, tags, a duplicate and marked skins: screenshots of the library with all of them. */
	private static void library(ClientGameTestContext context) {
		context.getInput().resizeWindow(1920, 1080);
		context.waitTicks(10);
		context.runOnClient(mc -> {
			PresetStore store = PresetStore.get();
			var byName = new java.util.HashMap<String, dev.skinset.core.SkinPreset>();
			store.all().forEach(p -> byName.put(p.name, p));
			String made = store.createFolder("Аниме");
			store.createFolder("Пустая");
			store.move(java.util.List.of(byName.get("Ari"), byName.get("Efe")), made);
			byName.get("Steve").tags = dev.skinset.core.SkinPreset.parseTags("#классика, Blocky");
			try {
				store.add("Steve копия", "wide", store.read(byName.get("Steve")));
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
			store.save();
		});
		// The review screen that every import passes through (built by reflection: it is package-private).
		context.setScreen(() -> {
			try {
				var mc = net.minecraft.client.Minecraft.getInstance();
				var list = new java.util.ArrayList<dev.skinset.core.SkinSources.Fetched>();
				for (String n : new String[] { "Steve", "Alex", "Ari" }) {
					var p = PresetStore.get().all().stream().filter(x -> x.name.equals(n)).findFirst().orElseThrow();
					list.add(new dev.skinset.core.SkinSources.Fetched(n + " (файл)", p.model, PresetStore.get().read(p)));
				}
				Class<?> imp = Class.forName("dev.skinset.gui.AddSkinScreen$Importer");
				Object importer = java.lang.reflect.Proxy.newProxyInstance(imp.getClassLoader(), new Class<?>[] { imp }, (proxy, m, args) -> null);
				var c = Class.forName("dev.skinset.gui.ImportReviewScreen").getDeclaredConstructor(Screen.class, Screen.class, java.util.List.class, imp);
				c.setAccessible(true);
				return (Screen) c.newInstance(new TitleScreen(), new TitleScreen(), list, importer);
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
		context.waitTicks(15);
		context.takeScreenshot("import_review");
		// A list that came back incomplete says so where the hint usually is; the text must fit at this window size.
		context.setScreen(() -> {
			try {
				var list = new java.util.ArrayList<dev.skinset.core.SkinSources.Fetched>();
				var p = PresetStore.get().all().get(0);
				list.add(new dev.skinset.core.SkinSources.Fetched("Rereler 2026-10-12", p.model, PresetStore.get().read(p)));
				Class<?> imp = Class.forName("dev.skinset.gui.AddSkinScreen$Importer");
				Object importer = java.lang.reflect.Proxy.newProxyInstance(imp.getClassLoader(), new Class<?>[] { imp }, (proxy, m, args) -> null);
				var c = Class.forName("dev.skinset.gui.ImportReviewScreen").getDeclaredConstructor(Screen.class, Screen.class, java.util.List.class, imp, net.minecraft.network.chat.Component.class, boolean.class);
				c.setAccessible(true);
				return (Screen) c.newInstance(new TitleScreen(), new TitleScreen(), list, importer, net.minecraft.network.chat.Component.translatable("skinset.review.partial", 18), true);
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
		context.waitTicks(15);
		context.takeScreenshot("import_review_partial");
		// Choosing with clicks: a history opens with nothing chosen, a click picks a skin, a second one drops it,
		// and only the chosen skins are added.
		java.util.List<String> added = new java.util.ArrayList<>();
		context.setScreen(() -> {
			try {
				var list = new java.util.ArrayList<dev.skinset.core.SkinSources.Fetched>();
				var all = PresetStore.get().all();
				for (int i = 0; i < 3; i++) {
					list.add(new dev.skinset.core.SkinSources.Fetched("skin " + i, all.get(i).model, PresetStore.get().read(all.get(i))));
				}
				Class<?> imp = Class.forName("dev.skinset.gui.AddSkinScreen$Importer");
				Object importer = java.lang.reflect.Proxy.newProxyInstance(imp.getClassLoader(), new Class<?>[] { imp }, (proxy, m, args) -> {
					added.add(((dev.skinset.core.SkinSources.Fetched) args[0]).name());
					return null;
				});
				var c = Class.forName("dev.skinset.gui.ImportReviewScreen").getDeclaredConstructor(Screen.class, Screen.class, java.util.List.class, imp, net.minecraft.network.chat.Component.class, boolean.class);
				c.setAccessible(true);
				return (Screen) c.newInstance(new TitleScreen(), new TitleScreen(), list, importer, null, false);
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
		context.waitTicks(15);
		context.takeScreenshot("review_nothing_chosen");
		context.runOnClient(mc -> {
			Object grid = field(mc.gui.screen(), "grid");
			call(grid, "clicked", new Class<?>[] { int.class }, 0);
			call(grid, "clicked", new Class<?>[] { int.class }, 2);
		});
		context.waitTicks(5);
		context.takeScreenshot("review_two_chosen");
		context.runOnClient(mc -> {
			Object screen = mc.gui.screen();
			Object grid = field(screen, "grid");
			call(grid, "clicked", new Class<?>[] { int.class }, 0); // changed its mind about the first
			call(grid, "clicked", new Class<?>[] { int.class }, 1);
			// Walking with the arrow keys changes nothing; editing a skin that was just dropped takes it back.
			call(grid, "moved", new Class<?>[] { int.class }, 2);
			call(grid, "moved", new Class<?>[] { int.class }, 0);
			int walked = ((java.util.List<?>) call(screen, "chosen", new Class<?>[0])).size();
			call(screen, "setModel", new Class<?>[] { String.class }, "slim");
			int edited = ((java.util.List<?>) call(screen, "chosen", new Class<?>[0])).size();
			if (walked != 2 || edited != 3) {
				throw new AssertionError("Arrow keys must not choose and an edit must: " + walked + " " + edited);
			}
			call(grid, "clicked", new Class<?>[] { int.class }, 0);
			call(screen, "importChosen", new Class<?>[0]);
			if (!added.equals(java.util.List.of("skin 1", "skin 2"))) {
				throw new AssertionError("Only the chosen skins should be added: " + added);
			}
		});
		context.waitTicks(5);
		context.setScreen(() -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.IMPORT));
		context.waitTicks(10);
		context.takeScreenshot("import_tab");
		context.setScreen(() -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.NONE));
		context.waitTicks(5);
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(15);
		context.takeScreenshot("library_root");
		// Ctrl + right click on two cards marks them (the first card is the folder, then Steve and Alex...).
		context.runOnClient(mc -> {
			try {
				var f = SkinSetScreen.class.getDeclaredField("marked");
				f.setAccessible(true);
				@SuppressWarnings("unchecked")
				var set = (java.util.Set<dev.skinset.core.SkinPreset>) f.get(mc.gui.screen());
				set.add(PresetStore.get().all().get(1));
				set.add(PresetStore.get().all().get(2));
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		context.waitTicks(10);
		context.takeScreenshot("library_marked");
		context.runOnClient(mc -> {
			try {
				var g = SkinSetScreen.class.getDeclaredField("grid");
				g.setAccessible(true);
				var grid = g.get(mc.gui.screen());
				var open = grid.getClass().getDeclaredMethod("openFolder", String.class);
				open.setAccessible(true);
				open.invoke(grid, "Аниме");
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		context.waitTicks(10);
		context.takeScreenshot("library_folder");
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
		newFeatures(context);
		sizes(context);
		context.setScreen(TitleScreen::new);
		context.waitTicks(5);
	}

	/** Place and size of the button in Options that opens SkinSet's settings (the one that replaced "Skin Customization"). */
	private static int[] skinButtonPlace(ClientGameTestContext context) {
		return context.computeOnClient(mc -> {
			for (var w : net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen())) {
				if (w.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
						&& "options.skinCustomisation".equals(t.getKey())) {
					return new int[] { w.getX(), w.getY(), w.getWidth(), w.getHeight() };
				}
			}
			return null;
		});
	}

	/** The longest words (German), a right-to-left language, wide characters and a script with stacked marks must still fit their buttons. */
	private static void otherLanguages(ClientGameTestContext context) {
		context.getInput().resizeWindow(854, 480);
		for (String code : new String[] { "de_de", "ar_sa", "ja_jp", "th_th", "fi_fi" }) {
			context.runOnClient(mc -> {
				mc.options.languageCode = code;
				mc.getLanguageManager().setSelected(code);
				mc.reloadResourcePacks();
			});
			context.waitTicks(60);
			context.runOnClient(mc -> {
				String shown = net.minecraft.client.resources.language.I18n.get("skinset.tab.settings");
				if (shown.equals("skinset.tab.settings") || shown.equals("Settings")) {
					throw new AssertionError(code + " should be translated, got " + shown);
				}
			});
			shot(context, "lang_" + code + "_skins", () -> new SkinSetScreen(new TitleScreen()));
			shot(context, "lang_" + code + "_settings", () -> new dev.skinset.gui.SettingsScreen(new TitleScreen()));
			shot(context, "lang_" + code + "_appearance", () -> new AppearanceScreen(new TitleScreen()));
			shot(context, "lang_" + code + "_import", () -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.IMPORT));
		}
		context.runOnClient(mc -> {
			mc.options.languageCode = LANG;
			mc.getLanguageManager().setSelected(LANG);
			mc.reloadResourcePacks();
		});
		context.waitTicks(60);
		context.setScreen(TitleScreen::new);
		context.waitTicks(5);
	}

	/** The keys of one of the mod translation files; throws when the file is not valid JSON. */
	private static java.util.Set<String> langKeys(net.minecraft.client.Minecraft mc, String code) {
		var id = Identifier.fromNamespaceAndPath("skinset", "lang/" + code + ".json");
		try (var reader = new java.io.InputStreamReader(mc.getResourceManager().getResourceOrThrow(id).open(), java.nio.charset.StandardCharsets.UTF_8)) {
			var gson = new com.google.gson.Gson();
			var adapter = gson.getAdapter(com.google.gson.JsonObject.class);
			var jsonReader = new com.google.gson.stream.JsonReader(reader);
			jsonReader.setStrictness(com.google.gson.Strictness.STRICT);
			return adapter.read(jsonReader).keySet();
		} catch (Exception e) {
			throw new AssertionError("Cannot read " + code + ".json: " + e, e);
		}
	}

	/** Every main screen at several window sizes and Minecraft GUI scales, to see how the layout copes. */
	private static void sizes(ClientGameTestContext context) {
		// The SkinSet button in the game Options must follow the layout when the window is resized (GUI scale fixed, so the
		// two window sizes really give two different layouts).
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
		context.runOnClient(mc -> {
			mc.options.guiScale().set(2);
			mc.resizeGui();
		});
		context.waitTicks(2);
		shot(context, "options_before_resize", () -> new net.minecraft.client.gui.screens.options.OptionsScreen(new TitleScreen(),
				net.minecraft.client.Minecraft.getInstance().options));
		int[] before = skinButtonPlace(context);
		context.getInput().resizeWindow(1920, 1080);
		context.waitTicks(15);
		context.takeScreenshot("options_after_resize");
		int[] after = skinButtonPlace(context);
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(15);
		int[] back = skinButtonPlace(context);
		if (before == null || after == null || back == null || java.util.Arrays.equals(before, after) || !java.util.Arrays.equals(before, back)) {
			throw new AssertionError("The Options button should move with the layout: " + java.util.Arrays.toString(before) + " -> "
					+ java.util.Arrays.toString(after) + " -> " + java.util.Arrays.toString(back));
		}
		int[][] cases = { { 640, 360, 1 }, { 640, 360, 2 }, { 854, 480, 2 }, { 1280, 720, 3 }, { 1920, 1080, 2 }, { 1920, 1080, 4 }, { 2560, 1440, 3 } };
		java.util.Set<String> taken = new java.util.HashSet<>();
		for (int[] c : cases) {
			context.getInput().resizeWindow(c[0], c[1]);
			context.waitTicks(10);
			// The window comes first: a scale it has no room for (the screen stays at least 320x240) is not accepted.
			int[] now = context.computeOnClient(mc -> {
				var window = mc.getWindow();
				int wanted = Math.min(c[2], window.calculateScale(0, mc.isEnforceUnicode()));
				mc.options.guiScale().set(wanted);
				mc.resizeGui();
				expect(window.getGuiScale() >= wanted, "GUI scale " + wanted + " was not applied: " + window.getGuiScale());
				return new int[] { window.getWidth(), window.getHeight(), window.getGuiScale() };
			});
			context.waitTicks(2);
			// Named by what is really shown; a combination that comes out the same as an earlier one is not shot twice.
			String tag = now[0] + "x" + now[1] + "_gui" + now[2];
			System.out.println("SKINSET-TEST size " + c[0] + "x" + c[1] + "_gui" + c[2] + " -> " + tag);
			if (!taken.add(tag)) {
				continue;
			}
			shot(context, "size_skins_" + tag, () -> new SkinSetScreen(new TitleScreen()));
			shot(context, "size_editor_" + tag, () -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.EDIT_ACTIVE));
			shot(context, "size_capes_" + tag, () -> new CapesScreen(new TitleScreen()));
			shot(context, "size_appearance_" + tag, () -> new AppearanceScreen(new TitleScreen()));
			shot(context, "size_settings_" + tag, () -> new dev.skinset.gui.SettingsScreen(new TitleScreen()));
		}
		context.runOnClient(mc -> mc.options.guiScale().set(0)); // back to automatic
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
	}

	/** Server notices without a world: the right text per server ability, no reconnecting, unknown frames ignored. */
	private static void sharing(ClientGameTestContext context) {
		context.setScreen(TitleScreen::new);
		context.waitTicks(5);
		context.runOnClient(mc -> {
			Object connection = mc.getConnection();
			var old = (dev.skinset.client.LookSharing.Channel) staticField(dev.skinset.client.LookSharing.class, "channel");
			boolean[] canSend = { false };
			java.util.List<byte[]> sent = new java.util.ArrayList<>();
			dev.skinset.client.LookSharing.install(new dev.skinset.client.LookSharing.Channel() {
				@Override
				public boolean canSend() {
					return canSend[0];
				}

				@Override
				public void send(byte[] frame) {
					sent.add(frame);
				}
			});
			try {
				dev.skinset.client.LookSharing.onJoin();
				java.util.function.Function<String, String> text = k -> net.minecraft.client.resources.language.I18n.get(k);
				java.util.function.Supplier<String> detail = () -> dev.skinset.client.SyncNotice.appliedDetail(net.minecraft.network.chat.Component.literal("status")).getString();
				// 1. No channel: the honest "after you rejoin" text, nothing sent.
				dev.skinset.client.SyncNotice.applied();
				expect(detail.get().equals(text.apply("skinset.sync.no_server")), "no channel says the rejoin text: " + detail.get());
				expect(sent.isEmpty(), "nothing is sent without a channel");
				// 2. CAPS (relay, refresh) then applied: "waiting", and the server hears APPLIED.
				canSend[0] = true;
				dev.skinset.client.RemoteLooks.receive(dev.skinset.protocol.Frames.caps(true, true));
				var caps = dev.skinset.client.LookSharing.serverCaps();
				expect(caps != null && caps.relay() && caps.refresh(), "CAPS were taken: " + caps);
				dev.skinset.client.SyncNotice.applied();
				expect(detail.get().equals(text.apply("skinset.sync.waiting")), "refresh capable server says waiting: " + detail.get());
				expect(sent.size() == 1, "the server is told once: " + sent.size());
				// 3. REFRESH outcomes: each has its own text.
				dev.skinset.client.RemoteLooks.receive(dev.skinset.protocol.Frames.refresh(dev.skinset.protocol.Frames.Outcome.SHOWN));
				java.util.Set<String> seen = new java.util.HashSet<>();
				for (var outcome : dev.skinset.protocol.Frames.Outcome.values()) {
					try {
						var pick = dev.skinset.client.SyncNotice.class.getDeclaredMethod("pick", dev.skinset.protocol.Frames.Outcome.class);
						pick.setAccessible(true);
						seen.add((String) pick.invoke(null, outcome));
					} catch (ReflectiveOperationException e) {
						throw new RuntimeException(e);
					}
				}
				java.util.Set<String> want = java.util.Set.of("skinset.sync.shown", "skinset.sync.gave_up", "skinset.sync.not_possible", "skinset.sync.relay_only");
				expect(seen.equals(want), "outcome texts: " + seen);
				// 4. A frame of an unknown type changes nothing.
				var before = dev.skinset.client.LookSharing.serverCaps();
				dev.skinset.client.RemoteLooks.receive(new byte[] { 1, 99 });
				expect(before == dev.skinset.client.LookSharing.serverCaps(), "an unknown frame leaves the CAPS alone");
				expect(dev.skinset.client.RemoteLooks.get(java.util.UUID.randomUUID()) == null, "and shows no look");
				// 5. No reconnecting: the same connection, still the title screen.
				expect(mc.getConnection() == connection, "the connection is the same one");
				expect(mc.gui.screen() instanceof TitleScreen, "no connect or loading screen opened: " + mc.gui.screen());
			} finally {
				dev.skinset.client.LookSharing.install(old);
				dev.skinset.client.LookSharing.onJoin();
			}
		});
		context.waitTicks(20);
		context.takeScreenshot("only_sharing_toast");
	}

	/** Keyboard use of the pop-up lists and the settings rows: arrows, Home/End, Enter, Esc, and what is read aloud. */
	private static void a11y(ClientGameTestContext context) {
		java.util.function.IntFunction<net.minecraft.client.input.KeyEvent> key = code -> new net.minecraft.client.input.KeyEvent(code, 0, 0);
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(15);
		// The context menu: three Downs reach the third of four rows, which is read as "3 of 4"; Esc closes it.
		context.runOnClient(mc -> call(mc.gui.screen(), "openFolderMenu", new Class<?>[] { String.class, int.class, int.class }, "A11y/Folder", 260, 150));
		context.waitTicks(3);
		for (int i = 0; i < 3; i++) {
			context.runOnClient(mc -> mc.gui.screen().keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_DOWN)));
		}
		context.runOnClient(mc -> {
			Object menu = field(mc.gui.screen(), "menu");
			expect((int) call(menu, "selected", new Class<?>[0]) == 2, "three Downs reach the third row");
			String said = ((net.minecraft.network.chat.Component) call(menu, "narrate", new Class<?>[0])).getString();
			expect(said.contains("3") && said.contains("4"), "the row is read with its place: " + said);
		});
		context.takeScreenshot("only_a11y_menu");
		context.runOnClient(mc -> {
			mc.gui.screen().keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE));
			expect(!(boolean) call(field(mc.gui.screen(), "menu"), "isOpen", new Class<?>[0]), "Esc closes the menu");
			expect(mc.gui.screen() instanceof SkinSetScreen, "and only the menu");
		});
		// The drop-down list: Down, Down, Enter picks the second row; Esc picks nothing.
		context.runOnClient(mc -> {
			try {
				Class<?> listClass = Class.forName("dev.skinset.gui.PickList");
				Class<?> rowClass = Class.forName("dev.skinset.gui.PickList$Row");
				var ctor = listClass.getDeclaredConstructor();
				ctor.setAccessible(true);
				Object list = ctor.newInstance();
				var rowCtor = rowClass.getDeclaredConstructor(String.class, String.class, boolean.class);
				rowCtor.setAccessible(true);
				java.util.List<Object> rows = java.util.List.of(rowCtor.newInstance("a", "Alpha", false), rowCtor.newInstance("b", "Beta", false), rowCtor.newInstance("c", "Gamma", false));
				java.util.List<String> picked = new java.util.ArrayList<>();
				java.lang.reflect.Method open = null;
				for (var m : listClass.getDeclaredMethods()) {
					if (m.getName().equals("open")) {
						open = m;
					}
				}
				open.setAccessible(true);
				var keyPressed = listClass.getDeclaredMethod("keyPressed", net.minecraft.client.input.KeyEvent.class);
				keyPressed.setAccessible(true);
				for (int round = 0; round < 2; round++) {
					open.invoke(list, mc.gui.screen(), 100, 60, 100, 20, rows, false, (java.util.function.Predicate<String>) v -> false,
							(java.util.function.Consumer<String>) picked::add, (java.util.function.Consumer<String>) v -> { },
							(java.util.function.Consumer<String>) v -> { }, net.minecraft.network.chat.Component.literal("New"), (Runnable) () -> { });
					if (round == 0) {
						keyPressed.invoke(list, key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_DOWN));
						keyPressed.invoke(list, key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_DOWN));
						String said = ((net.minecraft.network.chat.Component) call(list, "narrate", new Class<?>[0])).getString();
						expect(said.contains("Beta") && said.contains("2") && said.contains("4"), "the list reads the row and its place: " + said);
						keyPressed.invoke(list, key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN));
						expect(picked.equals(java.util.List.of("b")), "Enter picks the row the keys are on: " + picked);
						expect(!(boolean) call(list, "isOpen", new Class<?>[0]), "and closes a single-choice list");
					} else {
						keyPressed.invoke(list, key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE));
						expect(!(boolean) call(list, "isOpen", new Class<?>[0]), "Esc closes the list");
						expect(picked.size() == 1, "and picks nothing");
					}
				}
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		// The slider and the option row of the settings.
		context.runOnClient(mc -> {
			try {
				int[] value = { 3 };
				Class<?> sliderClass = Class.forName("dev.skinset.gui.Ui$Slider");
				var ctor = sliderClass.getDeclaredConstructors()[0];
				ctor.setAccessible(true);
				var slider = (net.minecraft.client.gui.components.AbstractWidget) ctor.newInstance(200, net.minecraft.network.chat.Component.literal("Size"), 1, 5,
						(java.util.function.IntSupplier) () -> value[0], (java.util.function.IntConsumer) v -> value[0] = v,
						(java.util.function.IntFunction<net.minecraft.network.chat.Component>) v -> net.minecraft.network.chat.Component.literal("" + v), false);
				slider.keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT));
				expect(value[0] == 4, "Right adds one step: " + value[0]);
				slider.keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_LEFT));
				slider.keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_LEFT));
				expect(value[0] == 2, "Left takes one step: " + value[0]);
				slider.keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_END));
				expect(value[0] == 5, "End goes to the top: " + value[0]);
				expect(slider.keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT)) && value[0] == 5, "Right at the top stays there");
				slider.keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_HOME));
				expect(value[0] == 1, "Home goes to the bottom: " + value[0]);
				expect(!slider.keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_A)), "other keys are left alone");
				int[] clicks = { 0 };
				Class<?> rowClass = Class.forName("dev.skinset.gui.Ui$OptionRow");
				var rowCtor = rowClass.getDeclaredConstructors()[0];
				rowCtor.setAccessible(true);
				var row = (net.minecraft.client.gui.components.AbstractWidget) rowCtor.newInstance(200, net.minecraft.network.chat.Component.literal("Option"),
						(java.util.function.Supplier<net.minecraft.network.chat.Component>) () -> net.minecraft.network.chat.Component.literal("On"),
						(java.util.function.Supplier<Boolean>) () -> true, (Runnable) () -> clicks[0]++, false);
				row.keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN));
				row.keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE));
				expect(clicks[0] == 2, "Enter and Space act like a click: " + clicks[0]);
				expect(!row.keyPressed(key.apply(com.mojang.blaze3d.platform.InputConstants.KEY_A)) && clicks[0] == 2, "other keys do nothing");
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		context.setScreen(() -> new dev.skinset.gui.SettingsScreen(new TitleScreen()));
		context.waitTicks(15);
		context.takeScreenshot("only_a11y_settings");
	}

	private static Object staticField(Class<?> type, String name) {
		try {
			var f = type.getDeclaredField(name);
			f.setAccessible(true);
			return f.get(null);
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}

	private static Object field(Object target, String name) {
		try {
			for (Class<?> c = target.getClass(); ; c = c.getSuperclass()) {
				try {
					var f = c.getDeclaredField(name);
					f.setAccessible(true);
					return f.get(target);
				} catch (NoSuchFieldException e) {
					if (c.getSuperclass() == null) {
						throw e;
					}
				}
			}
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}

	/** Like {@link #call}, for a method that a superclass declares (the grid's layout lives in CardGrid). */
	private static Object callUp(Object target, String name, Class<?>[] types, Object... args) {
		for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
			try {
				var m = c.getDeclaredMethod(name, types);
				m.setAccessible(true);
				return m.invoke(target, args);
			} catch (NoSuchMethodException e) {
				// try the superclass
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		}
		throw new RuntimeException("no method " + name);
	}

	private static Object call(Object target, String name, Class<?>[] types, Object... args) {
		try {
			var m = target.getClass().getDeclaredMethod(name, types);
			m.setAccessible(true);
			return m.invoke(target, args);
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}

	/** Custom order, right-click menus, tag suggestions, editor lists, cape folders, per-row settings, smooth settings. */
	private static void newFeatures(ClientGameTestContext context) {
		// One library for all accounts by default; what an account wears stays its own. As a setting, each has its own,
		// and turning the common one back on brings in what only an account had.
		context.runOnClient(mc -> {
			PresetStore store = PresetStore.get();
			String mine = store.account();
			int count = store.all().size();
			String worn = store.appliedId();
			store.useAccount("other-account-test");
			if (store.all().size() != count || store.appliedId() != null) {
				throw new AssertionError("Another account should see the common library, with its own marks");
			}
			store.useAccount(mine);
			if (!store.sharedLibrary() || !java.util.Objects.equals(worn, store.appliedId())) {
				throw new AssertionError("The account's marks should come back");
			}
			store.setSharedLibrary(false);
			if (!store.all().isEmpty()) {
				throw new AssertionError("An account's own library should be apart from the common one");
			}
			try {
				var picture = new java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_ARGB);
				picture.setRGB(9, 9, 0xFF123456);
				var out = new java.io.ByteArrayOutputStream();
				javax.imageio.ImageIO.write(picture, "png", out);
				store.add("Only mine", "wide", out.toByteArray());
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
			// A new common library (the first one, made from the account's own) keeps the account's order of folders and looks.
			try {
				java.nio.file.Path own = store.folder();
				java.nio.file.Path shared = own.resolveSibling("shared");
				java.nio.file.Path kept = own.getParent().getParent().resolve("shared.kept"); // outside accounts: it must not count as an account
				java.nio.file.Files.writeString(own.resolve("layout.json"), "{\"\":[\"s:order-marker\"]}");
				java.nio.file.Files.move(shared, kept);
				store.setSharedLibrary(true);
				if (store.all().size() != 1 || !java.nio.file.Files.readString(shared.resolve("layout.json")).contains("order-marker")) {
					throw new AssertionError("A new common library should start from the account's order: " + store.all().size());
				}
				store.setSharedLibrary(false);
				try (var tree = java.nio.file.Files.walk(shared)) {
					for (var path : (Iterable<java.nio.file.Path>) tree.sorted(java.util.Comparator.reverseOrder())::iterator) {
						java.nio.file.Files.delete(path);
					}
				}
				java.nio.file.Files.move(kept, shared);
			} catch (java.io.IOException e) {
				throw new RuntimeException(e);
			}
			store.setSharedLibrary(true);
			var brought = store.all().stream().filter(p -> p.name.equals("Only mine")).findFirst();
			if (store.all().size() != count + 1 || brought.isEmpty()) {
				throw new AssertionError("The common library should take in the account's looks: " + store.all().size());
			}
			store.remove(brought.get());
			if (store.all().size() != count) {
				throw new AssertionError("Library should be back as it was");
			}
		});
		// The mannequin seen from the side, with the 3D layers on and off (with Fresh Animations loaded).
		for (boolean on : new boolean[] { true, false }) {
			context.runOnClient(mc -> Settings.get().layers3d = on);
			context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
			context.waitTicks(10);
			context.runOnClient(mc -> {
				for (var w : net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen())) {
					if (w.getClass().getSimpleName().equals("LookPreview")) {
						try {
							var f = w.getClass().getDeclaredField("yaw");
							f.setAccessible(true);
							f.set(w, 90f);
						} catch (ReflectiveOperationException e) {
							throw new RuntimeException(e);
						}
					}
				}
			});
			context.waitTicks(10);
			context.takeScreenshot("mannequin_side_" + (on ? "3d" : "flat"));
		}
		context.runOnClient(mc -> Settings.get().layers3d = true);
		// 3D Skin Layers is on the test classpath: a 64x64 skin gets its boxes, the switch in the settings turns them off.
		context.runOnClient(mc -> {
			var steve = Identifier.fromNamespaceAndPath("minecraft", "textures/entity/player/wide/steve.png");
			if (!dev.skinset.client.SkinLayers3D.present()) {
				throw new AssertionError("3D Skin Layers should be loaded in the test");
			}
			if (!dev.skinset.client.SkinLayers3D.hasLayers(steve, false)) {
				throw new AssertionError("Steve should get 3D layers");
			}
			Settings.get().layers3d = false;
			boolean off = dev.skinset.client.SkinLayers3D.hasLayers(steve, false);
			Settings.get().layers3d = true;
			if (off) {
				throw new AssertionError("The setting should turn the 3D layers off");
			}
		});
		context.runOnClient(mc -> {
			PresetStore store = PresetStore.get();
			store.all().get(1).tags = dev.skinset.core.SkinPreset.parseTags("#anime #red");
			store.all().get(2).tags = dev.skinset.core.SkinPreset.parseTags("#anime #blue #cosplay");
			store.save();
		});
		// Right click on empty space of the looks grid.
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(15);
		context.runOnClient(mc -> {
			Object grid = field(mc.gui.screen(), "grid");
			call(grid, "emptyClicked", new Class<?>[] { double.class, double.class }, 600.0, 300.0);
		});
		context.waitTicks(3);
		context.takeScreenshot("ctx_skins");
		// "#" in the search box lists the tags that exist.
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(10);
		context.runOnClient(mc -> {
			var search = (net.minecraft.client.gui.components.EditBox) field(mc.gui.screen(), "search");
			mc.gui.screen().setFocused(search);
			search.setValue("#");
		});
		context.waitTicks(3);
		context.takeScreenshot("tag_suggest");
		context.runOnClient(mc -> {
			var search = (net.minecraft.client.gui.components.EditBox) field(mc.gui.screen(), "search");
			search.setValue("#co");
		});
		context.waitTicks(3);
		context.takeScreenshot("tag_suggest_co");
		// The editor lists existing tags and folders.
		context.setScreen(() -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.EDIT_ACTIVE));
		context.waitTicks(15);
		context.takeScreenshot("editor_lists");
		for (String key : new String[] { "skinset.editor.pick_tags", "skinset.editor.pick_folder" }) {
			context.runOnClient(mc -> {
				// The real buttons live inside the scroll container; a stand-in at the same place opens the same list.
				var stand = net.minecraft.client.gui.components.Button.builder(net.minecraft.network.chat.Component.empty(), b -> { })
						.bounds(250, key.endsWith("tags") ? 90 : 150, 150, 20).build();
				call(mc.gui.screen(), key.endsWith("tags") ? "openTagList" : "openFolderList",
						new Class<?>[] { net.minecraft.client.gui.components.AbstractWidget.class }, stand);
			});
			context.waitTicks(3);
			context.takeScreenshot("editor_" + (key.endsWith("tags") ? "tag" : "folder") + "_dropdown");
			context.runOnClient(mc -> mc.gui.screen().keyPressed(new net.minecraft.client.input.KeyEvent(
					com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0, 0)));
		}
		// Store: rename and delete.
		context.runOnClient(mc -> {
			PresetStore store = PresetStore.get();
			store.renameTag("red", "scarlet");
			if (!store.allTags().containsKey("scarlet") || store.allTags().containsKey("red")) {
				throw new AssertionError("renameTag failed");
			}
			store.renameTag("scarlet", "red");
			store.createFolder("Temp");
			store.renameFolder("Temp", "Temp2");
			if (!store.folders().contains("Temp2") || store.folders().contains("Temp")) {
				throw new AssertionError("renameFolder failed");
			}
			store.deleteFolder("Temp2");
		});
		context.getInput().resizeWindow(1920, 1080);
		context.waitTicks(10);
		context.takeScreenshot("editor_lists_big");
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
		// The capes tab: one flat list of capes.
		context.setScreen(() -> new CapesScreen(new TitleScreen()));
		context.waitTicks(15);
		context.takeScreenshot("capes_flat");
		// Settings: the new rows, then scrolled; the scroll must glide, not jump.
		context.runOnClient(mc -> {
			dev.skinset.core.Secrets.setCraftyKey("crafty_this_must_not_be_readable");
			Settings.get().save();
			try {
				String saved = java.nio.file.Files.readString(dev.skinset.core.Platform.configDir().resolve("skinset").resolve("settings.json"));
				expect(!saved.contains("crafty_this_must_not_be_readable") && !saved.contains("craftyKey"), "the Crafty key is not written into settings.json");
			} catch (java.io.IOException e) {
				throw new RuntimeException(e);
			}
		});
		context.setScreen(() -> new dev.skinset.gui.SettingsScreen(new TitleScreen()));
		context.waitTicks(15);
		context.takeScreenshot("settings_top");
		context.runOnClient(mc -> mc.gui.screen().mouseScrolled(300, 150, 0, -4));
		context.waitTicks(2);
		double early = context.computeOnClient(mc -> scrollOf(mc.gui.screen()));
		context.waitTicks(30);
		double late = context.computeOnClient(mc -> scrollOf(mc.gui.screen()));
		if (!(early > 0 && early < late)) {
			throw new AssertionError("Settings should glide: after 2 ticks " + early + ", after 32 ticks " + late);
		}
		context.takeScreenshot("settings_scrolled");
		context.runOnClient(mc -> mc.gui.screen().mouseScrolled(300, 150, 0, -30));
		context.waitTicks(40);
		context.takeScreenshot("settings_bottom");
		context.runOnClient(mc -> dev.skinset.core.Secrets.setCraftyKey(""));
		// The card sizes on the looks grid (the cards fill the row at each of them).
		for (int n : new int[] { 1, 4 }) {
			context.runOnClient(mc -> Settings.get().cardSize = n);
			context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
			context.waitTicks(15);
			context.takeScreenshot("skins_size_" + n);
		}
		context.runOnClient(mc -> Settings.get().cardSize = 3);
		context.setScreen(() -> new CapesScreen(new TitleScreen()));
		context.waitTicks(15);
		context.takeScreenshot("capes_size_3");
		context.runOnClient(mc -> Settings.get().cardSize = 0);
		nestedFolders(context);
	}

	/** Folders inside folders: store rules, then the path bar, card previews, the folder menu and the folder order. */
	private static void nestedFolders(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			PresetStore store = PresetStore.get();
			store.createFolder("Аниме/Девушки");
			store.createFolder("Аниме/Парни");
			if (!store.childFolders("Аниме").equals(java.util.List.of("Аниме/Девушки", "Аниме/Парни"))) {
				throw new AssertionError("childFolders: " + store.childFolders("Аниме"));
			}
			if (store.moveFolder("Аниме", "Аниме/Девушки")) {
				throw new AssertionError("A folder must not move into itself");
			}
			store.all().get(3).folder = "Аниме/Девушки";
			store.all().get(4).folder = "Аниме/Девушки";
			store.all().get(5).folder = "Аниме/Парни";
			store.save();
			if (store.countIn("Аниме") < 3) {
				throw new AssertionError("countIn counts inner folders: " + store.countIn("Аниме"));
			}
			// Skins and folders share one order: a skin can go before a folder, and it survives a rename.
			var first = store.all().get(0);
			store.moveInLevel(null, java.util.List.of(PresetStore.skinKey(first)), PresetStore.folderKey("Аниме"), false);
			if (!store.levelKeys(null).get(0).equals(PresetStore.skinKey(first))) {
				throw new AssertionError("Mixed order: " + store.levelKeys(null));
			}
			store.moveInLevel(null, java.util.List.of(PresetStore.folderKey("Аниме")), PresetStore.skinKey(first), false);
			if (!store.levelKeys(null).get(0).equals(PresetStore.folderKey("Аниме"))) {
				throw new AssertionError("Folder before skin: " + store.levelKeys(null));
			}
			store.moveInLevel(null, java.util.List.of(PresetStore.folderKey("Аниме")), PresetStore.skinKey(store.all().get(1)), true);
			// Rename keeps what is inside; deleting moves it up one level.
			String renamed = store.renameFolder("Аниме", "Манга");
			if (!"Манга".equals(renamed) || !store.folders().contains("Манга/Девушки") || store.folders().contains("Аниме")) {
				throw new AssertionError("renameFolder: " + store.folders());
			}
			store.renameFolder("Манга", "Аниме");
			store.deleteFolder("Аниме/Парни");
			if (!"Аниме".equals(store.all().get(5).folder)) {
				throw new AssertionError("deleteFolder should move looks up, got " + store.all().get(5).folder);
			}
		});
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(15);
		context.takeScreenshot("folders_previews");
		context.runOnClient(mc -> {
			Object grid = field(mc.gui.screen(), "grid");
			call(grid, "openFolder", new Class<?>[] { String.class }, "Аниме");
		});
		context.waitTicks(10);
		context.takeScreenshot("folders_nested");
		context.runOnClient(mc -> call(mc.gui.screen(), "openFolderMenu", new Class<?>[] { String.class, int.class, int.class },
				"Аниме/Девушки", 260, 150));
		context.waitTicks(3);
		context.takeScreenshot("folder_menu");
		context.runOnClient(mc -> {
			mc.gui.screen().keyPressed(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0, 0));
			Object grid = field(mc.gui.screen(), "grid");
			call(grid, "openFolder", new Class<?>[] { String.class }, "Аниме/Девушки");
		});
		context.waitTicks(10);
		context.takeScreenshot("folders_deep");
		context.runOnClient(mc -> PresetStore.get().deleteFolder("Аниме/Девушки"));
		// Copies are numbered and stand right after their original.
		context.runOnClient(mc -> {
			PresetStore store = PresetStore.get();
			var first = store.all().get(0);
			Class<?>[] types = { dev.skinset.core.SkinPreset.class };
			call(mc.gui.screen(), "duplicate", types, first);
			call(mc.gui.screen(), "duplicate", types, first);
			int at = store.all().indexOf(first);
			String a = store.all().get(at + 1).name;
			String b = store.all().get(at + 2).name;
			java.util.function.IntFunction<String> copy = n -> net.minecraft.network.chat.Component.translatable("skinset.copy_name", first.name, n).getString();
			if (!a.equals(copy.apply(2)) || !b.equals(copy.apply(1))) {
				throw new AssertionError("Copies: " + a + " | " + b);
			}
			call(mc.gui.screen(), "duplicate", types, store.all().get(at + 2));
			if (store.all().stream().noneMatch(p -> p.name.equals(copy.apply(3)))) {
				throw new AssertionError("A copy of a copy counts from the original");
			}
			var copies = java.util.Set.of(copy.apply(1), copy.apply(2), copy.apply(3));
			store.all().removeIf(p -> copies.contains(p.name));
			store.save();
		});
		// Several folders are dragged together: marked ones all go into the target.
		context.runOnClient(mc -> {
			PresetStore store = PresetStore.get();
			store.createFolder("T1");
			store.createFolder("T2");
			store.createFolder("T3");
			Object grid = field(mc.gui.screen(), "grid");
			@SuppressWarnings("unchecked")
			var marks = (java.util.Set<String>) field(grid, "markedFolders");
			marks.add("T1");
			marks.add("T2");
			call(grid, "putInto", new Class<?>[] { java.util.List.class, java.util.List.class, String.class },
					java.util.List.of(), java.util.List.of("T1", "T2"), "T3");
			if (!store.folders().contains("T3/T1") || !store.folders().contains("T3/T2") || store.folders().contains("T1") || !marks.isEmpty()) {
				throw new AssertionError("Marked folders should all move: " + store.folders());
			}
			store.deleteFolder("T3/T1");
			store.deleteFolder("T3/T2");
			store.deleteFolder("T3");
		});
		context.runOnClient(mc -> Settings.get().cardSize = 1);
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(15);
		context.takeScreenshot("skins_size_small_folders");
		context.runOnClient(mc -> Settings.get().cardSize = 0);
	}

	/** How far the settings list is scrolled, read from the screen's SmoothScroll helper. */
	private static double scrollOf(Screen screen) {
		Object smooth = field(screen, "smooth");
		Object area = field(smooth, "area");
		if (area == null) {
			throw new AssertionError("SmoothScroll found no scroll area");
		}
		return ((net.minecraft.client.gui.components.AbstractScrollArea) area).scrollAmount();
	}

	/** Sets a field of the title screen's player preview (the widget class is package-private). */
	private static void previewField(ClientGameTestContext context, String field, Object value) {
		context.runOnClient(mc -> {
			for (var w : net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen())) {
				if (w.getClass().getSimpleName().equals("LookPreview")) {
					try {
						var f = w.getClass().getDeclaredField(field);
						f.setAccessible(true);
						f.set(w, value);
					} catch (ReflectiveOperationException e) {
						throw new RuntimeException(e);
					}
				}
			}
		});
	}

	/** Crafty first, Minecraft when Crafty has nothing: which source answers, and what the player is told. */
	private static void skinLookupChoice() {
		var skin = new dev.skinset.core.SkinSources.Fetched("current", "wide", new byte[] {1});
		java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
		java.util.function.Supplier<dev.skinset.core.SkinSources.Fetched> minecraft = () -> {
			asked.incrementAndGet();
			return skin;
		};
		java.util.function.Function<String, java.util.function.Supplier<java.util.concurrent.CompletableFuture<dev.skinset.core.CraftyApi.History>>> failing =
				key -> () -> java.util.concurrent.CompletableFuture.failedFuture(new java.util.concurrent.CompletionException(new dev.skinset.core.SkinException(key)));
		var history = new dev.skinset.core.CraftyApi.History(java.util.List.of(skin, skin), true);
		var partial = new dev.skinset.core.CraftyApi.History(java.util.List.of(skin), false);

		var fine = dev.skinset.core.SkinLookup.find(() -> java.util.concurrent.CompletableFuture.completedFuture(history), minecraft).join();
		var part = dev.skinset.core.SkinLookup.find(() -> java.util.concurrent.CompletableFuture.completedFuture(partial), minecraft).join();
		if (fine.skins().size() != 2 || fine.note() != dev.skinset.core.SkinLookup.Note.NONE || part.note() != dev.skinset.core.SkinLookup.Note.PARTIAL || asked.get() != 0) {
			throw new AssertionError("A Crafty answer should be used as it is, without asking Minecraft: " + fine + " " + part + " " + asked);
		}
		var down = dev.skinset.core.SkinLookup.find(failing.apply("skinset.error.crafty_unreachable"), minecraft).join();
		var limited = dev.skinset.core.SkinLookup.find(failing.apply("skinset.error.rate_limited"), minecraft).join();
		var unknown = dev.skinset.core.SkinLookup.find(failing.apply("skinset.error.no_player"), minecraft).join();
		var badKey = dev.skinset.core.SkinLookup.find(failing.apply("skinset.error.crafty_key"), minecraft).join();
		if (down.note() != dev.skinset.core.SkinLookup.Note.CRAFTY_FAILED || limited.note() != dev.skinset.core.SkinLookup.Note.CRAFTY_FAILED
				|| unknown.note() != dev.skinset.core.SkinLookup.Note.NONE || badKey.note() != dev.skinset.core.SkinLookup.Note.CRAFTY_KEY
				|| asked.get() != 4 || down.skins().size() != 1 || down.skins().get(0) != skin) {
			throw new AssertionError("Minecraft should step in when Crafty fails: " + down + " " + unknown + " " + badKey + " " + asked);
		}
		try {
			dev.skinset.core.SkinLookup.find(failing.apply("skinset.error.crafty_unreachable"), () -> {
				throw new java.util.concurrent.CompletionException(new dev.skinset.core.SkinException("skinset.error.no_player"));
			}).join();
			throw new AssertionError("Both sources failing should fail");
		} catch (java.util.concurrent.CompletionException e) {
			if (!(e.getCause() instanceof dev.skinset.core.SkinException s) || !s.key().equals("skinset.error.no_player")) {
				throw new AssertionError("The reason from Minecraft should reach the player: " + e.getCause());
			}
		}
	}

	/** One row of a fake Crafty list: row 7 repeats the picture of row 3, row 10 is hidden by its owner. */
	private static String craftyRow(int i) {
		String texture = java.util.Base64.getEncoder().encodeToString(("skin" + i).getBytes(java.nio.charset.StandardCharsets.UTF_8));
		return "{\"hash\":\"h" + (i == 7 ? 3 : i) + "\",\"texture\":\"" + texture + "\",\"slim\":" + (i % 2 == 0) + ",\"changed_at\":\"2026-01-"
				+ String.format("%02d", 1 + i % 28) + "T00:00:00.000Z\",\"hidden\":" + (i == 10) + ",\"banned\":false}";
	}

	private static String craftyRows(int from, int to) {
		StringBuilder out = new StringBuilder("[");
		for (int i = from; i < to; i++) {
			out.append(i > from ? "," : "").append(craftyRow(i));
		}
		return out.append("]").toString();
	}

	/**
	 * Paging against a local stand-in for Crafty, whose totals run short like the real ones: the whole list arrives
	 * in order, repeats and hidden skins are left out, passing failures are retried, and a lost page is reported.
	 */
	private static void craftyPaging() {
		// name -> rows really listed, rows reported
		java.util.Map<String, int[]> players = java.util.Map.of("many", new int[] {45, 42}, "few", new int[] {3, 3}, "six", new int[] {6, 6},
				"exact", new int[] {40, 40}, "flaky", new int[] {30, 30}, "broken", new int[] {30, 30}, "tail", new int[] {43, 40},
				"tailbroken", new int[] {45, 40}, "hollow", new int[] {30, 30});
		var hits = new java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>();
		com.sun.net.httpserver.HttpServer server;
		try {
			server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
		server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
		server.createContext("/players/", exchange -> {
			String[] parts = exchange.getRequestURI().getPath().split("/"); // "", players, name-or-id, [skins]
			String query = exchange.getRequestURI().getQuery();
			String who = parts[2].replace("id-", "");
			if (exchange.getRequestHeaders().containsKey("Authorization")) {
				hits.computeIfAbsent("authorization", k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
			}
			int[] rows = players.get(who);
			int status = 200;
			String body;
			if (parts.length == 3) {
				int seen = hits.computeIfAbsent(who + ":player", k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
				body = "{\"data\":{\"id\":\"id-" + who + "\",\"username\":\"" + who + "\",\"skins_count\":" + rows[1] + ",\"skins\":" + craftyRows(0, Math.min(6, rows[0])) + "}}";
				if (who.equals("flaky") && seen == 1) {
					status = 429;
					exchange.getResponseHeaders().add("Retry-After", "0");
				}
			} else {
				int page = Integer.parseInt(query.replaceAll(".*page=(\\d+).*", "$1"));
				int size = Integer.parseInt(query.replaceAll(".*limit=(\\d+).*", "$1"));
				int seen = hits.computeIfAbsent(who + ":" + page, k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
				body = "{\"data\":" + craftyRows(Math.min(rows[0], (page - 1) * size), Math.min(rows[0], page * size)) + "}";
				if (who.equals("hollow") && page == 2) {
					body = "{\"message\":\"nothing here\"}";
				}
				if ((page == 2 && (who.equals("broken") || (who.equals("flaky") && seen == 1))) || (page == 3 && who.equals("tailbroken"))) {
					status = 500;
				}
			}
			byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(status, bytes.length);
			exchange.getResponseBody().write(bytes);
			exchange.close();
		});
		server.start();
		String base = "http://127.0.0.1:" + server.getAddress().getPort();
		try {
			var many = dev.skinset.core.CraftyApi.fetch(base, "many", (d, e) -> { });
			java.util.List<String> order = new java.util.ArrayList<>();
			for (int i = 0; i < 45; i++) {
				if (i != 7 && i != 10) {
					order.add("skin" + i);
				}
			}
			var got = many.skins().stream().map(s -> new String(s.png(), java.nio.charset.StandardCharsets.UTF_8)).toList();
			if (!many.complete() || !got.equals(order) || !many.skins().get(0).name().equals("many 2026-01-01")
					|| !many.skins().get(1).model().equals("wide") || !many.skins().get(0).model().equals("slim")) {
				throw new AssertionError("Crafty paging lost skins: " + many.complete() + " " + got);
			}
			// Totals that run short across a page boundary: the page nobody announced still counts.
			var tail = dev.skinset.core.CraftyApi.fetch(base, "tail", (d, e) -> { });
			if (!tail.complete() || tail.skins().size() != 41 || !new String(tail.skins().get(40).png(), java.nio.charset.StandardCharsets.UTF_8).equals("skin42")) {
				throw new AssertionError("The page past the reported total was lost: " + tail.complete() + " " + tail.skins().size());
			}
			var tailBroken = dev.skinset.core.CraftyApi.fetch(base, "tailbroken", (d, e) -> { });
			if (tailBroken.complete() || tailBroken.skins().size() != 38) {
				throw new AssertionError("A lost tail page must be reported: " + tailBroken.complete() + " " + tailBroken.skins().size());
			}
			// An answer without its list is a failure, not an empty page that ends the list.
			var hollow = dev.skinset.core.CraftyApi.fetch(base, "hollow", (d, e) -> { });
			if (hollow.complete() || hollow.skins().size() != 18) {
				throw new AssertionError("A page without a list must be reported: " + hollow.complete() + " " + hollow.skins().size());
			}
			// A personal key goes to Crafty only, never to another address.
			String savedKey = dev.skinset.core.Secrets.craftyKey();
			dev.skinset.core.Secrets.setCraftyKey("crafty_test.key");
			dev.skinset.core.CraftyApi.fetch(base, "few", (d, e) -> { });
			dev.skinset.core.Secrets.setCraftyKey(savedKey);
			if (hits.containsKey("authorization")) {
				throw new AssertionError("The Crafty key was sent to another address");
			}
			var few = dev.skinset.core.CraftyApi.fetch(base, "few", (d, e) -> { });
			if (!few.complete() || few.skins().size() != 3 || hits.containsKey("few:1")) {
				throw new AssertionError("A short list needs one request: " + few.skins().size() + " " + hits.keySet());
			}
			var six = dev.skinset.core.CraftyApi.fetch(base, "six", (d, e) -> { });
			if (!six.complete() || six.skins().size() != 6 || !hits.containsKey("six:1")) {
				throw new AssertionError("Six skins may be only the preview: " + six.skins().size());
			}
			var exact = dev.skinset.core.CraftyApi.fetch(base, "exact", (d, e) -> { });
			if (!exact.complete() || exact.skins().size() != 38 || !hits.containsKey("exact:3")) {
				throw new AssertionError("A full last page must be followed: " + exact.skins().size() + " " + hits.containsKey("exact:3"));
			}
			var flaky = dev.skinset.core.CraftyApi.fetch(base, "flaky", (d, e) -> { });
			if (!flaky.complete() || flaky.skins().size() != 28) {
				throw new AssertionError("Passing failures must be retried: " + flaky.complete() + " " + flaky.skins().size());
			}
			var broken = dev.skinset.core.CraftyApi.fetch(base, "broken", (d, e) -> { });
			if (broken.complete() || broken.skins().size() != 18) {
				throw new AssertionError("A lost page must be reported: " + broken.complete() + " " + broken.skins().size());
			}
			int[] last = {0};
			dev.skinset.core.CraftyApi.fetch(base, "many", (d, e) -> {
				synchronized (last) {
					last[0] = Math.max(last[0], d);
				}
			});
			if (last[0] != 45) {
				throw new AssertionError("Progress should reach every row: " + last[0]);
			}
		} catch (dev.skinset.core.SkinException e) {
			throw new AssertionError("Crafty paging failed: " + e.key(), e);
		} finally {
			server.stop(0);
		}
	}

	/** The real service: a network problem only logs, a wrong answer fails. The second lookup comes from the cache. */
	private static void craftyLive() {
		try {
			long start = System.nanoTime();
			var first = dev.skinset.core.CraftyApi.skinHistory("rereler", (d, e) -> { }).join();
			long firstMs = (System.nanoTime() - start) / 1_000_000;
			start = System.nanoTime();
			var again = dev.skinset.core.CraftyApi.skinHistory("ReReLeR", (d, e) -> { }).join();
			long againMs = (System.nanoTime() - start) / 1_000_000;
			System.out.println("SKINSET-TEST crafty rereler: " + first.skins().size() + " complete " + first.complete() + " in " + firstMs
					+ " ms, again " + againMs + " ms, newest " + first.skins().get(0).name() + ", oldest " + first.skins().get(first.skins().size() - 1).name());
			if (!first.complete()) {
				System.out.println("SKINSET-TEST crafty incomplete, skipped");
				return;
			}
			if (first.skins().size() <= 20 || first.skins().get(0).png().length < 100) {
				throw new AssertionError("Crafty skin history looks wrong: " + first.skins().size() + " " + first.complete());
			}
			if (againMs > 250) {
				throw new AssertionError("The second lookup should come from the cache: " + againMs + " ms");
			}
		} catch (java.util.concurrent.CompletionException e) {
			if (!(e.getCause() instanceof dev.skinset.core.SkinException s)) {
				throw e;
			}
			System.out.println("SKINSET-TEST crafty unavailable: " + s.key());
		}
	}

	/** Click a card to focus the grid, then arrows move the selection and Enter applies it. */
	private static void keyboard(ClientGameTestContext context) {
		final int right = com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT;
		final int down = com.mojang.blaze3d.platform.InputConstants.KEY_DOWN;
		final int enter = com.mojang.blaze3d.platform.InputConstants.KEY_RETURN;

		// Phase 1: click the first card (Steve), Right twice -> Ari.
		openAndClick(context, 0);
		context.getInput().pressKey(right);
		context.getInput().pressKey(right);
		expectSelected(context, "Ari");

		// Phase 2: click the second card (Alex), Down one row, Enter applies it.
		openAndClick(context, 1);
		int cols = context.computeOnClient(mc -> (int) field(field(mc.gui.screen(), "grid"), "cols")); // what the grid laid out
		context.getInput().pressKey(down);
		context.getInput().pressKey(enter);
		context.waitTicks(5);
		String expected = new String[] { "Steve", "Alex", "Ari", "Efe", "Kai", "Makena", "Noor", "Sunny", "Zuri" }[1 + cols];
		String applied = context.computeOnClient(mc -> LocalAppearance.skin() == null ? "none" : LocalAppearance.skin().name);
		if (!expected.equals(applied)) {
			throw new AssertionError("Enter after Down should apply " + expected + ", applied " + applied);
		}
		expectSelected(context, expected);

		// Mouse: left click wears and stays in the library, right click opens the card's menu, and its Edit item the editor.
		openAndClick(context, 0);
		context.getInput().pressKey(enter); // one click only selects; Enter (or a second click) wears it
		context.waitTicks(3);
		String afterLeft = context.computeOnClient(mc -> mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
		String worn = context.computeOnClient(mc -> LocalAppearance.skin() == null ? "none" : LocalAppearance.skin().name);
		if (!"SkinSetScreen".equals(afterLeft) || !"Steve".equals(worn)) {
			throw new AssertionError("Left click should wear Steve and stay in the library, got screen " + afterLeft + ", wearing " + worn);
		}
		context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(3);
		context.runOnClient(mc -> expect(mc.gui.screen() instanceof SkinSetScreen && menuOpen(mc.gui.screen()),
				"Right click should open the menu and stay in the library, got " + mc.gui.screen()));
		chooseInMenu(context, "skinset.edit");
		String afterEdit = context.computeOnClient(mc -> mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
		if (!"LookEditorScreen".equals(afterEdit)) {
			throw new AssertionError("The menu's Edit should open the editor, got " + afterEdit);
		}
	}

	private static boolean menuOpen(Screen screen) {
		return (boolean) call(field(screen, "menu"), "isOpen", new Class<?>[0]);
	}

	/** The row of the open menu that has this text, or -1. */
	private static int menuRow(Screen screen, String label) {
		java.util.List<?> items = (java.util.List<?>) field(field(screen, "menu"), "items");
		for (int i = 0; i < items.size(); i++) {
			if (((net.minecraft.network.chat.Component) call(items.get(i), "label", new Class<?>[0])).getString().equals(label)) {
				return i;
			}
		}
		return -1;
	}

	/** Walks the open menu with Down to the item of this language key and presses Enter. */
	private static void chooseInMenu(ClientGameTestContext context, String key) {
		int downs = context.computeOnClient(mc -> {
			Screen screen = mc.gui.screen();
			int row = menuRow(screen, net.minecraft.client.resources.language.I18n.get(key));
			expect(row >= 0, "the menu has the item " + key);
			return row - (int) call(field(screen, "menu"), "selected", new Class<?>[0]); // -1 after a right click, 0 from keys
		});
		for (int i = 0; i < downs; i++) {
			context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_DOWN);
		}
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN);
		context.waitTicks(3);
	}

	/** The grid cell that shows a look on the library screen. */
	private static int cellOf(Screen screen, dev.skinset.core.SkinPreset look) {
		java.util.List<?> entries = (java.util.List<?>) field(field(screen, "grid"), "entries");
		for (int i = 0; i < entries.size(); i++) {
			if (field(entries.get(i), "skin") == look) {
				return i;
			}
		}
		throw new AssertionError("No card shows " + look.name);
	}

	/** The first looks the library screen shows, in the order of its cards. */
	private static java.util.List<dev.skinset.core.SkinPreset> shownLooks(Screen screen, int count) {
		java.util.List<dev.skinset.core.SkinPreset> looks = new java.util.ArrayList<>();
		for (Object entry : (java.util.List<?>) field(field(screen, "grid"), "entries")) {
			Object skin = field(entry, "skin");
			if (skin != null && looks.size() < count) {
				looks.add((dev.skinset.core.SkinPreset) skin);
			}
		}
		expect(looks.size() == count, "the library shows at least " + count + " looks");
		return looks;
	}

	/** Puts the cursor on the middle of the card of a look. */
	private static void pointAt(ClientGameTestContext context, dev.skinset.core.SkinPreset look) {
		double[] pos = context.computeOnClient(mc -> {
			Object grid = field(mc.gui.screen(), "grid");
			int cell = cellOf(mc.gui.screen(), look);
			double scale = mc.getWindow().getGuiScale();
			int x = (int) callUp(grid, "cellLeft", new Class<?>[] { int.class }, cell) + (int) callUp(grid, "cardW", new Class<?>[0]) / 2;
			int y = (int) callUp(grid, "cellTop", new Class<?>[] { int.class }, cell) + (int) callUp(grid, "cardH", new Class<?>[0]) / 2;
			return new double[] { x * scale, y * scale };
		});
		context.getInput().setCursorPos(pos[0], pos[1]);
		context.waitTick();
	}

	/** A right click on a card opens its menu, wholly inside the window. */
	private static void rightClick(ClientGameTestContext context, dev.skinset.core.SkinPreset look) {
		pointAt(context, look);
		context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(3);
		context.runOnClient(mc -> {
			expect(mc.gui.screen() instanceof SkinSetScreen && menuOpen(mc.gui.screen()), "a right click opens the menu: " + mc.gui.screen());
			int[] r = (int[]) call(field(mc.gui.screen(), "menu"), "bounds", new Class<?>[0]);
			expect(r[0] >= 0 && r[1] >= 0 && r[0] + r[2] <= mc.getWindow().getGuiScaledWidth() && r[1] + r[3] <= mc.getWindow().getGuiScaledHeight(),
					"the menu is inside the window: " + java.util.Arrays.toString(r));
		});
	}

	private static void closeMenu(ClientGameTestContext context) {
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		context.runOnClient(mc -> expect(mc.gui.screen() instanceof SkinSetScreen && !menuOpen(mc.gui.screen()),
				"Esc closes the menu and leaves the library open: " + mc.gui.screen()));
	}

	/** The menu of a look: by mouse and by keys, its Duplicate and Delete (with Undo), and the menu of marked looks. */
	private static void cardMenus(ClientGameTestContext context) {
		context.runOnClient(mc -> PresetStore.get().takeRecovered());
		java.util.List<dev.skinset.core.SkinPreset> looks = new java.util.ArrayList<>();
		for (int[] size : new int[][] { { 1920, 1080 }, { 854, 480 } }) {
			context.getInput().resizeWindow(size[0], size[1]);
			context.waitTicks(10);
			context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
			context.waitTicks(10);
			looks.clear();
			looks.addAll(context.computeOnClient(mc -> shownLooks(mc.gui.screen(), 2)));
			rightClick(context, looks.get(0));
			context.takeScreenshot("only_menu_" + size[0]);
			closeMenu(context);
		}
		// From the keyboard: Shift+F10 and the menu key (scancode 101), with the keys on the first row.
		int[][] opening = { { com.mojang.blaze3d.platform.InputConstants.KEY_F10, com.mojang.blaze3d.platform.InputConstants.MOD_SHIFT }, { 101, 0 } };
		for (int[] press : opening) {
			context.runOnClient(mc -> {
				Screen screen = mc.gui.screen();
				screen.keyPressed(new net.minecraft.client.input.KeyEvent(press[0], 0, press[1]));
				expect(menuOpen(screen), "the key opens the menu: " + press[0]);
				int at = (int) call(field(screen, "menu"), "selected", new Class<?>[0]);
				expect(at == 0, "a menu asked for with the keyboard starts on its first row: " + at);
			});
			context.waitTicks(2);
			closeMenu(context);
		}
		context.runOnClient(mc -> {
			Screen screen = mc.gui.screen();
			for (int key : new int[] { com.mojang.blaze3d.platform.InputConstants.KEY_E, com.mojang.blaze3d.platform.InputConstants.KEY_V }) {
				screen.keyPressed(new net.minecraft.client.input.KeyEvent(key, 0, 0));
				expect(mc.gui.screen() == screen && !menuOpen(screen), "E and V open nothing: " + key);
			}
		});
		// Duplicate adds one look; Delete asks first, and Undo brings the look back.
		java.util.Set<String> before = context.computeOnClient(mc -> PresetStore.get().all().stream().map(p -> p.id)
				.collect(java.util.stream.Collectors.toSet()));
		try {
			rightClick(context, looks.get(0));
			chooseInMenu(context, "skinset.duplicate");
			String copy = context.computeOnClient(mc -> {
				var added = PresetStore.get().all().stream().filter(p -> !before.contains(p.id)).toList();
				expect(added.size() == 1 && PresetStore.get().all().size() == before.size() + 1, "Duplicate adds one look: " + added.size());
				return added.get(0).name;
			});
			context.runOnClient(mc -> mc.gui.screen().keyPressed(new net.minecraft.client.input.KeyEvent(101, 0, 0))); // the copy is selected
			context.waitTicks(2);
			chooseInMenu(context, "skinset.menu.delete");
			context.runOnClient(mc -> expect(mc.gui.screen() instanceof net.minecraft.client.gui.screens.ConfirmScreen,
					"Delete asks first: " + mc.gui.screen()));
			context.clickScreenButton("gui.yes");
			context.waitTicks(3);
			context.runOnClient(mc -> {
				expect(PresetStore.get().all().size() == before.size() && PresetStore.get().all().stream().noneMatch(p -> p.name.equals(copy)),
						"the confirmed Delete removed the copy");
				var undo = (net.minecraft.client.gui.components.Button) field(mc.gui.screen(), "undo");
				expect(undo.visible, "Undo is offered");
				((net.minecraft.client.gui.components.Button.OnPress) field(undo, "onPress")).onPress(undo);
			});
			context.waitTicks(3);
			context.runOnClient(mc -> expect(PresetStore.get().all().size() == before.size() + 1
					&& PresetStore.get().all().stream().anyMatch(p -> p.name.equals(copy)), "Undo restored the copy"));
		} finally {
			context.runOnClient(mc -> {
				PresetStore store = PresetStore.get();
				store.all().stream().filter(p -> !before.contains(p.id)).toList().forEach(store::remove);
				store.save();
			});
		}
		// Two marked looks: the menu of one of them deletes both.
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(10);
		context.runOnClient(mc -> {
			@SuppressWarnings("unchecked")
			var marked = (java.util.Set<dev.skinset.core.SkinPreset>) field(mc.gui.screen(), "marked");
			marked.addAll(looks);
		});
		context.waitTicks(3);
		rightClick(context, looks.get(0));
		context.runOnClient(mc -> expect(menuRow(mc.gui.screen(), net.minecraft.client.resources.language.I18n.get("skinset.menu.delete_many", 2)) >= 0,
				"the menu of marked looks offers to delete both"));
		context.takeScreenshot("only_menu_marked");
		closeMenu(context);
		context.runOnClient(mc -> ((java.util.Set<?>) field(mc.gui.screen(), "marked")).clear());
		context.setScreen(TitleScreen::new);
		context.waitTicks(2);
	}

	/** Cards rise under the mouse, the worn one is marked, the first-run tip goes with the first Wear. */
	private static void cards(ClientGameTestContext context) {
		context.runOnClient(mc -> PresetStore.get().takeRecovered());
		boolean coachBefore = context.computeOnClient(mc -> (Boolean) field(Settings.get(), "coachDone"));
		// The tip is for a library nothing was ever worn from, so the looks forget when they were (put back at the end).
		java.util.Map<String, Long> worn = context.computeOnClient(mc -> PresetStore.get().all().stream()
				.collect(java.util.stream.Collectors.toMap(p -> p.id, p -> p.lastWorn)));
		try {
			for (int[] size : new int[][] { { 854, 480 }, { 1920, 1080 } }) {
				context.getInput().resizeWindow(size[0], size[1]);
				context.waitTicks(10);
				context.runOnClient(mc -> {
					setCoachDone(false);
					PresetStore.get().all().forEach(p -> p.lastWorn = 0);
				});
				context.getInput().setCursorPos(1, 1);
				context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
				context.waitTicks(20);
				context.takeScreenshot("only_cards_coach_" + size[0]);
				context.runOnClient(mc -> {
					expect(!(Boolean) field(Settings.get(), "coachDone"), "opening the library does not dismiss the tip");
					expect(field(mc.gui.screen(), "audienceRect") == null, "no audience line outside a world");
					// A plate over the mannequin when the stage is wide enough for its words (else the footer line says it).
					int words = mc.font.width(net.minecraft.client.resources.language.I18n.get("skinset.coach"));
					var plates = (java.util.List<?>) call(field(mc.gui.screen(), "toasts"), "bounds", new Class<?>[0]);
					int room = (int) field(mc.gui.screen(), "leftWidth") - 24 - iconWidth("MORE") - 16;
					expect(words > room || !plates.isEmpty(), "the tip is shown");
				});
				// A look that is shown and not worn yet.
				dev.skinset.core.SkinPreset look = context.computeOnClient(mc -> shownLooks(mc.gui.screen(), 3).stream().skip(1)
						.filter(p -> p != LocalAppearance.skin()).findFirst().orElseThrow());
				pointAt(context, look);
				float lift = 0;
				long until = System.nanoTime() + 5_000_000_000L; // eased by the clock, not by ticks
				while (lift < 0.95f && System.nanoTime() < until) {
					context.waitTick();
					lift = context.computeOnClient(mc -> ((float[]) field(field(mc.gui.screen(), "grid"), "lift"))[cellOf(mc.gui.screen(), look)]);
				}
				expect(lift >= 0.95f, "the card under the mouse rises: " + lift);
				context.takeScreenshot("only_cards_hover_" + size[0]);
				context.getInput().setCursorPos(1, 1);
				context.runOnClient(mc -> call(mc.gui.screen(), "applyPreset", new Class<?>[] { dev.skinset.core.SkinPreset.class }, look));
				context.waitTicks(20);
				context.runOnClient(mc -> expect((Boolean) field(Settings.get(), "coachDone"), "the first Wear dismisses the tip"));
				context.takeScreenshot("only_cards_worn_" + size[0]);
			}
		} finally {
			context.runOnClient(mc -> {
				setCoachDone(coachBefore);
				Settings.get().save();
				PresetStore.get().all().forEach(p -> p.lastWorn = worn.getOrDefault(p.id, 0L));
			});
			context.getInput().resizeWindow(854, 480);
			context.waitTicks(10);
			context.setScreen(TitleScreen::new);
			context.waitTicks(2);
		}
	}

	/** The width of one of the mod's icons (the enum is package-private). */
	private static int iconWidth(String name) {
		try {
			for (Object icon : Class.forName("dev.skinset.gui.Icon").getEnumConstants()) {
				if (((Enum<?>) icon).name().equals(name)) {
					return (int) field(icon, "w");
				}
			}
		} catch (ClassNotFoundException e) {
			throw new RuntimeException(e);
		}
		throw new AssertionError("No icon " + name);
	}

	/** By reflection, like the rest of the screen's insides. */
	private static void setCoachDone(boolean done) {
		try {
			Settings.class.getField("coachDone").setBoolean(Settings.get(), done);
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}

	/** The library goes into a zip and comes back: nothing twice, a deleted look with its tags, star and folder. */
	private static void backup(ClientGameTestContext context) {
		final String name = "Backup probe";
		final java.nio.file.Path dir;
		try {
			dir = java.nio.file.Files.createTempDirectory("skinset-backup-test");
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
		java.nio.file.Path zip = dir.resolve("library.zip");
		java.nio.file.Path png = dir.resolve("probe.png");
		writeSkin(png, 0xFF7B2D9E, System.currentTimeMillis()); // a picture no other look has
		String[] folder = new String[1];
		java.util.List<String> tags = new java.util.ArrayList<>();
		try {
			int count = context.computeOnClient(mc -> {
				try {
					PresetStore store = PresetStore.get();
					var look = store.add(name, "slim", java.nio.file.Files.readAllBytes(png));
					look.tags = dev.skinset.core.SkinPreset.parseTags("#backup, probe");
					tags.addAll(look.tags);
					look.favorite = true;
					folder[0] = store.createFolder("Backup probe folder");
					store.move(java.util.List.of(look), folder[0]);
					store.save();
					return store.all().size();
				} catch (Exception e) {
					throw new RuntimeException(e);
				}
			});
			var exported = new java.util.concurrent.atomic.AtomicReference<dev.skinset.client.LibraryTransfer.Exported>();
			context.runOnClient(mc -> dev.skinset.client.LibraryTransfer.export(zip, exported::set));
			context.waitFor(mc -> exported.get() != null, 1200);
			expect(exported.get().failure() == null, "the export works: " + exported.get().failure());
			expect(exported.get().written().looks() == count && exported.get().written().skipped() == 0,
					"every look is in the backup: " + exported.get().written() + " of " + count);
			// Only the list of looks and the pictures: no settings, keys or anything else.
			try (var file = new java.util.zip.ZipFile(zip.toFile())) {
				var names = file.stream().map(java.util.zip.ZipEntry::getName).toList();
				expect(names.contains("skinset-library.json"), "the backup has its list: " + names);
				for (String entry : names) {
					expect(entry.matches("skinset-library\\.json|skins/[A-Za-z0-9-]+\\.png|capes/[A-Za-z0-9-]+\\.png"), "unexpected entry " + entry);
				}
			} catch (java.io.IOException e) {
				throw new RuntimeException(e);
			}
			var same = restore(context, zip);
			expect(same.added() == 0 && same.capes() == 0, "restoring what is there adds nothing: " + same);
			context.runOnClient(mc -> {
				PresetStore store = PresetStore.get();
				expect(store.all().size() == count, "as many looks as before: " + store.all().size());
				store.all().stream().filter(p -> p.name.equals(name)).toList().forEach(store::remove);
				store.deleteFolder(folder[0]);
				store.save();
				expect(store.all().size() == count - 1 && !store.folders().contains(folder[0]), "the look and its folder are gone");
			});
			var again = restore(context, zip);
			expect(again.added() == 1, "the deleted look comes back: " + again);
			context.runOnClient(mc -> {
				PresetStore store = PresetStore.get();
				var found = store.all().stream().filter(p -> p.name.equals(name)).toList();
				expect(found.size() == 1 && store.all().size() == count, "once: " + found.size());
				var look = found.get(0);
				expect(tags.equals(look.tags) && look.favorite && folder[0].equals(look.folder),
						"with its tags, star and folder: " + look.tags + " " + look.favorite + " " + look.folder);
			});
			// The section of the settings, scrolled into view.
			for (int[] size : new int[][] { { 854, 480 }, { 1920, 1080 } }) {
				context.getInput().resizeWindow(size[0], size[1]);
				context.waitTicks(10);
				context.setScreen(() -> new dev.skinset.gui.SettingsScreen(new TitleScreen()));
				context.waitTicks(10);
				context.runOnClient(mc -> {
					var area = (net.minecraft.client.gui.components.AbstractScrollArea) field(field(mc.gui.screen(), "smooth"), "area");
					var button = widgetNamed(mc.gui.screen(), "skinset.backup.export");
					area.setScrollAmount(area.scrollAmount() + button.getY() - area.getY() - 30);
				});
				context.waitTicks(10);
				context.runOnClient(mc -> {
					var area = (net.minecraft.client.gui.components.AbstractScrollArea) field(field(mc.gui.screen(), "smooth"), "area");
					for (String key : new String[] { "skinset.backup.export", "skinset.backup.restore" }) {
						var button = widgetNamed(mc.gui.screen(), key);
						expect(button.getY() >= area.getY() && button.getBottom() <= area.getBottom(), "in view: " + key);
					}
				});
				context.takeScreenshot("only_backup_settings_" + size[0]);
			}
		} finally {
			context.runOnClient(mc -> {
				PresetStore store = PresetStore.get();
				store.all().stream().filter(p -> p.name.equals(name)).toList().forEach(store::remove);
				if (folder[0] != null && store.folders().contains(folder[0])) {
					store.deleteFolder(folder[0]);
				}
				store.save();
			});
			try {
				java.nio.file.Files.deleteIfExists(zip);
				java.nio.file.Files.deleteIfExists(png);
				java.nio.file.Files.deleteIfExists(dir);
			} catch (java.io.IOException e) {
				// temp files left behind are harmless
			}
			context.getInput().resizeWindow(854, 480);
			context.waitTicks(10);
			context.setScreen(TitleScreen::new);
			context.waitTicks(2);
		}
	}

	/** Reads a backup and puts it into the library; the work goes on over several ticks. */
	private static dev.skinset.client.LibraryTransfer.Restored restore(ClientGameTestContext context, java.nio.file.Path zip) {
		var read = new java.util.concurrent.atomic.AtomicReference<dev.skinset.client.LibraryTransfer.ReadResult>();
		context.runOnClient(mc -> dev.skinset.client.LibraryTransfer.read(zip, read::set));
		context.waitFor(mc -> read.get() != null, 1200);
		expect(read.get().failure() == null, "the backup can be read: " + read.get().failure());
		var done = new java.util.concurrent.atomic.AtomicReference<dev.skinset.client.LibraryTransfer.Restored>();
		context.runOnClient(mc -> dev.skinset.client.LibraryTransfer.apply(read.get().preview(), (step, all) -> { }, done::set));
		context.waitFor(mc -> done.get() != null, 1200);
		expect(done.get().status() == dev.skinset.client.LibraryTransfer.Status.DONE, "the restore ends well: " + done.get());
		return done.get();
	}

	private static net.minecraft.client.gui.components.AbstractWidget widgetNamed(Screen screen, String key) {
		java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets = new java.util.ArrayList<>();
		collectWidgets(net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen), widgets);
		String text = net.minecraft.client.resources.language.I18n.get(key);
		return widgets.stream().filter(w -> w.getMessage().getString().equals(text)).findFirst()
				.orElseThrow(() -> new AssertionError("No widget " + key + " on " + screen.getClass().getSimpleName()));
	}

	private static void openAndClick(ClientGameTestContext context, int card) {
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(10);
		// The middle of the card, as the grid itself laid it out (no arithmetic of the layout is repeated here).
		double[] pos = context.computeOnClient(mc -> {
			Object grid = field(mc.gui.screen(), "grid");
			double scale = mc.getWindow().getGuiScale();
			int x = (int) callUp(grid, "cellLeft", new Class<?>[] { int.class }, card) + (int) callUp(grid, "cardW", new Class<?>[0]) / 2;
			int y = (int) callUp(grid, "cellTop", new Class<?>[] { int.class }, card) + (int) callUp(grid, "cardH", new Class<?>[0]) / 2;
			return new double[] { x * scale, y * scale };
		});
		context.getInput().setCursorPos(pos[0], pos[1]);
		context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(2);
	}

	/** Closing the screen saves the selection; check it by name. */
	private static void expectSelected(ClientGameTestContext context, String name) {
		context.setScreen(TitleScreen::new);
		context.waitTicks(2);
		String got = context.computeOnClient(mc -> {
			var p = PresetStore.get().byId(PresetStore.get().selectedId());
			return p == null ? "none" : p.name;
		});
		if (!name.equals(got)) {
			throw new AssertionError("Expected " + name + " selected, got " + got);
		}
	}

	/** A damaged index must never cost the library: the backup, then the pictures, bring it back. */
	private static void checkLibraryRecovery(PresetStore store) throws java.io.IOException {
		java.nio.file.Path index = store.folder().resolve("presets.json");
		java.nio.file.Path backup = store.folder().resolve("presets.json.bak");
		store.save();
		store.save(); // the second write leaves a backup with the same contents
		String good = java.nio.file.Files.readString(index);
		int count = store.all().size();
		String firstName = store.all().get(0).name;

		java.nio.file.Files.writeString(index, "{ this is not json");
		store.reload();
		expect(store.all().size() == count && store.all().get(0).name.equals(firstName), "restored from the backup: " + store.all().size());
		expect(java.nio.file.Files.isRegularFile(store.folder().resolve("presets.json.broken")), "damaged index kept aside");
		expect(store.takeRecovered() == count, "recovery reported");

		java.nio.file.Files.writeString(index, "");
		java.nio.file.Files.delete(backup);
		store.reload();
		expect(store.all().size() == count, "rebuilt from the pictures: " + store.all().size());
		expect(store.takeRecovered() == count, "rebuild reported");

		// A picture that is gone for now hides its look, and saving does not forget it.
		java.nio.file.Files.writeString(index, good);
		store.reload();
		java.nio.file.Path png = store.fileOf(store.all().get(0));
		java.nio.file.Path away = png.resolveSibling("away.tmp");
		java.nio.file.Files.move(png, away);
		store.reload();
		expect(store.all().size() == count - 1, "look without a picture hidden");
		store.save();
		java.nio.file.Files.move(away, png);
		store.reload();
		expect(store.all().size() == count && !store.writeFailed(), "look back with its picture");

		java.nio.file.Files.writeString(index, good);
		store.reload();
		expect(store.takeRecovered() == 0 && store.all().get(0).name.equals(firstName), "library as it was");
	}

	/** An image is refused by the size in its header, before its pixels are unpacked. */
	private static void checkImageLimits() throws Exception {
		var huge = new java.awt.image.BufferedImage(8000, 8000, java.awt.image.BufferedImage.TYPE_BYTE_BINARY);
		var out = new java.io.ByteArrayOutputStream();
		javax.imageio.ImageIO.write(huge, "png", out);
		try {
			dev.skinset.core.SkinImages.normalize(out.toByteArray());
			throw new AssertionError("Oversized skin accepted");
		} catch (dev.skinset.core.SkinException e) {
			expect(e.key().equals("skinset.error.bad_size") || e.key().equals("skinset.error.too_large"), "oversized skin: " + e.key());
		}
	}

	private static void checkRetryDelays() {
		java.util.function.LongBinaryOperator delay = (failures, after) -> dev.skinset.client.AppearanceService.retryDelayMs((int) failures, after);
		expect(delay.applyAsLong(1, 0) == 30_000 && delay.applyAsLong(2, 0) == 60_000 && delay.applyAsLong(5, 0) == 480_000, "backoff doubles");
		expect(delay.applyAsLong(9, 0) == 480_000, "backoff has a ceiling");
		expect(delay.applyAsLong(1, 120_000) == 120_000, "Retry-After is honoured");
		expect(delay.applyAsLong(1, 86_400_000) == 3_600_000, "Retry-After is capped");
	}

	/** Favourites and the short views of the library, the controls page, the quick switch with "previous", the diagnostics. */
	@SuppressWarnings({ "unchecked", "rawtypes" })
	private static void conveniences(ClientGameTestContext context) {
		// F stars the selected look; the favourites view then shows the starred looks and nothing else.
		openAndClick(context, 0);
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F);
		context.waitTicks(2);
		context.runOnClient(mc -> {
			try {
				dev.skinset.core.SkinPreset chosen = (dev.skinset.core.SkinPreset) field(mc.gui.screen(), "selected");
				expect(chosen != null && chosen.favorite, "F stars the selected look");
				Class view = Class.forName("dev.skinset.gui.SkinGrid$View");
				call(mc.gui.screen(), "setView", new Class<?>[] { view }, Enum.valueOf(view, "FAVORITES"));
				int shown = (int) call(field(mc.gui.screen(), "grid"), "visibleCount", new Class<?>[0]);
				int stars = dev.skinset.core.LookLists.favorites(PresetStore.get().all()).size();
				expect(stars >= 1 && shown == stars, "the favourites view shows the " + stars + " starred looks, got " + shown);
			} catch (ClassNotFoundException e) {
				throw new RuntimeException(e);
			}
		});
		context.waitTicks(10);
		context.takeScreenshot("favorites_view");
		// The same key takes the star away, and the view says what it is for.
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F);
		context.waitTicks(5);
		context.runOnClient(mc -> expect(!((dev.skinset.core.SkinPreset) field(mc.gui.screen(), "selected")).favorite, "F again unstars"));
		context.takeScreenshot("favorites_empty");
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F);
		context.waitTicks(2);

		// F1: the page with every click and key.
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F1);
		context.waitTicks(10);
		context.runOnClient(mc -> expect(mc.gui.screen().getClass().getSimpleName().equals("HelpScreen"), "F1 opens the controls page, got " + mc.gui.screen()));
		context.takeScreenshot("help");

		// The quick-switch wheel: a number key wears the look in that place, and Z goes back to the one worn before.
		context.runOnClient(mc -> Settings.get().wheel = null); // not edited: the places fill themselves, favourites first
		context.runOnClient(mc -> {
			if (dev.skinset.client.AppearanceService.worn() == null) {
				dev.skinset.client.AppearanceService.apply(PresetStore.get().all().get(0));
			}
		});
		String before = context.computeOnClient(mc -> dev.skinset.client.AppearanceService.worn().name);
		context.setScreen(() -> new dev.skinset.gui.QuickSwitchScreen(false));
		context.waitTicks(20);
		context.takeScreenshot("quick_switch");
		String[] offered = context.computeOnClient(mc -> dev.skinset.core.Wheel.slots(Settings.get(), PresetStore.get().all())
				.stream().map(p -> p == null ? null : p.name).toArray(String[]::new));
		expect(offered.length == 8 && offered[0] != null && offered[1] != null
				&& context.computeOnClient(mc -> PresetStore.get().all().stream().filter(p -> p.name.equals(offered[0])).findFirst().get().favorite),
				"the favourite comes first on the wheel");
		expect(context.computeOnClient(mc -> Settings.get().wheel == null), "an unedited wheel saves nothing");
		int pick = offered[0].equals(before) ? 1 : 0;
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_1 + pick);
		context.waitTicks(3);
		context.runOnClient(mc -> {
			expect(!(mc.gui.screen() instanceof dev.skinset.gui.QuickSwitchScreen), "wearing closes the wheel");
			expect(offered[pick].equals(LocalAppearance.skin().name), "the number key wears " + offered[pick] + ", wearing " + LocalAppearance.skin().name);
			var previous = dev.skinset.client.AppearanceService.previous();
			expect(previous != null && previous.name.equals(before), "the look worn before is remembered: " + before);
			expect(dev.skinset.core.LookLists.recent(PresetStore.get().all(), 1).get(0).name.equals(offered[pick]), "the worn look is the most recent");
		});
		context.setScreen(() -> new dev.skinset.gui.QuickSwitchScreen(false));
		context.waitTicks(5);
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_Z);
		context.waitTicks(3);
		context.runOnClient(mc -> expect(before.equals(LocalAppearance.skin().name), "Z goes back to " + before + ", wearing " + LocalAppearance.skin().name));

		// What was worn lately, the latest first.
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(10);
		context.runOnClient(mc -> {
			try {
				Class view = Class.forName("dev.skinset.gui.SkinGrid$View");
				call(mc.gui.screen(), "setView", new Class<?>[] { view }, Enum.valueOf(view, "RECENT"));
			} catch (ClassNotFoundException e) {
				throw new RuntimeException(e);
			}
		});
		context.waitTicks(10);
		context.takeScreenshot("recent_view");

		// What was worn is kept with the account and comes back after the library is read again.
		context.runOnClient(mc -> {
			String latest = dev.skinset.core.LookLists.recent(PresetStore.get().all(), 1).get(0).name;
			PresetStore.get().reload();
			var recent = dev.skinset.core.LookLists.recent(PresetStore.get().all(), 9);
			expect(recent.size() >= 2 && recent.get(0).name.equals(latest), "recent looks survive a reload: " + recent.size());
		});
		// The diagnostics name no one: no nickname, no UUID, no token. A look is often named after a player, and the
		// status of the sync has the look's name in it, so the worn look is given the player's name for this check.
		context.runOnClient(mc -> {
			var worn = dev.skinset.client.AppearanceService.worn();
			String realName = worn.name;
			worn.name = mc.getUser().getName();
			dev.skinset.client.AppearanceService.apply(worn);
			expect(dev.skinset.client.AppearanceService.status().getString().contains(worn.name), "the status names the look");
			String report = dev.skinset.client.Diagnostics.report();
			worn.name = realName;
			dev.skinset.client.AppearanceService.apply(worn);
			expect(report.contains("SkinSet: ") && report.contains("Minecraft: "), "diagnostics list the versions: " + report);
			expect(!report.contains(mc.getUser().getName()) && !report.contains(mc.getUser().getProfileId().toString()), "diagnostics name the player");
			String token = mc.getUser().getAccessToken();
			expect(token == null || token.length() < 8 || !report.contains(token), "diagnostics carry the token");
		});
		// The same screens in a big window: they must fill it, not huddle in a corner. A marked card and a starred one
		// show the tick box and the star under it.
		context.getInput().resizeWindow(1920, 1080);
		context.waitTicks(10);
		context.runOnClient(mc -> {
			PresetStore.get().setFavorite(java.util.List.of(PresetStore.get().all().get(1)), true);
			dev.skinset.core.Settings.get().cardSize = 0;
		});
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(10);
		context.runOnClient(mc -> ((java.util.Set<dev.skinset.core.SkinPreset>) field(mc.gui.screen(), "marked")).add(PresetStore.get().all().get(2)));
		context.waitTicks(10);
		context.takeScreenshot("big_marks_and_stars");
		// The setting an earlier version had ("2 per row") becomes the biggest cards: they must fill the row.
		context.runOnClient(mc -> Settings.get().cardSize = dev.skinset.core.CardSizes.fromColumns(2));
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(10);
		context.takeScreenshot("big_cards_from_two_per_row");
		context.runOnClient(mc -> Settings.get().cardSize = 0);
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(10);
		context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F1);
		context.waitTicks(10);
		context.takeScreenshot("big_help");
		shot(context, "big_quick_switch", () -> new dev.skinset.gui.QuickSwitchScreen(false));
		shot(context, "big_appearance", () -> new AppearanceScreen(new TitleScreen()));
		shot(context, "big_settings", () -> new dev.skinset.gui.SettingsScreen(new TitleScreen()));
		shot(context, "big_capes", () -> new CapesScreen(new TitleScreen()));
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
		// Letting go of the key after pointing at a look wears it; a tap that pointed at nothing wears nothing.
		context.setScreen(() -> new dev.skinset.gui.QuickSwitchScreen(false));
		context.waitTicks(10);
		String wornBefore = context.computeOnClient(mc -> LocalAppearance.skin() == null ? "none" : LocalAppearance.skin().name);
		context.runOnClient(mc -> {
			var release = new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_J, 0, 0);
				try {
					// No key is really down in the test: make this wheel a held one that is just being let go of.
					var heldField = mc.gui.screen().getClass().getDeclaredField("held");
					heldField.setAccessible(true);
					var held = mc.gui.screen().getClass().getDeclaredField("keyReleased");
					held.setAccessible(true);
					// Nothing aimed at: letting go changes nothing and the wheel closes (it is open only while held).
					heldField.setBoolean(mc.gui.screen(), true);
					held.setBoolean(mc.gui.screen(), false);
					mc.gui.screen().keyReleased(release);
					expect(!(mc.gui.screen() instanceof dev.skinset.gui.QuickSwitchScreen) && wornBefore.equals(LocalAppearance.skin().name), "a release that aimed at nothing wears nothing and closes the wheel");
					// The mouse lying on a tile and nudged by a pixel or two is not aiming either.
					mc.setScreenAndShow(new dev.skinset.gui.QuickSwitchScreen(false));
					heldField = mc.gui.screen().getClass().getDeclaredField("held");
					heldField.setAccessible(true);
					held = mc.gui.screen().getClass().getDeclaredField("keyReleased");
					held.setAccessible(true);
					int cx = (int) call(mc.gui.screen(), "tileX", new Class<?>[] { int.class }, 2) + (int) field(mc.gui.screen(), "tile") / 2;
					int cy = (int) call(mc.gui.screen(), "tileY", new Class<?>[] { int.class }, 2) + (int) field(mc.gui.screen(), "tile") / 2;
					mc.gui.screen().mouseMoved(cx, cy);
					mc.gui.screen().mouseMoved(cx + 2, cy + 1);
					heldField.setBoolean(mc.gui.screen(), true);
					held.setBoolean(mc.gui.screen(), false);
					mc.gui.screen().keyReleased(release);
					expect(!(mc.gui.screen() instanceof dev.skinset.gui.QuickSwitchScreen) && wornBefore.equals(LocalAppearance.skin().name), "a nudge of the mouse is not a choice");
					mc.setScreenAndShow(new dev.skinset.gui.QuickSwitchScreen(false));
				} catch (ReflectiveOperationException e) {
					throw new RuntimeException(e);
				}
				// The arrow key turns the cursor to another place (a free place is passed over here).
				dev.skinset.core.SkinPreset at = null;
				for (int n = 0; n < 8 && (at == null || at.name.equals(wornBefore)); n++) {
					mc.gui.screen().keyPressed(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT, 0, 0));
					@SuppressWarnings("unchecked")
					var placesNow = (java.util.List<dev.skinset.core.SkinPreset>) field(mc.gui.screen(), "slots");
					at = placesNow.get((int) field(mc.gui.screen(), "cursor"));
				}
				expect(at != null && !at.name.equals(wornBefore), "the arrow key points at another look");
				String aimed = at.name;
				try {
					// No key is really down in the test: make this wheel a held one that is just being let go of.
					var held = mc.gui.screen().getClass().getDeclaredField("keyReleased");
					held.setAccessible(true);
					var heldField = mc.gui.screen().getClass().getDeclaredField("held");
					heldField.setAccessible(true);
					heldField.setBoolean(mc.gui.screen(), true);
					held.setBoolean(mc.gui.screen(), false);
				} catch (ReflectiveOperationException e) {
					throw new RuntimeException(e);
				}
			mc.gui.screen().keyReleased(release);
			if (mc.isWindowActive()) { // a window in the background ends the hold without wearing, by design
				expect(aimed.equals(LocalAppearance.skin().name), "letting go of the key wears " + aimed + ", wearing " + LocalAppearance.skin().name);
				expect(!(mc.gui.screen() instanceof dev.skinset.gui.QuickSwitchScreen), "and closes the wheel");
			} else {
				expect(wornBefore.equals(LocalAppearance.skin().name), "an unfocused window wears nothing");
			}
		});
		// Later checks start from a library without stars.
		context.runOnClient(mc -> PresetStore.get().setFavorite(PresetStore.get().all(), false));
		context.setScreen(TitleScreen::new);
		context.waitTicks(5);
	}

	/** Every widget on a screen, also those inside a container widget (a scrolling list). */
	private static void collectWidgets(java.util.Collection<? extends net.minecraft.client.gui.components.events.GuiEventListener> from, java.util.List<net.minecraft.client.gui.components.AbstractWidget> into) {
		for (var element : from) {
			if (element instanceof net.minecraft.client.gui.components.AbstractWidget widget) {
				into.add(widget);
			}
			if (element instanceof net.minecraft.client.gui.components.events.ContainerEventHandler container) {
				collectWidgets(container.children(), into);
			}
		}
	}

	/** One part of the test on its own (SKINSET_GAMETEST_ONLY), after the same set-up as the whole test. */
	private static void runOnly(ClientGameTestContext context, String part) {
		context.runOnClient(mc -> Settings.get().otherCapesAsked = true); // no question first
		switch (part) {
			case "sizes" -> {
				sizes(context);
				context.setScreen(TitleScreen::new);
				context.waitTicks(5);
			}
			case "appearance" -> {
				// The layers panel: as tall as the rows beside it, at a small, a middle and a large window.
				for (int[] size : new int[][] { { 854, 480 }, { 1280, 720 }, { 1920, 1080 } }) {
					context.getInput().resizeWindow(size[0], size[1]);
					context.waitTicks(10);
					shot(context, "only_appearance_" + size[0], () -> new AppearanceScreen(new TitleScreen()));
					context.runOnClient(mc -> {
						// The rows live inside the scrolling list, which is one widget with the others as its children.
						java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets = new java.util.ArrayList<>();
						collectWidgets(net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen()), widgets);
						var doll = widgets.stream().filter(w -> w.getClass().getSimpleName().equals("LayerDoll")).findFirst().orElse(null);
						expect(doll != null, "the layers figure is on the screen");
						var all = widgets.stream().filter(w -> w.getClass().getSimpleName().equals("FlatButton")
								&& w.getMessage().getString().equals(net.minecraft.client.resources.language.I18n.get("skinset.layers.all_on"))).findFirst().orElse(null);
						expect(all != null, "the buttons under the rows are on the screen");
						if (doll.getX() < all.getX()) { // beside the rows: the panel reaches the bottom of the buttons
							expect(doll.getBottom() == all.getBottom(), "the figure's panel is as tall as the rows: " + doll.getBottom() + " vs " + all.getBottom());
							expect(doll.getY() <= all.getY(), "and starts at their top");
						}
					});
				}
				context.getInput().resizeWindow(854, 480);
				context.waitTicks(10);
				context.setScreen(TitleScreen::new); // the runner wants the game back on the title screen
				context.waitTicks(2);
			}
			case "stage" -> {
				// A big interface scale (few GUI pixels): the mannequin takes the room there is, and marking does not need a second row of buttons.
				context.getInput().resizeWindow(1919, 1027);
				context.waitTicks(10);
				// The scale can only be set up to what the window allows now, so the window comes first.
				context.runOnClient(mc -> mc.options.guiScale().set(4));
				context.waitTicks(10);
				context.runOnClient(mc -> expect(mc.getWindow().getGuiScaledHeight() < 270, "the interface is scaled up: the screen is " + mc.getWindow().getGuiScaledHeight() + " high"));
				shot(context, "only_stage_tight", () -> new SkinSetScreen(new TitleScreen()));
				context.runOnClient(mc -> {
					java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets = new java.util.ArrayList<>();
					collectWidgets(net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen()), widgets);
					var preview = widgets.stream().filter(w -> w.getClass().getSimpleName().equals("LookPreview")).findFirst().orElse(null);
					expect(preview != null, "the mannequin is on the screen");
					expect(preview.getHeight() >= 130, "the mannequin uses the room of a small screen: " + preview.getHeight() + " high at a GUI " + mc.getWindow().getGuiScaledHeight() + " high");
					var wear = widgets.stream().filter(w -> w.getMessage().getString().equals(net.minecraft.client.resources.language.I18n.get("skinset.apply"))
							|| w.getMessage().getString().equals(net.minecraft.client.resources.language.I18n.get("skinset.worn"))).findFirst().orElse(null);
					expect(wear != null && wear.getBottom() <= mc.getWindow().getGuiScaledHeight() - 28, "the buttons are above the bottom bar");
					expect(preview.getBottom() < wear.getY(), "the mannequin ends above the buttons");
					// The small buttons (star, wheel) stay inside the stage panel and never cut the neighbouring buttons.
					int stageRight = (int) field(mc.gui.screen(), "leftWidth") - 8;
					for (String small : new String[] { "star", "wheelBtn" }) {
						var w = (net.minecraft.client.gui.components.AbstractWidget) field(mc.gui.screen(), small);
						if (w.visible) {
							expect(w.getRight() <= stageRight && w.getX() >= 8, small + " is inside the stage panel: " + w.getX() + ".." + w.getRight() + " of " + stageRight);
						}
					}
					// Mark a look: the buttons for marked looks take the row of Wear and Edit.
					((java.util.Set<dev.skinset.core.SkinPreset>) field(mc.gui.screen(), "marked")).add(PresetStore.get().all().get(0));
				});
				context.waitTicks(5);
				context.takeScreenshot("only_stage_marked");
				context.runOnClient(mc -> {
					java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets = new java.util.ArrayList<>();
					collectWidgets(net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen()), widgets);
					String del = net.minecraft.client.resources.language.I18n.get("skinset.delete");
					var bulk = widgets.stream().filter(w -> w.visible && w.getMessage().getString().equals(del)).findFirst().orElse(null);
					expect(bulk != null, "the button that deletes the marked looks is shown");
					expect(bulk.getBottom() <= mc.getWindow().getGuiScaledHeight() - 28, "and it is above the bottom bar: " + bulk.getBottom());
					((java.util.Set<dev.skinset.core.SkinPreset>) field(mc.gui.screen(), "marked")).clear();
					mc.options.guiScale().set(0);
				});
				context.getInput().resizeWindow(854, 480);
				context.waitTicks(10);
				context.setScreen(TitleScreen::new);
				context.waitTicks(2);
			}
			case "cape" -> {
				// The menu player wearing a cape: at rest and in the air; the cape must hang.
				context.getInput().resizeWindow(1920, 1080);
				context.waitTicks(10);
				dev.skinset.core.Settings.get().titlePreview = "right";
				context.runOnClient(mc -> dev.skinset.client.LocalAppearance.setCape("local:" + dev.skinset.core.CapeStore.get().all().get(0).id));
				context.setScreen(TitleScreen::new);
				context.waitTicks(15);
				context.runOnClient(mc -> {
					boolean found = false;
					for (var w : net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen())) {
						found |= w.getClass().getSimpleName().equals("LookPreview");
					}
					if (!found) {
						throw new AssertionError("no mannequin on the title screen: titlePreview=" + dev.skinset.core.Settings.get().titlePreview
								+ " screen=" + mc.gui.screen());
					}
				});
				context.takeScreenshot("menu_cape_rest");
				previewField(context, "jumpStart", System.currentTimeMillis());
				for (int i = 0; i < 3; i++) {
					context.waitTicks(3);
					context.takeScreenshot("menu_cape_jump_" + i);
				}
				context.runOnClient(mc -> dev.skinset.client.LocalAppearance.setCape(null));
			}
			case "feedback" -> {
				// Wear: the mannequin flashes, the button shows a tick, and a plate says what was worn. At a small and a large window.
				for (int[] size : new int[][] { { 854, 480 }, { 1920, 1080 } }) {
					context.getInput().resizeWindow(size[0], size[1]);
					context.waitTicks(10);
					context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
					context.waitTicks(10);
					context.runOnClient(mc -> {
						var all = PresetStore.get().all();
						var look = all.get(all.size() > 1 && field(mc.gui.screen(), "selected") == all.get(0) ? 1 : 0);
						call(mc.gui.screen(), "applyPreset", new Class<?>[] { dev.skinset.core.SkinPreset.class }, look);
					});
					context.waitTicks(1);
					context.takeScreenshot("only_feedback_" + size[0]);
					context.runOnClient(mc -> {
						var bounds = (java.util.List<int[]>) call(field(mc.gui.screen(), "toasts"), "bounds", new Class<?>[0]);
						expect(!bounds.isEmpty(), "a plate says that the look is worn");
						for (int[] r : bounds) {
							expect(r[0] >= 0 && r[1] >= 0 && r[2] <= mc.getWindow().getGuiScaledWidth() && r[3] <= mc.getWindow().getGuiScaledHeight(),
									"the plate is inside the window: " + java.util.Arrays.toString(r));
						}
						expect((Long) field(mc.gui.screen(), "pulseAt") > 0, "the mannequin flashes after Wear");
					});
				}
				context.getInput().resizeWindow(854, 480);
				context.waitTicks(10);
				context.setScreen(TitleScreen::new);
				context.waitTicks(2);
			}
			case "search" -> {
				// The search box has one fixed size: inside the window, clear of the tabs, and it keeps that size while it is used.
				context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
				context.waitTicks(10);
				context.takeScreenshot("only_search_idle");
				int idle = context.computeOnClient(mc -> ((net.minecraft.client.gui.components.EditBox) field(mc.gui.screen(), "search")).getWidth());
				context.runOnClient(mc -> {
					var box = (net.minecraft.client.gui.components.EditBox) field(mc.gui.screen(), "search");
					expect(box.getRight() <= mc.getWindow().getGuiScaledWidth(), "the search box is inside the window: " + box.getRight());
					java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets = new java.util.ArrayList<>();
					collectWidgets(net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen()), widgets);
					for (var w : widgets) {
						if (w != box && w.visible && w.getY() < box.getBottom() && w.getBottom() > box.getY()) {
							expect(w.getRight() <= box.getX() || w.getX() >= box.getRight(), "the search box does not overlap " + w.getMessage().getString());
						}
					}
					mc.gui.screen().setFocused(box);
					box.setValue("#");
				});
				context.waitTicks(14);
				context.takeScreenshot("only_search_open");
				int open = context.computeOnClient(mc -> ((net.minecraft.client.gui.components.EditBox) field(mc.gui.screen(), "search")).getWidth());
				expect(open == idle, "the search box keeps its size when it is used: " + idle + " -> " + open);
				context.runOnClient(mc -> {
					var box = (net.minecraft.client.gui.components.EditBox) field(mc.gui.screen(), "search");
					box.setValue("");
					mc.gui.screen().setFocused(null);
				});
				context.waitTicks(4);
				context.setScreen(TitleScreen::new);
				context.waitTicks(2);
			}
			case "editor" -> {
				// The editor at a small window (one column) and a large one (two columns): nothing overlaps, everything is on the screen.
				for (int[] size : new int[][] { { 854, 480 }, { 1920, 1080 } }) {
					context.getInput().resizeWindow(size[0], size[1]);
					context.waitTicks(10);
					context.runOnClient(mc -> mc.options.guiScale().set(size[0] > 1000 ? 2 : 0)); // the large window at a roomy scale: two columns
					context.waitTicks(10);
					context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
					context.waitTicks(10);
					context.runOnClient(mc -> callUp(mc.gui.screen(), "openEditor", new Class<?>[] { dev.skinset.core.SkinPreset.class, boolean.class },
							field(mc.gui.screen(), "selected"), false));
					context.waitTicks(12);
					context.takeScreenshot("only_editor_" + size[0]);
					context.runOnClient(mc -> {
						expect("LookEditorScreen".equals(mc.gui.screen().getClass().getSimpleName()), "the editor is open");
						java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets = new java.util.ArrayList<>();
						collectWidgets(net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen()), widgets);
						var name = (net.minecraft.client.gui.components.AbstractWidget) field(mc.gui.screen(), "name");
						var classic = (net.minecraft.client.gui.components.AbstractWidget) field(mc.gui.screen(), "classic");
						var tags = (net.minecraft.client.gui.components.AbstractWidget) field(mc.gui.screen(), "tags");
						var folder = (net.minecraft.client.gui.components.AbstractWidget) field(mc.gui.screen(), "folder");
						expect(name.getBottom() <= classic.getBottom() + 1 && (name.getRight() <= classic.getX() || name.getBottom() <= classic.getY()),
								"the name does not overlap the arm model");
						expect(tags.getRight() <= mc.getWindow().getGuiScaledWidth() && folder.getRight() <= mc.getWindow().getGuiScaledWidth(),
								"the tags and the folder are inside the window");
						expect(tags.getBottom() <= folder.getY(), "the tags are above the folder");
					});
					context.setScreen(TitleScreen::new);
					context.waitTicks(2);
				}
				context.getInput().resizeWindow(854, 480);
				context.waitTicks(10);
			}
			case "sections" -> {
				// Looks, capes and catalog have one row of sections: the same place, the same height, at a small and a large window.
				for (int[] size : new int[][] { { 854, 480 }, { 1920, 1080 } }) {
					context.getInput().resizeWindow(size[0], size[1]);
					context.waitTicks(10);
					String[][] screens = { { "looks", "skinset.filter.all" }, { "capes", "skinset.cape.cat.all" }, { "catalog", "skinset.catalog.all" } };
					int[] firstTab = null;
					for (String[] screen : screens) {
						shot(context, "only_sections_" + screen[0] + "_" + size[0], () -> switch (screen[0]) {
							case "looks" -> new SkinSetScreen(new TitleScreen());
							case "capes" -> new CapesScreen(new TitleScreen());
							default -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.CATALOG);
						});
						int[] tab = context.computeOnClient(mc -> {
							java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets = new java.util.ArrayList<>();
							collectWidgets(net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen()), widgets);
							String all = net.minecraft.client.resources.language.I18n.get(screen[1]);
							var first = widgets.stream().filter(w -> w.getMessage().getString().equals(all)).findFirst().orElse(null);
							expect(first != null, screen[0] + ": the first section is on the screen (" + mc.gui.screen().getClass().getSimpleName() + ")");
							return new int[] { first.getY(), first.getHeight() };
						});
						if (firstTab == null) {
							firstTab = tab;
						}
						expect(tab[0] == firstTab[0] && tab[1] == firstTab[1], screen[0] + ": the row of sections stands where it does on the looks tab: y "
								+ tab[0] + " height " + tab[1] + ", looks y " + firstTab[0] + " height " + firstTab[1]);
						if (screen[0].equals("catalog")) {
							checkCatalogModelChoice(context);
						}
					}
				}
				context.getInput().resizeWindow(854, 480);
				context.waitTicks(10);
				context.setScreen(TitleScreen::new);
				context.waitTicks(2);
			}
			case "import" -> {
				// The one import screen (sources, smart field) and marking in the catalog, at a small and a large window.
				// Nothing is submitted, no source is clicked, and the marked skins are never added.
				for (int[] size : new int[][] { { 854, 480 }, { 1920, 1080 } }) {
					int w = size[0];
					context.getInput().resizeWindow(size[0], size[1]);
					context.waitTicks(10);
					shot(context, "only_import_" + w, () -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.IMPORT));
					context.runOnClient(mc -> {
						var screen = mc.gui.screen();
						expect("AddSkinScreen".equals(screen.getClass().getSimpleName()), "the import screen is open: " + screen.getClass().getSimpleName());
						java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets = new java.util.ArrayList<>();
						// children(), not Screens.getWidgets: what scrolls is drawn by the screen itself and is not a renderable.
						collectWidgets(screen.children(), widgets);
						int guiW = mc.getWindow().getGuiScaledWidth();
						int guiH = mc.getWindow().getGuiScaledHeight();
						for (var wd : widgets) {
							if (wd.visible) {
								expect(wd.getX() >= 0 && wd.getY() >= 0 && wd.getRight() <= guiW && wd.getBottom() <= guiH,
										"inside the window: " + wd.getClass().getSimpleName() + " '" + wd.getMessage().getString() + "' at " + wd.getX() + "," + wd.getY()
												+ " to " + wd.getRight() + "," + wd.getBottom() + " of " + guiW + "x" + guiH);
							}
							expect(!wd.getClass().getSimpleName().equals("DropZone"), "there is no drop box any more");
							expect(!wd.getMessage().getString().equals(net.minecraft.client.resources.language.I18n.get("skinset.add.tab.apps")),
									"there is no tab for apps any more");
							expect(!(wd.visible && wd.getMessage().getString().equals(net.minecraft.client.resources.language.I18n.get("skinset.add.paste"))),
									"there is no paste button any more");
						}
						var input = (net.minecraft.client.gui.components.AbstractWidget) field(screen, "input");
						expect(input != null, "the smart field is on the screen");
						var submit = (net.minecraft.client.gui.components.AbstractWidget) field(screen, "importButton");
						// A field left at the top of the screen is clipped away: it is "inside the window", yet nobody sees it.
						expect(input.getY() == submit.getY() && input.getRight() < submit.getX(),
								"the field stands left of Import: field at " + input.getY() + ", button at " + submit.getY());
						for (String key : new String[] { "skinset.apps.launcher", "skinset.apps.prism", "skinset.apps.skinshuffle", "skinset.add.mine", "skinset.add.browse" }) {
							String text = net.minecraft.client.resources.language.I18n.get(key);
							var button = widgets.stream().filter(b -> b.getMessage().getString().equals(text)).findFirst().orElse(null);
							expect(button != null && button.visible, "the button is on the screen: " + key);
							if (key.startsWith("skinset.apps.")) {
								boolean apart = button.getRight() <= input.getX() || button.getX() >= input.getRight()
										|| button.getBottom() <= input.getY() || button.getY() >= input.getBottom();
								expect(apart, "the source button does not overlap the field: " + key);
							}
						}
					});
					context.runOnClient(mc -> {
						try {
							var f = Class.forName("dev.skinset.gui.CatalogScreen").getDeclaredField("section");
							f.setAccessible(true);
							f.setInt(null, -1);
						} catch (ReflectiveOperationException e) {
							throw new RuntimeException(e);
						}
					});
					shot(context, "only_import_catalog_" + w, () -> new SkinSetScreen(new TitleScreen(), SkinSetScreen.Start.CATALOG));
					context.runOnClient(mc -> {
						var screen = mc.gui.screen();
						expect("CatalogScreen".equals(screen.getClass().getSimpleName()), "the catalog is open: " + screen.getClass().getSimpleName());
						var add = (net.minecraft.client.gui.components.AbstractWidget) field(screen, "addButton");
						expect(add != null && !add.visible, "the add button is hidden while nothing is marked");
						Object grid = field(screen, "grid");
						call(grid, "clicked", new Class<?>[] { int.class }, 0);
						call(grid, "clicked", new Class<?>[] { int.class }, 1);
					});
					context.waitTicks(5);
					context.takeScreenshot("only_import_catalog_marked_" + w);
					context.runOnClient(mc -> {
						var screen = mc.gui.screen();
						expect(((java.util.Set<?>) field(screen, "marked")).size() == 2, "two skins are marked");
						var add = (net.minecraft.client.gui.components.AbstractWidget) field(screen, "addButton");
						expect(add.visible, "the add button shows once skins are marked");
						expect(add.getMessage().getString().equals(net.minecraft.client.resources.language.I18n.get("skinset.review.import", 2)),
								"the add button counts the marked skins: " + add.getMessage().getString());
						expect(add.getX() >= 0 && add.getY() >= 0 && add.getRight() <= mc.getWindow().getGuiScaledWidth() && add.getBottom() <= mc.getWindow().getGuiScaledHeight(),
								"the add button is inside the window");
						((java.util.Set<?>) field(screen, "marked")).clear(); // nothing is added
					});
				}
				context.getInput().resizeWindow(854, 480);
				context.waitTicks(10);
				context.setScreen(TitleScreen::new);
				context.waitTicks(2);
			}
			case "wheel" -> {
				// The wheel with three saved places, at a small and a large window: every place and the hub's buttons inside the
				// window, nothing worn by opening it, a right click frees a place, the library's entry puts a look on and takes it off.
				context.runOnClient(mc -> {
					var all = PresetStore.get().all();
					expect(all.size() >= 3, "the library has looks to put on the wheel");
					Settings.get().wheel = new java.util.ArrayList<>(java.util.Arrays.asList(all.get(0).id, null, all.get(1).id, null, null, all.get(2).id, null, null));
				});
				String wornBefore = context.computeOnClient(mc -> LocalAppearance.skin() == null ? "none" : LocalAppearance.skin().name);
				for (int[] size : new int[][] { { 854, 480 }, { 1920, 1080 } }) {
					int w = size[0];
					context.getInput().resizeWindow(size[0], size[1]);
					context.waitTicks(10);
					shot(context, "only_wheel_" + w, () -> new dev.skinset.gui.QuickSwitchScreen(false));
					context.runOnClient(mc -> {
						var screen = mc.gui.screen();
						expect(screen instanceof dev.skinset.gui.QuickSwitchScreen, "the wheel is open: " + screen);
						int guiW = mc.getWindow().getGuiScaledWidth();
						int guiH = mc.getWindow().getGuiScaledHeight();
						int tile = (int) field(screen, "tile");
						int centreX = (int) field(screen, "cx");
						int centreY = (int) field(screen, "cy");
						expect(tile >= 20, "the places are big enough to see: " + tile);
						expect(Math.abs(centreX - guiW / 2) <= 1, "the wheel is in the middle of the window");
						for (int i = 0; i < 8; i++) {
							int x = (int) call(screen, "tileX", new Class<?>[] { int.class }, i);
							int y = (int) call(screen, "tileY", new Class<?>[] { int.class }, i);
							expect(x >= 0 && y >= 0 && x + tile <= guiW && y + tile <= guiH,
									"place " + i + " is inside the window: " + x + "," + y + " size " + tile + " of " + guiW + "x" + guiH);
						}
						int plate = (int) call(screen, "plateR", new Class<?>[0]);
						expect(plate * 2 <= guiH * 65 / 100,"the wheel is small: its plate is " + plate * 2 + " of " + guiH + " tall");
						@SuppressWarnings("unchecked")
						var slots = (java.util.List<dev.skinset.core.SkinPreset>) field(screen, "slots");
						expect(slots.size() == 8 && slots.stream().filter(java.util.Objects::nonNull).count() == 3, "three places are filled, five are free");
						expect(wornBefore.equals((LocalAppearance.skin() == null ? "none" : LocalAppearance.skin().name)), "opening the wheel wears nothing");
						// The middle of the hub is the dead zone; right of it is place 2, above it place 0.
						Class<?>[] two = { double.class, double.class };
						expect((int) call(screen, "sectorAt", two, (double) centreX, (double) centreY) == -1, "the hub aims at nothing");
						expect((int) call(screen, "sectorAt", two, (double) centreX + 5 * tile, (double) centreY) == 2, "the right is place 2");
						expect((int) call(screen, "sectorAt", two, (double) centreX, (double) centreY - 5 * tile) == 0, "the top is place 0");
					});
				}
				// A right click on a filled place frees it (the other saved places stay); the wheel stays and nothing is worn.
				context.runOnClient(mc -> {
					var screen = mc.gui.screen();
					int tile = (int) field(screen, "tile");
					double x = (int) call(screen, "tileX", new Class<?>[] { int.class }, 2) + tile / 2.0;
					double y = (int) call(screen, "tileY", new Class<?>[] { int.class }, 2) + tile / 2.0;
					screen.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(x, y,
							new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT, 0)), false);
					var saved = Settings.get().wheel;
					expect(saved != null && saved.size() == 8 && saved.get(2) == null && saved.get(0) != null && saved.get(5) != null,
							"the right click freed place 2 only: " + saved);
					expect(screen instanceof dev.skinset.gui.QuickSwitchScreen && wornBefore.equals((LocalAppearance.skin() == null ? "none" : LocalAppearance.skin().name)), "freeing a place wears nothing");
				});
				// The library's entry: a look goes into the first free place, and the same entry takes it off again.
				context.runOnClient(mc -> {
					var look = PresetStore.get().all().get(1);
					expect(dev.skinset.core.Wheel.toggle(Settings.get(), PresetStore.get().all(), look), "the look is put on the wheel");
					expect(look.id.equals(Settings.get().wheel.get(1)), "into the first free place");
					expect(!dev.skinset.core.Wheel.toggle(Settings.get(), PresetStore.get().all(), look), "and taken off again");
					expect(Settings.get().wheel.get(1) == null, "leaving the place free");
					Settings.get().wheel = null; // back to a wheel that fills itself
					Settings.get().save();
				});
				context.getInput().resizeWindow(854, 480);
				context.waitTicks(10);
				context.setScreen(TitleScreen::new);
				context.waitTicks(2);
			}
			case "sharing" -> {
				sharing(context);
				context.runOnClient(mc -> {
					if (!dev.skinset.mixin.AbstractClientPlayerAccess.class
							.isAssignableFrom(net.minecraft.client.player.AbstractClientPlayer.class)) {
						throw new AssertionError("Mixin on AbstractClientPlayer is not applied: it does not implement AbstractClientPlayerAccess");
					}
					if (mc.player == null) {
						dev.skinset.client.LocalPlayerSkinRefresh.reset();
					}
				});
				context.setScreen(TitleScreen::new);
				context.waitTicks(5);
			}
			case "a11y" -> {
				a11y(context);
				context.setScreen(TitleScreen::new);
				context.waitTicks(5);
			}
			case "menu" -> cardMenus(context);
			case "cards" -> cards(context);
			case "backup" -> backup(context);
			case "pack" -> packStage(context);
			default -> throw new AssertionError("Unknown SKINSET_GAMETEST_ONLY: " + part);
		}
	}

	/**
	 * The catalog's arm model is a choice of three at the end of the row of sections with exactly one lit: "All" at first,
	 * Slim narrows the list to slim skins, All brings every skin back. Only the filter changes; nothing is added.
	 */
	private static void checkCatalogModelChoice(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			var screen = mc.gui.screen();
			java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets = new java.util.ArrayList<>();
			collectWidgets(net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen), widgets);
			String wide = net.minecraft.client.resources.language.I18n.get("skinset.model.wide");
			String slim = net.minecraft.client.resources.language.I18n.get("skinset.model.slim");
			var wideButton = widgets.stream().filter(w -> w.getMessage().getString().equals(wide)).findFirst().orElse(null);
			var slimButton = widgets.stream().filter(w -> w.getMessage().getString().equals(slim)).findFirst().orElse(null);
			expect(wideButton != null && slimButton != null, "the arm model choice is on the catalog");
			// "All" of the model choice is the one right before Wide, on the same row.
			var allButton = widgets.stream().filter(w -> w.getY() == wideButton.getY() && w.getRight() <= wideButton.getX()
					&& w.getRight() >= wideButton.getX() - 4).findFirst().orElse(null);
			expect(allButton != null, "the arm model choice has a neutral option before Wide");
			java.util.function.Predicate<net.minecraft.client.gui.components.AbstractWidget> lit = w -> (Boolean) callUp(w, "isSelected", new Class<?>[0]);
			expect(lit.test(allButton) && !lit.test(wideButton) && !lit.test(slimButton), "at first exactly the neutral option is lit");
			int all = ((java.util.List<?>) field(screen, "shown")).size();
			((net.minecraft.client.gui.components.Button.OnPress) field(slimButton, "onPress")).onPress((net.minecraft.client.gui.components.Button) slimButton);
			expect(!lit.test(allButton) && !lit.test(wideButton) && lit.test(slimButton), "after Slim exactly Slim is lit");
			java.util.List<?> shown = (java.util.List<?>) field(screen, "shown");
			expect(shown.size() <= all, "Slim narrows the list: " + shown.size() + " of " + all);
			for (Object e : shown) {
				expect((Boolean) callUp(e, "slim", new Class<?>[0]), "only slim skins are shown");
			}
			((net.minecraft.client.gui.components.Button.OnPress) field(allButton, "onPress")).onPress((net.minecraft.client.gui.components.Button) allButton);
			expect(lit.test(allButton) && !lit.test(slimButton), "All is lit again");
			expect(((java.util.List<?>) field(screen, "shown")).size() == all, "All shows every skin again");
		});
	}

	private static void writeSkin(java.nio.file.Path file, int argb, long modified) {
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		for (int x = 0; x < 64; x++) {
			for (int y = 0; y < 64; y++) {
				img.setRGB(x, y, argb);
			}
		}
		try {
			javax.imageio.ImageIO.write(img, "png", file.toFile());
			java.nio.file.Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(modified));
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}

	/**
	 * A look that follows a file takes the picture when the file is saved (also one saved while the game was closed),
	 * keeps its arm model, leaves the library's index alone, and sends nothing to the account.
	 */
	private static void watching(ClientGameTestContext context) {
		final java.nio.file.Path file;
		try {
			file = java.nio.file.Files.createTempFile("skinset-follow", ".png");
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
		long start = System.currentTimeMillis();
		String[] id = new String[1];
		byte[][] seen = new byte[2][];
		try {
			// The look has picture A; the file already holds picture B (saved "while the game was closed").
			writeSkin(file, 0xFF2040A0, start);
			context.runOnClient(mc -> {
				try {
					PresetStore store = PresetStore.get();
					dev.skinset.core.SkinPreset look = store.add("Follower", "slim", java.nio.file.Files.readAllBytes(file));
					seen[0] = store.read(look);
					writeSkin(file, 0xFFC03020, start + 5_000);
					look.watchPath = file.toString();
					store.save();
					id[0] = look.id;
				} catch (Exception e) {
					throw new RuntimeException(e);
				}
			});
			context.waitTicks(100);
			context.runOnClient(mc -> {
				try {
					PresetStore store = PresetStore.get();
					dev.skinset.core.SkinPreset look = store.byId(id[0]);
					expect(look != null, "the followed look is still there");
					expect(!java.util.Arrays.equals(seen[0], store.read(look)), "a file saved while the game was closed is taken at the first look");
					expect("slim".equals(look.model), "the arm model the player chose is kept: " + look.model);
					expect(look.revision() == 1, "textures are told to load the new picture: " + look.revision());
					expect(!dev.skinset.client.AppearanceService.syncing(), "a change of the file is never sent to the account by itself");
					seen[1] = store.read(look);
				} catch (java.io.IOException e) {
					throw new RuntimeException(e);
				}
			});
			// Saved again while the game runs: it is seen, seen again unchanged, then read.
			writeSkin(file, 0xFF30A050, start + 10_000);
			context.waitTicks(220);
			context.runOnClient(mc -> {
				try {
					PresetStore store = PresetStore.get();
					dev.skinset.core.SkinPreset look = store.byId(id[0]);
					expect(!java.util.Arrays.equals(seen[1], store.read(look)), "the look took the picture the file was saved with");
					expect(look.revision() == 2, "and the textures know: " + look.revision());
					expect("slim".equals(look.model), "the model is still the player's choice");
					expect(!dev.skinset.client.AppearanceService.syncing(), "still nothing sent to the account");
					seen[1] = store.read(look);
					// A file that is no skin changes nothing and is left alone.
					java.nio.file.Files.writeString(file, "not a picture");
					java.nio.file.Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(start + 20_000));
				} catch (java.io.IOException e) {
					throw new RuntimeException(e);
				}
			});
			context.waitTicks(120);
			context.runOnClient(mc -> {
				try {
					PresetStore store = PresetStore.get();
					dev.skinset.core.SkinPreset look = store.byId(id[0]);
					expect(dev.skinset.client.SkinWatcher.failures >= 1, "the file that is no skin was looked at and turned down");
					expect(look.revision() == 2, "a file that is not a skin changes nothing: revision " + look.revision());
					expect(java.util.Arrays.equals(seen[1], store.read(look)), "the picture is as it was");
				} catch (java.io.IOException e) {
					throw new RuntimeException(e);
				}
			});
		} finally {
			// Whatever happened, later sections start without the followed look and the temporary file.
			context.runOnClient(mc -> {
				PresetStore store = PresetStore.get();
				dev.skinset.core.SkinPreset look = id[0] == null ? null : store.byId(id[0]);
				if (look != null) {
					look.watchPath = null;
					store.remove(look);
				}
			});
			try {
				java.nio.file.Files.deleteIfExists(file);
			} catch (java.io.IOException e) {
				// a temp file left behind is harmless
			}
		}
		shot(context, "settings_interface", () -> new dev.skinset.gui.SettingsScreen(new TitleScreen()));
		shot(context, "appearance_layers", () -> new AppearanceScreen(new TitleScreen()));
		context.getInput().resizeWindow(1920, 1080);
		context.waitTicks(10);
		shot(context, "wide_appearance", () -> new AppearanceScreen(new TitleScreen()));
		shot(context, "wide_settings", () -> new dev.skinset.gui.SettingsScreen(new TitleScreen()));
		shot(context, "wide_library", () -> new SkinSetScreen(new TitleScreen()));
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
	}

	private static void expect(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError(what);
		}
	}

	/**
	 * The mannequin with Fresh Animations' player extension (devpacks/FA+Player.zip), wearing a cape: at rest, turned,
	 * jumping and crouching on the title screen, then inside a world; with both Fresh Animations packs, with the player
	 * extension alone and with no packs. Does nothing when the pack file is absent.
	 */
	private static void packStage(ClientGameTestContext context) {
		boolean present = context.computeOnClient(mc -> mc.getResourcePackRepository().getSelectedIds().contains("file/FA+Player.zip"));
		if (!present) {
			System.out.println("SKINSET-TEST pack part skipped: devpacks/FA+Player.zip is absent");
			return;
		}
		context.getInput().resizeWindow(1920, 1080);
		context.waitTicks(10);
		context.runOnClient(mc -> dev.skinset.client.LocalAppearance.setCape("local:" + dev.skinset.core.CapeStore.get().all().get(0).id));
		// Both packs, then the player extension on its own (without the Fresh Animations base), then no packs.
		for (String packs : new String[] { "both", "solo", "off" }) {
			context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
			context.waitTicks(80);
			context.takeScreenshot("only_pack_" + packs + "_title");
			// Played with: turned round by dragging, the mouse swept over the stage, jumps and a crouch.
			for (int t = 0; t < 20; t++) {
				previewField(context, "yaw", -35f + 90f * (t + 1));
				context.getInput().setCursorPos(100 + t * 40, 300 + (t % 5) * 60);
				context.waitTicks(1);
				if (t == 10) {
					context.takeScreenshot("only_pack_" + packs + "_spin");
				}
			}
			context.waitTicks(10);
			context.takeScreenshot("only_pack_" + packs + "_spun");
			for (int j = 0; j < 3; j++) {
				previewField(context, "jumpStart", System.currentTimeMillis());
				context.waitTicks(4);
				context.takeScreenshot("only_pack_" + packs + "_jump" + j);
				context.waitTicks(8);
			}
			previewField(context, "crouching", true);
			context.waitTicks(10);
			context.takeScreenshot("only_pack_" + packs + "_crouch");
			previewField(context, "crouching", false);
			context.waitTicks(40);
			context.takeScreenshot("only_pack_" + packs + "_after");
			try (TestSingleplayerContext world = context.worldBuilder().create()) {
				context.waitTicks(40);
				context.setScreen(() -> new PauseScreen(true));
				context.waitTicks(40);
				context.takeScreenshot("only_pack_" + packs + "_pause");
				context.setScreen(() -> new SkinSetScreen(new PauseScreen(true)));
				context.waitTicks(80);
				context.takeScreenshot("only_pack_" + packs + "_world");
				context.setScreen(() -> null);
				context.waitTicks(10);
			}
			if (!packs.equals("off")) {
				context.runOnClient(mc -> {
					var repo = mc.getResourcePackRepository();
					repo.removePack(packs.equals("both") ? "file/FreshAnimations.zip" : "file/FA+Player.zip");
					mc.options.updateResourcePacks(repo);
				});
				context.waitTicks(100);
			}
		}
		context.runOnClient(mc -> dev.skinset.client.LocalAppearance.setCape(null));
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
		context.setScreen(TitleScreen::new);
		context.waitTicks(5);
	}

	private static void shot(ClientGameTestContext context, String name, Supplier<Screen> screen) {
		context.setScreen(screen);
		context.waitTicks(20);
		context.takeScreenshot(name);
	}
}
