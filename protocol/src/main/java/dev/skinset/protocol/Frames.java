package dev.skinset.protocol;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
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
 * CAPS   (server to client)  : version, 7, flags   (answer to HELLO; bit 0 relay on, bit 1 server refreshes skins from Mojang, bit 2 server accepts SIGNED_TEXTURES)
 * REFRESH (server to client) : version, 8, outcome (0 shown, 1 gave up, 2 not possible, 3 disabled)
 * SIGNED_TEXTURES (client to server) : version, 9, valueLen(u16), value(utf8), sigLen(u16), sig(utf8)   (the player's signed Mojang textures property; at most 8 KB in all)
 * flags: bit 0 slim, bit 1 cape follows, bit 2 hide cape
 * </pre>
 * A client ignores server frames of a type it does not know ({@link Unknown}); a server rejects unknown client frames.
 * The player in a REMOTE or GONE frame is always the one the server saw, never one the sender claimed.
 */
public final class Frames {
	private static final int HELLO = 1;
	private static final int SHARE = 2;
	private static final int STOP = 3;
	private static final int REMOTE = 4;
	private static final int GONE = 5;
	private static final int APPLIED = 6;
	private static final int CAPS = 7;
	private static final int REFRESH = 8;
	private static final int SIGNED_TEXTURES = 9;
	/** The whole SIGNED_TEXTURES frame, header included, is at most this long. */
	public static final int MAX_SIGNED_FRAME = 8 * 1024;

	private static final int CAPS_RELAY = 1;
	private static final int CAPS_REFRESH = 2;
	private static final int CAPS_SIGNED = 4;

	private static final int SLIM = 1;
	private static final int CAPE = 2;
	private static final int HIDE_CAPE = 4;

	public sealed interface Message permits Hello, Share, Stop, Applied, Remote, Gone, Caps, Refresh, SignedTextures, Unknown {
	}

	/** How a server's attempt to show a player's new skin to everyone ended. */
	public enum Outcome {
		SHOWN,
		GAVE_UP,
		NOT_POSSIBLE,
		DISABLED
	}

	/**
	 * What this server does: {@code relay} shares looks between SkinSet players, {@code refresh} updates skins from Mojang for the rest,
	 * {@code signed} accepts the player's own signed textures property (SIGNED_TEXTURES).
	 */
	public record Caps(boolean relay, boolean refresh, boolean signed) implements Message {
		public Caps(boolean relay, boolean refresh) {
			this(relay, refresh, false);
		}
	}

	/** The textures property (base64 value and its signature) a client got from Mojang; the server must verify it before use. */
	public record SignedTextures(String value, String signature) implements Message {
	}

	public record Refresh(Outcome outcome) implements Message {
	}

	/** A server frame of a type this client does not know (a newer server): to be ignored without a warning. */
	public record Unknown(int type) implements Message {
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

	public static byte[] caps(boolean relay, boolean refresh) {
		return caps(relay, refresh, false);
	}

	public static byte[] caps(boolean relay, boolean refresh, boolean signed) {
		return new byte[]{Protocol.VERSION, CAPS,
				(byte) ((relay ? CAPS_RELAY : 0) | (refresh ? CAPS_REFRESH : 0) | (signed ? CAPS_SIGNED : 0))};
	}

	/** @throws IllegalArgumentException when a part is null or too long for the frame (8 KB in all) */
	public static byte[] signedTextures(String value, String signature) {
		if (value == null || signature == null) {
			throw new IllegalArgumentException("textures");
		}
		byte[] v = value.getBytes(StandardCharsets.UTF_8);
		byte[] g = signature.getBytes(StandardCharsets.UTF_8);
		int total = 2 + 2 + v.length + 2 + g.length;
		if (v.length > 0xFFFF || g.length > 0xFFFF || total > MAX_SIGNED_FRAME) {
			throw new IllegalArgumentException("textures too long");
		}
		ByteBuffer b = ByteBuffer.allocate(total);
		b.put((byte) Protocol.VERSION).put((byte) SIGNED_TEXTURES);
		b.putShort((short) v.length).put(v).putShort((short) g.length).put(g);
		return b.array();
	}

	public static byte[] refresh(Outcome outcome) {
		return new byte[]{Protocol.VERSION, REFRESH, (byte) outcome.ordinal()};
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
					case SIGNED_TEXTURES -> readSigned(data, b);
					default -> throw new BadFrame("type " + type);
				};
			}
			return switch (type) {
				case REMOTE -> {
					UUID who = readUuid(b);
					yield new Remote(who, readLook(b));
				}
				case GONE -> new Gone(readUuid(b));
				case CAPS -> {
					int flags = b.get();
					done(b);
					yield new Caps((flags & CAPS_RELAY) != 0, (flags & CAPS_REFRESH) != 0, (flags & CAPS_SIGNED) != 0);
				}
				case REFRESH -> {
					int code = b.get();
					done(b);
					Outcome[] all = Outcome.values();
					if (code < 0 || code >= all.length) {
						throw new BadFrame("outcome " + code);
					}
					yield new Refresh(all[code]);
				}
				default -> {
					if (type > SIGNED_TEXTURES) {
						yield new Unknown(type);
					}
					throw new BadFrame("type " + type);
				}
			};
		} catch (BufferUnderflowException e) {
			throw new BadFrame("truncated");
		}
	}

	private static Message readSigned(byte[] data, ByteBuffer b) throws BadFrame {
		if (data.length > MAX_SIGNED_FRAME) {
			throw new BadFrame("frame size");
		}
		String value = text(b);
		String signature = text(b);
		done(b);
		return new SignedTextures(value, signature);
	}

	private static String text(ByteBuffer b) throws BadFrame {
		int length = b.getShort() & 0xFFFF;
		if (length > b.remaining()) {
			throw new BadFrame("length " + length);
		}
		byte[] out = new byte[length];
		b.get(out);
		return new String(out, StandardCharsets.UTF_8);
	}

	private static void done(ByteBuffer b) throws BadFrame {
		if (b.hasRemaining()) {
			throw new BadFrame("trailing bytes");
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
