package dev.skinset.core;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

/**
 * Keys the player typed in. They live in the shared SkinSet folder (next to the library, not in {@code config/}, which is
 * what people zip up and post when asking for help), in a file only the owner may read where the system allows it.
 */
public final class Secrets {
	private static final String LEGACY_FIELD = "craftyKey";
	private static volatile String crafty;

	private Secrets() {
	}

	static Path craftyFile() {
		return LibraryPaths.sharedRoot().resolve("crafty.key");
	}

	/** The personal Crafty.gg key, or an empty string. */
	public static String craftyKey() {
		String k = crafty;
		if (k == null) {
			k = read(craftyFile());
			crafty = k;
		}
		return k;
	}

	public static void setCraftyKey(String key) {
		String k = key == null ? "" : key.trim();
		crafty = k;
		try {
			write(craftyFile(), k);
		} catch (IOException e) {
			Log.LOG.warn("Could not save the Crafty.gg key", e);
		}
	}

	/** Moves a key out of an old settings file (where versions before this one kept it) into {@code keyFile}. */
	static boolean migrate(Path settingsFile, Path keyFile) throws IOException {
		if (!Files.isRegularFile(settingsFile)) {
			return false;
		}
		JsonElement root;
		try {
			root = JsonParser.parseString(Files.readString(settingsFile, StandardCharsets.UTF_8));
		} catch (RuntimeException e) {
			return false; // damaged: Settings falls back to defaults on its own
		}
		if (root == null || !root.isJsonObject() || !root.getAsJsonObject().has(LEGACY_FIELD)) {
			return false;
		}
		JsonObject o = root.getAsJsonObject();
		JsonElement old = o.get(LEGACY_FIELD);
		String key = old != null && old.isJsonPrimitive() ? old.getAsString().trim() : "";
		if (!key.isEmpty() && read(keyFile).isEmpty()) {
			write(keyFile, key); // a key already stored is never replaced by an old one
		}
		o.remove(LEGACY_FIELD);
		SafeFiles.write(settingsFile, new GsonBuilder().setPrettyPrinting().create().toJson(o));
		return true;
	}

	/** Called by {@link Settings} when it loads. */
	static void migrateLegacy(Path settingsFile) {
		try {
			if (migrate(settingsFile, craftyFile())) {
				crafty = null;
			}
		} catch (IOException e) {
			Log.LOG.warn("Could not move the Crafty.gg key out of the settings", e);
		}
	}

	static String read(Path file) {
		try {
			return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8).trim() : "";
		} catch (IOException e) {
			return "";
		}
	}

	static void write(Path file, String text) throws IOException {
		// A temporary file made readable by its owner alone (rw------- or an owner-only ACL) before any data reaches it,
		// then moved over the key file: no moment when the key sits in a file others can read, and no half-written key.
		SafeFiles.writeBytes(file, text.getBytes(StandardCharsets.UTF_8), true);
		try {
			Files.setPosixFilePermissions(file, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
		} catch (UnsupportedOperationException ignored) {
			// Windows: the ACL set on the temporary file came along with the move.
		}
	}
}
