package dev.skinset.client;

import dev.skinset.refresh.SessionFetcher;
import dev.skinset.refresh.SessionProfile;
import dev.skinset.refresh.Textures;

import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Asks Mojang's session server for our own signed profile until the skin (or cape) differs from what it was before the
 * upload. Pure scheduling: the network, the clock and the sleeping are injected, so no game is needed to test it.
 * Blocking; run it off the render thread.
 */
public final class SessionPoller {
	public enum Result { CHANGED, TIMEOUT, CANCELLED }

	public interface Sleeper {
		void sleep(long ms) throws InterruptedException;
	}

	/** Waits before probes 1..9; after that {@link #LATER_MS} between probes. */
	static final long[] SCHEDULE_MS = {400, 700, 1000, 1500, 2000, 3000, 5000, 8000, 12000};
	static final long LATER_MS = 20_000;
	/** Total time after which it gives up. */
	static final long TOTAL_MS = 120_000;
	/** Pause after "too many requests" or an error answer. */
	static final long PAUSE_MS = 30_000;

	private final SessionFetcher fetcher;
	private final UUID id;
	private final LongSupplier clock;
	private final Sleeper sleeper;
	private final BooleanSupplier cancelled;
	private Textures before;
	private final String knownSkinHash;

	/** @param before the look before the upload, or null when unknown (then the first answer is taken as that look) */
	public SessionPoller(SessionFetcher fetcher, UUID id, Textures before, LongSupplier clock, Sleeper sleeper, BooleanSupplier cancelled) {
		this(fetcher, id, before, null, clock, sleeper, cancelled);
	}

	/**
	 * @param before        the look before the upload, or null when unknown
	 * @param knownSkinHash the skin hash (last part of the texture link) the account profile available locally showed before the
	 *                      upload, or null. Only used when {@code before} is null: if the very first probe already shows another
	 *                      skin, that counts as the change; otherwise the first answer becomes the baseline and the poll waits.
	 *                      Limitation: the locally known profile can be older than the account's real skin (the player applied
	 *                      skins elsewhere this session), then the first probe may be taken for the change although it is the
	 *                      pre-apply skin; the server only applies it when it differs from what the player shows. With a
	 *                      {@code before} of null and no hash, a skin already changed by the first probe is never noticed.
	 */
	public SessionPoller(SessionFetcher fetcher, UUID id, Textures before, String knownSkinHash, LongSupplier clock, Sleeper sleeper,
						 BooleanSupplier cancelled) {
		this.knownSkinHash = knownSkinHash;
		this.fetcher = fetcher;
		this.id = id;
		this.before = before;
		this.clock = clock;
		this.sleeper = sleeper;
		this.cancelled = cancelled;
	}

	/** CAPS not here yet (null: keep waiting, asked again at every probe) or the server takes signed textures. */
	static boolean wanted(dev.skinset.protocol.Frames.Caps caps) {
		return caps == null || caps.signed();
	}

	/** The hash part of a texture link ({@code .../texture/<hash>}). */
	static String hashOf(String skinUrl) {
		return skinUrl.substring(skinUrl.lastIndexOf('/') + 1);
	}

	/** How long to wait before probe number {@code probe} (0-based). */
	static long delayBefore(int probe) {
		return probe < SCHEDULE_MS.length ? SCHEDULE_MS[probe] : LATER_MS;
	}

	/** Blocks until the look changed (and then hands the new profile over), the time ran out, or it was cancelled. */
	public Result run(Consumer<SessionProfile> onChanged) {
		long start = clock.getAsLong();
		int probe = 0;
		long wait = delayBefore(probe++);
		while (true) {
			try {
				sleeper.sleep(wait);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return Result.CANCELLED;
			}
			if (cancelled.getAsBoolean()) {
				return Result.CANCELLED;
			}
			if (clock.getAsLong() - start > TOTAL_MS) {
				return Result.TIMEOUT;
			}
			SessionFetcher.Answer answer = fetcher.fetch(id);
			if (cancelled.getAsBoolean()) {
				return Result.CANCELLED;
			}
			SessionProfile profile = answer.profile();
			if (profile == null) {
				wait = PAUSE_MS; // rate limited or an error: do not hammer Mojang
				continue;
			}
			Textures now = Textures.decode(profile.value());
			if (now != null) {
				if (before == null) {
					boolean first = knownSkinHash != null && now.skinUrl() != null && !knownSkinHash.equals(hashOf(now.skinUrl()));
					before = now;
					if (first) {
						onChanged.accept(profile);
						return Result.CHANGED;
					}
				} else if (!before.sameLook(now)) {
					onChanged.accept(profile);
					return Result.CHANGED;
				}
			}
			wait = delayBefore(probe++);
		}
	}
}
