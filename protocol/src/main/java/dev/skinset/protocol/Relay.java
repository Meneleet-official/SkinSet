package dev.skinset.protocol;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import dev.skinset.refresh.SessionProfile;

/**
 * The server's side of the channel, with no Minecraft in it: remembers what each SkinSet player wears (in memory only,
 * gone when they leave; only an admin's hiding of a player outlives that), tells the others at once, and brings a player who just joined up to date.
 * The player of every look is the connection it came from, so nobody can wear a look as someone else.
 */
public final class Relay {
	/** A connected player. {@link #send} puts one frame on the channel to them; it may be called from any thread. */
	public interface Peer {
		UUID id();

		void send(byte[] frame);
	}

	public enum Result {
		OK,
		/** Sharing is switched off on this server, or the frame is of a kind or version this server ignores. */
		IGNORED,
		/** Malformed or unacceptable look. */
		BAD,
		/** Too soon after this player's last look (a look is kept and sent by {@link #tick}) or last "applied". */
		RATE_LIMITED
	}

	private static final class Member {
		Peer peer;
		boolean aware;
		/** True once a valid frame came from this connection: the client has SkinSet (also with sharing off). */
		boolean mod;
		/** When CAPS was last sent to this connection (after a send that worked), or MIN_VALUE. */
		long capsAt = Long.MIN_VALUE;
		/** When this connection last got all the others' looks (the first time, or for a repeated HELLO), or MIN_VALUE. */
		long caughtUpAt = Long.MIN_VALUE;
		/** Which of {@link #CATCH_UP_SPACING_MILLIS} has to pass after that. */
		int catchUpStep;
		/** When the last HELLO came, or MIN_VALUE. */
		long helloAt = Long.MIN_VALUE;
		/** A repeated HELLO came too soon after that: answered by {@link #tick}. */
		boolean catchUpPending;
		/** The player moved to another server: the next catch-up waits only {@link #SWITCH_SPACING_MILLIS}. */
		boolean switched;
		/** False while only a frame has come and the server has not yet called {@link #join}. */
		boolean joined;
		long seenAt;
		Look look;
		/** A look that arrived too soon after the last one: sent when the interval has passed, the newest wins. */
		Look pending;
		long lastShare = Long.MIN_VALUE;

		Member(Peer peer, boolean joined, long seenAt) {
			this.peer = peer;
			this.joined = joined;
			this.seenAt = seenAt;
		}
	}

	/** Default of {@link #appliedCooldownMillis}: a player can ask for a refresh of their skin from Mojang this often at most, also across a rejoin. */
	public static final long DEFAULT_APPLIED_COOLDOWN_MILLIS = 4_000;
	/** A player's signed textures are taken this often at most (frames sooner than this are dropped). */
	private static final long SIGNED_SPACING_MILLIS = 1_000;
	/** A frame from a player who has not joined (or just left) is kept this long, then forgotten. */
	private static final long GHOST_MILLIS = 30_000;
	/** HELLO is answered with CAPS at most this often per player, so a client that repeats HELLO cannot make the server flood it. */
	private static final long CAPS_SPACING_MILLIS = 2_000;
	/**
	 * The answer to a repeated HELLO is every look, so it backs off: the first comes this long after the looks of the first
	 * HELLO at the soonest, the next ones after longer waits; a sooner HELLO is answered when the wait is over. The first
	 * wait is longer than the five seconds after which a client that got no CAPS says HELLO again.
	 */
	private static final long[] CATCH_UP_SPACING_MILLIS = {10_000, 30_000, 60_000};
	/** After this long without a HELLO the waits start from the shortest again (so does a rejoin). */
	private static final long CATCH_UP_QUIET_MILLIS = 60_000;
	/** The least time between the looks a player got and the ones sent after a server switch, so hopping cannot amplify. */
	private static final long SWITCH_SPACING_MILLIS = 5_000;
	private static final long UNSTAMPED = Long.MIN_VALUE;

	private final Map<UUID, Member> members = new HashMap<>();
	/** When each player last applied a skin; outlives the member. */
	private final Map<UUID, Long> appliedAt = new HashMap<>();
	/** Players who left; their late frames are dropped. The value is the time of the first call after they left. */
	private final Map<UUID, Long> left = new HashMap<>();
	/** Players whose "applied" came too soon: handled by {@link #tick} when their cooldown has passed. */
	private final Set<UUID> pendingApplied = new HashSet<>();
	/** Hidden by an admin: stays across a leave and a rejoin, until {@link #show} or a restart (memory only). */
	private final Set<UUID> hidden = new HashSet<>();
	private volatile boolean enabled;
	private volatile boolean refresh;
	private volatile boolean signed;
	private volatile long minIntervalMillis;
	private volatile long appliedCooldownMillis = DEFAULT_APPLIED_COOLDOWN_MILLIS;
	/** When each player's last SIGNED_TEXTURES was taken; forgotten with {@link #prune}. */
	private final Map<UUID, Long> signedAt = new HashMap<>();
	private volatile BiConsumer<UUID, SessionProfile> onSigned = (id, profile) -> {
	};
	private volatile Consumer<UUID> onApplied = id -> {
	};
	private volatile Consumer<UUID> onAware = id -> {
	};

	public Relay(boolean enabled, long minIntervalMillis) {
		this(enabled, false, minIntervalMillis);
	}

	/** {@code refresh}: this server updates the skin of players without the mod from Mojang (told to clients in CAPS). */
	public Relay(boolean enabled, boolean refresh, long minIntervalMillis) {
		this.enabled = enabled;
		this.refresh = refresh;
		this.minIntervalMillis = minIntervalMillis;
	}

	/** {@code signed}: this server takes the player's signed textures (told to clients in CAPS; set together with {@code refresh}). */
	public Relay(boolean enabled, boolean refresh, boolean signed, long minIntervalMillis) {
		this(enabled, refresh, minIntervalMillis);
		this.signed = signed;
	}

	public Relay(boolean enabled, boolean refresh, boolean signed, long minIntervalMillis, long appliedCooldownMillis) {
		this(enabled, refresh, signed, minIntervalMillis);
		this.appliedCooldownMillis = Math.max(0, appliedCooldownMillis);
	}

	/** Sets how long a player must wait between two "applied" (default {@link #DEFAULT_APPLIED_COOLDOWN_MILLIS}). */
	public void configure(long appliedCooldownMillis) {
		this.appliedCooldownMillis = Math.max(0, appliedCooldownMillis);
	}

	public void configure(boolean enabled, boolean refresh, boolean signed, long minIntervalMillis, long appliedCooldownMillis) {
		configure(enabled, refresh, minIntervalMillis);
		this.signed = signed;
		configure(appliedCooldownMillis);
	}

	public void configure(boolean enabled, long minIntervalMillis) {
		this.enabled = enabled;
		this.minIntervalMillis = minIntervalMillis;
	}

	public void configure(boolean enabled, boolean refresh, long minIntervalMillis) {
		this.enabled = enabled;
		this.refresh = refresh;
		this.minIntervalMillis = minIntervalMillis;
	}

	/** Called (on the thread that handles frames) when a player says they applied a new skin to their account. */
	public void onApplied(Consumer<UUID> listener) {
		this.onApplied = listener;
	}

	/**
	 * Called (on the thread that handles frames) with the signed textures a player sent. The player is the connection's, never
	 * one the frame names. The profile is NOT verified here: the listener must check the signature and the owner.
	 */
	public void onSigned(BiConsumer<UUID, SessionProfile> listener) {
		this.onSigned = listener;
	}

	/** Called when a player is first known to have SkinSet (said hello or shared a look). */
	public void onAware(Consumer<UUID> listener) {
		this.onAware = listener;
	}

	/** A player joined. If their first frame came before this call, what it said is kept. */
	public synchronized void join(Peer peer) {
		left.remove(peer.id());
		Member known = members.get(peer.id());
		if (known == null) {
			members.put(peer.id(), new Member(peer, true, 0));
		} else {
			known.peer = peer;
			known.joined = true;
		}
	}

	/**
	 * Behind a proxy: the player moved to another server and their client forgot the looks. The waits of repeated HELLOs
	 * start again, and the next answer comes {@link #SWITCH_SPACING_MILLIS} after the last at the soonest.
	 */
	public synchronized void switched(UUID id) {
		Member member = members.get(id);
		if (member != null) {
			member.catchUpStep = 0;
			member.switched = true;
		}
	}

	/** A player left. Their frames are dropped for the next 30 seconds (counted from the next call that has a clock). */
	public synchronized void leave(UUID id) {
		forget(id);
		left.put(id, UNSTAMPED);
	}

	/** Same as {@link #leave(UUID)}, with the clock of {@link #handle}, so the 30 seconds start now. */
	public synchronized void leave(UUID id, long now) {
		forget(id);
		left.put(id, now);
	}

	private void forget(UUID id) {
		pendingApplied.remove(id);
		signedAt.remove(id);
		Member gone = members.remove(id);
		if (gone != null && gone.look != null) {
			broadcast(Frames.gone(id), id);
		}
	}

	/** What the server got from {@code from} on the channel (signed textures are taken even with sharing off, like "applied"). {@code now} is the clock in milliseconds. */
	public synchronized Result handle(Peer from, byte[] data, long now) {
		stamp(now);
		if (left.containsKey(from.id())) {
			return Result.IGNORED; // a late frame of a player who has left must not bring them back as a ghost
		}
		Frames.Message message;
		try {
			message = Frames.fromClient(data);
		} catch (Frames.BadFrame e) {
			if (!enabled) {
				return Result.IGNORED;
			}
			touch(from, now);
			return e.getMessage().startsWith("version") ? Result.IGNORED : Result.BAD;
		}
		// With sharing off, only "hello" (answered with the capabilities) and "applied" are still heard: showing the
		// new account skin to everyone needs no sharing; the same holds for the signed textures (never from a hidden player).
		if (!enabled && !(message instanceof Frames.Hello) && !(message instanceof Frames.Applied)
				&& !(message instanceof Frames.SignedTextures)) {
			return Result.IGNORED;
		}
		if (message instanceof Frames.SignedTextures && hidden.contains(from.id())) {
			return Result.IGNORED;
		}
		Member member = touch(from, now);
		member.mod = true;
		switch (message) {
			case Frames.Hello ignored -> {
				sendCaps(member, now);
				if (member.helloAt != Long.MIN_VALUE && now - member.helloAt >= CATCH_UP_QUIET_MILLIS) {
					member.catchUpStep = 0;
				}
				member.helloAt = now;
				if (enabled) {
					if (member.aware) {
						catchUp(member, now);
					} else {
						becomeAware(member, now);
					}
				}
			}
			case Frames.Share share -> {
				if (hidden.contains(from.id())) {
					member.pending = null;
					return Result.IGNORED;
				}
				if (share.look().equals(member.look)) {
					member.pending = null;
					becomeAware(member, now);
					return Result.OK;
				}
				if (member.lastShare != Long.MIN_VALUE && now - member.lastShare < minIntervalMillis) {
					member.pending = share.look();
					return Result.RATE_LIMITED;
				}
				member.pending = null;
				publish(member, share.look(), now);
			}
			case Frames.Stop ignored -> {
				member.pending = null;
				if (member.look != null) {
					member.look = null;
					broadcast(Frames.gone(from.id()), from.id());
				}
			}
			case Frames.Applied ignored -> {
				if (hidden.contains(from.id())) {
					pendingApplied.remove(from.id());
					return Result.IGNORED;
				}
				Long last = appliedAt.get(from.id());
				if (last == null || now - last >= appliedCooldownMillis) {
					pendingApplied.remove(from.id());
					appliedAt.put(from.id(), now);
					onApplied.accept(from.id());
				} else {
					pendingApplied.add(from.id()); // not lost: tick handles it when the cooldown has passed
					return Result.RATE_LIMITED;
				}
			}
			case Frames.SignedTextures textures -> {
				if (!member.joined) {
					return Result.IGNORED; // the server has not told us this player joined yet
				}
				Long last = signedAt.get(from.id());
				if (last != null && now - last < SIGNED_SPACING_MILLIS) {
					return Result.RATE_LIMITED;
				}
				signedAt.put(from.id(), now);
				onSigned.accept(from.id(), new SessionProfile(textures.value(), textures.signature()));
			}
			default -> {
				return Result.IGNORED;
			}
		}
		return Result.OK;
	}

	private Member touch(Peer from, long now) {
		Member member = members.get(from.id());
		if (member == null) {
			member = new Member(from, false, now);
			members.put(from.id(), member);
		}
		if (!member.joined) {
			member.seenAt = now;
		}
		return member;
	}

	private void publish(Member member, Look look, long now) {
		member.lastShare = now;
		member.look = look;
		becomeAware(member, now);
		broadcast(Frames.remote(member.peer.id(), look), member.peer.id());
	}

	/** Answers every HELLO, but not more than once per {@link #CAPS_SPACING_MILLIS}; counted as sent only when the send worked. */
	private void sendCaps(Member member, long now) {
		if (member.capsAt != Long.MIN_VALUE && now - member.capsAt < CAPS_SPACING_MILLIS) {
			return;
		}
		try {
			member.peer.send(Frames.caps(enabled, refresh, signed));
			member.capsAt = now;
		} catch (RuntimeException ignored) {
			// A connection that cannot take it now: the client says HELLO again and gets CAPS then.
		}
	}

	/**
	 * Call about once a second: sends looks and handles repeated HELLOs and "applied" notes that were held back, forgets players
	 * who never joined,
	 * and forgets cooldowns and left players whose time has passed.
	 */
	public synchronized void tick(long now) {
		stamp(now);
		if (enabled) {
			for (Member member : new ArrayList<>(members.values())) {
				if (member.pending != null && !hidden.contains(member.peer.id())
						&& (member.lastShare == Long.MIN_VALUE || now - member.lastShare >= minIntervalMillis)) {
					Look look = member.pending;
					member.pending = null;
					publish(member, look, now);
				}
				if (member.catchUpPending) {
					catchUp(member, now);
				}
			}
		}
		for (UUID id : new ArrayList<>(pendingApplied)) {
			Long last = appliedAt.get(id);
			if (hidden.contains(id)) {
				pendingApplied.remove(id);
			} else if (last == null || now - last >= appliedCooldownMillis) {
				pendingApplied.remove(id);
				appliedAt.put(id, now);
				onApplied.accept(id);
			}
		}
		prune(now);
	}

	/** Forgets what is no longer needed. Also done by {@link #tick}. */
	public synchronized void prune(long now) {
		stamp(now);
		signedAt.values().removeIf(at -> now - at >= SIGNED_SPACING_MILLIS);
		appliedAt.values().removeIf(at -> now - at >= appliedCooldownMillis);
		left.values().removeIf(at -> now - at >= GHOST_MILLIS);
		for (Member member : new ArrayList<>(members.values())) {
			if (!member.joined && now - member.seenAt > GHOST_MILLIS) {
				members.remove(member.peer.id());
				pendingApplied.remove(member.peer.id());
				if (member.look != null) {
					broadcast(Frames.gone(member.peer.id()), member.peer.id());
				}
			}
		}
	}

	/** Gives the players who left through {@link #leave(UUID)} the time of the first call after it. */
	private void stamp(long now) {
		if (!left.isEmpty()) {
			left.replaceAll((id, at) -> at == UNSTAMPED ? now : at);
		}
	}

	/**
	 * Admin: hides this player's look from everyone and drops what they share (and their "applied") until {@link #show}
	 * or a server restart. It survives the player leaving and joining again.
	 */
	public synchronized void hide(UUID id) {
		hidden.add(id);
		pendingApplied.remove(id);
		Member member = members.get(id);
		if (member != null) {
			member.pending = null;
			if (member.look != null) {
				member.look = null;
				broadcast(Frames.gone(id), id);
			}
		}
	}

	/** Admin: lets this player share again (they have to share again to be seen). */
	public synchronized void show(UUID id) {
		hidden.remove(id);
	}

	/** The players hidden by an admin. */
	public synchronized Set<UUID> hidden() {
		return new HashSet<>(hidden);
	}

	/** The first HELLO (or share) of a connection: the player is told what the others wear. */
	private void becomeAware(Member member, long now) {
		if (member.aware) {
			return;
		}
		member.aware = true;
		member.caughtUpAt = now;
		onAware.accept(member.peer.id());
		sendLooks(member);
	}

	/**
	 * A further HELLO: the client may have dropped the looks (sharing was off) or forgotten them (it changed servers behind a
	 * proxy), so they are sent again, spaced by {@link #CATCH_UP_SPACING_MILLIS}. The client may say it only once, so
	 * a HELLO that comes sooner is not dropped but left for {@link #tick}.
	 */
	private void catchUp(Member member, long now) {
		long wait = member.switched ? SWITCH_SPACING_MILLIS : CATCH_UP_SPACING_MILLIS[member.catchUpStep];
		if (now - member.caughtUpAt < wait) {
			member.catchUpPending = true;
			return;
		}
		member.catchUpPending = false;
		member.caughtUpAt = now;
		if (member.switched) {
			member.switched = false; // the waits go on as after the first HELLO of a connection
		} else {
			member.catchUpStep = Math.min(member.catchUpStep + 1, CATCH_UP_SPACING_MILLIS.length - 1);
		}
		sendLooks(member);
	}

	/** Every look worn by someone else; a hidden player has none (see {@link #hide}). */
	private void sendLooks(Member member) {
		for (Member other : new ArrayList<>(members.values())) {
			if (other != member && other.look != null) {
				deliver(member, Frames.remote(other.peer.id(), other.look));
			}
		}
	}

	private void broadcast(byte[] frame, UUID except) {
		List<Member> targets = new ArrayList<>(members.values());
		for (Member m : targets) {
			if (m.aware && !m.peer.id().equals(except)) {
				deliver(m, frame);
			}
		}
	}

	private static void deliver(Member to, byte[] frame) {
		try {
			to.peer.send(frame);
		} catch (RuntimeException ignored) {
			// A player whose connection is closing must not stop the others from getting the frame.
		}
	}

	/** True if this player's client has sent a valid SkinSet frame (HELLO or other) on this connection. */
	public synchronized boolean hasMod(UUID id) {
		Member member = members.get(id);
		return member != null && member.mod;
	}

	/** For tests and the admin command: how many players currently share a look. */
	public synchronized int sharing() {
		int n = 0;
		for (Member m : members.values()) {
			if (m.look != null) {
				n++;
			}
		}
		return n;
	}
}
