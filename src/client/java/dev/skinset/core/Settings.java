package dev.skinset.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Small local settings file: config/skinset/settings.json. */
public final class Settings {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = Platform.configDir().resolve("skinset").resolve("settings.json");
	private static Settings instance;

	/** Show OptiFine capes of other players (asks s.optifine.net, unencrypted, for each nickname). Only after the player said yes. */
	public boolean otherPlayersOptifineCapes;
	/** The player has answered the first-launch question about other players' capes. */
	public boolean otherCapesAsked;
	/** Nicknames whose OptiFine capes the user added to their cape list. */
	public List<String> optifineCapes = new ArrayList<>();
	/** Capes found on LabyMod / Cosmetica for other players: cape reference ("labymod:UUID") to the name shown for it. */
	public java.util.LinkedHashMap<String, String> providerCapes = new java.util.LinkedHashMap<>();
	/** Nickname of the OptiFine cape applied to the local player, or null. Client-side only. */
	public String activeOptifineCape;
	/** Cape reference (local:ID or optifine:NICK) shown on the local player. Client-side only. null = account cape. */
	public String activeCapeRef;
	/** Look nicknames typed for import up on Crafty.gg, to offer every skin the player has worn. Only after the player said yes. */
	public boolean craftyHistory;
	/** The player has answered the question about Crafty.gg. */
	public boolean craftyAsked;
	/** Where the clickable player preview goes on the title screen and the pause menu: left, right or off. */
	public String titlePreview = "right";
	public String pausePreview = "right";
	/** Id of the preset last applied to the account through SkinSet, or null. Used only to show a badge; never applied automatically. */
	public String appliedPresetId;
	/** Preset selected when the screen was last closed, so reopening (and switching tabs) does not reset it. */
	public String selectedPresetId;
	/** Interface accent: "locator" (the account's Locator Bar colour) or "#RRGGBB". */
	public String accent = "locator";
	/** Show other players' capes from these services too (each lookup tells the service whom you are looking at). */
	public boolean otherPlayersLabyModCapes;
	public boolean otherPlayersCosmeticaCapes;
	public boolean otherPlayersMinecraftCapes;
	/** Elytra wear the cape's picture (as with OptiFine and the Capes mod); off gives plain elytra. */
	public boolean elytraFromCape = true;
	/** On a server with SkinSet: send the look worn here to it, and show the looks it passes on from other players. */
	public boolean shareLooks = true;

	/** The eight slots of the quick-switch wheel: look ids, null = a free slot. null as a whole = never edited (the wheel fills itself). */
	public List<String> wheel;
	/** The slot the next look goes to when the wheel is full (they are replaced in turn). */
	public int wheelNext;

	/** Show the outer layers as 3D boxes in the previews when the 3D Skin Layers mod is installed. */
	public boolean layers3d = true;
	/** Card size on the Looks and Capes tabs: 0 = Auto, 1 to 4 = small to huge. -1 only in settings written before this existed. */
	public int cardSize = -1;
	/** The two "cards per row" settings of earlier versions; read once to choose a card size, never written by the mod now. */
	public int skinColumns;
	public int capeColumns;

	/**
	 * A folder the player picked (cloud-synced, a USB stick, one a sandboxed launcher allows) whose library zip every game
	 * using it merges with; null = off. Only ever used as a path, never run or opened as anything else.
	 */
	public String syncFolder;

	/** The first look has been worn, so the gallery no longer says how to wear one. */
	public boolean coachDone;

	/** The card size in use, whatever the file said. */
	public int cardSize() {
		return Math.max(0, Math.min(CardSizes.MAX, cardSize));
	}

	public static synchronized Settings get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public void save() {
		try {
			SafeFiles.write(FILE, GSON.toJson(this));
		} catch (IOException e) {
			Log.LOG.warn("Could not save the settings", e);
		}
	}

	private static Settings load() {
		Secrets.migrateLegacy(FILE); // the Crafty.gg key an older version kept here moves to the shared folder
		try {
			if (Files.isRegularFile(FILE)) {
				Settings s = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), Settings.class);
				if (s != null) {
					if (!s.otherCapesAsked) {
						s.otherPlayersOptifineCapes = false; // settings written when this was on by default: nothing is looked up before the answer
					}
					if (s.providerCapes == null) {
						s.providerCapes = new java.util.LinkedHashMap<>();
					}
					if (s.optifineCapes == null) {
						s.optifineCapes = new ArrayList<>();
					}
					if (s.activeCapeRef == null && s.activeOptifineCape != null) {
						s.activeCapeRef = "optifine:" + s.activeOptifineCape; // settings written by an earlier version
					}
					// Always dropped: left in the file, it would turn into the worn cape again at the launch after the
					// player took the OptiFine cape off (activeCapeRef null).
					s.activeOptifineCape = null;
					if (s.cardSize < 0) {
						s.cardSize = CardSizes.fromColumns(Math.max(s.skinColumns, s.capeColumns)); // earlier versions: cards per row
					}
					if (s.titlePreview == null) {
						s.titlePreview = "right";
					}
					if (s.pausePreview == null) {
						s.pausePreview = "right";
					}
					if (s.syncFolder != null && s.syncFolder.isBlank()) {
						s.syncFolder = null;
					}
					return s;
				}
			}
		} catch (Exception e) {
			// A corrupt settings file falls back to defaults.
			Log.LOG.warn("The settings file is damaged, using defaults", e);
		}
		return new Settings();
	}
}
