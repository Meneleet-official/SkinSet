package dev.skinset.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PresetStoreLockTest {
	private static byte[] skin(int argb) throws IOException {
		BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
		image.setRGB(8, 8, argb);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	@Test
	void whileTheLockIsHeldNothingIsWrittenAndNothingReloadsOverTheChange(@TempDir Path dir) throws Exception {
		Path base = dir.resolve("shared");
		PresetStore restoring = new PresetStore(dir.resolve("a"), base, "offline");
		PresetStore other = new PresetStore(dir.resolve("b"), base, "offline");
		String restored = restoring.add("Restored", "wide", skin(0xFF102030)).id; // not seen by "other" yet
		Path index = restoring.folder().resolve("presets.json");
		Files.setLastModifiedTime(index, FileTime.fromMillis(System.currentTimeMillis() - 5000));
		String before = Files.readString(index, StandardCharsets.UTF_8);

		String added;
		try (SafeFiles.Held held = SafeFiles.lock(index.resolveSibling("presets.json.lock"), 100)) {
			assertNotNull(held);
			added = other.add("Added", "wide", skin(0xFF405060)).id;
			assertTrue(other.writeFailed(), "a restore must not claim it is done");
			assertEquals(before, Files.readString(index, StandardCharsets.UTF_8), "nothing is written without the lock");
			assertFalse(other.reloadIfChanged());
			other.reload();
			other.useAccount("someone"); // the same, common library
			assertNotNull(other.byId(added), "the change stays in memory");
		}
		assertTrue(other.reloadIfChanged());

		assertFalse(other.writeFailed());
		assertNotNull(other.byId(restored));
		restoring.save(); // the first game must not take either look for removed
		PresetStore read = new PresetStore(dir.resolve("c"), base, "offline");
		assertNotNull(read.byId(restored));
		assertNotNull(read.byId(added));
	}
}
