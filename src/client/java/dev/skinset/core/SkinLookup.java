package dev.skinset.core;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Skins for a nickname or UUID: everything Crafty.gg has seen on the player, or else the skin Minecraft has now. */
public final class SkinLookup {
	/** What the player should be told about the list. */
	public enum Note {
		NONE, PARTIAL, CRAFTY_FAILED, CRAFTY_KEY
	}

	public record Found(List<SkinSources.Fetched> skins, Note note) {
	}

	/** Crafty simply does not know this player: nothing went wrong, so nothing to report. */
	private static final Set<String> UNKNOWN = Set.of("skinset.error.no_player", "skinset.error.no_skins");
	/** How long Crafty may stay silent before the skin from Minecraft is shown instead: a blocked service can take far longer to fail. */
	private static final long PATIENCE_MS = 4_000;

	private SkinLookup() {
	}

	/** In the background. Fails, with a {@link SkinException} as the cause, only when Minecraft has no answer either. */
	public static CompletableFuture<Found> find(String player, CraftyApi.Progress progress) {
		AtomicBoolean answered = new AtomicBoolean();
		return find(() -> CraftyApi.skinHistory(player, (done, expected) -> {
			answered.set(true);
			progress.loaded(done, expected);
		}), () -> {
			try {
				return SkinSources.fetch(player);
			} catch (SkinException e) {
				throw new CompletionException(e);
			}
		}, answered::get, PATIENCE_MS);
	}

	/** The two sources are parameters so that the choice between them can be tested without a network. */
	public static CompletableFuture<Found> find(Supplier<CompletableFuture<CraftyApi.History>> crafty, Supplier<SkinSources.Fetched> minecraft) {
		return find(crafty, minecraft, () -> true, 0);
	}

	/** {@code answered}: has Crafty said anything yet? While it has not, Minecraft is asked after {@code patienceMs}. */
	public static CompletableFuture<Found> find(Supplier<CompletableFuture<CraftyApi.History>> crafty, Supplier<SkinSources.Fetched> minecraft,
			BooleanSupplier answered, long patienceMs) {
		CompletableFuture<Found> out = new CompletableFuture<>();
		Once<SkinSources.Fetched> current = new Once<>(minecraft);
		crafty.get().whenComplete((history, error) -> {
			if (error == null) {
				out.complete(new Found(history.skins(), history.complete() ? Note.NONE : Note.PARTIAL));
				return;
			}
			Note note = noteFor(error);
			current.get().whenComplete((skin, failure) -> {
				if (failure != null) {
					out.completeExceptionally(failure);
				} else {
					out.complete(new Found(List.of(skin), note));
				}
			});
		});
		CompletableFuture.delayedExecutor(patienceMs, TimeUnit.MILLISECONDS, Net.IO).execute(() -> {
			if (!out.isDone() && !answered.getAsBoolean()) {
				current.get().thenAccept(skin -> {
					if (!answered.getAsBoolean()) {
						out.complete(new Found(List.of(skin), Note.CRAFTY_FAILED));
					}
				});
			}
		});
		return out;
	}

	/** Started by whichever needs it first, and only once. */
	private static final class Once<T> {
		private final Supplier<T> work;
		private CompletableFuture<T> started;

		Once(Supplier<T> work) {
			this.work = work;
		}

		synchronized CompletableFuture<T> get() {
			if (started == null) {
				started = Net.supply(work);
			}
			return started;
		}
	}

	private static Note noteFor(Throwable error) {
		Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
		if (cause instanceof SkinException e) {
			if (UNKNOWN.contains(e.key())) {
				return Note.NONE;
			}
			if (e.key().equals("skinset.error.crafty_key")) {
				return Note.CRAFTY_KEY;
			}
		}
		return Note.CRAFTY_FAILED;
	}
}
