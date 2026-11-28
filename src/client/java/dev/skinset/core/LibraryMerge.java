package dev.skinset.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Joins what another game wrote to the shared library with what this game holds, so that neither loses its changes. */
public final class LibraryMerge {
	private LibraryMerge() {
	}

	/**
	 * The union of the two lists by look id. A look changed (or added) here comes from memory, any other from the disk;
	 * a look removed here stays removed; a look in memory that is neither changed here nor on the disk was removed by the
	 * other game and goes too. The order is the disk's, looks new to the disk follow in the order of memory.
	 */
	public static List<SkinPreset> merge(List<SkinPreset> disk, List<SkinPreset> memory, Set<String> removedHere, Set<String> changedHere) {
		Map<String, SkinPreset> mine = new HashMap<>();
		for (SkinPreset p : memory) {
			if (p != null && p.id != null) {
				mine.put(p.id, p);
			}
		}
		List<SkinPreset> out = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (SkinPreset d : disk) {
			if (d == null || d.id == null || !seen.add(d.id) || removedHere.contains(d.id)) {
				continue;
			}
			SkinPreset m = mine.get(d.id);
			out.add(m != null && changedHere.contains(d.id) ? m : d);
		}
		for (SkinPreset m : memory) {
			if (m != null && m.id != null && seen.add(m.id) && !removedHere.contains(m.id) && changedHere.contains(m.id)) {
				out.add(m);
			}
		}
		return out;
	}
}
