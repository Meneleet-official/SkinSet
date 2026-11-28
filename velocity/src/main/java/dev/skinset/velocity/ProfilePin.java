package dev.skinset.velocity;

import dev.skinset.refresh.MojangGate;
import dev.skinset.refresh.SessionFetcher;
import dev.skinset.refresh.SessionProfile;
import dev.skinset.refresh.RefreshJobs;
import dev.skinset.refresh.SignatureVerifier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.LongSupplier;

/**
 * Makes the proxy remember a player's new skin, with no Velocity in it. The proxy keeps the profile a player logged in
 * with and hands it to every server they move to, so without this a player who changed their skin would get the old
 * one back on the next server switch. It is asked for when the backend server says the new skin is shown
 * (REFRESH, SHOWN): by then Mojang already hands the new profile out, so one request is enough. If Mojang answers
 * "too many requests" it asks again after a minute, three tries at most. Any other failure ends it: the player
 * keeps the old profile on the proxy until they log in again.
 */
final class ProfilePin {
	static final long RETRY_MILLIS = 60_000;
	static final int MAX_TRIES = 3;
	/** A SHOWN this soon after a signed pin of the same player is that signed profile being shown: no request to Mojang. */
	static final long SIGNED_GRACE_MILLIS = 30_000;

	/** Runs tasks on a background thread. */
	interface Scheduler {
		void later(Runnable task, long millis);
	}

	/** The proxy's players. */
	interface Target {
		boolean online(UUID id);

		/** Puts the signed textures on the player's profile (kept for their next server). */
		void pin(UUID id, SessionProfile profile);
	}

	private final Scheduler scheduler;
	private final SessionFetcher fetcher;
	private final MojangGate gate;
	private final LongSupplier clock;
	private final Target target;
	private final BiPredicate<String, String> verifier;
	/** The poll running for each player; its token tells it from an older poll of the same player that is still waiting on Mojang. */
	private final Map<UUID, Object> running = new HashMap<>();
	/** Each player's last signed pin; also the lock that keeps a pin and the check before it together. */
	private final Map<UUID, Signed> signedAt = new HashMap<>();

	private static final class Signed {
		final long at;
		final long seq;
		/** The backend's SHOWN that follows this pin has been seen. */
		boolean shown;

		Signed(long at, long seq) {
			this.at = at;
			this.seq = seq;
		}
	}

	private long signedSeq;

	ProfilePin(Scheduler scheduler, SessionFetcher fetcher, MojangGate gate, LongSupplier clock, Target target) {
		this(scheduler, fetcher, gate, clock, target, SignatureVerifier::verify);
	}

	/** {@code verifier}: (value, signature) is signed by Mojang; tests use their own key. */
	ProfilePin(Scheduler scheduler, SessionFetcher fetcher, MojangGate gate, LongSupplier clock, Target target,
			   BiPredicate<String, String> verifier) {
		this.verifier = verifier;
		this.scheduler = scheduler;
		this.fetcher = fetcher;
		this.gate = gate;
		this.clock = clock;
		this.target = target;
	}

	/** The new skin of this player is shown on the backend: fetch their profile once and keep it. */
	void request(UUID id) {
		synchronized (signedAt) {
			Signed signed = signedAt.get(id);
			// The first SHOWN soon after a signed pin is that profile being shown. A later one is another change: ask Mojang.
			if (signed != null && !signed.shown && clock.getAsLong() - signed.at < SIGNED_GRACE_MILLIS) {
				signed.shown = true;
				return; // the player's own signed profile is already kept
			}
			if (signed != null) {
				signed.shown = true;
			}
		}
		Object token = new Object();
		synchronized (running) {
			if (running.putIfAbsent(id, token) != null) {
				return; // already on it
			}
		}
		scheduler.later(() -> attempt(id, token, 1), 0);
	}

	/**
	 * The player sent their signed textures: kept at once when Mojang's signature is valid and the profile is this player's
	 * (it must name them, and its links must be Mojang's), with no request to Mojang; a poll running for them is stopped.
	 * Returns whether it was kept.
	 */
	boolean pinSigned(UUID id, SessionProfile profile) {
		if (!RefreshJobs.isMojangId(id) || !target.online(id) || !SignedAcceptance.accept(id, profile, verifier)) {
			return false;
		}
		stop(id);
		synchronized (signedAt) {
			signedAt.put(id, new Signed(clock.getAsLong(), ++signedSeq));
			target.pin(id, profile);
		}
		return true;
	}

	/** The player left the proxy. */
	void forget(UUID id) {
		synchronized (signedAt) {
			signedAt.remove(id);
		}
		stop(id);
	}

	private void stop(UUID id) {
		synchronized (running) {
			running.remove(id);
		}
	}

	private boolean active(UUID id, Object token) {
		synchronized (running) {
			return running.get(id) == token;
		}
	}

	private void finish(UUID id, Object token) {
		synchronized (running) {
			running.remove(id, token);
		}
	}

	private void attempt(UUID id, Object token, int number) {
		if (!active(id, token) || !target.online(id)) {
			finish(id, token);
			return;
		}
		long now = clock.getAsLong();
		if (!gate.tryAcquire(now)) {
			scheduler.later(() -> attempt(id, token, number), Math.max(1, gate.millisUntilNext(now))); // not a try
			return;
		}
		long signedBefore;
		synchronized (signedAt) {
			Signed signed = signedAt.get(id);
			signedBefore = signed == null ? 0 : signed.seq;
		}
		SessionFetcher.Answer answer;
		try {
			answer = fetcher.fetch(id);
		} catch (RuntimeException e) {
			answer = SessionFetcher.Answer.NONE;
		}
		if (answer != null && answer.profile() != null) {
			// The fetch may have taken a while: the player may have left, or sent a newer signed profile meanwhile.
			synchronized (signedAt) {
				Signed signed = signedAt.get(id);
				boolean newer = signed != null && signed.seq != signedBefore;
				if (!newer && active(id, token) && target.online(id)) {
					target.pin(id, answer.profile());
				}
			}
		} else if (answer != null && answer.rateLimited() && number < MAX_TRIES && active(id, token)) {
			scheduler.later(() -> attempt(id, token, number + 1), RETRY_MILLIS);
			return;
		}
		finish(id, token);
	}
}
