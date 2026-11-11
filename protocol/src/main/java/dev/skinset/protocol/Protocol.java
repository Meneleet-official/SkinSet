package dev.skinset.protocol;

/**
 * The "skinset:look" channel: how a player's look reaches the other players of one server at once, without Mojang.
 * Plain Java with no Minecraft classes, so the Fabric mod, the NeoForge mod and the Paper plugin share it.
 */
public final class Protocol {
	public static final String NAMESPACE = "skinset";
	public static final String PATH = "look";
	/** The channel as "namespace:path" (plugin messaging and payload ids). */
	public static final String CHANNEL = NAMESPACE + ":" + PATH;

	public static final int VERSION = 1;

	/** Vanilla lets a client send at most 32767 bytes in one custom payload; stay well under it. */
	public static final int MAX_FRAME = 30_000;
	/** A 64x64 skin: 16 KiB of pixels, a PNG of it is smaller for any real skin. */
	public static final int MAX_SKIN_BYTES = 20_000;
	/** A 64x32 cape. Larger (HD) capes are not shared. */
	public static final int MAX_CAPE_BYTES = 9_000;

	public static final int SKIN_WIDTH = 64;
	public static final int SKIN_HEIGHT = 64;
	public static final int CAPE_WIDTH = 64;
	public static final int CAPE_HEIGHT = 32;

	private Protocol() {
	}
}
