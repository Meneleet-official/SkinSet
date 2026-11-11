package dev.skinset.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Capes imported from files, visible only to you. In the shared library folder, like the looks that wear them: capes.json plus capes/*.png. */
public final class CapeStore {
	public static final class LocalCape {
		public String id;
		public String name;
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final int MAX_BYTES = 4 * 1024 * 1024;
	private static final CapeStore INSTANCE = new CapeStore();

	/** This game folder's own copy (older versions kept the capes here); moved to the shared folder once. */
	private final Path instanceRoot = Platform.configDir().resolve("skinset");
	private final Path root = LibraryPaths.sharedRoot();
	private final Path index = root.resolve("capes.json");
	private final List<LocalCape> capes = new ArrayList<>();

	private CapeStore() {
		migrate();
		load();
	}

	/** Moves this game folder's capes into the shared folder (skipping ones already there), once. */
	private void migrate() {
		Path oldIndex = instanceRoot.resolve("capes.json");
		if (instanceRoot.equals(root) || !Files.isRegularFile(oldIndex)) {
			return;
		}
		try {
			Files.createDirectories(root.resolve("capes"));
			List<LocalCape> shared = new ArrayList<>();
			java.util.Set<String> have = new java.util.HashSet<>();
			if (Files.isRegularFile(index)) {
				shared.addAll(parse(index));
				shared.forEach(c -> have.add(c.id));
			}
			for (LocalCape c : parse(oldIndex)) {
				Path png = instanceRoot.resolve("capes").resolve(c.id + ".png");
				if (c.id != null && !have.contains(c.id) && Files.isRegularFile(png)) {
					Files.copy(png, root.resolve("capes").resolve(c.id + ".png"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					shared.add(c);
				}
			}
			SafeFiles.writeKeepingBackup(index, GSON.toJson(shared));
			// Done: keep the old file as a backup, but never merge it again (a cape deleted later must stay deleted).
			Files.move(oldIndex, instanceRoot.resolve("capes.json.migrated"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException | RuntimeException e) {
			Log.LOG.warn("Could not move this game folder's capes to the shared library", e);
		}
	}

	private static List<LocalCape> parse(Path file) throws IOException {
		List<LocalCape> read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<List<LocalCape>>() { }.getType());
		return read == null ? List.of() : read.stream().filter(java.util.Objects::nonNull).toList();
	}

	public static CapeStore get() {
		return INSTANCE;
	}

	public List<LocalCape> all() {
		return capes;
	}

	public LocalCape byId(String id) {
		for (LocalCape c : capes) {
			if (c.id.equals(id)) {
				return c;
			}
		}
		return null;
	}

	public byte[] read(LocalCape c) throws IOException {
		return Files.readAllBytes(root.resolve("capes").resolve(c.id + ".png"));
	}

	/** Accepts PNG or JPEG capes: 2:1 canvases from 64x32 up to 2048x1024, and trimmed 46x22 / 92x44 OptiFine ones. */
	public LocalCape add(String name, byte[] data) throws SkinException {
		if (data.length > MAX_BYTES) {
			throw new SkinException("skinset.error.too_large");
		}
		byte[] png;
		try {
			BufferedImage img = SkinImages.decode(data, 2048L * 1024, "skinset.error.bad_cape_size");
			if (img == null) {
				throw new SkinException("skinset.error.not_png");
			}
			int w = img.getWidth();
			int h = img.getHeight();
			boolean canvas = w * 32 == h * 64 && w >= 64 && w <= 2048;
			boolean trimmed = (w == 46 && h == 22) || (w == 92 && h == 44);
			if (!canvas && !trimmed) {
				throw new SkinException("skinset.error.bad_cape_size");
			}
			BufferedImage argb = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
			argb.getGraphics().drawImage(img, 0, 0, null);
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			ImageIO.write(argb, "png", bytes);
			png = trimmed ? CapeImages.padToCapeCanvas(bytes.toByteArray()) : bytes.toByteArray();
		} catch (IOException | RuntimeException e) {
			throw new SkinException("skinset.error.not_png", e);
		}
		LocalCape c = new LocalCape();
		c.id = UUID.randomUUID().toString();
		c.name = name == null || name.isBlank() ? "Cape" : name;
		try {
			Files.createDirectories(root.resolve("capes"));
			Files.write(root.resolve("capes").resolve(c.id + ".png"), png);
		} catch (IOException e) {
			throw new SkinException("skinset.error.io", e);
		}
		capes.add(c);
		save();
		return c;
	}

	public void remove(LocalCape c) {
		capes.remove(c);
		try {
			Files.deleteIfExists(root.resolve("capes").resolve(c.id + ".png"));
		} catch (IOException e) {
			Log.LOG.warn("Could not delete the picture of cape {}", c.id, e);
		}
		save();
	}

	public void save() {
		try {
			SafeFiles.writeKeepingBackup(index, GSON.toJson(capes));
		} catch (IOException e) {
			Log.LOG.warn("Could not save the cape list", e);
		}
	}

	private void load() {
		if (Files.isRegularFile(index) && !readList(index)) {
			// A corrupt index must never stop the game, and the next save must not write over it.
			Log.LOG.warn("The cape list is damaged; it is kept as {}.broken", index.getFileName());
			SafeFiles.quarantine(index);
			if (Files.isRegularFile(SafeFiles.backupOf(index))) {
				readList(SafeFiles.backupOf(index));
			}
		}
	}

	private boolean readList(Path file) {
		try {
			List<LocalCape> read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8),
					new TypeToken<List<LocalCape>>() { }.getType());
			if (read == null) {
				return false;
			}
			for (LocalCape c : read) {
				if (c != null && c.id != null && Files.isRegularFile(root.resolve("capes").resolve(c.id + ".png"))) {
					capes.add(c);
				}
			}
			return true;
		} catch (Exception e) {
			return false;
		}
	}
}
