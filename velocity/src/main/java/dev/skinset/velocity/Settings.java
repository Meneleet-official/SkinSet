package dev.skinset.velocity;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.function.Supplier;

/**
 * The proxy's {@code config.properties} (in the plugin's data folder, written with the defaults on first start).
 * The same keys and defaults as the Paper plugin's {@code config.yml}.
 */
record Settings(boolean shareLooks, int minIntervalSeconds, boolean refreshFromMojang, int appliedCooldownSeconds) {
	static final String FILE = "config.properties";
	static final Settings DEFAULTS = new Settings(true, 3, true, 4);

	Settings(boolean shareLooks, int minIntervalSeconds, boolean refreshFromMojang) {
		this(shareLooks, minIntervalSeconds, refreshFromMojang, 4);
	}

	long minIntervalMillis() {
		return minIntervalSeconds * 1000L;
	}

	long appliedCooldownMillis() {
		return appliedCooldownSeconds * 1000L;
	}

	/** Reads the values; a missing or unreadable value keeps its default. */
	static Settings read(Properties properties) {
		String share = properties.getProperty("share-looks", "").trim();
		boolean shareLooks = share.equalsIgnoreCase("true") || share.equalsIgnoreCase("false")
				? Boolean.parseBoolean(share) : DEFAULTS.shareLooks;
		int seconds = DEFAULTS.minIntervalSeconds;
		try {
			seconds = Integer.parseInt(properties.getProperty("min-interval-seconds", "").trim());
		} catch (NumberFormatException ignored) {
			// keeps the default
		}
		String refresh = properties.getProperty("refresh-from-mojang", "").trim();
		boolean refreshFromMojang = refresh.equalsIgnoreCase("true") || refresh.equalsIgnoreCase("false")
				? Boolean.parseBoolean(refresh) : DEFAULTS.refreshFromMojang;
		int cooldown = DEFAULTS.appliedCooldownSeconds;
		try {
			cooldown = Integer.parseInt(properties.getProperty("applied-cooldown-seconds", "").trim());
		} catch (NumberFormatException ignored) {
			// keeps the default
		}
		return new Settings(shareLooks, Math.max(1, Math.min(seconds, 3600)), refreshFromMojang, Math.max(1, Math.min(cooldown, 3600)));
	}

	/** Reads {@code config.properties} in {@code folder}, first writing the default file there when it is missing. */
	static Settings load(Path folder, Supplier<InputStream> defaults) throws IOException {
		Path file = folder.resolve(FILE);
		if (!Files.exists(file)) {
			Files.createDirectories(folder);
			try (InputStream in = defaults.get()) {
				if (in == null) {
					throw new IOException("the default " + FILE + " is missing from the plugin jar");
				}
				Files.copy(in, file);
			}
		}
		Properties properties = new Properties();
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			properties.load(reader);
		}
		return read(properties);
	}
}
