package dev.skinset.refresh;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RefreshPlanTest {
	@Test
	void splitsModdedFromVanillaAndSkipsActor() {
		var split = RefreshPlan.partition(List.of("actor", "a", "b", "c"), "actor", Set.of("a", "c")::contains);
		assertEquals(List.of("a", "c"), split.inPlace());
		assertEquals(List.of("b"), split.respawn());
	}

	@Test
	void failingCheckCountsAsVanilla() {
		var split = RefreshPlan.partition(List.of("a"), "x", o -> {
			throw new IllegalStateException();
		});
		assertTrue(split.inPlace().isEmpty());
		assertEquals(List.of("a"), split.respawn());
	}

	@Test
	void linkResendsVehicleThenActor() {
		assertEquals(List.of(7, 3), RefreshPlan.linkResends(7, true, 3));
		assertEquals(List.of(7), RefreshPlan.linkResends(7, false, 3));
		assertEquals(List.of(3), RefreshPlan.linkResends(-1, true, 3));
		assertTrue(RefreshPlan.linkResends(-1, false, 3).isEmpty());
	}

	@Test
	void slicesWithinBudget() {
		List<Integer> items = List.of(1, 2, 3, 4, 5);
		assertEquals(List.of(1, 2), RefreshPlan.slice(items, 0, 2));
		assertEquals(List.of(5), RefreshPlan.slice(items, 4, 2));
		assertTrue(RefreshPlan.slice(items, 5, 2).isEmpty());
		assertTrue(RefreshPlan.slice(items, 0, 0).isEmpty());
	}

	@Test
	void newerRefreshMakesOlderStale() {
		Generations generations = new Generations();
		UUID id = UUID.randomUUID();
		int first = generations.begin(id);
		assertTrue(generations.isCurrent(id, first));
		int second = generations.begin(id);
		assertFalse(generations.isCurrent(id, first));
		assertTrue(generations.isCurrent(id, second));
		generations.forget(id);
		assertFalse(generations.isCurrent(id, second));
	}
}
