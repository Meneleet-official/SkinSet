package dev.skinset.velocity;

import dev.skinset.protocol.Frames;
import dev.skinset.protocol.Relay;
import dev.skinset.refresh.SessionProfile;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

/**
 * The proxy's side of the "skinset:look" channel, with no Velocity in it: decides what happens to every frame that
 * passes through the proxy, and relays looks between all players of the network with the shared {@link Relay}.
 * <p>
 * The rule that keeps every frame from reaching a client twice: while the proxy relays, it is the only relay. The
 * HELLO, SHARE and STOP frames a client sends end here and never reach the backend server, so a SkinSet plugin or mod
 * on the backend never learns the player has SkinSet and never sends them anything; and any look frame a backend sends
 * to a client anyway is dropped. Only APPLIED and SIGNED_TEXTURES go on to the backend, where the Paper plugin can show a skin just
 * applied to the account to players without the mod (the proxy cannot show a player again to others; the backend
 * owns that). It is not the client's array that goes on: the proxy checks it (hidden players, a cooldown, a note kept
 * when it came too soon) and {@link #onApplied} then sends the backend a fresh {@link Frames#applied()}. Of the frames a backend sends, only REFRESH (what became of that, for the player's own client) goes on
 * to the client; the proxy also hears its SHOWN to keep the new profile ({@link #onShown}). The proxy answers HELLO
 * with CAPS itself.
 * <p>
 * A player who moves to another server of the network reconnects to it, and the client says HELLO again; the shared
 * {@link Relay} only brings a player up to date once, so this class re-sends the looks of everyone else then.
 */
final class ProxyRelay {
	/** What the proxy does with a frame after this class has seen it. */
	enum Route {
		/** Taken care of here: not passed on. */
		HANDLED,
		/** Passed on unchanged (to the backend for a client's frame, to the client for a backend's one). */
		FORWARD,
		/** Malformed, or of a kind or version the proxy ignores: not passed on either. */
		DROPPED
	}

	private final Relay relay;
	private final boolean enabled;
	/** The REMOTE frame of every look the relay holds now, by player: what a player who comes back must be sent. */
	private final Map<UUID, byte[]> looks = new HashMap<>();
	/** Players who have said HELLO since they joined the proxy. */
	private final Set<UUID> greeted = new HashSet<>();
	/** When each player was last brought up to date again: a repeated HELLO within this long of it is not answered. */
	private final Map<UUID, Long> caughtUp = new HashMap<>();
	private static final long CATCH_UP_COOLDOWN_MILLIS = 5_000;

	private volatile Consumer<UUID> onShown = id -> {
	};
	private volatile Consumer<UUID> onApplied = id -> {
	};
	private volatile BiConsumer<UUID, SessionProfile> onSigned = (id, profile) -> {
	};
	private final boolean refresh;
	/** Players an admin hid: their signed textures are not even looked at. */
	private final Set<UUID> hidden = new HashSet<>();
	/** Players whose signed textures are being checked now: one at a time each, the next frame is dropped. */
	private final Set<UUID> checking = new HashSet<>();
	/** Set by the relay's listener while {@link #relay} handles a frame (under the lock), run after the lock is let go. */
	private Runnable afterHandle;
	private volatile BiPredicate<UUID, SessionProfile> acceptance = SignedAcceptance::accept;
	private volatile Executor checker = Runnable::run;

	/** @param refresh the network shows a new skin to players without the mod (told to clients in CAPS) */
	ProxyRelay(boolean enabled, boolean refresh, long minIntervalMillis) {
		this(enabled, refresh, minIntervalMillis, Relay.DEFAULT_APPLIED_COOLDOWN_MILLIS);
	}

	/** @param appliedCooldownMillis how long a player must wait between two "applied" */
	ProxyRelay(boolean enabled, boolean refresh, long minIntervalMillis, long appliedCooldownMillis) {
		this.enabled = enabled;
		this.refresh = refresh;
		// The signed textures are taken exactly when the network refreshes (told to clients in CAPS together with refresh).
		this.relay = new Relay(enabled, refresh, refresh, minIntervalMillis, appliedCooldownMillis);
		this.relay.onApplied(id -> onApplied.accept(id));
		this.relay.onSigned((id, profile) -> {
			if (refresh) {
				afterHandle = () -> onSigned.accept(id, profile); // not under the lock: it pins and sends to the backend
			}
		});
	}

	/**
	 * Who checks a player's signed textures (Mojang's signature, the payload, the links) and where: an executor that is not the
	 * connection's thread. Defaults to the calling thread, which tests use.
	 */
	void checkOn(Executor executor, BiPredicate<UUID, SessionProfile> acceptance) {
		this.checker = executor;
		this.acceptance = acceptance;
	}

	/**
	 * Called when a player's signed textures are accepted (not hidden, not too often, the player joined): the proxy sends the
	 * backend a new {@link Frames#signedTextures} for them, built from the parsed value and signature, and may keep them itself.
	 * Only profiles that passed the check set with {@link #checkOn} reach it, and it is called outside this class's lock.
	 */
	void onSigned(BiConsumer<UUID, SessionProfile> listener) {
		this.onSigned = listener;
	}

	/**
	 * Called when a player's "applied" is accepted (at once, or later from {@link #tick} when it came too soon): the
	 * proxy sends the backend a new {@link Frames#applied()} for them.
	 */
	void onApplied(Consumer<UUID> listener) {
		this.onApplied = listener;
	}

	/** Called when a backend server tells a player their new skin is shown there. */
	void onShown(Consumer<UUID> listener) {
		this.onShown = listener;
	}

	boolean enabled() {
		return enabled;
	}

	/** Called when a player is first known to have SkinSet (see {@link Relay#onAware}). */
	void onAware(Consumer<UUID> listener) {
		relay.onAware(listener);
	}

	synchronized void join(Relay.Peer peer) {
		relay.join(peer);
	}

	/** A player left the proxy (not just one server of it). */
	synchronized void leave(UUID id) {
		looks.remove(id);
		hidden.remove(id);
		checking.remove(id);
		greeted.remove(id);
		caughtUp.remove(id);
		relay.leave(id);
	}

	/** A frame a client sent on the channel. {@code now} is the clock in milliseconds. */
	Route fromClient(Relay.Peer from, byte[] data, long now) {
		if (!enabled) {
			return Route.FORWARD;
		}
		Frames.Message message;
		try {
			message = Frames.fromClient(data);
		} catch (Frames.BadFrame e) {
			return Route.DROPPED;
		}
		if (message instanceof Frames.SignedTextures signed) {
			return fromClientSigned(from, signed, now);
		}
		return fromClientLocked(from, message, data, now);
	}

	/**
	 * Signed textures: the RSA check and the JSON are done off the lock and off the calling thread; only a profile that was
	 * accepted goes into the relay (and so on to the pin and the backend). The frame itself is never passed on.
	 */
	private Route fromClientSigned(Relay.Peer from, Frames.SignedTextures signed, long now) {
		UUID id = from.id();
		synchronized (this) {
			if (hidden.contains(id)) {
				return Route.DROPPED;
			}
			if (!refresh || !checking.add(id)) {
				return Route.HANDLED; // nothing takes signed textures here, or the last frame of this player is still being checked
			}
		}
		byte[] frame = Frames.signedTextures(signed.value(), signed.signature());
		SessionProfile profile = new SessionProfile(signed.value(), signed.signature());
		try {
			checker.execute(() -> {
				Runnable after = null;
				try {
					if (acceptance.test(id, profile)) {
						synchronized (this) {
							afterHandle = null;
							if (checking.contains(id) && !hidden.contains(id)) {
								relay.handle(from, frame, now);
							}
							after = afterHandle;
							afterHandle = null;
						}
					}
				} catch (RuntimeException ignored) {
					// a frame that cannot be checked is not taken
				} finally {
					synchronized (this) {
						checking.remove(id);
					}
				}
				if (after != null) {
					after.run();
				}
			});
		} catch (RuntimeException rejected) {
			synchronized (this) {
				checking.remove(id);
			}
		}
		return Route.HANDLED;
	}

	private synchronized Route fromClientLocked(Relay.Peer from, Frames.Message message, byte[] data, long now) {
		boolean again = message instanceof Frames.Hello && !greeted.add(from.id());
		Relay.Result result = relay.handle(from, data, now);
		if (result == Relay.Result.RATE_LIMITED && message instanceof Frames.Share share) {
			looks.put(from.id(), Frames.remote(from.id(), share.look())); // the relay sends it later, see tick
		}
		if (result != Relay.Result.OK) {
			return result == Relay.Result.RATE_LIMITED ? Route.HANDLED : Route.DROPPED;
		}
		if (message instanceof Frames.Applied) {
			return Route.HANDLED; // the relay's listener has had the backend sent a canonical APPLIED
		}
		switch (message) {
			case Frames.Share share -> looks.put(from.id(), Frames.remote(from.id(), share.look()));
			case Frames.Stop ignored -> looks.remove(from.id());
			default -> {
			}
		}
		if (again) {
			Long last = caughtUp.get(from.id());
			if (last == null || now - last >= CATCH_UP_COOLDOWN_MILLIS) {
				caughtUp.put(from.id(), now);
				catchUp(from);
			}
		}
		return Route.HANDLED;
	}

	/**
	 * A frame a backend server sent to the client {@code to} on the channel. While the proxy relays, only REFRESH goes
	 * on; with the proxy off everything does.
	 */
	Route fromBackend(UUID to, byte[] data) {
		Frames.Message message = null;
		try {
			message = Frames.fromServer(data);
		} catch (Frames.BadFrame ignored) {
			// not a frame of ours
		}
		if (message instanceof Frames.Refresh refreshed) {
			if (refreshed.outcome() == Frames.Outcome.SHOWN) {
				onShown.accept(to);
			}
			return Route.FORWARD;
		}
		return enabled ? Route.DROPPED : Route.FORWARD;
	}

	/** Call about once a second (see {@link Relay#tick}). */
	synchronized void tick(long now) {
		relay.tick(now);
	}

	/** Admin: this player's look is not shared until {@link #show}. */
	synchronized void hide(UUID id) {
		hidden.add(id);
		looks.remove(id);
		relay.hide(id);
	}

	/** Admin: this player may share their look again. */
	synchronized void show(UUID id) {
		hidden.remove(id);
		relay.show(id);
	}

	/** For tests: how many players currently share a look. */
	synchronized int sharing() {
		return relay.sharing();
	}

	/** The player is on another server now and may have forgotten what the others wear: tell them again. */
	private void catchUp(Relay.Peer to) {
		for (Map.Entry<UUID, byte[]> look : looks.entrySet()) {
			if (look.getKey().equals(to.id())) {
				continue;
			}
			try {
				to.send(look.getValue());
			} catch (RuntimeException ignored) {
				// A connection that is closing: the player gets everything again when they come back.
			}
		}
	}
}
