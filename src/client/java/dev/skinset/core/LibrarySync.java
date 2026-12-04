package dev.skinset.core;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Merges the library with a folder the player picked, so that games which cannot share {@link LibraryPaths#sharedRoot}
 * (a sandboxed launcher, another computer through a cloud folder) still end up with the same looks. The folder holds one
 * {@link LibraryBackup} zip: what it has and the library lacks is added, then the zip is written again if the library has
 * something it lacks. Both ways only add, so a deletion does not travel: the other side brings the look back.
 *
 * <p>Nothing here knows the game: the library is reached through {@link Local}, so this works in tests too. Call off the
 * render thread; it blocks while it reads, waits for the import and writes.
 */
public final class LibrarySync {
	public static final String ZIP = "skinset-library.zip";
	static final String LOCK = ".skinset-sync.lock";
	/** How long to wait for another game that is syncing with the same folder right now. */
	private static final long LOCK_WAIT_MS = 2_000;

	private LibrarySync() {
	}

	public enum Outcome {
		/** Something went one way or the other. */
		SYNCED,
		/** The folder and the library already had the same looks and capes. */
		UNCHANGED,
		/** The folder is not there (a drive or stick that is not plugged in) or cannot even be seen. */
		FOLDER_MISSING,
		/** The folder can be seen but not read or written (typical in a sandbox that was not given it). */
		NOT_WRITABLE,
		/** Another game is syncing with the folder right now. */
		BUSY,
		/** The zip cannot be read; it was moved aside as {@code .broken} (or one already was) and is never written over. */
		DAMAGED,
		/** The zip or the library is bigger than a backup may be; nothing was changed. */
		TOO_BIG,
		/** The library could not take what the zip has, or something unexpected went wrong. */
		FAILED;

		/** The language key of the plain words for it. */
		public String key() {
			return "skinset.sync.result." + name().toLowerCase(java.util.Locale.ROOT);
		}
	}

	/** How a sync ended; {@code addedLocal}: looks and capes the library got, {@code addedRemote}: those the folder got. */
	public record Result(Outcome outcome, int addedLocal, int addedRemote) {
		static Result of(Outcome outcome) {
			return new Result(outcome, 0, 0);
		}
	}

	/** The picture hashes of the library: those of the looks, and the capes' with their ids. */
	public record Have(Set<String> looks, Map<String, String> capes) {
	}

	/** Looks and capes that an import added. */
	public record Added(int looks, int capes) {
	}

	/** The library, as seen from the sync's thread. */
	public interface Local {
		Have have() throws IOException;

		/** Adds what the plan has and the library lacks; nothing is deleted or replaced. */
		Added add(LibraryBackup.Plan plan) throws IOException;

		LibraryBackup.Snapshot snapshot() throws IOException;
	}

	/** Syncs the library with {@code folder}. Never throws: every failure is an {@link Outcome}. */
	public static Result sync(Path folder, Local local) {
		return sync(folder, local, LOCK_WAIT_MS);
	}

	static Result sync(Path folder, Local local, long lockWaitMs) {
		try {
			// Checked first: writing the zip would make a folder that is missing, on whichever drive now has that letter.
			if (folder == null || !Files.isDirectory(folder)) {
				return Result.of(Outcome.FOLDER_MISSING);
			}
			Path lockFile = folder.resolve(LOCK);
			// SafeFiles.lock says only "not now", so whether the folder can be written at all is found out first.
			try (FileChannel probe = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
				// only opened
			} catch (IOException e) {
				return Result.of(Outcome.NOT_WRITABLE);
			}
			try (SafeFiles.Held held = SafeFiles.lock(lockFile, lockWaitMs)) {
				if (held == null) {
					return Result.of(Outcome.BUSY);
				}
				return locked(folder, local);
			}
		} catch (IOException | RuntimeException e) {
			Log.LOG.warn("Could not sync the library with the sync folder", e);
			return Result.of(Outcome.FAILED);
		}
	}

	private static Result locked(Path folder, Local local) throws IOException {
		Path zip = folder.resolve(ZIP);
		Have have = local.have();
		Set<String> remoteLooks = new HashSet<>();
		Set<String> remoteCapes = new HashSet<>();
		int addedLocal = 0;
		boolean exists = Files.exists(zip);
		if (exists) {
			LibraryBackup.Plan plan;
			try {
				plan = LibraryBackup.read(zip, have.looks(), have.capes());
			} catch (LibraryBackup.BackupException e) {
				if (e.problem() == LibraryBackup.Problem.TOO_BIG) {
					// Most likely the bigger library of another game, not damage: left as it is.
					Log.LOG.warn("The library zip in the sync folder is too big to read: {}", e.getMessage());
					return Result.of(Outcome.TOO_BIG);
				}
				return damaged(zip, local, e);
			} catch (IOException e) {
				// Not damage: a cloud file not downloaded yet, a file held open, a folder the sandbox does not let us read.
				Log.LOG.warn("Could not read the library zip in the sync folder", e);
				return Result.of(Outcome.NOT_WRITABLE);
			}
			for (LibraryBackup.PlanLook l : plan.looks()) {
				remoteLooks.add(l.hash());
			}
			for (LibraryBackup.PlanCape c : plan.capes()) {
				remoteCapes.add(c.hash());
			}
			if (plan.newLooks() > 0 || plan.newCapes() > 0) {
				try {
					Added added = local.add(plan);
					addedLocal = added.looks() + added.capes();
				} catch (IOException e) {
					Log.LOG.warn("Could not add the looks of the sync folder to the library", e);
					return Result.of(Outcome.FAILED);
				}
			}
		}
		// Compared with the library as it was before the import: what came in is in the zip already.
		int addedRemote = 0;
		for (String h : have.looks()) {
			if (!remoteLooks.contains(h)) {
				addedRemote++;
			}
		}
		for (String h : have.capes().keySet()) {
			if (!remoteCapes.contains(h)) {
				addedRemote++;
			}
		}
		if (exists && addedRemote == 0) {
			return addedLocal == 0 ? Result.of(Outcome.UNCHANGED) : new Result(Outcome.SYNCED, addedLocal, 0);
		}
		Outcome wrote = write(zip, local);
		return wrote == null ? new Result(Outcome.SYNCED, addedLocal, addedRemote) : new Result(wrote, addedLocal, 0);
	}

	/** Writes the library as the zip, keeping the one before as {@code .bak}; null when it worked. */
	private static Outcome write(Path zip, Local local) throws IOException {
		LibraryBackup.Snapshot snapshot = local.snapshot();
		try {
			if (Files.isRegularFile(zip)) {
				Files.copy(zip, zip.resolveSibling(ZIP + ".bak"), StandardCopyOption.REPLACE_EXISTING);
			}
			// Written to a temporary file in the same folder and moved over the zip only once it is complete.
			LibraryBackup.write(snapshot, zip);
			return null;
		} catch (LibraryBackup.BackupException e) {
			Log.LOG.warn("The library is too big for the sync folder: {}", e.getMessage());
			return Outcome.TOO_BIG;
		} catch (IOException e) {
			Log.LOG.warn("Could not write the library zip in the sync folder", e);
			return Outcome.NOT_WRITABLE;
		}
	}

	/**
	 * The zip cannot be read. It is moved aside once, so what may still be rescued from it by hand is never written over,
	 * and a fresh zip takes its place. When a {@code .broken} one is there already, nothing is touched.
	 */
	private static Result damaged(Path zip, Local local, IOException why) throws IOException {
		Path broken = zip.resolveSibling(ZIP + ".broken");
		if (Files.exists(broken)) {
			Log.LOG.warn("The library zip in the sync folder is damaged ({}), and an earlier one was already kept aside; leaving it", why.getMessage());
			return Result.of(Outcome.DAMAGED);
		}
		Log.LOG.warn("The library zip in the sync folder is damaged ({}); keeping it as {}", why.getMessage(), broken.getFileName());
		try {
			Files.move(zip, broken);
		} catch (IOException e) {
			Log.LOG.warn("Could not move the damaged library zip aside", e);
			return Result.of(Outcome.NOT_WRITABLE);
		}
		write(zip, local);
		return Result.of(Outcome.DAMAGED);
	}
}
