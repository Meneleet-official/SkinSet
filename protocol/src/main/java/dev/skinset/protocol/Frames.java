package dev.skinset.protocol;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.UUID;

/**
 * The bytes on the "skinset:look" channel. Every frame starts with the protocol version and a type.
 * <pre>
 * HELLO  (client to server)  : version, 1
 * SHARE  (client to server)  : version, 2, flags, skinLen(int), skin, [capeLen(int), cape]
 * STOP   (client to server)  : version, 3
 * REMOTE (server to client)  : version, 4, uuid(16), flags, skinLen(int), skin, [capeLen(int), cape]
 * GONE   (server to client)  : version, 5, uuid(16)
 * APPLIED (client to server) : version, 6   (the player has just applied a new skin to their Mojang account)
 * flags: bit 0 slim, bit 1 cape follows, bit 2 hide cape
 * </pre>
 * The player in a REMOTE or GONE frame is always the one the server saw, never one the sender claimed.
 */
public final class Frames {
	private static final int HELLO = 1;
	private static final int SHARE = 2;
	private static final int STOP = 3;
	private static final int REMOTE = 4;
	private static final int GONE = 5;
	private static final int APPLIED = 6;

	private static final int SLIM = 1;
	private static final int CAPE = 2;
	private static final int HIDE_CAPE = 4;

	public sealed interface Message permits Hello, Share, Stop, Applied, Remote, Gone {
	}

	public record Hello() implements Message {
	}

	public record Share(Look look) implements Message {
	}

	public record Stop() implements Message {
	}

	public record Applied() implements Message {
	}

	public record Remote(UUID who, Look look) implements Message {
	}

	public record Gone(UUID who) implements Message {
	}

	/** A frame that is malformed, too large, of another version or carries an unacceptable look. */
	public static final class BadFrame extends Exception {
		public BadFrame(String message) {
			super(message);
		}
	}

	private Frames() {
	}

	public static byte[] hello() {
		return new byte[]{Protocol.VERSION, HELLO};
	}

	public static byte[] applied() {
		return new byte[]{Protocol.VERSION, APPLIED};
	}

	public static byte[] stop() {
		return new byte[]{Protocol.VERSION, STOP};
	}

	public static byte[] share(Look look) {
		return look(SHARE, null, look);
	}

	public static byte[] remote(UUID who, Look look) {
		return look(REMOTE, who, look);
	}

	public static byte[] gone(UUID who) {
		ByteBuffer b = ByteBuffer.allocate(2 + 16);
		b.put((byte) Protocol.VERSION).put((byte) GONE);
		putUuid(b, who);
		return b.array();
	}

	private static byte[] look(int type, UUID who, Look look) {
		String problem = look.problem();
		if (problem != null) {
			throw new IllegalArgumentException(problem);
		}
		int cape = look.cape() == null ? 0 : 4 + look.cape().length;
		ByteBuffer b = ByteBuffer.allocate(2 + (who == null ? 0 : 16) + 1 + 4 + look.skin().length + cape);
		b.put((byte) Protocol.VERSION).put((byte) type);
		if (who != null) {
			putUuid(b, who);
		}
		b.put((byte) ((look.slim() ? SLIM : 0) | (look.cape() != null ? CAPE : 0) | (look.hideCape() ? HIDE_CAPE : 0)));
		b.putInt(look.skin().length).put(look.skin());
		if (look.cape() != null) {
			b.putInt(look.cape().length).put(look.cape());
		}
		return b.array();
	}

	/** Reads a frame the client sent to the server. */
	public static Message fromClient(byte[] data) throws BadFrame {
		return decode(data, true);
	}

	/** Reads a frame the server sent to a client. */
	public static Message fromServer(byte[] data) throws BadFrame {
		return decode(data, false);
	}

	private static Message decode(byte[] data, boolean fromClient) throws BadFrame {
		if (data == null || data.length < 2 || data.length > Protocol.MAX_FRAME + 16) {
			throw new BadFrame("frame size");
		}
		ByteBuffer b = ByteBuffer.wrap(data);
		try {
			int version = b.get();
			if (version != Protocol.VERSION) {
				throw new BadFrame("version " + version);
			}
			int type = b.get();
			if (fromClient) {
				return switch (type) {
					case HELLO -> new Hello();
					case STOP -> new Stop();
					case APPLIED -> new Applied();
					case SHARE -> new Share(readLook(b));
					default -> throw new BadFrame("type " + type);
				};
			}
			return switch (type) {
				case REMOTE -> {
					UUID who = readUuid(b);
					yield new Remote(who, readLook(b));
				}
				case GONE -> new Gone(readUuid(b));
				default -> throw new BadFrame("type " + type);
			};
		} catch (BufferUnderflowException e) {
			throw new BadFrame("truncated");
		}
	}

	private static Look readLook(ByteBuffer b) throws BadFrame {
		int flags = b.get();
		byte[] skin = bytes(b, Protocol.MAX_SKIN_BYTES);
		byte[] cape = (flags & CAPE) != 0 ? bytes(b, Protocol.MAX_CAPE_BYTES) : null;
		if (b.hasRemaining()) {
			throw new BadFrame("trailing bytes");
		}
		Look look = new Look(skin, (flags & SLIM) != 0, cape, (flags & HIDE_CAPE) != 0);
		String problem = look.problem();
		if (problem != null) {
			throw new BadFrame(problem);
		}
		return look;
	}

	private static byte[] bytes(ByteBuffer b, int max) throws BadFrame {
		int length = b.getInt();
		if (length < 0 || length > max || length > b.remaining()) {
			throw new BadFrame("length " + length);
		}
		byte[] out = new byte[length];
		b.get(out);
		return out;
	}

	private static void putUuid(ByteBuffer b, UUID id) {
		b.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
	}

	private static UUID readUuid(ByteBuffer b) {
		return new UUID(b.getLong(), b.getLong());
	}
}
