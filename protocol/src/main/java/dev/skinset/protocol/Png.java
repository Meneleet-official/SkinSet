package dev.skinset.protocol;

import java.util.zip.CRC32;

/** Reads and checks the header and the chunk structure of a PNG without decoding any pixels (so a hostile file costs nothing). */
public final class Png {
	private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

	/** The fields of a well-formed IHDR chunk: a valid depth and colour type pair, plain compression, filter and no interlacing. */
	public record Header(int width, int height, int bitDepth, int colorType, int compression, int filter, int interlace) {
	}

	private Png() {
	}

	/** {width, height}, or null when {@link #header} finds the bytes are not a PNG with an acceptable header. */
	public static int[] size(byte[] data) {
		Header header = header(data);
		return header == null ? null : new int[]{header.width(), header.height()};
	}

	/**
	 * The IHDR of the PNG, or null when the file is not a well-formed PNG with an acceptable header. Every chunk is walked
	 * (length, type, CRC) without decoding pixels: IHDR first, then PLTE and other ancillary chunks, one run of IDAT, and
	 * IEND last with nothing after it. The signature, size, bit depth and colour type pair, compression, filter and
	 * interlace methods must be as the PNG specification allows (interlaced files are refused too).
	 */
	public static Header header(byte[] data) {
		if (data == null || data.length < SIGNATURE.length + 25) {
			return null;
		}
		for (int i = 0; i < SIGNATURE.length; i++) {
			if (data[i] != SIGNATURE[i]) {
				return null;
			}
		}
		Header header = null;
		boolean palette = false;
		boolean idat = false;
		boolean idatDone = false;
		int at = SIGNATURE.length;
		while (at + 12 <= data.length) {
			long length = int32(data, at) & 0xFFFFFFFFL;
			if (length > data.length - at - 12) {
				return null;
			}
			int body = at + 8;
			int next = body + (int) length + 4;
			CRC32 crc = new CRC32();
			crc.update(data, at + 4, 4 + (int) length);
			if (crc.getValue() != (int32(data, next - 4) & 0xFFFFFFFFL)) {
				return null;
			}
			String type = new String(data, at + 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
			for (int i = 0; i < 4; i++) {
				char c = type.charAt(i);
				if (!(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z')) {
					return null;
				}
			}
			if (header == null) {
				if (!type.equals("IHDR") || length != 13) {
					return null;
				}
				header = ihdr(data, body);
				if (header == null) {
					return null;
				}
			} else {
				switch (type) {
					case "IHDR" -> {
						return null;
					}
					case "PLTE" -> {
						int color = header.colorType();
						if (palette || idat || color == 0 || color == 4 || length == 0 || length % 3 != 0 || length > 768) {
							return null;
						}
						palette = true;
					}
					case "IDAT" -> {
						if (idatDone || (header.colorType() == 3 && !palette)) {
							return null;
						}
						idat = true;
					}
					case "IEND" -> {
						return length == 0 && idat && next == data.length ? header : null;
					}
					default -> {
						if (Character.isUpperCase(type.charAt(0))) {
							return null; // a critical chunk this reader does not know
						}
					}
				}
				if (idat && !type.equals("IDAT")) {
					idatDone = true;
				}
			}
			at = next;
		}
		return null; // no IEND
	}

	private static Header ihdr(byte[] data, int body) {
		int width = int32(data, body);
		int height = int32(data, body + 4);
		if (width <= 0 || height <= 0) {
			return null;
		}
		int depth = data[body + 8] & 0xFF;
		int color = data[body + 9] & 0xFF;
		if (!validDepth(color, depth) || data[body + 10] != 0 || data[body + 11] != 0 || data[body + 12] != 0) {
			return null;
		}
		return new Header(width, height, depth, color, 0, 0, 0);
	}

	private static boolean validDepth(int colorType, int depth) {
		return switch (colorType) {
			case 0 -> depth == 1 || depth == 2 || depth == 4 || depth == 8 || depth == 16;
			case 2, 4, 6 -> depth == 8 || depth == 16;
			case 3 -> depth == 1 || depth == 2 || depth == 4 || depth == 8;
			default -> false;
		};
	}

	private static int int32(byte[] d, int at) {
		return (d[at] & 0xFF) << 24 | (d[at + 1] & 0xFF) << 16 | (d[at + 2] & 0xFF) << 8 | (d[at + 3] & 0xFF);
	}
}
