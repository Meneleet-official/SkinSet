package dev.skinset.core;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Validates and normalizes skin PNGs. Free of Minecraft types so it can be unit tested. */
public final class SkinImages {
	public static final int MAX_BYTES = 1024 * 1024;

	/** A skin in the modern 64x64 layout and the arm model its pixels suggest. */
	public record Normalized(byte[] png, boolean slimGuess) {
	}

	private SkinImages() {
	}

	/** Accepts 64x64 skins and old 64x32 skins (converted to 64x64). Throws with a user-facing translation key otherwise. */
	public static Normalized normalize(byte[] data) throws SkinException {
		if (data.length > MAX_BYTES) {
			throw new SkinException("skinset.error.too_large");
		}
		BufferedImage img;
		try {
			img = decode(data, 64 * 64, "skinset.error.bad_size");
		} catch (IOException | RuntimeException e) {
			throw new SkinException("skinset.error.not_png");
		}
		if (img == null) {
			throw new SkinException("skinset.error.not_png");
		}
		BufferedImage out;
		if (img.getWidth() == 64 && img.getHeight() == 64) {
			out = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
			out.getGraphics().drawImage(img, 0, 0, null);
		} else if (img.getWidth() == 64 && img.getHeight() == 32) {
			out = convertLegacy(img);
		} else {
			throw new SkinException("skinset.error.bad_size");
		}
		try {
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			ImageIO.write(out, "png", bytes);
			return new Normalized(bytes.toByteArray(), looksSlim(out));
		} catch (IOException e) {
			throw new SkinException("skinset.error.io", e);
		}
	}

	/**
	 * Reads an image, checking its size in the file header first: a tiny PNG can declare gigabytes of pixels.
	 * Null when the data is not an image; {@code tooBigKey} is the error for one above {@code maxPixels}.
	 */
	public static BufferedImage decode(byte[] data, long maxPixels, String tooBigKey) throws IOException, SkinException {
		try (javax.imageio.stream.ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
			java.util.Iterator<javax.imageio.ImageReader> readers = ImageIO.getImageReaders(in);
			if (!readers.hasNext()) {
				return null;
			}
			javax.imageio.ImageReader reader = readers.next();
			try {
				reader.setInput(in, true, true);
				if ((long) reader.getWidth(0) * reader.getHeight(0) > maxPixels) {
					throw new SkinException(tooBigKey);
				}
				return reader.read(0);
			} finally {
				reader.dispose();
			}
		}
	}

	/** Kept for callers that only want validation. */
	public static void validate(byte[] png) throws SkinException {
		normalize(png);
	}

	/** Slim (Alex) skins leave the last arm column unused (transparent); classic skins paint it. */
	static boolean looksSlim(BufferedImage img) {
		return columnTransparent(img, 55, 20, 31) && columnTransparent(img, 47, 52, 63);
	}

	private static boolean columnTransparent(BufferedImage img, int x, int y0, int y1) {
		for (int y = y0; y <= y1; y++) {
			if ((img.getRGB(x, y) >>> 24) != 0) {
				return false;
			}
		}
		return true;
	}

	/** Old 64x32 layout: the left arm and leg are not stored, they are the mirrored right ones. */
	static BufferedImage convertLegacy(BufferedImage src) {
		BufferedImage out = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
		out.getGraphics().drawImage(src, 0, 0, null);
		// mirror(x, y, dx, dy, w, h): copy the rect at (x, y) to (x + dx, y + dy), flipped horizontally.
		mirror(out, 4, 16, 16, 32, 4, 4);
		mirror(out, 8, 16, 16, 32, 4, 4);
		mirror(out, 0, 20, 24, 32, 4, 12);
		mirror(out, 4, 20, 16, 32, 4, 12);
		mirror(out, 8, 20, 8, 32, 4, 12);
		mirror(out, 12, 20, 16, 32, 4, 12);
		mirror(out, 44, 16, -8, 32, 4, 4);
		mirror(out, 48, 16, -8, 32, 4, 4);
		mirror(out, 40, 20, 0, 32, 4, 12);
		mirror(out, 44, 20, -8, 32, 4, 12);
		mirror(out, 48, 20, -16, 32, 4, 12);
		mirror(out, 52, 20, -8, 32, 4, 12);
		return out;
	}

	private static void mirror(BufferedImage img, int x, int y, int dx, int dy, int w, int h) {
		for (int i = 0; i < w; i++) {
			for (int j = 0; j < h; j++) {
				img.setRGB(x + dx + w - 1 - i, y + dy + j, img.getRGB(x + i, y + j));
			}
		}
	}
}
