package dev.skinset.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Where the shared library lives, and folder paths inside it: a path of names joined by "/" ("Anime/Girls" is Girls inside Anime). */
public final class LibraryPaths {
	private static final int MAX_NAME = 32;
	private static final int MAX_DEPTH = 6;
	/** Look and cape ids are UUIDs: anything else in an index could point a picture's path outside its folder. */
	private static final java.util.regex.Pattern ID = java.util.regex.Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

	/** Invisible format characters (bidi overrides and the like), except the joiners (U+200C, U+200D) that emoji and some scripts need. */
	private static final java.util.regex.Pattern FORMAT = java.util.regex.Pattern.compile("[\\p{Cf}&&[^\\x{200C}\\x{200D}]]");

	private LibraryPaths() {
	}

	static String stripFormat(String text) {
		return FORMAT.matcher(text).replaceAll("");
	}

	/** Is this a safe id for a picture file name (a lower-case UUID)? */
	public static boolean validId(String id) {
		return id != null && ID.matcher(id).matches();
	}

	/**
	 * The shared library folder: {@code %APPDATA%/SkinSet} on Windows, {@code ~/Library/Application Support/SkinSet} on
	 * macOS, {@code ~/.local/share/SkinSet} elsewhere. The system property {@code skinset.dir} or the environment
	 * variable {@code SKINSET_DIR} points it somewhere else (a synced folder, another drive).
	 */
	public static Path sharedRoot() {
		String custom = System.getProperty("skinset.dir", System.getenv("SKINSET_DIR"));
		if (custom != null && !custom.isBlank()) {
			return Path.of(custom.trim());
		}
		String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
		String home = System.getProperty("user.home", ".");
		if (os.contains("win")) {
			String appData = System.getenv("APPDATA");
			return Path.of(appData != null ? appData : home, "SkinSet");
		}
		if (os.contains("mac")) {
			return Path.of(home, "Library", "Application Support", "SkinSet");
		}
		return Path.of(home, ".local", "share", "SkinSet");
	}

	/**
	 * Moves the keys of {@code wanted} that are in {@code order} so that each stands right after the one before it; the
	 * first stays where it is. True when something moved.
	 */
	static boolean arrange(List<String> order, List<String> wanted) {
		List<String> present = new ArrayList<>(new java.util.LinkedHashSet<>(wanted));
		present.retainAll(new java.util.HashSet<>(order));
		boolean moved = false;
		for (int i = 1; i < present.size(); i++) {
			String before = present.get(i - 1);
			String key = present.get(i);
			if (order.indexOf(key) != order.indexOf(before) + 1) {
				order.remove(key);
				order.add(order.indexOf(before) + 1, key);
				moved = true;
			}
		}
		return moved;
	}

	/** Tidies a typed path: names trimmed, empty ones dropped, each at most 32 characters, at most 6 levels. Null when nothing is left. */
	public static String cleanPath(String text) {
		if (text == null) {
			return null;
		}
		List<String> parts = new ArrayList<>();
		for (String raw : text.split("/")) {
			String n = stripFormat(raw).trim();
			if (!n.isEmpty() && parts.size() < MAX_DEPTH) {
				parts.add(n.length() > MAX_NAME ? n.substring(0, MAX_NAME) : n);
			}
		}
		return parts.isEmpty() ? null : String.join("/", parts);
	}

	/** The folder that holds this one, or null for a top-level folder. */
	public static String parentOf(String path) {
		int slash = path == null ? -1 : path.lastIndexOf('/');
		return slash < 0 ? null : path.substring(0, slash);
	}

	/** The last name of a path ("Anime/Girls" gives "Girls"). */
	public static String leafOf(String path) {
		int slash = path.lastIndexOf('/');
		return slash < 0 ? path : path.substring(slash + 1);
	}

	/** Is {@code path} the folder {@code ancestor} itself or inside it? */
	public static boolean within(String path, String ancestor) {
		return path != null && ancestor != null && (path.equalsIgnoreCase(ancestor)
				|| path.regionMatches(true, 0, ancestor + "/", 0, ancestor.length() + 1));
	}

	/** Where a folder path ends up when the folder {@code from} moves to {@code to} (null = top level): inner folders follow it. */
	public static String relocated(String path, String from, String to) {
		if (path == null || !within(path, from)) {
			return path;
		}
		String rest = path.substring(from.length()); // empty, or "/inner/..."
		if (to == null || to.isEmpty()) {
			return rest.isEmpty() ? null : rest.substring(1);
		}
		return to + rest;
	}
}
