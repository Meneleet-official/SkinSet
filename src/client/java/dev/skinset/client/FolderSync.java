package dev.skinset.client;

import dev.skinset.core.CapeStore;
import dev.skinset.core.LibraryBackup;
import dev.skinset.core.LibrarySync;
import dev.skinset.core.Log;
import dev.skinset.core.Net;
import dev.skinset.core.PresetStore;
import dev.skinset.core.Settings;
import dev.skinset.core.SkinPreset;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Runs {@link LibrarySync} with the folder of {@link Settings#syncFolder}: once shortly after the game starts, when the
 * gallery closes after the library changed, and when the player asks. One sync at a time, on a thread of its own; the
 * import goes through {@link LibraryTransfer} on the render thread, which is never made to wait. Render thread.
 */
public final class FolderSync {
	/** Lets the game finish starting before the folder is touched. */
	private static final int START_DELAY_TICKS = 200;
	/** At most one automatic sync in this time; the player's "Sync now" is not held back. */
	private static final long AUTO_GAP_MS = 60_000;
	/** How long the sync's thread waits for the render thread (a big import runs over many ticks). */
	private static final long RENDER_WAIT_MINUTES = 10;
	/** Set once in the Modrinth App's sandbox, which lets the game reach only the folders it was given. */
	public static final boolean SANDBOX = System.getenv("INSIDE_MODRINTH_SANDBOX") != null;

	private static int ticks;
	private static boolean started;
	private static boolean running;
	/** An automatic sync is due as soon as the gap since the last one allows. */
	private static boolean due;
	private static long lastAuto = Long.MIN_VALUE / 2;
	/** The looks and capes there were when the last sync started, to tell whether the library changed since. */
	private static int lastFingerprint;
	private static LibrarySync.Result last;
	/** The outcome last written to the log: the same failure is logged once, not on every try. */
	private static LibrarySync.Outcome logged;

	private FolderSync() {
	}

	/** Every client tick. */
	public static void tick(Minecraft mc) {
		if (!started && ++ticks >= START_DELAY_TICKS) {
			started = true;
			due = true;
		}
		if (due && !running && System.currentTimeMillis() - lastAuto >= AUTO_GAP_MS) {
			due = false;
			if (Settings.get().syncFolder != null) {
				lastAuto = System.currentTimeMillis();
				start();
			}
		}
	}

	/** The gallery closed: a sync is due if the library changed since the last one. */
	public static void galleryClosed() {
		if (Settings.get().syncFolder != null && started && fingerprint() != lastFingerprint) {
			due = true;
		}
	}

	/** The player's "Sync now". */
	public static void syncNow() {
		due = false;
		start();
	}

	/** A new folder was picked (or null: sync is off). The next sync starts from scratch. */
	public static void setFolder(Path folder) {
		Settings s = Settings.get();
		s.syncFolder = folder == null ? null : folder.toAbsolutePath().toString();
		s.save();
		last = null;
		logged = null;
		if (folder != null) {
			syncNow();
		}
	}

	public static boolean running() {
		return running;
	}

	/** The last result in plain words, for the settings. */
	public static Component status() {
		if (Settings.get().syncFolder == null) {
			return Component.translatable("skinset.sync.off");
		}
		if (running) {
			return Component.translatable("skinset.sync.working");
		}
		if (last == null) {
			return Component.translatable("skinset.sync.never");
		}
		LibrarySync.Outcome o = last.outcome();
		Component text = switch (o) {
			case SYNCED -> Component.translatable(o.key(), last.addedLocal(), last.addedRemote());
			// A folder a sandbox was not given looks just like one that is not there.
			case FOLDER_MISSING, NOT_WRITABLE -> Component.translatable(SANDBOX ? o.key() + ".sandbox" : o.key());
			default -> Component.translatable(o.key());
		};
		boolean bad = o != LibrarySync.Outcome.SYNCED && o != LibrarySync.Outcome.UNCHANGED && o != LibrarySync.Outcome.BUSY;
		return bad ? text.copy().withStyle(ChatFormatting.RED) : text;
	}

	private static void start() {
		String path = Settings.get().syncFolder;
		if (path == null || running) {
			return;
		}
		if (LibraryTransfer.busy()) {
			finish(new LibrarySync.Result(LibrarySync.Outcome.BUSY, 0, 0));
			return;
		}
		Path folder;
		try {
			folder = Path.of(path); // only ever a path: nothing typed or picked is run
		} catch (InvalidPathException e) {
			finish(new LibrarySync.Result(LibrarySync.Outcome.FOLDER_MISSING, 0, 0));
			return;
		}
		running = true;
		lastFingerprint = fingerprint();
		Minecraft mc = Minecraft.getInstance();
		Net.IO.execute(() -> {
			LibrarySync.Result result;
			try {
				result = LibrarySync.sync(folder, new GameLibrary(mc));
			} catch (RuntimeException e) {
				Log.LOG.warn("The library sync stopped", e);
				result = new LibrarySync.Result(LibrarySync.Outcome.FAILED, 0, 0);
			}
			LibrarySync.Result out = result;
			mc.execute(() -> {
				running = false;
				if (!path.equals(Settings.get().syncFolder)) {
					start(); // another folder was picked meanwhile: this result is not about it
					return;
				}
				finish(out);
			});
		});
	}

	private static void finish(LibrarySync.Result result) {
		last = result;
		if (result.outcome() != logged) {
			logged = result.outcome();
			Log.LOG.info("Library sync with the sync folder: {} (+{} here, +{} there)", result.outcome(), result.addedLocal(), result.addedRemote());
		}
		if (result.addedLocal() > 0) {
			lastFingerprint = fingerprint(); // what came in is no change of ours to send back
		}
	}

	/** Which looks and capes the library has, in one number: only adding travels, so ids are what count. */
	private static int fingerprint() {
		int h = 1;
		for (SkinPreset p : PresetStore.get().all()) {
			h = 31 * h + String.valueOf(p.id).hashCode();
		}
		for (CapeStore.LocalCape c : CapeStore.get().all()) {
			h = 31 * h + String.valueOf(c.id).hashCode();
		}
		return h;
	}

	/** The game's library, for the sync's thread: what must happen on the render thread is handed to it and waited for. */
	private record GameLibrary(Minecraft mc) implements LibrarySync.Local {
		@Override
		public LibrarySync.Have have() throws IOException {
			LibraryTransfer.Hashes hashes = onRender(LibraryTransfer.Have::copy).hashes();
			return new LibrarySync.Have(hashes.looks().keySet(), hashes.capes());
		}

		@Override
		public LibrarySync.Added add(LibraryBackup.Plan plan) throws IOException {
			CompletableFuture<LibraryTransfer.Restored> done = new CompletableFuture<>();
			mc.execute(() -> {
				try {
					PresetStore store = PresetStore.get();
					store.useAccount(PresetStore.currentAccount()); // a no-op unless the account changed since the library was loaded
					LibraryTransfer.apply(new LibraryTransfer.Preview(plan, store.account(), store.folder()), (n, all) -> { }, done::complete);
				} catch (RuntimeException e) {
					done.completeExceptionally(e);
				}
			});
			LibraryTransfer.Restored restored = await(done);
			if (restored.status() != LibraryTransfer.Status.DONE) {
				throw new IOException("the import ended with " + restored.status());
			}
			return new LibrarySync.Added(restored.added(), restored.capes());
		}

		@Override
		public LibraryBackup.Snapshot snapshot() throws IOException {
			return onRender(() -> LibraryBackup.snapshot(PresetStore.get(), CapeStore.get()));
		}

		private <T> T onRender(Supplier<T> work) throws IOException {
			CompletableFuture<T> result = new CompletableFuture<>();
			mc.execute(() -> {
				try {
					result.complete(work.get());
				} catch (RuntimeException e) {
					result.completeExceptionally(e);
				}
			});
			return await(result);
		}

		private static <T> T await(CompletableFuture<T> future) throws IOException {
			try {
				return future.get(RENDER_WAIT_MINUTES, TimeUnit.MINUTES);
			} catch (ExecutionException | TimeoutException e) {
				throw new IOException("the render thread did not answer", e);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IOException("interrupted", e);
			}
		}
	}
}
