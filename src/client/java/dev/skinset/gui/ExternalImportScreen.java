package dev.skinset.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinImages;
import dev.skinset.core.SkinSources;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Brings skins over from other apps. Sources: the Minecraft Launcher's custom skins, or any folder of skin PNGs
 * (covers Prism Launcher, SimpleSkinSwapper / Skin Swapper, Quick Skin and exported libraries).
 * Found skins are listed as New or Already have, you choose which to import.
 */
final class ExternalImportScreen extends Screen {
	private static final int MARGIN = 12;
	private static final int MAX_FOUND = 300;

	private static final class Found {
		final String name;
		final String model;
		final byte[] png;
		final boolean duplicate;
		boolean selected;
		Identifier tex;

		Found(String name, String model, byte[] png, boolean duplicate) {
			this.name = name;
			this.model = model;
			this.png = png;
			this.duplicate = duplicate;
			this.selected = !duplicate;
		}
	}

	private final Screen parent;
	private final AddSkinScreen.Importer importer;
	private final List<Found> found = new ArrayList<>();
	private EditBox folder;
	private Button importButton;
	private Grid grid;
	private Component status = Component.translatable("skinset.apps.choose");
	private boolean busy;

	ExternalImportScreen(Screen parent, AddSkinScreen.Importer importer) {
		super(Component.translatable("skinset.add.title"));
		this.parent = parent;
		this.importer = importer;
	}

	@Override
	protected void init() {
		int x = Chrome.PAD;
		int w = width - 2 * Chrome.PAD;
		int top = Chrome.contentTop() + Chrome.PAD;
		TabBar.addSkinTabs(this, parent, importer, TabBar.AddTab.APPS, this::addRenderableWidget);

		// Footer: selection helpers on the left, Import N and Back on the right.
		Button all = Chrome.button("skinset.apps.select_all", b -> select(true), this::addRenderableWidget);
		Button none = Chrome.button("skinset.apps.clear_all", b -> select(false), this::addRenderableWidget);
		importButton = Chrome.button("skinset.import", b -> importSelected(), this::addRenderableWidget);
		Button back = Chrome.button("gui.back", b -> onClose(), this::addRenderableWidget);
		refreshButtons();
		Chrome.footer(this, font, List.of(all, none), List.of(importButton, back));

		// Sources: the apps SkinSet knows where to look for, each in one click; below, any folder. The Modrinth App is
		// not offered until its skin storage has been checked on real data (the scan for it is still in scanApp).
		int bx = x;
		String[][] sources = { { "skinset.apps.launcher", "launcher" }, { "skinset.apps.prism", "prism" },
				{ "skinset.apps.skinshuffle", "skinshuffle" } };
		for (String[] src : sources) {
			String id = src[1];
			Button b = addRenderableWidget(Ui.builder(Component.translatable(src[0]), btn -> scanApp(id)).bounds(bx, top, 0, 20).build());
			b.setWidth(Chrome.buttonWidth(font, b.getMessage()));
			bx += b.getWidth() + 4;
		}
		Button scan = addRenderableWidget(Ui.builder(Component.translatable("skinset.apps.scan"), b -> scanFolder())
				.bounds(0, top + 24, 0, 20).build());
		scan.setWidth(Chrome.buttonWidth(font, scan.getMessage()));
		scan.setX(x + w - scan.getWidth());
		String old = folder == null ? "" : folder.getValue();
		folder = addRenderableWidget(new Ui.FlatEditBox(font, x, top + 24, Math.max(60, scan.getX() - 4 - x), 20, Component.translatable("skinset.apps.folder")));
		folder.setHint(Component.translatable("skinset.apps.folder").withStyle(ChatFormatting.DARK_GRAY));
		folder.setMaxLength(512);
		folder.setValue(old);

		grid = addRenderableWidget(new Grid(font));
		grid.setX(x);
		grid.setY(top + 62);
		grid.setWidth(w);
		grid.setHeight(Chrome.footerTop(this) - Chrome.PAD - grid.getY());
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, 0);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		g.text(font, font.substrByWidth(status, width - 2 * Chrome.PAD).getString(), Chrome.PAD, grid.getY() - 12, Chrome.MUTED);
		refreshButtons();
	}

	@Override
	public void onClose() {
		releaseTextures();
		minecraft.setScreenAndShow(parent);
	}

	@Override
	public void removed() {
		releaseTextures();
	}

	private void releaseTextures() {
		for (Found f : found) {
			if (f.tex != null) {
				minecraft.getTextureManager().release(f.tex);
				f.tex = null;
			}
		}
	}

	private void refreshButtons() {
		long n = found.stream().filter(f -> f.selected).count();
		importButton.setMessage(Component.translatable("skinset.apps.import", n));
		importButton.active = n > 0 && !busy;
	}

	private void select(boolean on) {
		for (Found f : found) {
			f.selected = on;
		}
	}

	// ---- scanning (off the render thread) ----

	private void scanLauncher() {
		Path dir = launcherDir();
		scan(() -> {
			List<Raw> raw = new ArrayList<>();
			boolean any = false;
			for (String file : new String[] { "launcher_custom_skins.json", "launcher_skins.json" }) {
				Path p = dir.resolve(file);
				if (Files.isRegularFile(p)) {
					any = true;
					collect(JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)), null, raw);
				}
			}
			if (!any) {
				throw new SkinException("skinset.apps.no_launcher");
			}
			return raw;
		});
	}

	private void scanFolder() {
		String text = folder.getValue().trim().replace("\"", "");
		if (text.isEmpty()) {
			status = Component.translatable("skinset.apps.need_folder").withStyle(ChatFormatting.RED);
			return;
		}
		Path dir = Path.of(text);
		scan(() -> {
			if (!Files.isDirectory(dir)) {
				throw new SkinException("skinset.apps.no_folder");
			}
			List<Raw> raw = new ArrayList<>();
			walkPngs(dir, 3, raw, java.util.Map.of());
			return raw;
		});
	}

	/** A known app: where it keeps skins differs per system, so each is tried in its usual places. */
	private void scanApp(String app) {
		if (app.equals("launcher")) {
			scanLauncher();
			return;
		}
		scan(() -> {
			List<Raw> raw = new ArrayList<>();
			boolean any = false;
			List<Path> bases = new ArrayList<>(appDirs(app));
			// Installed somewhere else (another drive, a portable copy): look for a folder named after the app.
			String keyword = app.equals("modrinth") ? "modrinth" : app.equals("prism") ? "prism" : null;
			if (keyword != null) {
				bases.addAll(findNamed(keyword));
			}
			for (Path base : bases) {
				if (!Files.isDirectory(base)) {
					continue;
				}
				any = true;
				switch (app) {
					case "prism" -> {
						Path skins = base.resolve("skins");
						java.util.Map<String, JsonObject> index = new java.util.HashMap<>();
						Path indexFile = skins.resolve("index.json");
						if (Files.isRegularFile(indexFile)) {
							try {
								indexById(JsonParser.parseString(Files.readString(indexFile, StandardCharsets.UTF_8)), index);
							} catch (RuntimeException ignored) {
							}
						}
						walkPngs(Files.isDirectory(skins) ? skins : base, 2, raw, index);
					}
					case "modrinth" -> {
						// Its skins live in a folder called "skins" somewhere below; without one, look through everything.
						List<Path> dirs = new ArrayList<>();
						try (Stream<Path> walk = Files.walk(base, 4)) {
							walk.filter(Files::isDirectory).filter(d -> d.getFileName() != null
									&& d.getFileName().toString().equalsIgnoreCase("skins")).forEach(dirs::add);
						}
						if (dirs.isEmpty()) {
							dirs.add(base);
						}
						for (Path d : dirs) {
							walkPngs(d, 3, raw, java.util.Map.of());
						}
					}
					case "skinshuffle" -> {
						walkPngs(base, 3, raw, java.util.Map.of());
						Path presets = base.resolve("presets.json");
						if (Files.isRegularFile(presets)) {
							List<String[]> links = new ArrayList<>();
							collectLinks(JsonParser.parseString(Files.readString(presets, StandardCharsets.UTF_8)), null, links);
							for (String[] link : links) {
								if (raw.size() >= MAX_FOUND) {
									break;
								}
								try {
									SkinSources.Fetched f = SkinSources.fetch(link[1]);
									raw.add(new Raw(link[0] != null ? link[0] : f.name(), link[2] != null ? link[2] : f.model(), f.png()));
								} catch (SkinException ignored) {
									// A dead link: skipped.
								}
							}
						}
					}
					default -> { }
				}
			}
			if (!any) {
				throw new SkinException("skinset.apps.not_found");
			}
			return raw;
		});
	}

	/** Folders whose name contains {@code keyword}, at the top two levels of every drive. */
	private static List<Path> findNamed(String keyword) {
		List<Path> out = new ArrayList<>();
		for (Path root : java.nio.file.FileSystems.getDefault().getRootDirectories()) {
			findNamed(root, keyword, 0, out);
		}
		return out;
	}

	private static void findNamed(Path dir, String keyword, int depth, List<Path> out) {
		if (out.size() >= 8) {
			return;
		}
		try (java.nio.file.DirectoryStream<Path> children = Files.newDirectoryStream(dir)) {
			for (Path child : children) {
				Path fileName = child.getFileName();
				if (fileName == null || !Files.isDirectory(child)) {
					continue;
				}
				String n = fileName.toString().toLowerCase(Locale.ROOT);
				if (n.contains(keyword)) {
					out.add(child);
				} else if (depth < 2 && !n.startsWith("$") && !n.equals("windows") && !n.equals("system volume information")) {
					findNamed(child, keyword, depth + 1, out);
				}
			}
		} catch (IOException | RuntimeException ignored) {
			// A drive that is not ready or a folder we may not read: skipped.
		}
	}

	private static void walkPngs(Path dir, int depth, List<Raw> raw, java.util.Map<String, JsonObject> index) throws IOException {
		// walkFileTree with a failure handler: one locked folder must not abort the whole scan.
		Files.walkFileTree(dir, Set.of(), depth, new java.nio.file.SimpleFileVisitor<>() {
			@Override
			public java.nio.file.FileVisitResult visitFile(Path p, java.nio.file.attribute.BasicFileAttributes attrs) {
				if (raw.size() >= MAX_FOUND) {
					return java.nio.file.FileVisitResult.TERMINATE;
				}
				String n = p.getFileName().toString();
				if (attrs.isRegularFile() && n.toLowerCase(Locale.ROOT).endsWith(".png") && attrs.size() <= SkinImages.MAX_BYTES) {
					try {
						String stem = n.substring(0, n.length() - 4);
						JsonObject meta = index.get(stem);
						String name = meta != null && meta.has("name") && meta.get("name").isJsonPrimitive() ? meta.get("name").getAsString() : stem;
						String model = null;
						if (meta != null && meta.has("slim") && meta.get("slim").isJsonPrimitive()) {
							model = meta.get("slim").getAsBoolean() ? "slim" : "wide";
						} else if (meta != null && meta.has("model") && meta.get("model").isJsonPrimitive()) {
							model = "slim".equalsIgnoreCase(meta.get("model").getAsString()) ? "slim" : "wide";
						}
						raw.add(new Raw(name, model, Files.readAllBytes(p)));
					} catch (IOException ignored) {
					}
				}
				return java.nio.file.FileVisitResult.CONTINUE;
			}

			@Override
			public java.nio.file.FileVisitResult visitFileFailed(Path p, IOException e) {
				return java.nio.file.FileVisitResult.CONTINUE;
			}
		});
	}

	/** Prism's skin index: every object with an "id" is remembered, so "id.png" can be named. Lenient about layout. */
	private static void indexById(JsonElement e, java.util.Map<String, JsonObject> out) {
		if (e.isJsonObject()) {
			JsonObject o = e.getAsJsonObject();
			if (o.has("id") && o.get("id").isJsonPrimitive()) {
				out.put(o.get("id").getAsString(), o);
			}
			o.entrySet().forEach(en -> indexById(en.getValue(), out));
		} else if (e.isJsonArray()) {
			e.getAsJsonArray().forEach(x -> indexById(x, out));
		}
	}

	/** SkinShuffle presets: every https link with the nearest name and arm model, as {name, url, model}. */
	private static void collectLinks(JsonElement e, String nameHint, List<String[]> out) {
		if (e.isJsonObject()) {
			JsonObject o = e.getAsJsonObject();
			String name = o.has("name") && o.get("name").isJsonPrimitive() ? o.get("name").getAsString() : nameHint;
			String model = null;
			for (String key : new String[] { "model", "skin_model", "variant" }) {
				if (o.has(key) && o.get(key).isJsonPrimitive()) {
					model = "slim".equalsIgnoreCase(o.get(key).getAsString()) ? "slim" : "wide";
				}
			}
			for (var entry : o.entrySet()) {
				JsonElement v = entry.getValue();
				if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString() && v.getAsString().startsWith("https://")
						&& (entry.getKey().equalsIgnoreCase("url") || entry.getKey().toLowerCase(Locale.ROOT).contains("skin"))) {
					out.add(new String[] { name, v.getAsString(), model });
				} else {
					collectLinks(v, name, out);
				}
			}
		} else if (e.isJsonArray()) {
			e.getAsJsonArray().forEach(x -> collectLinks(x, nameHint, out));
		}
	}

	/** Usual data folders of an app on this system. */
	private static List<Path> appDirs(String app) {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		String home = System.getProperty("user.home", ".");
		String appData = System.getenv("APPDATA");
		boolean win = os.contains("win");
		boolean mac = os.contains("mac");
		Path roaming = Path.of(appData != null ? appData : home);
		Path support = Path.of(home, "Library", "Application Support");
		Path share = Path.of(home, ".local", "share");
		return switch (app) {
			case "prism" -> win ? List.of(roaming.resolve("PrismLauncher"))
					: mac ? List.of(support.resolve("PrismLauncher"))
					: List.of(share.resolve("PrismLauncher"), Path.of(home, ".var", "app", "org.prismlauncher.PrismLauncher", "data", "PrismLauncher"));
			case "modrinth" -> win ? List.of(roaming.resolve("ModrinthApp"))
					: mac ? List.of(support.resolve("com.modrinth.theseus"))
					: List.of(share.resolve("ModrinthApp"), share.resolve("com.modrinth.theseus"));
			case "skinshuffle" -> List.of(dev.skinset.core.Platform.configDir().resolve("skinshuffle"),
					launcherDir().resolve("config").resolve("skinshuffle"));
			default -> List.of();
		};
	}

	private record Raw(String name, String model, byte[] png) {
	}

	@FunctionalInterface
	private interface Scanner {
		List<Raw> run() throws Exception;
	}

	private void scan(Scanner scanner) {
		if (busy) {
			return;
		}
		busy = true;
		status = Component.translatable("skinset.apps.searching");
		dev.skinset.core.Net.supply(() -> {
			try {
				Set<String> have = PresetStore.get().hashes();
				List<Found> out = new ArrayList<>();
				Set<String> seen = new java.util.HashSet<>(have);
				for (Raw r : scanner.run()) {
					if (out.size() >= MAX_FOUND) {
						break;
					}
					try {
						SkinImages.Normalized n = SkinImages.normalize(r.png());
						String hash = PresetStore.hash(n.png());
						boolean dup = !seen.add(hash);
						out.add(new Found(r.name(), r.model() != null ? r.model() : n.slimGuess() ? "slim" : "wide", n.png(), dup));
					} catch (SkinException ignored) {
						// Not a usable skin (wrong size, not an image): skipped.
					}
				}
				return out;
			} catch (SkinException e) {
				throw new java.util.concurrent.CompletionException(e);
			} catch (Exception e) {
				throw new java.util.concurrent.CompletionException(new SkinException("skinset.error.io", e));
			}
		}).whenComplete((list, error) -> minecraft.execute(() -> {
			busy = false;
			if (error != null) {
				Throwable cause = error.getCause() != null ? error.getCause() : error;
				status = Component.translatable(cause instanceof SkinException s ? s.key() : "skinset.error.io").withStyle(ChatFormatting.RED);
				return;
			}
			releaseTextures();
			found.clear();
			// New first, duplicates after, so the interesting ones are on top.
			list.stream().filter(f -> !f.duplicate).forEach(found::add);
			list.stream().filter(f -> f.duplicate).forEach(found::add);
			long dups = found.stream().filter(f -> f.duplicate).count();
			status = found.isEmpty() ? Component.translatable("skinset.apps.none").withStyle(ChatFormatting.RED)
					: Component.translatable("skinset.apps.found", found.size() - dups, dups);
		}));
	}

	private static Path launcherDir() {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		String home = System.getProperty("user.home", ".");
		if (os.contains("win")) {
			String appData = System.getenv("APPDATA");
			return Path.of(appData != null ? appData : home, ".minecraft");
		}
		if (os.contains("mac")) {
			return Path.of(home, "Library", "Application Support", "minecraft");
		}
		return Path.of(home, ".minecraft");
	}

	/** Lenient: finds every embedded base64 PNG in the launcher's JSON, whatever the exact layout, with its name and arm model. */
	private static void collect(JsonElement e, String nameHint, List<Raw> out) {
		if (e.isJsonObject()) {
			JsonObject o = e.getAsJsonObject();
			String name = o.has("name") && o.get("name").isJsonPrimitive() ? o.get("name").getAsString() : nameHint;
			String model = null;
			if (o.has("slim") && o.get("slim").isJsonPrimitive()) {
				model = o.get("slim").getAsBoolean() ? "slim" : "wide";
			} else if (o.has("model") && o.get("model").isJsonPrimitive()) {
				model = "slim".equalsIgnoreCase(o.get("model").getAsString()) ? "slim" : "wide";
			}
			for (var entry : o.entrySet()) {
				JsonElement v = entry.getValue();
				if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString() && looksLikePng(v.getAsString())) {
					String b64 = v.getAsString();
					int comma = b64.indexOf(',');
					try {
						byte[] data = Base64.getMimeDecoder().decode(comma >= 0 ? b64.substring(comma + 1) : b64);
						out.add(new Raw(name != null ? name : entry.getKey(), model, data));
					} catch (IllegalArgumentException ignored) {
					}
				} else {
					collect(v, entry.getKey().length() > 24 ? name : entry.getKey(), out);
				}
			}
		} else if (e.isJsonArray()) {
			e.getAsJsonArray().forEach(x -> collect(x, nameHint, out));
		}
	}

	private static boolean looksLikePng(String s) {
		return s.startsWith("data:image/png;base64,") || (s.length() > 200 && s.startsWith("iVBOR"));
	}

	// ---- importing ----

	private void importSelected() {
		List<SkinSources.Fetched> chosen = new ArrayList<>();
		for (Found f : found) {
			if (f.selected) {
				chosen.add(new SkinSources.Fetched(f.name, f.model, f.png));
			}
		}
		if (chosen.isEmpty()) {
			return;
		}
		// Same last stop as everywhere else: rename, arm model, drop some, then import.
		minecraft.setScreenAndShow(new ImportReviewScreen(this, parent, chosen, importer));
	}

	private Identifier textureOf(Found f) {
		if (f.tex == null) {
			try (var image = com.mojang.blaze3d.platform.NativeImage.read(new ByteArrayInputStream(f.png))) {
				Identifier id = Identifier.fromNamespaceAndPath("skinset", "import/" + System.nanoTime());
				var copy = new com.mojang.blaze3d.platform.NativeImage(image.getWidth(), image.getHeight(), false);
				copy.copyFrom(image);
				minecraft.getTextureManager().register(id, new DynamicTexture(() -> id.toString(), copy));
				f.tex = id;
			} catch (Exception e) {
				return null;
			}
		}
		return f.tex;
	}

	private final class Grid extends CardGrid {
		private final CardFigure figure = new CardFigure();

		Grid(Font font) {
			super(font);
		}

		@Override
		int cardCount() {
			return found.size();
		}

		@Override
		void clicked(int index) {
			Found f = found.get(index);
			f.selected = !f.selected;
		}

		@Override
		void drawCard(GuiGraphicsExtractor g, int index, int x, int y, int w, int h, boolean hover) {
			Found f = found.get(index);
			Identifier tex = textureOf(f);
			if (tex != null) {
				figure.draw(g, tex, "slim".equals(f.model), x, w, y + 6, y + h - 28, hover);
			}
			g.text(font, f.selected ? "[x]" : "[ ]", x + 5, y + 5, f.selected ? Ui.accent() : MUTED);
			g.centeredText(font, fit(f.name, w - 8), x + w / 2, y + h - 24, f.selected ? ACCENT : MUTED);
			g.centeredText(font, Component.translatable(f.duplicate ? "skinset.apps.have" : "skinset.apps.new"),
					x + w / 2, y + h - 13, f.duplicate ? MUTED : Ui.accent());
		}
	}
}
