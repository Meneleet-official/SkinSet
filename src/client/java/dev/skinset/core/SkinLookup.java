package dev.skinset.core;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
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

	private SkinLookup() {
	}

	/** In the background. Fails, with a {@link SkinException} as the cause, only when Minecraft has no answer either. */
	public static CompletableFuture<Found> find(String player, CraftyApi.Progress progress) {
		return find(() -> CraftyApi.skinHistory(player, progress), () -> {
			try {
				return SkinSources.fetch(player);
			} catch (SkinException e) {
				throw new CompletionException(e);
			}
		});
	}

	/** The two sources are parameters so that the choice between them can be tested without a network. */
	public static CompletableFuture<Found> find(Supplier<CompletableFuture<CraftyApi.History>> crafty, Supplier<SkinSources.Fetched> minecraft) {
		return crafty.get().<CompletableFuture<Found>>handle((history, error) -> {
			if (error == null) {
				return CompletableFuture.completedFuture(new Found(history.skins(), history.complete() ? Note.NONE : Note.PARTIAL));
			}
			Note note = noteFor(error);
			return CompletableFuture.supplyAsync(() -> new Found(List.of(minecraft.get()), note));
		}).thenCompose(Function.identity());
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
