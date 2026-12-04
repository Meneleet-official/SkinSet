package dev.skinset.client;

import dev.skinset.core.CapeStore;
import dev.skinset.core.LibraryBackup;
import dev.skinset.core.LibraryPaths;
import dev.skinset.core.Log;
import dev.skinset.core.Net;
import dev.skinset.core.PendingSaves;
import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinPreset;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Backing up the whole library and putting a backup back (see {@link LibraryBackup}). Every method is called on the render
 * thread and every callback runs on it; the file work happens elsewhere. A restore only adds: nothing of the library is
 * deleted or replaced. It goes a little at a time, from {@link #tick}, and each step is saved before the next, so closing
 * the game in the middle leaves a good library, and restoring the same backup again brings in what is still missing.
 */
public final class LibraryTransfer {
	private static final int LOOKS_PER_TICK = 32;
	private static final int FOLDERS_PER_TICK = 16;
	/** How long capes and ordering may take of one tick (at least one step is always made). */
	private static final long TICK_NANOS = 25_000_000L;

	/** Why an export or a read failed. */
	public enum Failure {
		/** Not a SkinSet backup, or damaged. */
		BAD,
		/** More or bigger than a backup may be. */
		TOO_BIG,
		/** The file could not be read or written. */
		IO
	}

	/** Exactly one of the two is null. */
	public record Exported(LibraryBackup.Written written, Failure failure) {
	}

	/** A backup that was read, and the library it was compared with. */
	public record Preview(LibraryBackup.Plan plan, String account, Path library) {
	}

	/** Exactly one of the two is null. */
	public record ReadResult(Preview preview, Failure failure) {
	}

	public enum Status {
		DONE,
		/** Another restore is running. */
		BUSY,
		/** The library could not be saved; what was added before stays. */
		WRITE_FAILED,
		/** The account or the library changed; what was added before stays. */
		LIBRARY_CHANGED,
		/** Something unexpected went wrong; what was added before stays. */
		FAILED
	}

	/**
	 * How a restore ended: looks added, looks the library already had (their tags and star were joined), capes added, and
	 * looks and capes that could not be used.
	 */
	public record Restored(Status status, int added, int merged, int capes, int skipped) {
	}

	private static boolean busy;
	private static Job job;

	private LibraryTransfer() {
	}

	/** Writes the library as it is now to {@code target}. */
	public static void export(Path target, Consumer<Exported> done) {
		Minecraft mc = Minecraft.getInstance();
		LibraryBackup.Snapshot snapshot = LibraryBackup.snapshot(PresetStore.get(), CapeStore.get());
		Net.IO.execute(() -> {
			Exported result;
			try {
				result = new Exported(LibraryBackup.write(snapshot, target), null);
			} catch (IOException | RuntimeException e) {
				Log.LOG.warn("Could not write the library backup", e);
				result = new Exported(null, failureOf(e));
			}
			Exported out = result;
			mc.execute(() -> done.accept(out));
		});
	}

	/** Reads a backup and compares it with the library; nothing changes yet. */
	public static void read(Path zip, Consumer<ReadResult> done) {
		Minecraft mc = Minecraft.getInstance();
		PresetStore store = PresetStore.get();
		store.useAccount(PresetStore.currentAccount()); // a no-op unless the account changed since the library was loaded
		String account = store.account();
		Path library = store.folder();
		Have have = Have.copy();
		Net.IO.execute(() -> {
			ReadResult result;
			try {
				Hashes hashes = have.hashes();
				LibraryBackup.Plan plan = LibraryBackup.read(zip, hashes.looks().keySet(), hashes.capes());
				result = new ReadResult(new Preview(plan, account, library), null);
			} catch (IOException | RuntimeException e) {
				Log.LOG.warn("Could not read the library backup", e);
				result = new ReadResult(null, failureOf(e));
			}
			ReadResult out = result;
			mc.execute(() -> done.accept(out));
		});
	}

	/** Is a restore running? */
	public static boolean busy() {
		return busy;
	}

	/**
	 * Puts a backup into the library. {@code progress} gets (steps done, steps in all) after each tick; {@code done} is
	 * called once, possibly before this method returns.
	 */
	public static void apply(Preview preview, BiConsumer<Integer, Integer> progress, Consumer<Restored> done) {
		Minecraft mc = Minecraft.getInstance();
		Status refused = busy ? Status.BUSY : !sameLibrary(preview) ? Status.LIBRARY_CHANGED
				: PresetStore.get().writeFailed() ? Status.WRITE_FAILED : null;
		if (refused != null) {
			done.accept(new Restored(refused, 0, 0, 0, preview.plan().skipped()));
			return;
		}
		busy = true;
		Have have = Have.copy(); // the library may have changed since the backup was read
		Net.IO.execute(() -> {
			Hashes hashes = null;
			try {
				hashes = have.hashes();
			} catch (RuntimeException e) {
				Log.LOG.warn("Could not look through the library before restoring", e);
			}
			Hashes found = hashes;
			mc.execute(() -> {
				if (found == null) {
					busy = false;
					done.accept(new Restored(Status.FAILED, 0, 0, 0, preview.plan().skipped()));
				} else {
					job = new Job(preview, found, progress, done);
				}
			});
		});
	}

	/**
	 * Called every client tick (by both loaders): writes what could not be saved before, moves a running restore on, and
	 * starts a due sync with the sync folder.
	 */
	public static void tick(Minecraft mc) {
		PendingSaves.tick();
		if (job != null) {
			job.step();
		}
		FolderSync.tick(mc);
	}

	private static boolean sameLibrary(Preview preview) {
		PresetStore store = PresetStore.get();
		return preview.account().equals(store.account()) && preview.account().equals(PresetStore.currentAccount())
				&& preview.library().equals(store.folder());
	}

	private static Failure failureOf(Exception e) {
		if (e instanceof LibraryBackup.BackupException b) {
			return b.problem() == LibraryBackup.Problem.TOO_BIG ? Failure.TOO_BIG : Failure.BAD;
		}
		return Failure.IO;
	}

	/** Picture hashes to ids. */
	record Hashes(Map<String, String> looks, Map<String, String> capes) {
	}

	/** What a background thread needs to hash the library. */
	record Have(List<PresetStore.Snap> looks, List<CapeStore.LocalCape> capes) {
		/** Render thread. */
		static Have copy() {
			List<CapeStore.LocalCape> capes = new ArrayList<>();
			for (CapeStore.LocalCape c : CapeStore.get().all()) {
				CapeStore.LocalCape mine = new CapeStore.LocalCape();
				mine.id = c.id;
				capes.add(mine);
			}
			return new Have(PresetStore.get().snapshot(), capes);
		}

		Hashes hashes() {
			Map<String, String> byLook = new HashMap<>();
			for (PresetStore.Snap s : looks) {
				try {
					byLook.putIfAbsent(LibraryBackup.hash(Files.readAllBytes(s.file())), s.id());
				} catch (IOException e) {
					Log.LOG.warn("Could not read the picture of look {}", s.id(), e);
				}
			}
			Map<String, String> byCape = new HashMap<>();
			for (CapeStore.LocalCape c : capes) {
				try {
					byCape.putIfAbsent(LibraryBackup.hash(CapeStore.get().read(c)), c.id);
				} catch (IOException e) {
					Log.LOG.warn("Could not read the picture of cape {}", c.id, e);
				}
			}
			return new Hashes(byLook, byCape);
		}
	}

	/**
	 * A running restore. Between ticks it keeps ids and paths only: reloading the library replaces every look object.
	 */
	private static final class Job {
		private final Preview preview;
		private final Hashes have;
		private final BiConsumer<Integer, Integer> progress;
		private final Consumer<Restored> done;
		private final Map<String, String> capeIds = new HashMap<>(); // backup cape id -> library cape id
		private final Map<String, String> lookIds = new HashMap<>(); // backup look id -> library look id
		private final Map<String, String> folderPaths = new HashMap<>(); // backup path, lower case -> library path
		private final List<String> created = new ArrayList<>(); // backup paths of the folders this restore made
		private final List<PresetStore.LevelOrder> orders = new ArrayList<>(); // with the ids and paths the library uses
		private int nextCape;
		private int nextFolder;
		private int nextLook;
		private boolean ordersMade;
		private int nextOrder;
		private int added;
		private int merged;
		private int newCapes;
		private int skipped;

		Job(Preview preview, Hashes have, BiConsumer<Integer, Integer> progress, Consumer<Restored> done) {
			this.preview = preview;
			this.have = have;
			this.progress = progress;
			this.done = done;
			this.skipped = preview.plan().skipped();
		}

		void step() {
			try {
				if (!sameLibrary(preview)) {
					finish(Status.LIBRARY_CHANGED);
					return;
				}
				if (PresetStore.get().writeFailed()) {
					finish(Status.WRITE_FAILED);
					return;
				}
				LibraryBackup.Plan plan = preview.plan();
				boolean saved;
				boolean complete = false;
				if (nextCape < plan.capes().size()) {
					saved = capes(plan);
				} else if (nextFolder < plan.folders().size()) {
					saved = folders(plan);
				} else if (nextLook < plan.looks().size()) {
					saved = looks(plan);
				} else {
					complete = order(plan);
					saved = true;
				}
				if (!saved || PresetStore.get().writeFailed()) {
					finish(Status.WRITE_FAILED);
					return;
				}
				progress.accept(nextCape + nextLook, plan.capes().size() + plan.looks().size());
				if (complete) {
					finish(Status.DONE);
				}
			} catch (RuntimeException e) {
				Log.LOG.warn("The restore of the library stopped", e);
				if (job == this) { // not when the callback of an ended restore threw
					finish(Status.FAILED);
				}
			}
		}

		private void finish(Status status) {
			job = null;
			busy = false;
			done.accept(new Restored(status, added, merged, newCapes, skipped));
		}

		/** False when a cape could not be saved. */
		private boolean capes(LibraryBackup.Plan plan) {
			CapeStore store = CapeStore.get();
			long until = System.nanoTime() + TICK_NANOS;
			boolean wrote = false;
			boolean failed = false;
			do {
				LibraryBackup.PlanCape c = plan.capes().get(nextCape);
				String id = have.capes().get(c.hash());
				if (id == null || store.byId(id) == null) {
					try {
						id = store.addUnsaved(c.name(), c.png()).id;
						have.capes().put(c.hash(), id);
						newCapes++;
						wrote = true;
					} catch (SkinException e) {
						if (e.getCause() instanceof IOException) {
							Log.LOG.warn("Could not save a cape of the backup", e);
							failed = true;
							break;
						}
						id = null;
						skipped++;
					}
				}
				if (id != null) {
					capeIds.put(c.id(), id);
				}
				nextCape++;
			} while (nextCape < plan.capes().size() && System.nanoTime() < until);
			// One write for the capes of this tick, also when a later one failed.
			return (!wrote || store.save()) && !failed;
		}

		private boolean folders(LibraryBackup.Plan plan) {
			PresetStore store = PresetStore.get();
			Map<String, String> existing = new HashMap<>();
			for (String f : store.folders()) {
				existing.put(lower(f), f);
			}
			List<String> make = new ArrayList<>();
			for (; make.size() < FOLDERS_PER_TICK && nextFolder < plan.folders().size(); nextFolder++) {
				String path = plan.folders().get(nextFolder);
				String actual = existing.get(lower(path));
				if (actual == null) {
					// The folder around it comes first in the list; its name keeps the case the library has.
					String parent = PresetStore.parentOf(path);
					String around = parent == null ? null : folderPaths.getOrDefault(lower(parent), parent);
					actual = PresetStore.cleanPath(around == null ? path : around + "/" + PresetStore.leafOf(path));
					make.add(actual);
					created.add(path);
				}
				folderPaths.put(lower(path), actual);
			}
			store.createFolders(make);
			return true;
		}

		private boolean looks(LibraryBackup.Plan plan) {
			PresetStore store = PresetStore.get();
			List<LibraryBackup.PlanLook> fresh = new ArrayList<>();
			boolean changed = false;
			for (int n = 0; n < LOOKS_PER_TICK && nextLook < plan.looks().size(); n++, nextLook++) {
				LibraryBackup.PlanLook l = plan.looks().get(nextLook);
				String id = have.looks().get(l.hash());
				SkinPreset mine = id == null ? null : store.byId(id);
				if (mine == null) {
					fresh.add(l);
					continue;
				}
				// Already there: only what can be added without taking anything away.
				List<String> tags = LibraryBackup.unionTags(mine.tags, l.look().tags());
				boolean favorite = mine.favorite || l.look().favorite();
				changed |= favorite != mine.favorite || !Objects.equals(tags, mine.tags);
				mine.tags = tags;
				mine.favorite = favorite;
				lookIds.put(l.look().id(), mine.id);
				merged++;
			}
			if (fresh.isEmpty()) {
				if (changed) {
					store.save();
				}
				return true;
			}
			int before = added;
			try {
				// Each look gets its data before the one write, which also takes what was joined above.
				store.addAll(fresh.stream().map(l -> new PresetStore.Incoming(l.look().name(), l.look().model(), l.skin())).toList(), (p, i) -> {
					LibraryBackup.Look from = fresh.get(i).look();
					p.tags = from.tags() == null ? null : new ArrayList<>(from.tags());
					p.favorite = from.favorite();
					p.layersOn = from.layersOn() == null ? null : new ArrayList<>(from.layersOn());
					p.folder = from.folder() == null ? null : folderPaths.get(lower(from.folder()));
					p.cape = LibraryBackup.remapCape(from.cape(), capeIds);
					lookIds.put(from.id(), p.id);
					added++;
				});
			} catch (SkinException e) {
				Log.LOG.warn("Could not save the looks of the backup", e);
				if (changed && added == before) {
					store.save(); // none was made, so nothing was written: keep what was joined
				}
				return false;
			}
			return true;
		}

		/** Puts the saved order back into the folders this restore made; true when all of it is done. */
		private boolean order(LibraryBackup.Plan plan) {
			PresetStore store = PresetStore.get();
			if (!ordersMade) {
				ordersMade = true;
				Map<String, List<String>> saved = new HashMap<>();
				plan.order().forEach((parent, keys) -> saved.put(lower(parent), keys));
				for (String path : created) {
					List<String> keys = new ArrayList<>();
					for (String key : saved.getOrDefault(lower(path), List.of())) {
						String rest = key.substring(2);
						if (key.startsWith("s:") && lookIds.containsKey(rest)) {
							keys.add("s:" + lookIds.get(rest));
						} else if (key.startsWith("f:") && folderPaths.containsKey(lower(rest))) {
							keys.add("f:" + folderPaths.get(lower(rest)));
						}
					}
					if (keys.size() > 1) {
						orders.add(new PresetStore.LevelOrder(folderPaths.get(lower(path)), keys));
					}
				}
			}
			long until = System.nanoTime() + TICK_NANOS;
			nextOrder += store.arrangeLevels(orders.subList(nextOrder, orders.size()), () -> System.nanoTime() < until);
			return nextOrder >= orders.size();
		}

		private static String lower(String path) {
			return path.toLowerCase(Locale.ROOT);
		}
	}
}
