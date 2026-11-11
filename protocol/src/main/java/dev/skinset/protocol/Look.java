package dev.skinset.protocol;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * What a player wears: a 64x64 skin PNG, its model, and optionally a 64x32 cape PNG.
 *
 * @param cape     null when no cape is shared
 * @param hideCape true when the player wants no cape at all (not even the account's)
 */
public record Look(byte[] skin, boolean slim, byte[] cape, boolean hideCape) {

	/** Why this look is not acceptable, or null when it is. Checked by the sender, the server and every receiver. */
	public static String problem(byte[] skin, byte[] cape) {
		if (skin == null || skin.length == 0 || skin.length > Protocol.MAX_SKIN_BYTES) {
			return "skin size";
		}
		int[] size = Png.size(skin);
		if (size == null || size[0] != Protocol.SKIN_WIDTH || size[1] != Protocol.SKIN_HEIGHT) {
			return "skin is not a 64x64 PNG";
		}
		if (cape != null) {
			if (cape.length == 0 || cape.length > Protocol.MAX_CAPE_BYTES) {
				return "cape size";
			}
			int[] c = Png.size(cape);
			if (c == null || c[0] != Protocol.CAPE_WIDTH || c[1] != Protocol.CAPE_HEIGHT) {
				return "cape is not a 64x32 PNG";
			}
		}
		return null;
	}

	public String problem() {
		return problem(skin, cape);
	}

	/** Same bytes and flags give the same key: lets a sender skip a look it has already sent. */
	public String key() {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			digest.update(skin);
			digest.update((byte) (slim ? 1 : 0));
			digest.update((byte) (hideCape ? 1 : 0));
			if (cape != null) {
				digest.update((byte) 1);
				digest.update(cape);
			}
			return HexFormat.of().formatHex(digest.digest());
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof Look l && slim == l.slim && hideCape == l.hideCape
				&& Arrays.equals(skin, l.skin) && Arrays.equals(cape, l.cape);
	}

	@Override
	public int hashCode() {
		return Arrays.hashCode(skin) * 31 + Arrays.hashCode(cape) + (slim ? 7 : 0) + (hideCape ? 13 : 0);
	}

	@Override
	public String toString() {
		return "Look[" + skin.length + " B skin, " + (slim ? "slim" : "wide") + (cape == null ? "" : ", cape") + "]";
	}
}
