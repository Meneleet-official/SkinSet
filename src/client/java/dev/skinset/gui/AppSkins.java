package dev.skinset.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinImages;
import dev.skinset.core.SkinSources;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Finds skins kept by other apps: the Minecraft Launcher's custom skins, Prism Launcher, SkinShuffle, or any folder of
 * skin PNGs (covers SimpleSkinSwapper / Skin Swapper, Quick Skin and exported libraries). Blocking: run off the render
 * thread, and only when the player asked for it (SkinShuffle presets may hold links, which are then downloaded).
 * Only regular files up to {@link SkinImages#MAX_BYTES} are read.
 */
final class AppSkins {
	private static final int MAX_FOUND = 300;

	/** What a scan found: new skins first, then those already in the library ({@code have}, by identity). */
	record Found(List<SkinSources.Fetched> skins, Set<SkinSources.Fetched> have) {
		int fresh() {
			return skins.size() - have.size();
		}
	}

	private record Raw(String name, String model, byte[] png) {
	}

	@FunctionalInterface
	private interface Scanner {
		List<Raw> run() throws Exception;
	}

	private AppSkins() {
	}

	/** A known app: "launcher", "prism" or "skinshuffle". */
	static Found scanApp(String app) throws SkinException {
		return app.equals("launcher") ? found(AppSkins::launcher) : found(() -> app(app));
	}

	/** Every skin PNG in a folder and a few levels below it. */
	static Found scanFolder(Path dir) throws SkinException {
		return found(() -> {
			if (!Files.isDirectory(dir)) {
				throw new SkinException("skinset.apps.no_folder");
			}
			List<Raw> raw = new ArrayList<>();
			walkPngs(dir, 3, raw, java.util.Map.of());
			return raw;
		});
	}

	private static Found found(Scanner scanner) throws SkinException {
		try {
			Set<String> seen = new java.util.HashSet<>(PresetStore.get().hashes());
			List<SkinSources.Fetched> fresh = new ArrayList<>();
			List<SkinSources.Fetched> dups = new ArrayList<>();
			for (Raw r : scanner.run()) {
				if (fresh.size() + dups.size() >= MAX_FOUND) {
					break;
				}
				try {
					SkinImages.Normalized n = SkinImages.normalize(r.png());
					SkinSources.Fetched f = new SkinSources.Fetched(r.name(), r.model() != null ? r.model() : n.slimGuess() ? "slim" : "wide", n.png());
					(seen.add(PresetStore.hash(n.png())) ? fresh : dups).add(f);
				} catch (SkinException ignored) {
					// Not a usable skin (wrong size, not an image): skipped.
				}
			}
			if (fresh.isEmpty() && dups.isEmpty()) {
				throw new SkinException("skinset.apps.none");
			}
			List<SkinSources.Fetched> all = new ArrayList<>(fresh);
			all.addAll(dups);
			Set<SkinSources.Fetched> have = Collections.newSetFromMap(new IdentityHashMap<>());
			have.addAll(dups);
			return new Found(all, have);
		} catch (SkinException e) {
			throw e;
		} catch (Exception e) {
			throw new SkinException("skinset.error.io", e);
		}
	}

	private static List<Raw> launcher() throws Exception {
		Path dir = launcherDir();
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
	}

	/** Where an app keeps skins differs per system, so each is tried in its usual places. */
	private static List<Raw> app(String app) throws Exception {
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
					if (Files.isRegularFile(indexFile) && Files.size(indexFile) <= 4L * SkinImages.MAX_BYTES) {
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
}
