package dev.skinset.refresh;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

/**
 * The pure decisions of showing a changed skin to the players around, shared by every server side (no Minecraft types):
 * who needs the entity shown again, and which riding links to send again afterwards.
 */
public final class RefreshPlan {
	private RefreshPlan() {
	}

	/** Observers split by what they need. The actor himself is in neither list: his entity is never removed or shown again. */
	public record Split<T>(List<T> inPlace, List<T> respawn) {
	}

	/**
	 * Observers with SkinSet swap the skin in place (the tab-list entry is enough, their client resets the cached skin);
	 * the others need the entity taken away and shown again, or their client keeps drawing the old skin.
	 */
	public static <T> Split<T> partition(Collection<? extends T> observers, T actor, Predicate<? super T> hasMod) {
		List<T> inPlace = new ArrayList<>();
		List<T> respawn = new ArrayList<>();
		for (T observer : observers) {
			if (observer == null || observer.equals(actor)) {
				continue;
			}
			boolean modded;
			try {
				modded = hasMod.test(observer);
			} catch (RuntimeException e) {
				modded = false;
			}
			(modded ? inPlace : respawn).add(observer);
		}
		return new Split<>(inPlace, respawn);
	}

	/**
	 * Entities whose passenger list is sent again after the actor was shown again, in this order: the actor's vehicle (its
	 * list holds the actor and the other riders; the actor himself is not the sender of it), then the actor if he carries
	 * passengers (the pairing data of a re-added entity covers this too, sending it twice is harmless).
	 *
	 * @param vehicleId the actor's vehicle, or a negative number for none
	 */
	public static List<Integer> linkResends(int vehicleId, boolean actorHasPassengers, int actorId) {
		List<Integer> ids = new ArrayList<>(2);
		if (vehicleId >= 0) {
			ids.add(vehicleId);
		}
		if (actorHasPassengers) {
			ids.add(actorId);
		}
		return ids;
	}

	/** The next slice of a job over many items: at most {@code budget} from {@code from}; empty when done. */
	public static <T> List<T> slice(List<T> items, int from, int budget) {
		if (from >= items.size() || budget <= 0) {
			return List.of();
		}
		return items.subList(from, Math.min(items.size(), from + budget));
	}
}
