package dev.skinset.client;

import dev.skinset.core.ExpectedLook;
import dev.skinset.core.Log;
import dev.skinset.refresh.SessionFetcher;
import dev.skinset.refresh.SessionProfile;
import dev.skinset.refresh.Textures;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Asks Mojang's session server for our own signed profile until it shows the look the upload was answered with
 * ({@link #expecting}), or, when that is unknown, until the skin (or cape) differs from what it was before. With an
 * expected look it also asks twice through the join handshake, which is not the session server's cached profile answer.
 * Pure scheduling: the network, the clock and the sleeping are injected, so no game is needed to test it.
 * Blocking; run it off the render thread.
 */
public final class SessionPoller {
	public enum Result { CHANGED, TIMEOUT, CANCELLED }

	/** Where the profile that was handed over came from. */
	public enum Source {
		JOIN, SESSION;

		@Override
		public String toString() {
			return name().toLowerCase(java.util.Locale.ROOT);
		}
	}

	public interface Sleeper {
		void sleep(long ms) throws InterruptedException;
	}

	/** The two Mojang calls a server login consists of, made for our own account. */
	public interface Handshake {
		/** Tells Mojang that this account joins a server with this id. */
		void join(String serverId) throws Exception;

		/** Our signed profile as a server asking about that id gets it, or null. */
		SessionProfile hasJoined(String serverId) throws Exception;
	}

	/** When, counted from the start, the join handshake is tried: at once, and once more. Never more than these. */
	static final long[] JOIN_AT_MS = {0, 3000};
	/** Waits before probes 1..9; after that {@link #LATER_MS} between probes. */
	static final long[] SCHEDULE_MS = {400, 700, 1000, 1500, 2000, 3000, 5000, 8000, 12000};
	static final long LATER_MS = 20_000;
	/** Total time after which it gives up. */
	static final long TOTAL_MS = 120_000;
	/** Pause after "too many requests" or an error answer. */
	static final long PAUSE_MS = 30_000;
	private static final SecureRandom RANDOM = new SecureRandom();

	private final SessionFetcher fetcher;
	private final UUID id;
	private final LongSupplier clock;
	private final Sleeper sleeper;
	private final BooleanSupplier cancelled;
	private Textures before;
	private final String knownSkinHash;
	private ExpectedLook expected;
	private Handshake handshake;
	private Source source;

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

	/**
	 * Waits for exactly this look instead of for a change; null keeps waiting for a change.
	 *
	 * @param join the join handshake to try as well, or null; unused without an expected look, because a fresh answer
	 *             among cached ones cannot be told apart from a change
	 */
	SessionPoller expecting(ExpectedLook look, Handshake join) {
		expected = look;
		handshake = look == null ? null : join;
		return this;
	}

	/** Where the profile handed over came from; null until one was. */
	Source source() {
		return source;
	}

	/** 40 random hex digits: a server id no server uses. */
	static String randomServerId() {
		byte[] bytes = new byte[20];
		RANDOM.nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}

	/** Blocks until the look is there (and then hands the new profile over), the time ran out, or it was cancelled. */
	public Result run(Consumer<SessionProfile> onChanged) {
		long start = clock.getAsLong();
		int probe = 0;
		int joins = 0;
		long probeAt = start + delayBefore(probe++);
		while (true) {
			boolean joinTurn = handshake != null && joins < JOIN_AT_MS.length && start + JOIN_AT_MS[joins] <= probeAt;
			long wait = (joinTurn ? start + JOIN_AT_MS[joins] : probeAt) - clock.getAsLong();
			if (wait > 0) {
				try {
					sleeper.sleep(wait);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return Result.CANCELLED;
				}
			}
			if (cancelled.getAsBoolean()) {
				return Result.CANCELLED;
			}
			if (clock.getAsLong() - start > TOTAL_MS) {
				return Result.TIMEOUT;
			}
			if (joinTurn) {
				joins++;
				SessionProfile joined = askByJoining();
				if (cancelled.getAsBoolean()) {
					return Result.CANCELLED;
				}
				if (joined != null && isNew(Textures.decode(joined.value()))) {
					source = Source.JOIN;
					onChanged.accept(joined);
					return Result.CHANGED;
				}
				continue;
			}
			SessionFetcher.Answer answer = fetcher.fetch(id);
			if (cancelled.getAsBoolean()) {
				return Result.CANCELLED;
			}
			SessionProfile profile = answer.profile();
			if (profile == null) {
				probeAt = clock.getAsLong() + PAUSE_MS; // rate limited or an error: do not hammer Mojang
				continue;
			}
			if (isNew(Textures.decode(profile.value()))) {
				source = Source.SESSION;
				onChanged.accept(profile);
				return Result.CHANGED;
			}
			probeAt = clock.getAsLong() + delayBefore(probe++);
		}
	}

	/** One join and the question that follows it; null when it failed in any way or was cancelled in between. */
	private SessionProfile askByJoining() {
		String serverId = randomServerId();
		try {
			handshake.join(serverId);
			return cancelled.getAsBoolean() ? null : handshake.hasJoined(serverId);
		} catch (Exception e) {
			// Only the kind of failure: the message of a Mojang error may quote the request.
			Log.LOG.debug("The join check did not work: {}", e.getClass().getSimpleName());
			return null;
		}
	}

	/** Is this the look being waited for? Without an expected look it also takes the first answer as the baseline. */
	private boolean isNew(Textures now) {
		if (now == null) {
			return false;
		}
		if (expected != null) {
			return expected.matches(now);
		}
		if (before == null) {
			boolean first = knownSkinHash != null && now.skinUrl() != null && !knownSkinHash.equals(hashOf(now.skinUrl()));
			before = now;
			return first;
		}
		return !before.sameLook(now);
	}
}
