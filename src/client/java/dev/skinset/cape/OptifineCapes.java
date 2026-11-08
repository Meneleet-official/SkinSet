package dev.skinset.cape;

import dev.skinset.core.SkinException;

import java.util.regex.Pattern;

/** OptiFine capes by player name: shortcuts into {@link CapeProviders} for the OptiFine service. */
public final class OptifineCapes {
	private static final Pattern NICK = Pattern.compile("[A-Za-z0-9_]{1,16}");

	private OptifineCapes() {
	}

	public static boolean validNick(String s) {
		return s != null && NICK.matcher(s).matches();
	}

	/** The cape texture if already loaded; otherwise starts loading and returns null. Render thread. */
	public static CapeTextures.Tex get(String nick) {
		return CapeProviders.get(CapeProviders.Provider.OPTIFINE, nick);
	}

	/** Blocking. Downloads and pads the cape; throws if the player has none. */
	public static byte[] fetch(String nick) throws SkinException {
		return CapeProviders.fetch(CapeProviders.Provider.OPTIFINE, nick);
	}
}
