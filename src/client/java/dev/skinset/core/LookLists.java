package dev.skinset.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;

/** The short lists made from the library: favourites, recently worn, and what the quick switch offers. */
public final class LookLists {
	private LookLists() {
	}

	/** The favourites, in library order. */
	public static List<SkinPreset> favorites(List<SkinPreset> all) {
		List<SkinPreset> out = new ArrayList<>();
		for (SkinPreset p : all) {
			if (p.favorite) {
				out.add(p);
			}
		}
		return out;
	}

	/** The looks that were worn through SkinSet, the latest first, at most {@code max}. */
	public static List<SkinPreset> recent(List<SkinPreset> all, int max) {
		List<SkinPreset> out = new ArrayList<>();
		for (SkinPreset p : all) {
			if (p.lastWorn > 0) {
				out.add(p);
			}
		}
		out.sort(Comparator.comparingLong((SkinPreset p) -> p.lastWorn).reversed()); // a stable sort: ties keep library order
		return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
	}

	/** What the quick switch shows: favourites first, then recently worn, then the rest of the library; at most {@code max}. */
	public static List<SkinPreset> quick(List<SkinPreset> all, int max) {
		LinkedHashSet<SkinPreset> out = new LinkedHashSet<>(favorites(all));
		out.addAll(recent(all, max));
		out.addAll(all);
		List<SkinPreset> list = new ArrayList<>(out);
		return list.size() > max ? new ArrayList<>(list.subList(0, max)) : list;
	}

	/**
	 * A look picked at random, never the one that is worn: from the favourites when there are at least two of them,
	 * otherwise from the whole library. Null when there is nothing else to wear.
	 */
	public static SkinPreset random(List<SkinPreset> all, SkinPreset worn, Random random) {
		List<SkinPreset> pool = favorites(all);
		if (pool.size() < 2) {
			pool = new ArrayList<>(all);
		}
		pool.remove(worn);
		return pool.isEmpty() ? null : pool.get(random.nextInt(pool.size()));
	}
}
