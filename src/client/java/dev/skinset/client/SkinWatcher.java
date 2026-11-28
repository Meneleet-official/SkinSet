package dev.skinset.client;

import dev.skinset.core.FileWatch;
import dev.skinset.core.Log;
import dev.skinset.core.Net;
import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinImages;
import dev.skinset.core.SkinPreset;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Looks that follow a file: whenever the file is saved (in Aseprite, Blockbench, Paint.NET...) the look takes the new
 * picture, here and in the previews, at once. The file is looked at about once a second, off the render thread.
 *
 * Only this machine's copy changes. A change to the file is never sent to the Minecraft account by itself: the account
 * is changed by pressing Wear, as always (the button comes back when the worn look has changed under it).
 *
 * What is looked at is a plain file on this computer and nothing else: a path on a network share, a folder, a device or
 * a pipe is ignored (a path in a library that was copied from somewhere else must not make the game contact anyone or
 * wait for a device), and at most {@link SkinImages#MAX_BYTES} are ever read.
 */
public final class SkinWatcher {
	private static final int EVERY_TICKS = 20;
	/** A poll that has not come back after this long is given up on (a file system that hangs). */
	private static final long STUCK_MS = 30_000;

	private record Watched(String id, String path, String hash) {
	}

	private static final class Entry {
		final String path;
		final FileWatch watch = new FileWatch();
		/** Not looked at yet: the first time the file is compared with the picture the look has (it may have been saved while the game was closed). */
		boolean fresh = true;

		Entry(String path) {
			this.path = path;
		}
	}

	/** A file's new picture, read and checked, to be taken by the look on the render thread. */
	private record Update(String id, String path, byte[] png) {
	}

	private static final Map<String, Entry> ENTRIES = new ConcurrentHashMap<>();
	private static int ticks;
	private static volatile boolean busy;
	private static volatile long busySince;
	private static volatile boolean stuckLogged;

	/** Counts the updates taken; a screen compares it with what it saw to know that something changed. */
	public static volatile int version;
	/** Counts the files that could not be used as a skin (kept for tests and the log). */
	public static volatile int failures;
	/** The name of the look updated last and whether it is the one worn. */
	public static volatile String lastName = "";
	public static volatile boolean lastWasWorn;

	private SkinWatcher() {
	}

	/** Every client tick: cheap unless a look follows a file, and then it looks about once a second. */
	public static void tick(Minecraft mc) {
		if (++ticks % EVERY_TICKS != 0) {
			return;
		}
		long now = System.currentTimeMillis();
		if (busy) {
			// Never a second poll while the first thread lives: a hung file system would pile up threads.
			if (!stuckLogged && now - busySince >= STUCK_MS) {
				stuckLogged = true;
				Log.LOG.warn("Looking at the files that looks follow takes very long; waiting for it");
			}
			return;
		}
		PresetStore store = PresetStore.get();
		List<Watched> list = new ArrayList<>();
		for (SkinPreset p : store.all()) {
			if (p.watchPath != null && !p.watchPath.isBlank()) {
				list.add(new Watched(p.id, p.watchPath, store.hashOf(p)));
			}
		}
		ENTRIES.keySet().removeIf(id -> list.stream().noneMatch(w -> w.id().equals(id)));
		if (list.isEmpty()) {
			return;
		}
		busy = true;
		stuckLogged = false;
		busySince = now;
		Net.run(() -> {
			try {
				List<Update> found = poll(list, System.currentTimeMillis());
				if (!found.isEmpty()) {
					mc.execute(() -> take(mc, found));
				}
			} catch (RuntimeException e) {
				Log.LOG.warn("Could not look at the files that looks follow", e);
			} finally {
				busy = false;
			}
		});
	}

	/** A file that may be followed: a regular file on this computer. */
	static boolean usable(Path file) {
		Path root = file.getRoot();
		if (root == null) {
			return false; // a path without a drive or a root is not one a file picker gave
		}
		String r = root.toString();
		if (r.startsWith("\\\\") || r.startsWith("//")) {
			return false; // a network share: looking at it contacts a machine the player never chose
		}
		return Files.isRegularFile(file);
	}

	/** Off the render thread: which followed files have a new picture to take. */
	private static List<Update> poll(List<Watched> list, long now) {
		List<Update> found = new ArrayList<>();
		for (Watched w : list) {
			Path file;
			try {
				file = Path.of(w.path());
			} catch (InvalidPathException e) {
				continue;
			}
			Entry entry = ENTRIES.compute(w.id(), (id, old) -> old != null && old.path.equals(w.path()) ? old : new Entry(w.path()));
			FileWatch.Stamp stamp = usable(file) ? stampOf(file) : null;
			if (stamp == null) {
				entry.watch.poll(null, now);
				continue;
			}
			boolean first = entry.fresh;
			if (!first && !entry.watch.poll(stamp, now)) {
				continue;
			}
			entry.fresh = false;
			try {
				byte[] bytes = readLimited(file);
				if (!stamp.equals(stampOf(file))) {
					entry.fresh = first; // written to while it was read: the next poll looks again
					continue;
				}
				byte[] png = SkinImages.normalize(bytes).png();
				if (first && PresetStore.hash(png).equals(w.hash())) {
					entry.watch.baseline(stamp); // the look already has this picture
					continue;
				}
				found.add(new Update(w.id(), w.path(), png));
				entry.watch.done(stamp, now);
			} catch (SkinException | IOException e) {
				entry.watch.failed(stamp); // said once; not tried again until the file changes
				failures++;
				Log.LOG.warn("The file {} cannot be used as a skin: {}", file.getFileName(), e.toString());
			}
		}
		return found;
	}

	/** The whole file, or an error when it is bigger than a skin may be (whatever it grows to while it is read). */
	private static byte[] readLimited(Path file) throws IOException, SkinException {
		try (InputStream in = Files.newInputStream(file)) {
			byte[] bytes = in.readNBytes(SkinImages.MAX_BYTES + 1);
			if (bytes.length > SkinImages.MAX_BYTES) {
				throw new SkinException("skinset.error.too_large");
			}
			return bytes;
		}
	}

	private static FileWatch.Stamp stampOf(Path file) {
		try {
			return new FileWatch.Stamp(Files.getLastModifiedTime(file).toMillis(), Files.size(file));
		} catch (IOException e) {
			return null; // gone for now (an editor that saves by replacing the file leaves this gap for a moment)
		}
	}

	/** Render thread: the looks take their new pictures. */
	private static void take(Minecraft mc, List<Update> found) {
		PresetStore store = PresetStore.get();
		for (Update u : found) {
			SkinPreset p = store.byId(u.id());
			if (p == null || !u.path().equals(p.watchPath)) {
				continue; // deleted, or set to follow another file, meanwhile
			}
			try {
				store.replacePicture(p, u.png()); // only the picture: the library's index is not rewritten, the arm model stays
			} catch (SkinException e) {
				Log.LOG.warn("Could not take the new picture of {}", p.name, e);
				ENTRIES.remove(u.id()); // looked at afresh next time
				continue;
			}
			p.bumpRevision();
			boolean worn = AppearanceService.worn() == p;
			if (worn) {
				AppearanceService.markStale(p);
			}
			lastName = p.name;
			lastWasWorn = worn;
			version++;
			if (mc.gui.screen() == null) {
				mc.gui.hud.setOverlayMessage(Component.translatable(worn && !OfflineMode.active() ? "skinset.watch.updated_account" : "skinset.watch.updated", p.name), false);
			}
		}
	}
}
