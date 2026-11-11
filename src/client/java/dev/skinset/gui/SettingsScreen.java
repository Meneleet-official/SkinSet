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
		column.addChild(new Ui.TextBlock(fullW, 3, () -> Component.translatable("skinset.opt.share_looks.hint")));

		// Minecraft session status, so "why is nothing syncing" has an answer on screen.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.session.title")));
		column.addChild(new Ui.TextBlock(fullW, 3, SessionCheck::status));
		Ui.FlatButton check = column.addChild(Ui.button(Component.translatable("skinset.session.refresh"), Ui.Style.ACTION, btn -> SessionCheck.check()));
		check.setWidth(half);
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
		Ui.FlatEditBox craftyKey = column.addChild(new Ui.FlatEditBox(font, fullW, 18, Component.translatable("skinset.section.crafty")));
		craftyKey.setMaxLength(128);
		craftyKey.setHint(Component.translatable("skinset.opt.crafty_key").withStyle(ChatFormatting.DARK_GRAY));
		// Shown as noise of the same width, so the caret still fits and the key does not end up on a stream or a screenshot.
		craftyKey.addFormatter((text, start) -> net.minecraft.util.FormattedCharSequence.forward(text, net.minecraft.network.chat.Style.EMPTY.withObfuscated(true)));
		craftyKey.setValue(s.craftyKey == null ? "" : s.craftyKey);
		craftyKey.setResponder(v -> {
			s.craftyKey = v.trim();
			s.save();
		});

		// OptiFine, as in the Capes mod: its cape editor, and wearing your own OptiFine cape in one click.
		column.addChild(new Ui.Heading(fullW, Component.literal("OptiFine")));
		LinearLayout optifine = column.addChild(LinearLayout.horizontal().spacing(4));
		Ui.FlatButton editor = optifine.addChild(Ui.button(Component.translatable("skinset.cape.editor_short"), Ui.Style.ACTION,
				btn -> OptifineEditor.open(this, c -> status = c)));
		editor.setWidth(half);
		Ui.FlatButton wearOwn = optifine.addChild(Ui.button(Component.translatable("skinset.cape.wear_own_optifine"), Ui.Style.PRIMARY,
				btn -> wearOwnOptifine()));
		wearOwn.setWidth(half);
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
