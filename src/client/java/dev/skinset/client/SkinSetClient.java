package dev.skinset.client;

import dev.skinset.core.Settings;
import dev.skinset.gui.AppearanceScreen;
import dev.skinset.gui.MenuPreview;
import dev.skinset.gui.SkinSetScreen;
import dev.skinset.gui.SkinsButton;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

public class SkinSetClient implements ClientModInitializer {
	private static final int KEY_K = com.mojang.blaze3d.platform.InputConstants.KEY_K; // 26.3 uses SDL key codes

	@Override
	public void onInitializeClient() {
		LocalAppearance.setCape(Settings.get().activeCapeRef);

		// One shortcut: the manager is one key press away in game.
		bind("key.skinset.open", KEY_K, () -> new SkinSetScreen(null));

		// The background account sync (retries after rate limits) runs from here, whether or not a screen is open.
		ClientTickEvents.END_CLIENT_TICK.register(AppearanceService::tick);

		ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
			boolean title = screen instanceof TitleScreen;
			if (screen instanceof net.minecraft.client.gui.screens.options.OptionsScreen) {
				replaceSkinCustomisation(client, screen);
				return;
			}
			if (title || screen instanceof PauseScreen) {
				// Player preview with the SkinSet button right under it (left, right or off per screen).
				String where = title ? Settings.get().titlePreview : Settings.get().pausePreview;
				if (!MenuPreview.add(client, screen, where, width, height)
						&& !addToSquareRow(client, screen)) {
					// No preview and no row of square buttons: a small button in the top-left corner.
					Component label = Component.translatable("skinset.open");
					int buttonWidth = client.font.width(label) + 16;
					Screens.getWidgets(screen).add(Button.builder(label, b -> client.setScreenAndShow(new SkinSetScreen(screen)))
							.bounds(6, 6, buttonWidth, 20).build());
				}
			}
		});
	}

	/**
	 * Puts a square icon button at the start of the row of small square buttons under the title screen's main buttons
	 * (language, accessibility...), keeping the row centred. False when the screen has no such row.
	 */
	private static boolean addToSquareRow(net.minecraft.client.Minecraft client, Screen screen) {
		var widgets = Screens.getWidgets(screen);
		java.util.Map<Integer, java.util.List<net.minecraft.client.gui.components.AbstractWidget>> rows = new java.util.HashMap<>();
		for (var w : widgets) {
			if (w instanceof Button && w.getWidth() == 20 && w.getHeight() == 20) {
				rows.computeIfAbsent(w.getY(), y -> new java.util.ArrayList<>()).add(w);
			}
		}
		java.util.List<net.minecraft.client.gui.components.AbstractWidget> row = null;
		for (var r : rows.values()) {
			if (r.size() >= 3 && (row == null || r.size() > row.size())) {
				row = r;
			}
		}
		if (row == null) {
			return false;
		}
		row.sort(java.util.Comparator.comparingInt(net.minecraft.client.gui.components.AbstractWidget::getX));
		int step = row.get(1).getX() - row.get(0).getX();
		if (step < 20 || step > 40) {
			step = 24;
		}
		int half = step / 2;
		int x = row.get(0).getX() - half; // the new button comes first; the others make room, the row stays centred
		for (var w : row) {
			w.setX(w.getX() + half);
		}
		widgets.add(new SkinsButton(x, row.get(0).getY(), 20, Component.translatable("skinset.open"),
				b -> client.setScreenAndShow(new SkinSetScreen(screen))));
		return true;
	}

	/**
	 * The vanilla "Skin Customization..." button in Options now opens SkinSet's settings, where the outer layers,
	 * main hand and everything else about the look live. Same place, same size, same vanilla look.
	 */
	private static void replaceSkinCustomisation(net.minecraft.client.Minecraft client, Screen screen) {
		var widgets = Screens.getWidgets(screen);
		for (int i = 0; i < widgets.size(); i++) {
			var w = widgets.get(i);
			if (w instanceof Replacement) {
				return; // a resize runs this again over the same buttons: ours is already there and follows the real one
			}
			if (w.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
					&& "options.skinCustomisation".equals(t.getKey())) {
				widgets.set(i, new Replacement(w, b -> client.setScreenAndShow(new AppearanceScreen(screen))));
				return;
			}
		}
	}

	/**
	 * Stands in for the vanilla button. The screen goes on laying out the real one (it is no longer on the screen but
	 * the layout still owns it), so every frame this one takes its place and size.
	 */
	private static final class Replacement extends Button.Plain {
		private final net.minecraft.client.gui.components.AbstractWidget original;

		Replacement(net.minecraft.client.gui.components.AbstractWidget original, OnPress onPress) {
			super(original.getX(), original.getY(), original.getWidth(), original.getHeight(), original.getMessage(), onPress, DEFAULT_NARRATION);
			this.original = original;
		}

		@Override
		protected void extractContents(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
			// Takes the real button place for the next frame (and so for clicks): a frame behind, which nobody sees.
			setRectangle(original.getWidth(), original.getHeight(), original.getX(), original.getY());
			super.extractContents(graphics, mouseX, mouseY, partialTick);
		}
	}

	private static void bind(String name, int key, Supplier<Screen> screen) {
		KeyMapping mapping = KeyMappingHelper.registerKeyMapping(new KeyMapping(name, key, KeyMapping.Category.MISC));
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (mapping.consumeClick()) {
				if (client.gui.screen() == null && client.player != null) {
					client.setScreenAndShow(screen.get());
				}
			}
		});
	}
}
