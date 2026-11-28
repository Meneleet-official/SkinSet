package dev.skinset.refresh;

/**
 * One gate for the whole server process in front of Mojang's session server: a token bucket of one token that fills
 * once a second. Every player's poll goes through it, so many players applying skins at once cannot add up to a burst.
 * A refused request is not a failed try: the caller asks again after {@link #millisUntilNext}.
 */
public final class MojangGate {
	public static final long INTERVAL_MILLIS = 1000;

	private long nextAllowed;
	private boolean used;

	/** Takes the token if there is one. */
	public synchronized boolean tryAcquire(long nowMillis) {
		if (used && nowMillis < nextAllowed) {
			return false;
		}
		used = true;
		nextAllowed = nowMillis + INTERVAL_MILLIS;
		return true;
	}

	/** How long until a token is there again (0 when there is one now). */
	public synchronized long millisUntilNext(long nowMillis) {
		return used ? Math.max(0, nextAllowed - nowMillis) : 0;
	}
}
