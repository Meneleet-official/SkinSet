package dev.skinset.protocol;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The server's side of the channel, with no Minecraft in it: remembers what each SkinSet player wears (in memory only,
 * gone when they leave), tells the others at once, and brings a player who just joined up to date.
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
		/** Too soon after this player's last look. */
		RATE_LIMITED
	}

	private static final class Member {
		Peer peer;
		boolean aware;
		Look look;
		long lastShare = Long.MIN_VALUE;
		long lastApplied = Long.MIN_VALUE;

		Member(Peer peer) {
			this.peer = peer;
		}
	}

	/** A player can ask for a refresh of their skin from Mojang this often at most. */
	private static final long APPLIED_COOLDOWN_MILLIS = 15_000;

	private final Map<UUID, Member> members = new HashMap<>();
	private volatile boolean enabled;
	private volatile long minIntervalMillis;
	private volatile Consumer<UUID> onApplied = id -> {
	};
	private volatile Consumer<UUID> onAware = id -> {
	};

	public Relay(boolean enabled, long minIntervalMillis) {
		this.enabled = enabled;
		this.minIntervalMillis = minIntervalMillis;
	}

	public void configure(boolean enabled, long minIntervalMillis) {
		this.enabled = enabled;
		this.minIntervalMillis = minIntervalMillis;
	}

	/** Called (on the thread that handles frames) when a player says they applied a new skin to their account. */
	public void onApplied(Consumer<UUID> listener) {
		this.onApplied = listener;
	}

	/** Called when a player is first known to have SkinSet (said hello or shared a look). */
	public void onAware(Consumer<UUID> listener) {
		this.onAware = listener;
	}

	/** A player joined. If their first frame came before this call, what it said is kept. */
	public synchronized void join(Peer peer) {
		Member known = members.get(peer.id());
		if (known == null) {
			members.put(peer.id(), new Member(peer));
		} else {
			known.peer = peer;
		}
	}

	public synchronized void leave(UUID id) {
		Member gone = members.remove(id);
		if (gone != null && gone.look != null) {
			broadcast(Frames.gone(id), id);
		}
	}

	/** What the server got from {@code from} on the channel. {@code now} is the clock in milliseconds. */
	public synchronized Result handle(Peer from, byte[] data, long now) {
		if (!enabled) {
			return Result.IGNORED;
		}
		Member member = members.get(from.id());
		if (member == null) {
			member = new Member(from);
			members.put(from.id(), member);
		}
		Frames.Message message;
		try {
			message = Frames.fromClient(data);
		} catch (Frames.BadFrame e) {
			return e.getMessage().startsWith("version") ? Result.IGNORED : Result.BAD;
		}
		switch (message) {
			case Frames.Hello ignored -> {
				becomeAware(member);
			}
			case Frames.Share share -> {
				if (member.lastShare != Long.MIN_VALUE && now - member.lastShare < minIntervalMillis) {
					return Result.RATE_LIMITED;
				}
				member.lastShare = now;
				member.look = share.look();
				becomeAware(member);
				broadcast(Frames.remote(from.id(), share.look()), from.id());
			}
			case Frames.Stop ignored -> {
				if (member.look != null) {
					member.look = null;
					broadcast(Frames.gone(from.id()), from.id());
				}
			}
			case Frames.Applied ignored -> {
				if (now - member.lastApplied >= APPLIED_COOLDOWN_MILLIS || member.lastApplied == Long.MIN_VALUE) {
					member.lastApplied = now;
					onApplied.accept(from.id());
				} else {
					return Result.RATE_LIMITED;
				}
			}
			default -> {
				return Result.IGNORED;
			}
		}
		return Result.OK;
	}

	/** A player who has said hello (or shared) is told what the others wear, once. */
	private void becomeAware(Member member) {
		if (member.aware) {
			return;
		}
		member.aware = true;
		onAware.accept(member.peer.id());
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
