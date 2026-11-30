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

	/** This game folder's own copy (older versions kept the capes here); moved to the shared folder once. */
	private final Path instanceRoot;
	private final Path root;
	private final Path index;
	private final List<LocalCape> capes = new ArrayList<>();
	/** Capes whose picture cannot be found right now (a drive that is gone): not shown, but kept in the index for when it is back. */
	private final List<LocalCape> unavailable = new ArrayList<>();

	/** The ids in the index as this game last read or wrote it: what is not in it was added by another game, what left it was removed. */
	private final java.util.Set<String> baseline = new java.util.HashSet<>();
	private long indexStamp;
	/** The list has changes that are not on the disk yet (see {@link PendingSaves}). */
	private boolean pending;
	private final java.util.function.LongPredicate retry = this::retrySave;
	/** The index exists but cannot be read at the moment (locked, a drive gone): nothing may be written over it until it can. */
	private boolean blocked;

	private CapeStore() {
		this(Platform.configDir().resolve("skinset"), LibraryPaths.sharedRoot());
	}

	CapeStore(Path instanceRoot, Path root) {
		this.instanceRoot = instanceRoot;
		this.root = root;
		this.index = root.resolve("capes.json");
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
				if (LibraryPaths.validId(c.id) && !have.contains(c.id) && Files.isRegularFile(png)) {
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

	/** Made on first use, so that the class can be loaded (and tested on a folder of its own) without a running game. */
	private static final class Holder {
		static final CapeStore INSTANCE = new CapeStore();
	}

	public static CapeStore get() {
		return Holder.INSTANCE;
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
		LocalCape c = addUnsaved(name, data);
		save();
		return c;
	}

	/** As {@link #add}, but the list is not written: call {@link #save()} after the last of several. */
	public LocalCape addUnsaved(String name, byte[] data) throws SkinException {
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
			SafeFiles.writeBytes(root.resolve("capes").resolve(c.id + ".png"), png);
		} catch (IOException e) {
			throw new SkinException("skinset.error.io", e);
		}
		capes.add(c);
		return c;
	}

	/** Removes the cape; its picture goes only once the list without it is safely on the disk. */
	public void remove(LocalCape c) {
		capes.remove(c);
		if (!save()) {
			return;
		}
		try {
			Files.deleteIfExists(root.resolve("capes").resolve(c.id + ".png"));
		} catch (IOException e) {
			Log.LOG.warn("Could not delete the picture of cape {}", c.id, e);
		}
	}

	/**
	 * Writes the list (joined with what another game wrote meanwhile); false when it did not reach the disk. Without the
	 * lock nothing is written: the changes stay pending and are tried again later.
	 */
	public boolean save() {
		return save(300);
	}

	private boolean save(long waitMs) {
		if (blocked) {
			return false;
		}
		try (SafeFiles.Held lock = SafeFiles.lock(index.resolveSibling(index.getFileName() + ".lock"), waitMs)) {
			if (lock == null) {
				if (!pending) {
					Log.LOG.warn("The cape list is locked by another game; it will be saved later");
				}
				keepPending();
				return false;
			}
			mergeDiskChanges();
			List<LocalCape> all = new ArrayList<>(capes);
			all.addAll(unavailable);
			SafeFiles.writeKeepingBackup(index, GSON.toJson(all));
			indexStamp = Files.getLastModifiedTime(index).toMillis();
			rememberBaseline(all);
			pending = false;
			return true;
		} catch (IOException e) {
			if (!pending) {
				Log.LOG.warn("Could not save the cape list", e);
			}
			keepPending();
			return false;
		}
	}

	private void keepPending() {
		pending = true;
		PendingSaves.add(retry);
	}

	/** Tries to write what is pending; true when nothing is left. */
	private boolean retrySave(long waitMs) {
		return !pending || save(waitMs);
	}

	private void rememberBaseline(List<LocalCape> all) {
		baseline.clear();
		all.forEach(c -> baseline.add(c.id));
	}

	/** If another game wrote the list since this one read it: capes it added come in, capes it removed go. */
	private void mergeDiskChanges() throws IOException {
		try {
			long stamp = Files.isRegularFile(index) ? Files.getLastModifiedTime(index).toMillis() : 0;
			if (stamp == 0 || stamp == indexStamp) {
				return;
			}
			List<LocalCape> disk = parse(index);
			java.util.Set<String> onDisk = new java.util.HashSet<>();
			for (LocalCape d : disk) {
				if (LibraryPaths.validId(d.id)) {
					onDisk.add(d.id);
				}
			}
			java.util.Set<String> mine = new java.util.HashSet<>();
			capes.removeIf(c -> baseline.contains(c.id) && !onDisk.contains(c.id));
			unavailable.removeIf(c -> baseline.contains(c.id) && !onDisk.contains(c.id));
			capes.forEach(c -> mine.add(c.id));
			unavailable.forEach(c -> mine.add(c.id));
			for (LocalCape d : disk) {
				if (LibraryPaths.validId(d.id) && !mine.contains(d.id) && !baseline.contains(d.id)) {
					place(d);
				}
			}
		} catch (RuntimeException e) {
			Log.LOG.warn("Could not join the changes of another game to the cape list", e); // damaged: not merged, the backup keeps it
		}
	}

	private void place(LocalCape c) {
		(Files.isRegularFile(root.resolve("capes").resolve(c.id + ".png")) ? capes : unavailable).add(c);
	}

	private void load() {
		if (!Files.isRegularFile(index)) {
			return;
		}
		try {
			indexStamp = Files.getLastModifiedTime(index).toMillis();
			readList(index);
		} catch (IOException e) {
			// Locked or on a drive that is gone: not damaged. Never moved aside; nothing is written until it can be read.
			blocked = true;
			capes.clear();
			unavailable.clear();
			Log.LOG.warn("The cape list cannot be read now; nothing will be saved until it can", e);
			return;
		} catch (RuntimeException e) {
			capes.clear();
			unavailable.clear();
			// A corrupt index must never stop the game, and the next save must not write over it.
			Log.LOG.warn("The cape list is damaged; it is kept as {}.broken", index.getFileName());
			SafeFiles.quarantine(index);
			if (Files.isRegularFile(SafeFiles.backupOf(index))) {
				try {
					readList(SafeFiles.backupOf(index));
				} catch (IOException | RuntimeException ignored) {
					// the backup is no better; the list starts empty
				}
			}
		}
		List<LocalCape> all = new ArrayList<>(capes);
		all.addAll(unavailable);
		rememberBaseline(all);
	}

	/** Reads a list into {@link #capes} and {@link #unavailable}. IOException: cannot be read now; RuntimeException: damaged. */
	private void readList(Path file) throws IOException {
		List<LocalCape> read;
		try {
			read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<List<LocalCape>>() { }.getType());
		} catch (java.nio.charset.CharacterCodingException e) {
			throw new IllegalStateException("not text", e);
		}
		if (read == null) {
			throw new IllegalStateException("empty");
		}
		for (LocalCape c : read) {
			if (c != null && LibraryPaths.validId(c.id)) {
				place(c);
			}
		}
	}
}
