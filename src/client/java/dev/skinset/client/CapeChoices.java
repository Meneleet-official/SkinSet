package dev.skinset.client;

import dev.skinset.cape.CapeProviders;
import dev.skinset.cape.CapeTextures;
import dev.skinset.core.CapeStore;
import dev.skinset.core.Settings;
import dev.skinset.core.SkinPreset;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Every cape a look can use, from all providers, as references like "mojang:ID", "local:ID", "optifine:NICK". */
public final class CapeChoices {
	public record Choice(String ref, Component label) {
	}

	private CapeChoices() {
	}

	public static List<Choice> all() {
		List<Choice> out = new ArrayList<>();
		out.add(new Choice(null, label(null)));
		out.add(new Choice(SkinPreset.NO_CAPE, label(SkinPreset.NO_CAPE)));
		for (OwnedCapes.Cape c : OwnedCapes.list()) {
			out.add(new Choice("mojang:" + c.id(), Component.literal(c.alias())));
		}
		// Your own capes from the cape services (OptiFine by your name; LabyMod, Cosmetica, MinecraftCapes by your
		// UUID), found the way the Capes mod does it; each is listed once its picture has loaded.
		for (CapeProviders.Provider p : CapeProviders.Provider.values()) {
			String key = CapeProviders.ownKey(p);
			if (key == null) {
				continue;
			}
			if (p == CapeProviders.Provider.OPTIFINE && Settings.get().optifineCapes.stream().anyMatch(n -> n.equalsIgnoreCase(key))) {
				continue; // already in the list as an added nickname
			}
			if (CapeProviders.get(p, key) != null) {
				out.add(new Choice(p.prefix + ":" + key, Component.translatable("skinset.cape.own_provider", p.label)));
			}
		}
		for (CapeStore.LocalCape c : CapeStore.get().all()) {
			out.add(new Choice("local:" + c.id, Component.literal(c.name)));
		}
		// Collections from the active resource packs (NCL Skins layout).
		for (PackCollections.Cape c : PackCollections.capes()) {
			out.add(new Choice(c.ref(), Component.literal(PackCollections.capeName(c))));
		}
		for (String nick : Settings.get().optifineCapes) {
			out.add(new Choice("optifine:" + nick, Component.literal(nick + " (OptiFine)")));
		}
		for (String ref : Settings.get().providerCapes.keySet()) {
			out.add(new Choice(ref, label(ref)));
		}
		return out;
	}

	public static Component label(String ref) {
		if (ref == null) {
			return Component.translatable("skinset.cape.keep");
		}
		if (SkinPreset.NO_CAPE.equals(ref)) {
			return Component.translatable("skinset.cape.none");
		}
		if (ref.startsWith("mojang:")) {
			OwnedCapes.Cape c = OwnedCapes.byId(ref.substring(7));
			return Component.literal(c == null ? "Cape" : c.alias());
		}
		if (ref.startsWith("local:")) {
			CapeStore.LocalCape c = CapeStore.get().byId(ref.substring(6));
			return Component.literal(c == null ? "?" : c.name);
		}
		if (ref.startsWith("pack:")) {
			PackCollections.Cape c = PackCollections.capeOf(ref);
			return Component.literal(c == null ? ref.substring(5) : PackCollections.capeName(c));
		}
		CapeProviders.Provider p = CapeProviders.Provider.ofRef(ref);
		if (p != null) {
			String key = ref.substring(p.prefix.length() + 1);
			if (key.equalsIgnoreCase(CapeProviders.ownKey(p))) {
				return Component.translatable("skinset.cape.own_provider", p.label);
			}
			String name = Settings.get().providerCapes.get(ref);
			if (name != null) {
				return Component.literal(name + " (" + p.label + ")");
			}
			return Component.literal(key + " (" + p.label + ")");
		}
		return Component.literal(ref);
	}

	/** Render thread. Texture to preview, or null if there is none (yet). */
	public static CapeTextures.Tex texture(String ref) {
		if (ref != null && ref.startsWith("mojang:")) {
			OwnedCapes.Cape c = OwnedCapes.byId(ref.substring(7));
			return c == null ? null : c.tex();
		}
		return LocalAppearance.capeTexture(ref);
	}
}
