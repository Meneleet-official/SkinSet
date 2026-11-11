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
 * in Russian (the longest labels), from the title screen and from inside a world.
 */
public class ScreenshotTest implements FabricClientGameTest {
	private static final String[][] SAMPLES = {
			{ "Steve", "wide" }, { "Alex", "slim" }, { "Ari", "wide" }, { "Efe", "slim" },
			{ "Kai", "wide" }, { "Makena", "slim" }, { "Noor", "wide" }, { "Sunny", "slim" }, { "Zuri", "wide" },
	};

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
			mc.options.languageCode = "ru_ru";
			mc.getLanguageManager().setSelected("ru_ru");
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
		// The longest status on a narrow stage: cut off with "...", and the whole of it under the mouse.
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(10);
		double[] statusAt = context.computeOnClient(mc -> {
			try {
				var f = SkinSetScreen.class.getDeclaredField("statusText");
				f.setAccessible(true);
				f.set(mc.gui.screen(), net.minecraft.network.chat.Component.translatable("skinset.status.local_only",
						net.minecraft.network.chat.Component.translatable("skinset.error.auth")));
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
			double k = mc.getWindow().getGuiScale();
			return new double[] { 60 * k, ((Integer) field(mc.gui.screen(), "statusTop") + 12) * k };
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
			mc.options.languageCode = "ru_ru";
			mc.getLanguageManager().setSelected("ru_ru");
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
		context.runOnClient(mc -> mc.options.guiScale().set(2));
		context.getInput().resizeWindow(854, 480);
		context.waitTicks(10);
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
		int[][] cases = { { 640, 360, 1 }, { 854, 480, 2 }, { 1280, 720, 3 }, { 1920, 1080, 2 }, { 1920, 1080, 4 }, { 2560, 1440, 3 } };
		for (int[] c : cases) {
			context.runOnClient(mc -> mc.options.guiScale().set(c[2]));
			context.getInput().resizeWindow(c[0], c[1]);
			context.waitTicks(10);
			String tag = c[0] + "x" + c[1] + "_gui" + c[2];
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
		context.runOnClient(mc -> Settings.get().craftyKey = "crafty_this_must_not_be_readable");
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
		context.runOnClient(mc -> Settings.get().craftyKey = "");
		// Fixed row sizes on the looks grid.
		for (int n : new int[] { 2, 8 }) {
			context.runOnClient(mc -> Settings.get().skinColumns = n);
			context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
			context.waitTicks(15);
			context.takeScreenshot("skins_cols_" + n);
		}
		context.runOnClient(mc -> {
			Settings.get().skinColumns = 0;
			Settings.get().capeColumns = 3;
		});
		context.setScreen(() -> new CapesScreen(new TitleScreen()));
		context.waitTicks(15);
		context.takeScreenshot("capes_cols_3");
		context.runOnClient(mc -> Settings.get().capeColumns = 0);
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
			if (!a.endsWith("(копия 2)") || !b.endsWith("(копия 1)")) {
				throw new AssertionError("Copies: " + a + " | " + b);
			}
			call(mc.gui.screen(), "duplicate", types, store.all().get(at + 2));
			if (store.all().stream().noneMatch(p -> p.name.equals(first.name + " (копия 3)"))) {
				throw new AssertionError("A copy of a copy counts from the original");
			}
			store.all().removeIf(p -> p.name.startsWith(first.name + " (копия"));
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
		context.runOnClient(mc -> Settings.get().skinColumns = 16);
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(15);
		context.takeScreenshot("skins_cols_16");
		context.runOnClient(mc -> Settings.get().skinColumns = 0);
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
			String savedKey = dev.skinset.core.Settings.get().craftyKey;
			dev.skinset.core.Settings.get().craftyKey = "crafty_test.key";
			dev.skinset.core.CraftyApi.fetch(base, "few", (d, e) -> { });
			dev.skinset.core.Settings.get().craftyKey = savedKey;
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
		int cols = context.computeOnClient(mc -> columns(mc.getWindow().getGuiScaledWidth()));
		context.getInput().pressKey(down);
		context.getInput().pressKey(enter);
		context.waitTicks(5);
		String expected = new String[] { "Steve", "Alex", "Ari", "Efe", "Kai", "Makena", "Noor", "Sunny", "Zuri" }[1 + cols];
		String applied = context.computeOnClient(mc -> LocalAppearance.skin() == null ? "none" : LocalAppearance.skin().name);
		if (!expected.equals(applied)) {
			throw new AssertionError("Enter after Down should apply " + expected + ", applied " + applied);
		}
		expectSelected(context, expected);

		// Mouse: left click wears and stays in the library, right click opens the editor.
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
		String afterRight = context.computeOnClient(mc -> mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
		if (!"LookEditorScreen".equals(afterRight)) {
			throw new AssertionError("Right click should open the editor, got " + afterRight);
		}
	}

	/** Same arithmetic as the screen: stage width, panel padding, card width. */
	private static int columns(int guiWidth) {
		int stage = Math.max(140, Math.min(230, guiWidth * 32 / 100));
		int gridW = guiWidth - stage - 16;
		int minW = 16 * 2 + 20; // scale 2 at this window size
		return Math.max(1, (gridW - 8 + 6) / (minW + 6));
	}

	private static void openAndClick(ClientGameTestContext context, int card) {
		context.setScreen(() -> new SkinSetScreen(new TitleScreen()));
		context.waitTicks(10);
		double[] pos = context.computeOnClient(mc -> {
			int guiW = mc.getWindow().getGuiScaledWidth();
			int stage = Math.max(140, Math.min(230, guiW * 32 / 100));
			double scale = mc.getWindow().getGuiScale();
			int x = stage + 8 + 20 + card * (16 * 2 + 20 + 6);
			int y = 26 + 8 + 24 + 20;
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

	private static void expect(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError(what);
		}
	}

	private static void shot(ClientGameTestContext context, String name, Supplier<Screen> screen) {
		context.setScreen(screen);
		context.waitTicks(20);
		context.takeScreenshot(name);
	}
}
