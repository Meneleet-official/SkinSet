package dev.skinset.gui;

import dev.skinset.core.Settings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.HumanoidArm;

/** How things look: the vanilla "Skin Customization" options (outfit layers, main hand), moved here, and SkinSet's own look. */
public final class AppearanceScreen extends OptionsScreen {
	public AppearanceScreen(Screen parent) {
		super(parent, TabBar.Tab.APPEARANCE);
	}

	@Override
	void build(LinearLayout column, int fullW, int half) {
		Settings s = Settings.get();

		// Interface colour: the account's Locator Bar colour, a preset, or any #RRGGBB typed in.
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

		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.layers")));
		column.addChild(new LayerDoll(fullW, true, minecraft.options::isModelPartEnabled, part -> {
			minecraft.options.setModelPart(part, !minecraft.options.isModelPartEnabled(part));
			minecraft.options.save();
		}, () -> true));

		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.character")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.hand.name"),
				() -> Component.translatable(minecraft.options.mainHand().get() == HumanoidArm.LEFT ? "options.mainHand.left" : "options.mainHand.right"),
				() -> null,
				() -> {
					HumanoidArm now = minecraft.options.mainHand().get();
					minecraft.options.mainHand().set(now == HumanoidArm.LEFT ? HumanoidArm.RIGHT : HumanoidArm.LEFT);
					minecraft.options.save();
				}, false));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.elytra_from_cape"),
				() -> Component.translatable(s.elytraFromCape ? "options.on" : "options.off"), () -> s.elytraFromCape,
				() -> {
					s.elytraFromCape = !s.elytraFromCape;
					s.save();
				}, true));
		if (dev.skinset.client.SkinLayers3D.present()) {
			// 3D Skin Layers is installed: the previews can show the outer layers as boxes, like in the world.
			column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.layers3d"),
					() -> Component.translatable(s.layers3d ? "options.on" : "options.off"), () -> s.layers3d,
					() -> {
						s.layers3d = !s.layers3d;
						s.save();
					}, false));
		}

		// Menu preview placement, per screen: off -> left -> right -> off.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.menus")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.title_preview.name"),
				() -> placement(s.titlePreview), () -> null,
				() -> {
					s.titlePreview = next(s.titlePreview);
					s.save();
				}, false));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.pause_preview.name"),
				() -> placement(s.pausePreview), () -> null,
				() -> {
					s.pausePreview = next(s.pausePreview);
					s.save();
				}, true));

		// How many cards stand in a row on the Looks and Capes tabs: Auto, then a fixed number.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.cards")));
		column.addChild(new Ui.Slider(fullW, Component.translatable("skinset.opt.skin_columns"), 1, 16,
				() -> Math.max(1, s.skinColumns), v -> {
					s.skinColumns = v <= 1 ? 0 : v;
					s.save();
				}, AppearanceScreen::columns, true));
		column.addChild(new Ui.Slider(fullW, Component.translatable("skinset.opt.cape_columns"), 1, 16,
				() -> Math.max(1, s.capeColumns), v -> {
					s.capeColumns = v <= 1 ? 0 : v;
					s.save();
				}, AppearanceScreen::columns, false));
	}

	/** The slider's left end is "Auto" (as many as fit). */
	private static Component columns(int n) {
		return n <= 1 ? Component.translatable("skinset.opt.auto") : Component.literal(String.valueOf(n));
	}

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
}
