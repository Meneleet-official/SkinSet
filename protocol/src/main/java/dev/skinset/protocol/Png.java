package dev.skinset.protocol;

/** Reads the size of a PNG from its header, without decoding any pixels (so a hostile file costs nothing). */
public final class Png {
	private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

	private Png() {
	}

	/** {width, height}, or null when the bytes do not start with a PNG signature and a well-formed IHDR chunk. */
	public static int[] size(byte[] data) {
		if (data == null || data.length < 33) {
			return null;
		}
		for (int i = 0; i < SIGNATURE.length; i++) {
			if (data[i] != SIGNATURE[i]) {
				return null;
			}
		}
		if (int32(data, 8) != 13 || data[12] != 'I' || data[13] != 'H' || data[14] != 'D' || data[15] != 'R') {
			return null;
		}
		int width = int32(data, 16);
		int height = int32(data, 20);
		if (width <= 0 || height <= 0) {
			return null;
		}
		return new int[]{width, height};
	}

	private static int int32(byte[] d, int at) {
		return (d[at] & 0xFF) << 24 | (d[at + 1] & 0xFF) << 16 | (d[at + 2] & 0xFF) << 8 | (d[at + 3] & 0xFF);
	}
}
