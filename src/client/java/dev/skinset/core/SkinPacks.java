package dev.skinset.core;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Skin packs: a set of looks as an ordinary resource pack (zip) in the NCL Skins layout, which SkinSet and NCL Skins
 * both read: {@code assets/<pack>/textures/entity/player/{wide,slim}/<skin>.png} plus {@code nclskins.*} language keys
 * for the names. A friend drops the zip in the resourcepacks folder, or onto the SkinSet window to add the skins to
 * their library.
 */
public final class SkinPacks {
	private static final Pattern SKIN = Pattern.compile("assets/([a-z0-9_\\-]+)/textures/entity/player/(wide|slim)/([a-z0-9_\\-]+)\\.png");
	private static final Pattern LANG = Pattern.compile("assets/[^/]+/lang/([a-z_]+)\\.json");
	private static final Gson GSON = new Gson();
	private static final int MAX_SKINS = 2000;
	private static final int MAX_LANG_FILES = 32;
	private static final int MAX_LANG_BYTES = 4 * 1024 * 1024;

	private SkinPacks() {
	}

	/** Where finished packs are written (next to the libraries): share the files from here. */
	public static Path folder(PresetStore store) {
		return store.folder().getParent().getParent().resolve("skinpacks");
	}

	/**
	 * Writes {@code looks} as the pack {@code name}; returns the zip. A pack of the same name is replaced. Each skin keeps
	 * its folder (inside {@code root} when the pack is made from a folder), so nested folders come back on import.
	 */
	public static Path export(PresetStore store, String name, List<SkinPreset> looks, String root) throws IOException {
		if (looks.isEmpty()) {
			throw new IOException("no skins");
		}
		String pack = slug(name, "skinpack");
		Path dir = folder(store);
		Files.createDirectories(dir);
		Path zip = dir.resolve(pack + ".zip");
		Map<String, String> names = new LinkedHashMap<>();
		Set<String> used = new HashSet<>();
		JsonObject lang = new JsonObject();
		lang.addProperty("nclskins." + pack + ".name", name);
		Path tmp = Files.createTempFile(dir, pack, ".tmp"); // a failed export never leaves a half-written pack in place of the old one
		try {
			try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(tmp))) {
				put(out, "pack.mcmeta", ("{\"pack\":{\"description\":" + GSON.toJson(name + " (SkinSet)") + ",\"min_format\":"
						+ SharedConstants.RESOURCE_PACK_FORMAT_MAJOR + ",\"max_format\":999}}").getBytes(StandardCharsets.UTF_8));
				for (SkinPreset p : looks) {
					String id = slug(p.name, "skin");
					String unique = id;
					for (int n = 2; !used.add(unique); n++) {
						unique = id + "-" + n;
					}
					names.put(unique, p.name);
					lang.addProperty("nclskins." + pack + ".skin." + unique + ".name", p.name);
					String rel = relativeFolder(p.folder, root);
					if (rel != null) {
						lang.addProperty("skinset." + pack + ".skin." + unique + ".folder", rel);
					}
					put(out, "assets/" + pack + "/textures/entity/player/" + (p.slim() ? "slim" : "wide") + "/" + unique + ".png", store.read(p));
				}
				byte[] json = GSON.toJson(lang).getBytes(StandardCharsets.UTF_8);
				put(out, "assets/" + pack + "/lang/en_us.json", json);
				put(out, "assets/" + pack + "/lang/ru_ru.json", json);
			}
			try {
				Files.move(tmp, zip, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			} catch (java.nio.file.AtomicMoveNotSupportedException e) {
				Files.move(tmp, zip, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(tmp);
		}
		return zip;
	}

	/** Result of {@link #importPack}: the skins added and the folder they went to (null when there were none). */
	public record Imported(int added, String folder) {
	}

	/** A pack zip already read and checked: {@code subs} holds, for each skin, its folder inside the pack's folder. */
	public record Pack(String folder, List<PresetStore.Incoming> skins, List<String> subs) {
	}

	/** Adds every skin of a pack zip to the library, in a folder named after the pack. Null: not a skin pack. */
	public static Imported importPack(PresetStore store, Path zipPath) throws IOException {
		Pack pack = read(zipPath);
		if (pack == null) {
			return null;
		}
		try {
			return add(store, pack);
		} catch (SkinException e) {
			throw new IOException(e);
		}
	}

	/** Reads and checks a pack zip, which may come from anyone, so every part of it is limited. Null: not a skin pack. Call off the render thread. */
	public static Pack read(Path zipPath) throws IOException {
		try (ZipFile zip = new ZipFile(zipPath.toFile())) {
			Map<String, String> lang = new LinkedHashMap<>();
			// English first, then the others only fill gaps: the names do not depend on the game's language.
			List<ZipEntry> langs = new ArrayList<>();
			zip.stream().forEach(e -> {
				if (LANG.matcher(e.getName()).matches()) {
					langs.add(e);
				}
			});
			langs.sort(java.util.Comparator.comparing(e -> e.getName().endsWith("/en_us.json") ? 0 : 1));
			for (ZipEntry e : langs.subList(0, Math.min(langs.size(), MAX_LANG_FILES))) {
				try (InputStream in = zip.getInputStream(e)) {
					JsonObject o = JsonParser.parseString(new String(in.readNBytes(MAX_LANG_BYTES), StandardCharsets.UTF_8)).getAsJsonObject();
					o.entrySet().forEach(kv -> lang.putIfAbsent(kv.getKey(), kv.getValue().getAsString()));
				} catch (RuntimeException ex) {
					// A broken language file only costs the nicer names.
				}
			}
			List<PresetStore.Incoming> skins = new ArrayList<>();
			List<String> subs = new ArrayList<>();
			String collection = null;
			var entries = zip.stream().sorted(java.util.Comparator.comparing(ZipEntry::getName)).toList();
			for (ZipEntry e : entries) {
				Matcher m = SKIN.matcher(e.getName());
				if (!m.matches() || skins.size() >= MAX_SKINS) {
					continue;
				}
				String label = lang.getOrDefault("nclskins." + m.group(1) + ".skin." + m.group(3) + ".name", pretty(m.group(3)));
				try (InputStream in = zip.getInputStream(e)) {
					skins.add(new PresetStore.Incoming(label, m.group(2), SkinImages.normalize(in.readNBytes(SkinImages.MAX_BYTES + 1))));
					subs.add(lang.getOrDefault("skinset." + m.group(1) + ".skin." + m.group(3) + ".folder", ""));
					collection = collection == null ? m.group(1) : collection;
				} catch (SkinException ex) {
					// This skin is skipped, the others come in.
				}
			}
			if (skins.isEmpty()) {
				return null;
			}
			return new Pack(lang.getOrDefault("nclskins." + collection + ".name", pretty(collection)), skins, subs);
		}
	}

	/** Puts a pack that was read into the library. Call on the render thread. */
	public static Imported add(PresetStore store, Pack pack) throws SkinException {
		List<SkinPreset> made = store.addAll(pack.skins());
		Map<String, List<SkinPreset>> bySub = new LinkedHashMap<>(); // folder inside the pack's folder -> its skins
		for (int i = 0; i < made.size(); i++) {
			bySub.computeIfAbsent(pack.subs().get(i), k -> new ArrayList<>()).add(made.get(i));
		}
		for (Map.Entry<String, List<SkinPreset>> group : bySub.entrySet()) {
			store.move(group.getValue(), group.getKey().isEmpty() ? pack.folder() : pack.folder() + "/" + group.getKey());
		}
		return new Imported(made.size(), pack.folder());
	}

	/** {@code folder} as seen from {@code root}: "" for the root itself, "Inner/Deeper" below it; null for no folder. */
	private static String relativeFolder(String folder, String root) {
		if (folder == null) {
			return null;
		}
		if (root == null) {
			return folder;
		}
		if (!PresetStore.within(folder, root)) {
			return null;
		}
		return folder.length() == root.length() ? "" : folder.substring(root.length() + 1);
	}

	private static void put(ZipOutputStream out, String path, byte[] data) throws IOException {
		out.putNextEntry(new ZipEntry(path));
		out.write(data);
		out.closeEntry();
	}

	private static final String CYR_FROM = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя";
	private static final String[] CYR_TO = { "a", "b", "v", "g", "d", "e", "e", "zh", "z", "i", "y", "k", "l", "m", "n", "o", "p", "r", "s",
			"t", "u", "f", "h", "c", "ch", "sh", "sch", "", "y", "", "e", "yu", "ya" };

	/** An id for the pack format: lowercase letters, digits, hyphens; Russian letters are transliterated. */
	static String slug(String name, String fallback) {
		StringBuilder out = new StringBuilder();
		for (char c : name.toLowerCase(Locale.ROOT).toCharArray()) {
			int cyr = CYR_FROM.indexOf(c);
			if (cyr >= 0) {
				out.append(CYR_TO[cyr]);
			} else if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
				out.append(c);
			} else if (out.length() > 0 && out.charAt(out.length() - 1) != '-') {
				out.append('-');
			}
		}
		String s = out.toString().replaceAll("^-+|-+$", "");
		return s.isEmpty() ? fallback : s;
	}

	private static String pretty(String id) {
		StringBuilder out = new StringBuilder();
		for (String word : id.split("[_\\-]+")) {
			if (!word.isEmpty()) {
				out.append(out.length() == 0 ? "" : " ").append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1));
			}
		}
		return out.toString();
	}
}
