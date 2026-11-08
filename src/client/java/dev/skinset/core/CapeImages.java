package dev.skinset.core;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** OptiFine capes are trimmed (46x22); vanilla's cape model expects a 2:1 canvas (64x32), so pad on the right and bottom. */
public final class CapeImages {
	public static final int MAX_BYTES = 256 * 1024;
	private static final int MAX_SIDE = 2048;

	private CapeImages() {
	}

	public static byte[] padToCapeCanvas(byte[] png) throws SkinException {
		if (png.length > MAX_BYTES) {
			throw new SkinException("skinset.error.too_large");
		}
		try {
			BufferedImage src = SkinImages.decode(png, (long) MAX_SIDE * MAX_SIDE, "skinset.error.not_png");
			if (src == null || src.getWidth() > MAX_SIDE || src.getHeight() > MAX_SIDE) {
				throw new SkinException("skinset.error.not_png");
			}
			int k = Math.max(1, Math.max((int) Math.ceil(src.getWidth() / 46.0), (int) Math.ceil(src.getHeight() / 22.0)));
			if (src.getWidth() * 32 == src.getHeight() * 64) {
				return png;
			}
			BufferedImage out = new BufferedImage(64 * k, 32 * k, BufferedImage.TYPE_INT_ARGB);
			out.getGraphics().drawImage(src, 0, 0, null);
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			ImageIO.write(out, "png", bytes);
			return bytes.toByteArray();
		} catch (IOException e) {
			throw new SkinException("skinset.error.not_png", e);
		}
	}
}
