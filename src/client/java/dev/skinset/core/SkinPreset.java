package dev.skinset.core;

import java.util.List;

/**
 * A "look": a skin PNG in the skins folder plus its arm model, an optional cape and the outer layers to show.
 * Applying a look sets all of them together.
 */
public final class SkinPreset {
	/** {@link #cape} value meaning "take the cape off". A null cape means "leave the cape as it is". */
	public static final String NO_CAPE = "none";

	public String id;
	public String name;
	/** "wide" (classic) or "slim". */
	public String model = "wide";
	/** null = keep the current cape; NO_CAPE; "mojang:ID", "local:ID" or "optifine:NICK". */
	public String cape;
	/** Serialized names of the PlayerModelParts that are on. null = do not touch the outer-layer options. */
	public List<String> layersOn;

	/** Lower-case words without the leading #, searchable as #word. null = none. */
	public List<String> tags;
	/** Name of the folder this look is in; null = the top level. */
	public String folder;
	/** A favourite: shown with a star, first in the quick switch, and in the "favourites" view of the library. */
	public boolean favorite;
	/** A skin file this look follows: whenever it is saved, the look takes the new picture. null = it follows nothing. */
	public String watchPath;
	/** Counts, by look id, the pictures looks have had this session. It outlives a reload of the library (which makes new objects). */
	private static final java.util.Map<String, Integer> REVISIONS = new java.util.concurrent.ConcurrentHashMap<>();

	/** How many new pictures this look has had since the game started, so that every cache of its texture knows when to let go. */
	public int revision() {
		return id == null ? 0 : REVISIONS.getOrDefault(id, 0);
	}

	public void bumpRevision() {
		REVISIONS.merge(id, 1, Integer::sum);
	}
	/** When the look was last put on (epoch milliseconds); 0 = never through SkinSet. */
	public transient long lastWorn; // kept with the account (PresetStore's state), so wearing never rewrites a shared library
	/** SHA-256 of the stored PNG, filled in when first needed (to spot duplicates). Not saved. */
	public transient String hash;

	public SkinPreset() {
	}

	public SkinPreset(String id, String name, String model) {
		this.id = id;
		this.name = name;
		this.model = model;
	}

	/** "#a #b", or an empty string. */
	public String tagsText() {
		if (tags == null || tags.isEmpty()) {
			return "";
		}
		StringBuilder out = new StringBuilder();
		for (String t : tags) {
			out.append(out.length() == 0 ? "#" : " #").append(t);
		}
		return out.toString();
	}

	/** Words from free text ("#anime, red  #Cool"): lower-case, no #, letters/digits/_/- only, at most 12. */
	public static List<String> parseTags(String text) {
		java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
		for (String raw : text.split("[\\s,;]+")) {
			String t = raw.replaceFirst("^#+", "").toLowerCase(java.util.Locale.ROOT);
			StringBuilder clean = new StringBuilder();
			for (char c : t.toCharArray()) {
				if (Character.isLetterOrDigit(c) || c == '_' || c == '-') {
					clean.append(c);
				}
			}
			if (clean.length() > 0 && out.size() < 12) {
				out.add(clean.length() > 24 ? clean.substring(0, 24) : clean.toString());
			}
		}
		return out.isEmpty() ? null : new java.util.ArrayList<>(out);
	}

	/** Search: plain text matches the name or part of a tag; "#word" matches tags that start with the word; several "#words" must all match. */
	public boolean matches(String query) {
		if (query.isEmpty()) {
			return true;
		}
		if (query.startsWith("#")) {
			for (String word : query.split("\s+")) {
				if (word.startsWith("#") && word.length() > 1) {
					String q = word.substring(1);
					if (tags == null || tags.stream().noneMatch(t -> t.startsWith(q))) {
						return false;
					}
				}
			}
			return tags != null;
		}
		return name != null && name.toLowerCase(java.util.Locale.ROOT).contains(query)
				|| tags != null && tags.stream().anyMatch(t -> t.contains(query));
	}

	public boolean slim() {
		return "slim".equals(model);
	}
}
