package dev.skinset.core;

import com.google.gson.Gson;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * The whole library in one zip, to keep or to carry to another computer: {@code skinset-library.json} plus
 * {@code skins/<id>.png} and {@code capes/<id>.png}. Only what is named here goes in: no folder is ever walked, so keys,
 * settings and account state cannot end up in a backup, and neither can the paths of followed files.
 *
 * <p>Nothing here calls a static method of {@link PresetStore} or {@link CapeStore}: that would build the stores, and
 * this class also works without a running game.
 */
public final class LibraryBackup {
	public static final String MANIFEST = "skinset-library.json";
	private static final int FORMAT = 1;
	private static final int MAX_CAPE_BYTES = 4 * 1024 * 1024;
	private static final int MAX_NAME = 128;
	private static final Pattern ENTRY = Pattern.compile("^(skinset-library\\.json|skins/[A-Za-z0-9-]{1,64}\\.png|capes/[A-Za-z0-9-]{1,64}\\.png)$");
	private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,64}");
	private static final Pattern CAPE_REF = Pattern.compile("[a-z]+:[A-Za-z0-9_.\\-]{1,64}");
	/** The serialized names of the game's player model parts. */
	private static final Set<String> LAYERS = Set.of("cape", "jacket", "left_sleeve", "right_sleeve", "left_pants_leg", "right_pants_leg", "hat");
	private static final Gson GSON = new Gson();

	private LibraryBackup() {
	}

	/** What a backup may hold at most. A backup may come from anyone, and one that is read is held in memory whole. */
	record Limits(int entries, int looks, int capes, int folders, int manifestBytes, long totalBytes) {
		static final Limits NORMAL = new Limits(6000, 5000, 500, 5000, 8 * 1024 * 1024, 128L * 1024 * 1024);
	}

	/** Why a backup cannot be read or written. */
	public enum Problem {
		/** Not a SkinSet backup, from a newer format, or damaged. */
		BAD,
		/** More or bigger than a backup may be. */
		TOO_BIG
	}

	public static final class BackupException extends IOException {
		private final Problem problem;

		BackupException(Problem problem, String message) {
			super(message);
			this.problem = problem;
		}

		BackupException(Problem problem, String message, Throwable cause) {
			super(message, cause);
			this.problem = problem;
		}

		public Problem problem() {
			return problem;
		}
	}

	/** A look as the manifest keeps it. */
	public record Look(String id, String name, String model, String cape, List<String> layersOn, List<String> tags, String folder,
			boolean favorite, String sha256) {
	}

	/** A cape as the manifest keeps it. */
	public record Cape(String id, String name, String sha256) {
	}

	private record Manifest(int format, List<Look> looks, List<String> folders, Map<String, List<String>> order, List<Cape> capes) {
	}

	// ---- Writing ----

	/** Gives the bytes of one picture; called off the render thread. */
	@FunctionalInterface
	public interface Source {
		byte[] read() throws IOException;
	}

	/** A look to be written; {@code look.sha256()} is ignored and worked out from the picture. */
	public record OutLook(Look look, Source png) {
	}

	public record OutCape(String id, String name, Source png) {
	}

	/** The library at one moment, copied so that a background thread can write it. */
	public record Snapshot(List<OutLook> looks, List<String> folders, Map<String, List<String>> order, List<OutCape> capes) {
	}

	/** What went into a backup; {@code skipped} counts looks and capes whose picture could not be read or is too big. */
	public record Written(Path file, int looks, int capes, int skipped) {
	}

	/** Copies the library. Call on the render thread. */
	public static Snapshot snapshot(PresetStore store, CapeStore capeStore) {
		List<OutLook> looks = new ArrayList<>();
		for (SkinPreset p : store.all()) {
			Path file = store.fileOf(p);
			looks.add(new OutLook(new Look(p.id, p.name, p.model, p.cape, copy(p.layersOn), copy(p.tags), p.folder, p.favorite, null),
					() -> Files.readAllBytes(file)));
		}
		List<String> folders = new ArrayList<>(store.folders());
		Map<String, List<String>> order = new LinkedHashMap<>();
		order.put("", new ArrayList<>(store.levelKeys(null)));
		for (String f : folders) {
			order.put(f, new ArrayList<>(store.levelKeys(f)));
		}
		List<OutCape> capes = new ArrayList<>();
		for (CapeStore.LocalCape c : capeStore.all()) {
			CapeStore.LocalCape mine = new CapeStore.LocalCape();
			mine.id = c.id;
			capes.add(new OutCape(c.id, c.name, () -> capeStore.read(mine)));
		}
		return new Snapshot(looks, folders, order, capes);
	}

	private static List<String> copy(List<String> list) {
		return list == null ? null : new ArrayList<>(list);
	}

	/** Writes the backup; a file of that name is replaced only by a finished one. Call off the render thread. */
	public static Written write(Snapshot snapshot, Path target) throws IOException {
		Limits limits = Limits.NORMAL;
		if (snapshot.looks().size() > limits.looks() || snapshot.capes().size() > limits.capes()
				|| snapshot.folders().size() > limits.folders()) {
			throw new BackupException(Problem.TOO_BIG, "too many looks, capes or folders for one backup");
		}
		Path file = target.toAbsolutePath();
		Files.createDirectories(file.getParent());
		Path tmp = Files.createTempFile(file.getParent(), "skinset-backup", ".tmp");
		try {
			List<Look> looks = new ArrayList<>();
			List<Cape> capes = new ArrayList<>();
			int skipped = 0;
			long total = 0;
			try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(tmp))) {
				Set<String> names = new HashSet<>();
				for (OutCape c : snapshot.capes()) {
					String name = "capes/" + c.id() + ".png";
					byte[] png = readable(c.id(), name, c.png(), MAX_CAPE_BYTES, names);
					if (png == null) {
						skipped++;
						continue;
					}
					total += png.length;
					put(out, name, png);
					capes.add(new Cape(c.id(), c.name(), hash(png)));
				}
				for (OutLook o : snapshot.looks()) {
					Look l = o.look();
					String name = "skins/" + l.id() + ".png";
					byte[] png = readable(l.id(), name, o.png(), SkinImages.MAX_BYTES, names);
					if (png == null) {
						skipped++;
						continue;
					}
					total += png.length;
					put(out, name, png);
					looks.add(new Look(l.id(), l.name(), l.model(), l.cape(), l.layersOn(), l.tags(), l.folder(), l.favorite(), hash(png)));
				}
				// Last, so that it names only the pictures that made it in.
				byte[] manifest = GSON.toJson(new Manifest(FORMAT, looks, snapshot.folders(), snapshot.order(), capes))
						.getBytes(StandardCharsets.UTF_8);
				if (manifest.length > limits.manifestBytes() || total + manifest.length > limits.totalBytes()) {
					throw new BackupException(Problem.TOO_BIG, "the library is too big for one backup");
				}
				put(out, MANIFEST, manifest);
			}
			SafeFiles.moveInto(tmp, file);
			return new Written(file, looks.size(), capes.size(), skipped);
		} finally {
			Files.deleteIfExists(tmp);
		}
	}

	/** The picture to put into a backup, or null when it must be left out. */
	private static byte[] readable(String id, String name, Source source, int max, Set<String> names) {
		if (id == null || !ID.matcher(id).matches() || names.contains(name)) {
			return null;
		}
		try {
			byte[] png = source.read();
			if (png.length > max) {
				return null;
			}
			names.add(name);
			return png;
		} catch (IOException e) {
			Log.LOG.warn("Could not read {} for the backup", name, e);
			return null;
		}
	}

	private static void put(ZipOutputStream out, String path, byte[] data) throws IOException {
		out.putNextEntry(new ZipEntry(path));
		out.write(data);
		out.closeEntry();
	}

	// ---- Reading ----

	/**
	 * A look in a backup, checked: {@code look} holds cleaned values ({@code model} may be null: from the pixels; the cape
	 * still names the backup's id). {@code hash} is that of the normalized picture; {@code duplicate}: the library already
	 * had it when the backup was read.
	 */
	public record PlanLook(Look look, SkinImages.Normalized skin, String hash, boolean duplicate) {
	}

	/** A cape in a backup; {@code existingId} is the library's cape with the same picture, or null. */
	public record PlanCape(String id, String name, byte[] png, String hash, String existingId) {
	}

	/**
	 * A backup read and checked. {@code folders} lists every folder, each after the one around it; {@code order} keeps the
	 * keys ("s:look id", "f:path") of each folder; {@code skipped} counts looks and capes that are unusable.
	 */
	public record Plan(List<PlanLook> looks, List<PlanCape> capes, List<String> folders, Map<String, List<String>> order, int skipped) {
		public int newLooks() {
			return looks.size() - duplicates();
		}

		public int duplicates() {
			return (int) looks.stream().filter(PlanLook::duplicate).count();
		}

		public int newCapes() {
			return (int) capes.stream().filter(c -> c.existingId() == null).map(PlanCape::hash).distinct().count();
		}
	}

	/** Does this zip look like a library backup? Reads only the zip's table of contents. */
	public static boolean isBackup(Path zip) {
		try (ZipFile file = new ZipFile(zip.toFile())) {
			return file.getEntry(MANIFEST) != null;
		} catch (IOException | RuntimeException e) {
			return false;
		}
	}

	/**
	 * Reads and checks a backup, which may come from anyone. Nothing is written, and the names in the zip never become
	 * paths. Call off the render thread.
	 *
	 * @param haveHashes   the hashes of the library's skins
	 * @param capeHashToId the library's capes by the hash of their stored picture
	 * @throws BackupException when the file is no good backup or is too big
	 */
	public static Plan read(Path zip, Set<String> haveHashes, Map<String, String> capeHashToId) throws IOException {
		return read(zip, haveHashes, capeHashToId, Limits.NORMAL);
	}

	static Plan read(Path zip, Set<String> haveHashes, Map<String, String> capeHashToId, Limits limits) throws IOException {
		try (ZipFile file = new ZipFile(zip.toFile())) {
			if (file.size() > limits.entries()) {
				throw new BackupException(Problem.TOO_BIG, "too many entries");
			}
			Map<String, ZipEntry> entries = new LinkedHashMap<>();
			for (ZipEntry e : Collections.list(file.entries())) {
				if (ENTRY.matcher(e.getName()).matches() && entries.put(e.getName(), e) != null) {
					throw new BackupException(Problem.BAD, "an entry is there twice");
				}
			}
			ZipEntry head = entries.get(MANIFEST);
			if (head == null) {
				throw new BackupException(Problem.BAD, "no " + MANIFEST);
			}
			long[] total = new long[1];
			Manifest m = parse(readEntry(file, head, limits.manifestBytes(), total, limits));
			if (size(m.looks()) > limits.looks() || size(m.capes()) > limits.capes() || size(m.folders()) > limits.folders()) {
				throw new BackupException(Problem.TOO_BIG, "too many looks, capes or folders");
			}
			int skipped = 0;

			List<PlanCape> capes = new ArrayList<>();
			Set<String> capeIds = new HashSet<>();
			for (Cape c : orEmpty(m.capes())) {
				ZipEntry e = c == null || c.id() == null || !ID.matcher(c.id()).matches() ? null : entries.get("capes/" + c.id() + ".png");
				if (e == null || !capeIds.add(c.id())) {
					skipped++;
					continue;
				}
				byte[] png = readEntry(file, e, MAX_CAPE_BYTES, total, limits);
				String hash = hash(png);
				if (c.sha256() != null && !c.sha256().equalsIgnoreCase(hash) || !capeSized(png)) {
					skipped++;
					continue;
				}
				capes.add(new PlanCape(c.id(), cleanName(c.name(), "Cape"), png, hash, capeHashToId.get(hash)));
			}

			TreeSet<String> folders = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			for (String f : orEmpty(m.folders())) {
				addFolder(folders, LibraryPaths.cleanPath(f), limits);
			}
			List<PlanLook> looks = new ArrayList<>();
			Set<String> lookIds = new HashSet<>();
			for (Look l : orEmpty(m.looks())) {
				ZipEntry e = l == null || l.id() == null || !ID.matcher(l.id()).matches() ? null : entries.get("skins/" + l.id() + ".png");
				if (e == null || !lookIds.add(l.id())) {
					skipped++;
					continue;
				}
				byte[] png = readEntry(file, e, SkinImages.MAX_BYTES, total, limits);
				if (l.sha256() != null && !l.sha256().equalsIgnoreCase(hash(png))) {
					skipped++;
					continue;
				}
				SkinImages.Normalized skin;
				try {
					skin = SkinImages.normalize(png); // checks the picture's size before decoding it
				} catch (SkinException ex) {
					skipped++;
					continue;
				}
				String folder = LibraryPaths.cleanPath(l.folder());
				addFolder(folders, folder, limits);
				String hash = hash(skin.png());
				looks.add(new PlanLook(clean(l, folder), skin, hash, haveHashes.contains(hash)));
			}

			List<String> parentsFirst = new ArrayList<>(folders);
			parentsFirst.sort(Comparator.comparingLong(f -> f.chars().filter(ch -> ch == '/').count()));
			return new Plan(Collections.unmodifiableList(looks), Collections.unmodifiableList(capes),
					Collections.unmodifiableList(parentsFirst), cleanOrder(m.order(), folders), skipped);
		} catch (BackupException e) {
			throw e;
		} catch (ZipException | java.io.EOFException e) {
			throw new BackupException(Problem.BAD, "damaged zip", e);
		} catch (IllegalArgumentException e) {
			throw new BackupException(Problem.BAD, "damaged zip", e); // an entry name that is not text
		}
	}

	private static byte[] readEntry(ZipFile zip, ZipEntry entry, int max, long[] total, Limits limits) throws IOException {
		byte[] data;
		try (InputStream in = zip.getInputStream(entry)) {
			data = in.readNBytes(max + 1);
		}
		if (data.length > max) {
			throw new BackupException(Problem.TOO_BIG, "an entry is too big");
		}
		total[0] += data.length; // what really came out, not what the zip claims
		if (total[0] > limits.totalBytes()) {
			throw new BackupException(Problem.TOO_BIG, "too much data");
		}
		return data;
	}

	private static Manifest parse(byte[] json) throws BackupException {
		Manifest m;
		try {
			m = GSON.fromJson(new String(json, StandardCharsets.UTF_8), Manifest.class);
		} catch (RuntimeException | StackOverflowError e) {
			throw new BackupException(Problem.BAD, "the list of looks cannot be read", e);
		}
		if (m == null || m.format() != FORMAT) {
			throw new BackupException(Problem.BAD, "unknown format");
		}
		return m;
	}

	private static int size(List<?> list) {
		return list == null ? 0 : list.size();
	}

	private static <T> List<T> orEmpty(List<T> list) {
		return list == null ? List.of() : list;
	}

	/** Adds a cleaned path and every folder around it. */
	private static void addFolder(Set<String> folders, String path, Limits limits) throws BackupException {
		for (String at = path; at != null; at = LibraryPaths.parentOf(at)) {
			folders.add(at);
		}
		if (folders.size() > limits.folders()) {
			throw new BackupException(Problem.TOO_BIG, "too many folders");
		}
	}

	private static Look clean(Look l, String folder) {
		String model = "wide".equals(l.model()) || "slim".equals(l.model()) ? l.model() : null;
		List<String> layers = null;
		if (l.layersOn() != null) {
			layers = l.layersOn().stream().filter(n -> n != null && LAYERS.contains(n)).distinct().toList();
			layers = new ArrayList<>(layers);
		}
		return new Look(l.id(), cleanName(l.name(), "Skin"), model, cleanCape(l.cape()), layers, unionTags(null, l.tags()), folder,
				l.favorite(), l.sha256());
	}

	private static String cleanName(String name, String fallback) {
		if (name == null) {
			return fallback;
		}
		String n = LibraryPaths.stripFormat(name).replaceAll("\\p{Cntrl}", " ").strip();
		if (n.length() > MAX_NAME) {
			n = n.substring(0, MAX_NAME);
		}
		return n.isEmpty() ? fallback : n;
	}

	private static String cleanCape(String ref) {
		if (ref == null || SkinPreset.NO_CAPE.equals(ref) || CAPE_REF.matcher(ref).matches()) {
			return ref;
		}
		// A resource pack's cape is named by the pack: any text, but only ever looked up among the installed packs.
		return ref.startsWith("pack:") && ref.length() <= 256 && ref.chars().noneMatch(Character::isISOControl) ? ref : null;
	}

	/** The saved order with cleaned paths, for the folders the backup has. */
	private static Map<String, List<String>> cleanOrder(Map<String, List<String>> order, TreeSet<String> folders) {
		Map<String, List<String>> out = new LinkedHashMap<>();
		if (order == null) {
			return out;
		}
		order.forEach((parent, keys) -> {
			String path = parent == null || parent.isEmpty() ? "" : LibraryPaths.cleanPath(parent);
			if (keys == null || path == null || !path.isEmpty() && !folders.contains(path)) {
				return;
			}
			LinkedHashSet<String> kept = new LinkedHashSet<>();
			for (String key : keys) {
				if (key == null) {
					continue;
				}
				if (key.startsWith("s:") && ID.matcher(key.substring(2)).matches()) {
					kept.add(key);
				} else if (key.startsWith("f:")) {
					String f = LibraryPaths.cleanPath(key.substring(2));
					if (f != null && folders.contains(f)) {
						kept.add("f:" + f);
					}
				}
			}
			out.put(path, new ArrayList<>(kept));
		});
		return out;
	}

	/** Is this a picture of a size {@link CapeStore#add} takes? Reads the header only. */
	private static boolean capeSized(byte[] data) {
		try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
			java.util.Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
			if (!readers.hasNext()) {
				return false;
			}
			ImageReader reader = readers.next();
			try {
				reader.setInput(in, true, true);
				int w = reader.getWidth(0);
				int h = reader.getHeight(0);
				return (long) w * 32 == (long) h * 64 && w >= 64 && w <= 2048 || w == 46 && h == 22 || w == 92 && h == 44;
			} finally {
				reader.dispose();
			}
		} catch (IOException | RuntimeException e) {
			return false;
		}
	}

	// ---- Putting back ----

	/**
	 * A look's cape reference after a restore: "local:old" becomes "local:new", or null when that cape did not come back;
	 * every other reference stays.
	 */
	public static String remapCape(String ref, Map<String, String> oldToNew) {
		if (ref == null || !ref.startsWith("local:")) {
			return ref;
		}
		String now = oldToNew.get(ref.substring(6));
		return now == null ? null : "local:" + now;
	}

	/**
	 * The tags of {@code have} (all of them, as they are) followed by the new ones of {@code more}, up to the 12 a look
	 * takes from typed text. Null when there are none.
	 */
	public static List<String> unionTags(List<String> have, List<String> more) {
		LinkedHashSet<String> out = new LinkedHashSet<>();
		if (have != null) {
			out.addAll(have);
		}
		if (more != null) {
			for (String tag : more) {
				List<String> parsed = tag == null ? null : SkinPreset.parseTags(tag);
				if (parsed != null) {
					for (String t : parsed) {
						if (out.size() < 12) {
							out.add(t);
						}
					}
				}
			}
		}
		return out.isEmpty() ? null : new ArrayList<>(out);
	}

	/** SHA-256 as {@link PresetStore#hash} writes it. */
	public static String hash(byte[] data) {
		try {
			return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
