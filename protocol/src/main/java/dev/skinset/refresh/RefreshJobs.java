package dev.skinset.refresh;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * When to ask Mojang again for a player's profile after they applied a new skin, with no Minecraft in it.
 * At most one poll runs per player, and at most {@link #MAX_ACTIVE_POLLS} run at once (a further player's is refused). A new "applied" during a poll is never dropped: the poll starts its tries over and,
 * if it was about to stop at a skin found before that, goes on looking for the newer one.
 */
public final class RefreshJobs {
	/**
	 * Seconds to wait before each try. Mojang's session server keeps its answer for a profile for about a minute, so the
	 * new skin usually shows up between a few seconds and a little over a minute: tries are close at first, then spaced.
	 * In all, about two and a half minutes. This is the fallback: a client that sends its signed textures (SIGNED_TEXTURES) needs no polling.
	 * Not changed on purpose: the unofficial wiki.vg says "the same profile: once a minute"; a new schedule waits for real data (roadmap R1).
	 */
	public static final int[] WAIT_SECONDS = {1, 1, 2, 3, 5, 8, 10, 15, 20, 30, 45};
	/** After Mojang said "too many requests", wait at least this long. */
	public static final int RATE_LIMITED_WAIT_SECONDS = 30;
	/** One poll asks Mojang at most this often in all, however often the player says "applied" meanwhile. */
	public static final int MAX_FETCHES = 20;

	/** At most this many players are polled at once; one more is {@link #REFUSED} (the player is told GAVE_UP). */
	public static final int MAX_ACTIVE_POLLS = 8;
	/** What {@link #requested} returns when {@link #MAX_ACTIVE_POLLS} polls are running already. */
	public static final long REFUSED = -2;
	/** Two tries for one profile are never closer than this, whatever {@link #WAIT_SECONDS} says. */
	public static final int MIN_SPACING_SECONDS = 1;
	/** {@link #jitterMillis} is below this. */
	public static final long MAX_JITTER_MILLIS = 750;

	/** What to do after an answer: put the fetched skin on the player, and/or ask again after this many seconds (-1 = stop). */
	public record Step(boolean apply, int nextDelaySeconds) {
		public static final Step STOP = new Step(false, -1);
	}

	private static final class Job {
		final long chain;
		int attempt;
		int generation;
		int fetches;

		Job(long chain) {
			this.chain = chain;
		}
	}

	private final Map<UUID, Job> jobs = new HashMap<>();
	private long chains;

	/**
	 * A Mojang account id. Online-mode servers, and servers behind a proxy that forwards Mojang's ids, see these (version 4);
	 * an offline-mode server makes its own ids from the name (version 3) and Bedrock bridges use others still. Asking Mojang
	 * about an id that is not theirs would show someone else's skin, or nothing.
	 */
	public static boolean isMojangId(UUID id) {
		return id != null && id.version() == 4;
	}

	/**
	 * The player says they applied a new skin. Returns the chain of a new poll to start, whose first try is after
	 * {@code WAIT_SECONDS[0]}, -1 when one is already running (it starts its tries over and looks again), or
	 * {@link #REFUSED} when {@link #MAX_ACTIVE_POLLS} other players are being polled.
	 */
	public synchronized long requested(UUID id) {
		Job job = jobs.get(id);
		if (job != null) {
			job.generation++;
			job.attempt = 0;
			return -1;
		}
		if (jobs.size() >= MAX_ACTIVE_POLLS) {
			return REFUSED;
		}
		job = new Job(++chains);
		jobs.put(id, job);
		return job.chain;
	}

	/** A try is about to ask Mojang. Returns what to hand back to {@link #answered}, or -1 when this poll is over. */
	public synchronized int fetching(UUID id, long chain) {
		Job job = jobs.get(id);
		return job == null || job.chain != chain ? -1 : job.generation;
	}

	/**
	 * Mojang answered (or did not). {@code changed}: its answer shows another skin, model or cape than the player shows now.
	 * {@code rateLimited}: Mojang said "too many requests".
	 */
	public synchronized Step answered(UUID id, long chain, int generation, boolean changed, boolean rateLimited) {
		Job job = jobs.get(id);
		if (job == null || job.chain != chain) {
			return Step.STOP;
		}
		if (changed && job.generation == generation) {
			jobs.remove(id);
			return new Step(true, -1);
		}
		// Not there yet, or there is a newer skin to wait for after this one.
		int next = ++job.attempt;
		if (next >= WAIT_SECONDS.length || ++job.fetches >= MAX_FETCHES) {
			jobs.remove(id);
			return new Step(changed, -1);
		}
		int delay = Math.max(MIN_SPACING_SECONDS, WAIT_SECONDS[next]);
		return new Step(changed, rateLimited ? Math.max(delay, RATE_LIMITED_WAIT_SECONDS) : delay);
	}

	/** A little random time (below {@link #MAX_JITTER_MILLIS}) to add to a retry, so polls of many players do not line up. */
	public static long jitterMillis() {
		return ThreadLocalRandom.current().nextLong(MAX_JITTER_MILLIS);
	}

	/** The player left. */
	public synchronized void forget(UUID id) {
		jobs.remove(id);
	}

	public synchronized boolean running(UUID id) {
		return jobs.containsKey(id);
	}
}
