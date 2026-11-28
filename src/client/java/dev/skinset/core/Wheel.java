package dev.skinset.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The places of the quick-switch wheel: pages of eight places the player fills with their own looks. Until the player
 * has put anything in or taken anything out, the wheel shows the first looks of {@link LookLists#quick} and saves
 * nothing; the first change saves the places as they stand (with the change), and from then on only the saved places
 * are used. A wheel has as many pages as its last used place needs, up to {@link #MAX_PAGES}.
 */
public final class Wheel {
	/** Places on one page of the wheel. */
	public static final int SIZE = 8;
	public static final int MAX_PAGES = 5;
	/** Places in the biggest wheel. */
	public static final int MAX = SIZE * MAX_PAGES;

	private Wheel() {
	}

	/**
	 * Every place in use, page after page (a multiple of {@link #SIZE} of them, at least one page), null for a free
	 * place. A saved id that no look has any more is a free place too.
	 */
	public static List<SkinPreset> slots(Settings s, List<SkinPreset> all) {
		List<SkinPreset> out = new ArrayList<>(SIZE);
		if (s.wheel == null) {
			out.addAll(LookLists.quick(all, SIZE));
		} else {
			for (int i = 0; i < MAX && i < s.wheel.size(); i++) {
				out.add(byId(all, s.wheel.get(i)));
			}
		}
		pad(out, SIZE);
		return out;
	}

	/** The number of pages of a list of places. */
	public static int pages(List<?> slots) {
		return Math.max(1, (slots.size() + SIZE - 1) / SIZE);
	}

	/** Has the player edited the wheel (so that the saved places are what it shows)? */
	public static boolean edited(Settings s) {
		return s.wheel != null;
	}

	/** The place a look is in (counting every page), or -1. */
	public static int slotOf(Settings s, List<SkinPreset> all, SkinPreset p) {
		return p == null ? -1 : slots(s, all).indexOf(p);
	}

	/** Puts a look in a place (a null look empties it). The look leaves any other place it was in. Saves. */
	public static void set(Settings s, List<SkinPreset> all, int slot, SkinPreset p) {
		if (slot < 0 || slot >= MAX) {
			return;
		}
		List<SkinPreset> now = slots(s, all);
		while (now.size() <= slot) {
			now.add(null);
		}
		if (p != null) {
			for (int i = 0; i < now.size(); i++) {
				if (now.get(i) == p) {
					now.set(i, null);
				}
			}
		}
		now.set(slot, p);
		store(s, now);
	}

	/**
	 * Puts the look in the first free place (when every place is taken it replaces the one that has been there longest);
	 * or, when it is on the wheel already, takes it off. Returns true when it is on the wheel afterwards. Saves.
	 */
	public static boolean toggle(Settings s, List<SkinPreset> all, SkinPreset p) {
		List<SkinPreset> now = slots(s, all);
		int at = now.indexOf(p);
		if (at >= 0) {
			now.set(at, null);
			store(s, now);
			return false;
		}
		int free = now.indexOf(null);
		if (free < 0) {
			free = now.size() < MAX ? now.size() : Math.floorMod(s.wheelNext, now.size()); // a new page, or the oldest place
		}
		while (now.size() <= free) {
			now.add(null);
		}
		now.set(free, p);
		s.wheelNext = (free + 1) % MAX;
		store(s, now);
		return true;
	}

	/** Grows the list with free places up to a multiple of {@code size}, at least one such block. */
	private static void pad(List<SkinPreset> list, int size) {
		while (list.size() < size || list.size() % size != 0) {
			list.add(null);
		}
	}

	private static void store(Settings s, List<SkinPreset> now) {
		int last = -1;
		for (int i = 0; i < now.size(); i++) {
			if (now.get(i) != null) {
				last = i;
			}
		}
		int keep = Math.max(1, last / SIZE + 1) * SIZE; // pages after the last used place are not kept
		List<String> ids = new ArrayList<>(keep);
		for (int i = 0; i < keep; i++) {
			SkinPreset p = i < now.size() ? now.get(i) : null;
			ids.add(p == null ? null : p.id);
		}
		s.wheel = ids;
		s.save();
	}

	private static SkinPreset byId(List<SkinPreset> all, String id) {
		if (id == null) {
			return null;
		}
		for (SkinPreset p : all) {
			if (id.equals(p.id)) {
				return p;
			}
		}
		return null;
	}
}
