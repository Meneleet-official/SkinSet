package dev.skinset.velocity;

import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import dev.skinset.protocol.Protocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsTest {
	private static Settings read(String text) throws Exception {
		Properties properties = new Properties();
		properties.load(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
		return Settings.read(properties);
	}

	@Test
	void theSameDefaultsAsThePaperPlugin() throws Exception {
		assertEquals(new Settings(true, 3, true), Settings.DEFAULTS);
		assertEquals(Settings.DEFAULTS, read(""));
		assertEquals(3000L, Settings.DEFAULTS.minIntervalMillis());
	}

	@Test
	void readsAndClampsTheValues() throws Exception {
		assertEquals(new Settings(false, 10, true), read("share-looks=false\nmin-interval-seconds=10"));
		assertEquals(new Settings(true, 3600, true), read("share-looks = TRUE\nmin-interval-seconds = 99999"));
		assertEquals(new Settings(true, 1, true), read("min-interval-seconds=-5"));
		assertEquals(Settings.DEFAULTS, read("share-looks=maybe\nmin-interval-seconds=soon"));
	}

	@Test
	void readsTheRefreshKey() throws Exception {
		assertEquals(new Settings(true, 3, false), read("refresh-from-mojang=false"));
		assertEquals(new Settings(true, 3, true), read("refresh-from-mojang=TRUE"));
		assertEquals(Settings.DEFAULTS, read("refresh-from-mojang=sometimes"));
	}

	@Test
	void readsAndClampsTheAppliedCooldown() throws Exception {
		assertEquals(4, Settings.DEFAULTS.appliedCooldownSeconds());
		assertEquals(4000L, Settings.DEFAULTS.appliedCooldownMillis());
		assertEquals(15, read("applied-cooldown-seconds=15").appliedCooldownSeconds());
		assertEquals(1, read("applied-cooldown-seconds=0").appliedCooldownSeconds());
		assertEquals(4, read("applied-cooldown-seconds=x").appliedCooldownSeconds());
	}

	@Test
	void writesTheDefaultFileOnFirstStart(@TempDir Path dir) throws Exception {
		Path folder = dir.resolve("skinset");
		Settings settings = Settings.load(folder, () -> SkinSetVelocity.class.getResourceAsStream("/" + Settings.FILE));
		assertEquals(Settings.DEFAULTS, settings);
		Path file = folder.resolve(Settings.FILE);
		assertTrue(Files.readString(file).contains("share-looks=true"));
		assertTrue(Files.readString(file).contains("refresh-from-mojang=true"));

		Files.writeString(file, "share-looks=false\n");
		assertEquals(new Settings(false, 3, true), Settings.load(folder, () -> null)); // kept, not written again
	}

	@Test
	void theChannelIsAValidVelocityChannelId() {
		MinecraftChannelIdentifier id = MinecraftChannelIdentifier.from(Protocol.CHANNEL);
		assertEquals(Protocol.NAMESPACE, id.getNamespace());
		assertEquals(Protocol.PATH, id.getName());
		assertEquals(Protocol.CHANNEL, id.getId());
	}
}
