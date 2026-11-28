package dev.skinset.core;

/**
 * Decides when a file that a look follows has really changed and should be read again. Pure logic, one instance per
 * followed file; the watcher polls the file's date and size and asks.
 *
 * <ul>
 * <li>The first poll only takes note of the file as it is (the look already has that picture).</li>
 * <li>A change is acted on only when two polls in a row see the same date and size: a program that is still writing
 * the file is not read half-way.</li>
 * <li>At most one reading every {@link #MIN_GAP_MS}: saving ten times in a row costs one update, and the last save
 * always comes through because the check goes on being true.</li>
 * <li>A file that could not be used is not tried again until it changes once more.</li>
 * </ul>
 */
public final class FileWatch {
	/** What a poll sees of a file. */
	public record Stamp(long modified, long size) {
	}

	/** The least time between two readings of one file. */
	public static final long MIN_GAP_MS = 3_000;

	private boolean based;
	private Stamp applied;
	private Stamp seen;
	private long appliedAt = Long.MIN_VALUE / 2;

	/** True when the file should be read now. {@code now} is null when the file cannot be seen. */
	public boolean poll(Stamp now, long nowMs) {
		if (now == null) {
			seen = null;
			return false;
		}
		if (!based) {
			based = true;
			applied = now;
			seen = now;
			return false;
		}
		if (now.equals(applied)) {
			seen = now;
			return false;
		}
		if (!now.equals(seen)) {
			seen = now; // it changed since the last poll: wait to see whether it is still changing
			return false;
		}
		return nowMs - appliedAt >= MIN_GAP_MS;
	}

	/** The look already has the picture that the file has: nothing to take, and changes are looked for from here. */
	public void baseline(Stamp stamp) {
		based = true;
		applied = stamp;
		seen = stamp;
	}

	/** The file was read and its picture taken. */
	public void done(Stamp stamp, long nowMs) {
		based = true;
		applied = stamp;
		seen = stamp;
		appliedAt = nowMs;
	}

	/** The file could not be used (not a skin picture, too big): leave it alone until it changes again. */
	public void failed(Stamp stamp) {
		based = true;
		applied = stamp;
		seen = stamp;
	}
}
