package dev.skinset.protocol;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PngStrictTest {
	private static byte[] encode(int type) throws IOException {
		BufferedImage image = new BufferedImage(64, 64, type);
		for (int y = 0; y < 64; y++) {
			for (int x = 0; x < 64; x++) {
				image.setRGB(x, y, 0xFF000000 | (x * 4) << 16 | (y * 4) << 8);
			}
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	/** Changes one IHDR byte (offset into the file) and fixes the CRC, so only that field is what is wrong. */
	private static byte[] with(byte[] png, int at, int value) {
		byte[] copy = png.clone();
		copy[at] = (byte) value;
		CRC32 crc = new CRC32();
		crc.update(copy, 12, 17);
		long v = crc.getValue();
		copy[29] = (byte) (v >>> 24);
		copy[30] = (byte) (v >>> 16);
		copy[31] = (byte) (v >>> 8);
		copy[32] = (byte) v;
		return copy;
	}

	@Test
	void anImageIoRgbaPngPasses() throws Exception {
		byte[] png = encode(BufferedImage.TYPE_INT_ARGB);
		assertArrayEquals(new int[]{64, 64}, Png.size(png));
		assertEquals(new Png.Header(64, 64, 8, 6, 0, 0, 0), Png.header(png));
	}

	@Test
	void anEightBitPalettePngPasses() throws Exception {
		byte[] png = encode(BufferedImage.TYPE_BYTE_INDEXED);
		Png.Header header = Png.header(png);
		assertNotNull(header);
		assertEquals(3, header.colorType());
		assertEquals(8, header.bitDepth());
		assertArrayEquals(new int[]{64, 64}, Png.size(png));
	}

	@Test
	void impossibleDepthAndColourPairsAreRefused() throws Exception {
		byte[] rgba = encode(BufferedImage.TYPE_INT_ARGB);
		byte[] palette = encode(BufferedImage.TYPE_BYTE_INDEXED);
		assertNull(Png.size(with(palette, 24, 16)));   // 16 bit palette
		assertNull(Png.size(with(rgba, 25, 1)));       // colour type 1 does not exist
		assertNull(Png.size(with(rgba, 25, 5)));
		assertNull(Png.size(with(rgba, 24, 4)));       // 4 bit RGBA
		assertNull(Png.size(with(rgba, 24, 0)));
		assertNotNull(Png.size(with(rgba, 24, 16)));   // 16 bit RGBA is allowed by the specification
		assertNotNull(Png.size(with(rgba, 25, 2)));    // 8 bit RGB too
	}

	@Test
	void interlaceFilterAndCompressionMethodsAreRefused() throws Exception {
		byte[] png = encode(BufferedImage.TYPE_INT_ARGB);
		assertNull(Png.size(with(png, 28, 1)));
		assertNull(Png.size(with(png, 27, 1)));
		assertNull(Png.size(with(png, 26, 1)));
	}

	@Test
	void aBrokenHeaderCrcIsRefused() throws Exception {
		byte[] png = encode(BufferedImage.TYPE_INT_ARGB);
		byte[] bad = png.clone();
		bad[32] ^= 1;
		assertNull(Png.size(bad));
		byte[] changed = png.clone();
		changed[19] = 32; // width 32, CRC left as it was
		assertNull(Png.size(changed));
		assertNull(Png.size(null));
		assertNull(Png.size(new byte[40]));
	}

	/** Offset of the first chunk of this type (the length field), or -1. */
	private static int chunk(byte[] png, String type) {
		int at = 8;
		while (at + 12 <= png.length) {
			int length = (png[at] & 0xFF) << 24 | (png[at + 1] & 0xFF) << 16 | (png[at + 2] & 0xFF) << 8 | (png[at + 3] & 0xFF);
			if (new String(png, at + 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1).equals(type)) {
				return at;
			}
			at += 12 + length;
		}
		return -1;
	}

	@Test
	void aBrokenIdatCrcIsRefused() throws Exception {
		byte[] png = encode(BufferedImage.TYPE_INT_ARGB);
		int idat = chunk(png, "IDAT");
		int length = (png[idat] & 0xFF) << 24 | (png[idat + 1] & 0xFF) << 16 | (png[idat + 2] & 0xFF) << 8 | (png[idat + 3] & 0xFF);
		byte[] bad = png.clone();
		bad[idat + 8 + length + 3] ^= 1; // the CRC of the IDAT chunk
		assertNull(Png.size(bad));
		byte[] data = png.clone();
		data[idat + 10] ^= 1; // a byte of pixel data, CRC left as it was
		assertNull(Png.size(data));
	}

	@Test
	void aPngWithoutIendOrWithTrailingBytesIsRefused() throws Exception {
		byte[] png = encode(BufferedImage.TYPE_INT_ARGB);
		int iend = chunk(png, "IEND");
		assertEquals(png.length - 12, iend);
		assertNull(Png.size(java.util.Arrays.copyOf(png, iend)));          // no IEND
		assertNull(Png.size(java.util.Arrays.copyOf(png, png.length - 3))); // cut inside IEND
		byte[] garbage = java.util.Arrays.copyOf(png, png.length + 5);
		assertNull(Png.size(garbage));                                      // trailing bytes
		byte[] twice = new byte[png.length * 2 - 8];
		System.arraycopy(png, 0, twice, 0, png.length);
		System.arraycopy(png, 8, twice, png.length, png.length - 8);
		assertNull(Png.size(twice));                                        // chunks after IEND
	}

	@Test
	void chunkOrderIsChecked() throws Exception {
		byte[] png = encode(BufferedImage.TYPE_INT_ARGB);
		int idat = chunk(png, "IDAT");
		int iend = chunk(png, "IEND");
		// IEND before the pixel data: IHDR, IEND, IDAT...
		byte[] swapped = new byte[png.length];
		System.arraycopy(png, 0, swapped, 0, idat);
		System.arraycopy(png, iend, swapped, idat, 12);
		System.arraycopy(png, idat, swapped, idat + 12, iend - idat);
		assertNull(Png.size(swapped));
		// No IDAT at all: IHDR then IEND.
		byte[] none = new byte[idat + 12];
		System.arraycopy(png, 0, none, 0, idat);
		System.arraycopy(png, iend, none, idat, 12);
		assertNull(Png.size(none));
		// A palette image needs its PLTE before the pixels.
		byte[] palette = encode(BufferedImage.TYPE_BYTE_INDEXED);
		int plte = chunk(palette, "PLTE");
		assertTrue(plte >= 0);
		int pIdat = chunk(palette, "IDAT");
		byte[] noPlte = new byte[palette.length - (pIdat - plte)];
		System.arraycopy(palette, 0, noPlte, 0, plte);
		System.arraycopy(palette, pIdat, noPlte, plte, palette.length - pIdat);
		assertNull(Png.size(noPlte));
	}

	@Test
	void aLookWithAnInterlacedSkinIsNotAcceptable() throws Exception {
		byte[] good = encode(BufferedImage.TYPE_INT_ARGB);
		assertNull(Look.problem(good, null));
		assertNotNull(Look.problem(with(good, 28, 1), null));
	}
}
