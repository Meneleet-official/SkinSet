package dev.skinset.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** {@code config/skinset-server.json}: written with its defaults on the first start, read again on every start. */
public final class ServerConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/** Players with SkinSet see each other's looks at once, through this server. */
	public boolean enabled = true;
	/** A player can change what others see at most this often. */
	public int minIntervalSeconds = 3;
	/**
	 * After a SkinSet player applied a new skin, fetch their profile from Mojang and show the skin to players without
	 * the mod too. Only on a dedicated server or a LAN world with Mojang accounts (online mode).
	 */
	public boolean refreshFromMojang = true;
	/** A player can tell the server they applied a new skin at most this often (at least 1). */
	public int appliedCooldownSeconds = 4;

	public static ServerConfig load(Path configDir) {
		Path file = configDir.resolve("skinset-server.json");
		ServerConfig config = new ServerConfig();
		try {
			if (Files.isRegularFile(file)) {
				ServerConfig read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), ServerConfig.class);
				if (read != null) {
					config = read;
				}
			} else {
				Files.writeString(file, GSON.toJson(config), StandardCharsets.UTF_8);
			}
		} catch (IOException | RuntimeException e) {
			org.slf4j.LoggerFactory.getLogger("skinset").warn("Could not read {}, using the defaults: {}", file, e.toString());
		}
		config.minIntervalSeconds = Math.max(1, Math.min(config.minIntervalSeconds, 3600));
		config.appliedCooldownSeconds = Math.max(1, Math.min(config.appliedCooldownSeconds, 3600));
		return config;
	}
}
