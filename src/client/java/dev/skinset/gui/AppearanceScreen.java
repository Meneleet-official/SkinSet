package dev.skinset.gui;

import dev.skinset.core.Settings;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;

/**
 * What the character itself looks like, the game's own skin options in one place: the outer layers (a figure to click
 * and a row for each, with "all on" and "all off"), the main hand, and how the previews show the character. Everything
 * about the mod's interface is in the settings.
 */
public final class AppearanceScreen extends OptionsScreen {
	public AppearanceScreen(Screen parent) {
		super(parent, TabBar.Tab.APPEARANCE);
	}

	@Override
	void build(LinearLayout column, int fullW, int half) {
		Settings s = Settings.get();

		// Outer layers: the figure beside the rows when there is room, above them when there is not.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.layers")));
		boolean side = fullW >= 300; // the figure beside the rows whenever they still have room
		// The rows are this tall (a row and 2 pixels, seven times, then the buttons): the panel with the figure is as tall.
		int rowsH = PlayerModelPart.values().length * 22 + 20;
		int scale = side ? (fullW >= 380 ? Math.max(2, (rowsH - 14 - 16) / 32) : 3) : 2; // beside the rows the figure fills its panel; above them it is small
		int dollW = 28 * scale + 32;
		int rowW = side ? fullW - dollW - 8 : fullW;
		LayerDoll doll = new LayerDoll(side ? dollW : fullW, side ? rowsH : 32 * scale + 14 + 16, true, scale, minecraft.options::isModelPartEnabled,
				part -> setLayer(part, !minecraft.options.isModelPartEnabled(part)), () -> true);
		LinearLayout rows = LinearLayout.vertical().spacing(2);
		boolean alt = false;
		for (PlayerModelPart part : PlayerModelPart.values()) {
			rows.addChild(new Ui.OptionRow(rowW, part.getName(),
					() -> Component.translatable(minecraft.options.isModelPartEnabled(part) ? "options.on" : "options.off"),
					() -> minecraft.options.isModelPartEnabled(part), () -> setLayer(part, !minecraft.options.isModelPartEnabled(part)), alt));
			alt = !alt;
		}
		LinearLayout all = rows.addChild(LinearLayout.horizontal().spacing(4));
		int allW = (rowW - 4) / 2;
		all.addChild(Ui.builder(Component.translatable("skinset.layers.all_on"), b -> setAllLayers(true)).width(allW).build());
		all.addChild(Ui.builder(Component.translatable("skinset.layers.all_off"), b -> setAllLayers(false)).width(allW).build());
		if (side) {
			LinearLayout layers = column.addChild(LinearLayout.horizontal().spacing(8));
			layers.addChild(doll);
			layers.addChild(rows);
		} else {
			column.addChild(doll);
			column.addChild(rows);
		}

		// Main hand: both choices side by side, the current one lit.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.opt.hand.name")));
		Ui.Choice<HumanoidArm> hand = new Ui.Choice<>(java.util.List.of(HumanoidArm.LEFT, HumanoidArm.RIGHT),
				arm -> Component.translatable(arm == HumanoidArm.LEFT ? "options.mainHand.left" : "options.mainHand.right"),
				() -> minecraft.options.mainHand().get(), this::setHand);
		column.addChild(hand.row(fullW, 20));

		// How the previews show the character.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.previews")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.elytra_from_cape"),
				() -> Component.translatable(s.elytraFromCape ? "options.on" : "options.off"), () -> s.elytraFromCape,
				() -> {
					s.elytraFromCape = !s.elytraFromCape;
					s.save();
				}, false));
		if (dev.skinset.client.SkinLayers3D.present()) {
			// 3D Skin Layers is installed: the previews can show the outer layers as boxes, like in the world.
			column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.layers3d"),
					() -> Component.translatable(s.layers3d ? "options.on" : "options.off"), () -> s.layers3d,
					() -> {
						s.layers3d = !s.layers3d;
						s.save();
					}, true));
		}
	}

	private void setLayer(PlayerModelPart part, boolean on) {
		minecraft.options.setModelPart(part, on);
		minecraft.options.save();
	}

	private void setAllLayers(boolean on) {
		for (PlayerModelPart part : PlayerModelPart.values()) {
			minecraft.options.setModelPart(part, on);
		}
		minecraft.options.save();
	}

	private void setHand(HumanoidArm arm) {
		minecraft.options.mainHand().set(arm);
		minecraft.options.save();
	}
}
