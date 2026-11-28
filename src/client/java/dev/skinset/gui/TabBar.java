package dev.skinset.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Flat tabs in the top bar, after the SkinSet word mark. Each tab is its own screen; clicking one swaps screens. */
final class TabBar {
	enum Tab {
		SKINS("skinset.tab.skins", Icon.LOOKS),
		CAPES("skinset.tab.capes", Icon.CAPE),
		APPEARANCE("skinset.tab.appearance", Icon.OUTFIT),
		SETTINGS("skinset.tab.settings", Icon.OPTIONS);

		final String key;
		final Icon icon;

		Tab(String key, Icon icon) {
			this.key = key;
			this.icon = icon;
		}
	}

	/** The two ways to add a skin: import (anything you point at, launchers included) and the catalog. */
	enum AddTab {
		IMPORT("skinset.add.tab.import"),
		CATALOG("skinset.add.tab.catalog");

		final String key;

		AddTab(String key) {
			this.key = key;
		}
	}

	private record Entry(Component label, boolean selected, Icon icon, Supplier<Screen> open) {
	}

	private TabBar() {
	}

	/**
	 * The main tabs (looks, capes, appearance, settings). Returns the x right of the last tab. {@code search}: the screen
	 * puts a search box right of the tabs, so the tabs leave it room.
	 */
	static int add(Screen screen, Screen parent, Tab current, boolean search, Consumer<AbstractWidget> addWidget) {
		return strip(screen, search, List.of(Tab.values()).stream().map(t -> new Entry(Component.translatable(t.key), t == current, t.icon, () -> switch (t) {
			case SKINS -> new SkinSetScreen(parent);
			case CAPES -> new CapesScreen(parent);
			case APPEARANCE -> new AppearanceScreen(parent);
			case SETTINGS -> new SettingsScreen(parent);
		})).toList(), addWidget);
	}

	/** The add-a-skin tabs (import, catalog). Returns the x right of the last tab. */
	static int addSkinTabs(Screen screen, Screen parent, AddSkinScreen.Importer importer, AddTab current, boolean search, Consumer<AbstractWidget> addWidget) {
		return strip(screen, search, List.of(AddTab.values()).stream().map(t -> new Entry(Component.translatable(t.key), t == current, null, () -> switch (t) {
			case IMPORT -> new AddSkinScreen(parent, importer);
			case CATALOG -> new CatalogScreen(parent, importer);
		})).toList(), addWidget);
	}

	/**
	 * When the word mark, the tabs and the search box do not fit in the top bar (a narrow window, a big interface scale):
	 * the tabs show only their icons (the name under the mouse), then the word mark goes, then the tabs give up width.
	 */
	private static int strip(Screen screen, boolean search, List<Entry> entries, Consumer<AbstractWidget> addWidget) {
		var font = Minecraft.getInstance().font;
		int right = screen.width - Chrome.PAD - (search ? Chrome.SEARCH_MIN + 12 : 0);
		List<Ui.FlatButton> buttons = new java.util.ArrayList<>();
		for (Entry e : entries) {
			Ui.FlatButton b = Ui.button(e.label(), Ui.Style.TAB, btn -> {
				if (!e.selected()) {
					Minecraft.getInstance().setScreenAndShow(e.open().get());
				}
			});
			b.setSelected(e.selected());
			b.setLead(e.icon(), font); // also sets the width
			buttons.add(b);
		}
		int x = Chrome.titleEnd(font);
		if (x + width(buttons) > right && entries.stream().allMatch(e -> e.icon() != null)) {
			buttons.forEach(Ui.FlatButton::leadOnly);
		}
		boolean hideTitle = x + width(buttons) > right;
		Chrome.hideTitle(screen, hideTitle);
		if (hideTitle) {
			x = Chrome.PAD;
		}
		if (x + width(buttons) > right) {
			int each = Math.max(24, (right - x - 2 * (buttons.size() - 1)) / Math.max(1, buttons.size()));
			for (Ui.FlatButton b : buttons) {
				if (b.getWidth() > each) {
					b.setWidth(each); // the label is cut short; its whole name is under the mouse
					b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(b.getMessage()));
				}
			}
		}
		for (Ui.FlatButton b : buttons) {
			b.setPosition(x, (Chrome.HEADER - 20) / 2);
			addWidget.accept(b);
			x += b.getWidth() + 2;
		}
		return x;
	}

	private static int width(List<Ui.FlatButton> buttons) {
		int w = 0;
		for (Ui.FlatButton b : buttons) {
			w += b.getWidth() + 2;
		}
		return Math.max(0, w - 2);
	}
}
