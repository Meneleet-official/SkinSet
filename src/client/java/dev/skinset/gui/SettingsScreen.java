package dev.skinset.gui;

import dev.skinset.client.OwnedCapes;
import dev.skinset.client.SessionCheck;
import dev.skinset.core.PresetStore;
import dev.skinset.core.Settings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** How the mod works: the library, the Minecraft session, and every outside service it may talk to. */
public final class SettingsScreen extends OptionsScreen {
	public SettingsScreen(Screen parent) {
		super(parent, TabBar.Tab.SETTINGS);
	}

	@Override
	void build(LinearLayout column, int fullW, int half) {
		Settings s = Settings.get();
		PresetStore store = PresetStore.get();

		// How the mod looks: its colour, the card size, the previews on the game's menus.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.look")));
		LinearLayout colours = column.addChild(LinearLayout.horizontal().spacing(6));
		int hexW = 70;
		colours.addChild(new Ui.AccentPicker(fullW - hexW - 6));
		Ui.FlatEditBox hex = colours.addChild(new Ui.FlatEditBox(font, hexW, 18, Component.translatable("skinset.opt.accent")));
		hex.setMaxLength(7);
		hex.setHint(Component.literal("#RRGGBB").withStyle(ChatFormatting.DARK_GRAY));
		if (s.accent != null && s.accent.startsWith("#")) {
			hex.setValue(s.accent);
		}
		hex.setResponder(v -> {
			String t = v.trim();
			if (t.matches("#?[0-9a-fA-F]{6}")) {
				s.accent = t.startsWith("#") ? t.toUpperCase(java.util.Locale.ROOT) : "#" + t.toUpperCase(java.util.Locale.ROOT);
				s.save();
			}
		});
		// One size for the cards of both tabs: the cards start from it, as many as fit, and stretch to fill the row.
		column.addChild(new Ui.Slider(fullW, Component.translatable("skinset.opt.card_size"), 0, dev.skinset.core.CardSizes.MAX,
				s::cardSize, v -> {
					s.cardSize = v;
					s.save();
				}, SettingsScreen::sizeName, false));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.title_preview.name"),
				() -> placement(s.titlePreview), () -> null,
				() -> {
					s.titlePreview = next(s.titlePreview);
					s.save();
				}, true));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.pause_preview.name"),
				() -> placement(s.pausePreview), () -> null,
				() -> {
					s.pausePreview = next(s.pausePreview);
					s.save();
				}, false));

		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.library")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.shared_library"),
				() -> Component.translatable(store.sharedLibrary() ? "options.on" : "options.off"), store::sharedLibrary,
				() -> {
					store.setSharedLibrary(!store.sharedLibrary());
					status = Component.translatable("skinset.reloaded", store.all().size());
				}, false));
		LinearLayout library = column.addChild(LinearLayout.horizontal().spacing(4));
		Ui.FlatButton folder = library.addChild(Ui.button(Component.translatable("skinset.folder.all"), Ui.Style.ACTION, btn -> {
			if (!SkinSetScreen.openSkinsFolder()) {
				status = Component.translatable("skinset.error.io").withStyle(ChatFormatting.RED);
			}
		}));
		folder.setWidth(half);
		Ui.FlatButton reload = library.addChild(Ui.button(Component.translatable("skinset.reload"), Ui.Style.ACTION, btn -> {
			store.reload();
			OwnedCapes.load(true);
			status = Component.translatable("skinset.reloaded", store.all().size());
		}));
		reload.setWidth(half);

		// Servers with SkinSet: the worn look goes to them and other players' looks come back, at once.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.servers")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.share_looks"),
				() -> Component.translatable(s.shareLooks ? "options.on" : "options.off"), () -> s.shareLooks,
				() -> {
					s.shareLooks = !s.shareLooks;
					s.save();
				}, false));
		column.addChild(new Ui.TextBlock(fullW, Ui.TextBlock.rows(font, Component.translatable("skinset.opt.share_looks.hint"), fullW, 8),
				() -> Component.translatable("skinset.opt.share_looks.hint")));

		// Minecraft session status, so "why is nothing syncing" has an answer on screen.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.session.title")));
		// As tall as the longest thing it can say at this width, so nothing below it moves and no gap is left.
		int sessionRows = 1;
		for (String state : new String[] { "unknown", "checking", "valid", "expired", "offline", "offline_account", "limited", "no_java" }) {
			sessionRows = Math.max(sessionRows, Ui.TextBlock.rows(font, Component.translatable("skinset.session." + state), fullW, 4));
		}
		column.addChild(new Ui.TextBlock(fullW, sessionRows, SessionCheck::status));
		Ui.FlatButton check = column.addChild(Ui.button(Component.translatable("skinset.session.refresh"), Ui.Style.ACTION, btn -> SessionCheck.check()));
		check.setWidth(fullW);
		SessionCheck.check();

		// Other players' capes from the cape services. All off by default (OptiFine is asked about at first launch): each
		// lookup tells that service which player you are looking at.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.other_capes")));
		boolean altRow = false;
		for (dev.skinset.cape.CapeProviders.Provider p : dev.skinset.cape.CapeProviders.Provider.values()) {
			column.addChild(new Ui.OptionRow(fullW, Component.literal(p.label),
					() -> Component.translatable(dev.skinset.cape.CapeProviders.enabledForOthers(s, p) ? "options.on" : "options.off"),
					() -> dev.skinset.cape.CapeProviders.enabledForOthers(s, p),
					() -> {
						dev.skinset.cape.CapeProviders.setEnabledForOthers(s, p, !dev.skinset.cape.CapeProviders.enabledForOthers(s, p));
						s.save();
					}, altRow));
			altRow = !altRow;
		}

		// Crafty.gg key: optional, only raises the limit of skin history lookups; made at crafty.gg/settings.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.crafty")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.crafty_history"),
				() -> Component.translatable(s.craftyHistory ? "options.on" : "options.off"), () -> s.craftyHistory,
				() -> {
					s.craftyHistory = !s.craftyHistory;
					s.craftyAsked = true;
					s.save();
				}, false));
		Ui.FlatEditBox keyBox = column.addChild(new Ui.FlatEditBox(font, fullW, 18, Component.translatable("skinset.section.crafty")));
		keyBox.setMaxLength(128);
		keyBox.setHint(Component.translatable("skinset.opt.crafty_key").withStyle(ChatFormatting.DARK_GRAY));
		// Shown as noise of the same width, so the caret still fits and the key does not end up on a stream or a screenshot.
		keyBox.addFormatter((text, start) -> net.minecraft.util.FormattedCharSequence.forward(text, net.minecraft.network.chat.Style.EMPTY.withObfuscated(true)));
		keyBox.setValue(dev.skinset.core.Secrets.craftyKey());
		keyBox.setResponder(dev.skinset.core.Secrets::setCraftyKey); // kept outside config/, in the shared SkinSet folder

		// OptiFine, as in the Capes mod: its cape editor, and wearing your own OptiFine cape in one click.
		column.addChild(new Ui.Heading(fullW, Component.literal("OptiFine")));
		LinearLayout optifine = column.addChild(LinearLayout.horizontal().spacing(4));
		Ui.FlatButton editor = optifine.addChild(Ui.button(Component.translatable("skinset.cape.editor_short"), Ui.Style.ACTION,
				btn -> OptifineEditor.open(this, c -> status = c)));
		editor.setWidth(half);
		Ui.FlatButton wearOwn = optifine.addChild(Ui.button(Component.translatable("skinset.cape.wear_own_optifine"), Ui.Style.PRIMARY,
				btn -> wearOwnOptifine()));
		wearOwn.setWidth(half);

		// For bug reports: versions and the state of the session and the library, with nothing that names the player.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.diagnostics")));
		Ui.FlatButton diagnostics = column.addChild(Ui.button(Component.translatable("skinset.diagnostics.copy"), Ui.Style.ACTION, btn -> {
			minecraft.keyboardHandler.setClipboard(dev.skinset.client.Diagnostics.report());
			status = Component.translatable("skinset.diagnostics.copied");
		}));
		diagnostics.setWidth(fullW);
	}

	private static Component sizeName(int size) {
		return size <= 0 ? Component.translatable("skinset.opt.auto")
				: Component.translatable("skinset.size." + new String[] { "small", "medium", "large", "huge" }[Math.min(size, 4) - 1]);
	}

	/** Menu preview placement, per screen: off, then left, then right, then off again. */
	private static String next(String placement) {
		return switch (placement == null ? "off" : placement) {
			case "off" -> "left";
			case "left" -> "right";
			default -> "off";
		};
	}

	private static Component placement(String placement) {
		String p = "left".equals(placement) || "right".equals(placement) ? placement : "off";
		return Component.translatable("skinset.placement." + p);
	}

	/** Puts your own OptiFine cape on (client-side, like any service cape), if OptiFine has one for your name. */
	private void wearOwnOptifine() {
		var p = dev.skinset.cape.CapeProviders.Provider.OPTIFINE;
		String own = dev.skinset.cape.CapeProviders.ownKey(p);
		if (own == null) {
			return;
		}
		if (dev.skinset.cape.CapeProviders.get(p, own) == null) {
			// Not loaded yet (the lookup has just started) or there is none; say which once it is known.
			status = Component.translatable("skinset.cape.own_optifine_checking");
			return;
		}
		String ref = p.prefix + ":" + own;
		dev.skinset.client.LocalAppearance.setCape(ref);
		Settings s = Settings.get();
		s.activeCapeRef = ref;
		s.save();
		status = Component.translatable("skinset.cape.applied_local", Component.translatable("skinset.cape.own_provider", p.label));
	}
}
