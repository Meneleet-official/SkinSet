package dev.skinset.core;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Library lists that could not be written yet (another game held the lock, the disk refused): they are tried again while
 * the game runs and once more, with a longer wait, when it closes. Render thread.
 */
public final class PendingSaves {
	/** How long the last try at closing waits for each lock. */
	private static final long EXIT_WAIT_MS = 5_000;
	private static final int TICKS_BETWEEN_TRIES = 20;
	/** Each takes how long to wait for its lock and says whether nothing is left to write. */
	private static final Set<LongPredicate> waiting = new LinkedHashSet<>();
	private static int ticks;

	private PendingSaves() {
	}

	static void add(LongPredicate save) {
		waiting.add(save);
	}

	/** Every client tick: about once a second one try that never waits for a lock. */
	public static void tick() {
		if (!waiting.isEmpty() && ++ticks >= TICKS_BETWEEN_TRIES) {
			ticks = 0;
			run(0);
		}
	}

	/** The game is closing. */
	public static void flushAtExit() {
		run(EXIT_WAIT_MS);
	}

	private static void run(long waitMs) {
		for (LongPredicate save : List.copyOf(waiting)) {
			if (save.test(waitMs)) {
				waiting.remove(save);
			}
		}
	}
}
