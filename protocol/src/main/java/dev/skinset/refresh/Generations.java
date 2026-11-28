package dev.skinset.refresh;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A counter per player: a refresh that was spread over several ticks carries the number it started with and stops when a
 * newer refresh of the same player began (the latest change wins) or the player left.
 */
public final class Generations {
	private final Map<UUID, Integer> current = new ConcurrentHashMap<>();

	/** Starts a new refresh of this player and returns its number. */
	public int begin(UUID id) {
		return current.merge(id, 1, Integer::sum);
	}

	public boolean isCurrent(UUID id, int generation) {
		Integer now = current.get(id);
		return now != null && now == generation;
	}

	public void forget(UUID id) {
		current.remove(id);
	}
}
