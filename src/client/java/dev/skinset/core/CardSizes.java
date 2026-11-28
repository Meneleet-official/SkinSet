package dev.skinset.core;

/** The card size setting (Looks and Capes tabs): 0 is Auto, 1 to 4 are small to huge. */
public final class CardSizes {
	/** The widest setting. */
	public static final int MAX = 4;
	/** The width (GUI pixels) a card of each size starts from; the cards then stretch to fill the row. */
	private static final int[] TARGET = { 58, 76, 104, 148 };

	private CardSizes() {
	}

	/** The width a card of this size aims at; 0 (Auto) has none. */
	public static int target(int size) {
		return size <= 0 ? 0 : TARGET[Math.min(size, MAX) - 1];
	}

	/** The size that gives about what an older "cards per row" setting gave. */
	public static int fromColumns(int columns) {
		if (columns <= 0) {
			return 0;
		}
		if (columns <= 2) {
			return 4;
		}
		if (columns <= 4) {
			return 3;
		}
		return columns <= 7 ? 2 : 1;
	}

	/** How many cards of this size stand in a row of the given width (never fewer than one). */
	public static int columns(int size, int usableWidth, int gap) {
		return Math.max(1, (usableWidth + gap) / (target(size) + gap));
	}
}
