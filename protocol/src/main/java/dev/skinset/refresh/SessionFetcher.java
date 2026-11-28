package dev.skinset.refresh;

import java.util.UUID;

/** Asks Mojang's session server for a player's signed profile. Called off the main thread; must not throw. */
public interface SessionFetcher {
	/**
	 * Mojang's answer to one try.
	 *
	 * @param profile     the signed profile, or null when there is none (not found, outage, garbage)
	 * @param rateLimited Mojang said "too many requests"
	 */
	record Answer(SessionProfile profile, boolean rateLimited) {
		public static final Answer NONE = new Answer(null, false);
		public static final Answer RATE_LIMITED = new Answer(null, true);
	}

	Answer fetch(UUID id);
}
