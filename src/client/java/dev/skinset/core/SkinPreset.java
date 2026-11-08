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

	/** Search: plain text matches the name or part of a tag; "#word" matches tags that start with the word. */
	public boolean matches(String query) {
		if (query.isEmpty()) {
			return true;
		}
		if (query.startsWith("#")) {
			String q = query.substring(1);
			return tags != null && tags.stream().anyMatch(t -> t.startsWith(q));
		}
		return name.toLowerCase(java.util.Locale.ROOT).contains(query)
				|| tags != null && tags.stream().anyMatch(t -> t.contains(query));
	}

	public boolean slim() {
		return "slim".equals(model);
	}
}
