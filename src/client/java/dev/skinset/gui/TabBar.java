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
		SKINS("skinset.tab.skins"),
		CAPES("skinset.tab.capes"),
		APPEARANCE("skinset.tab.appearance"),
		SETTINGS("skinset.tab.settings");

		final String key;

		Tab(String key) {
			this.key = key;
		}
	}

	/** The three ways to add a skin. */
	enum AddTab {
		IMPORT("skinset.add.tab.import"),
		CATALOG("skinset.add.tab.catalog"),
		APPS("skinset.add.tab.apps");

		final String key;

		AddTab(String key) {
			this.key = key;
		}
	}

	private record Entry(Component label, boolean selected, Supplier<Screen> open) {
	}

	private TabBar() {
	}

	/** The main tabs (looks, capes, appearance, settings). Returns the x right of the last tab. */
	static int add(Screen screen, Screen parent, Tab current, Consumer<AbstractWidget> addWidget) {
		return strip(List.of(Tab.values()).stream().map(t -> new Entry(Component.translatable(t.key), t == current, () -> switch (t) {
			case SKINS -> new SkinSetScreen(parent);
			case CAPES -> new CapesScreen(parent);
			case APPEARANCE -> new AppearanceScreen(parent);
			case SETTINGS -> new SettingsScreen(parent);
		})).toList(), addWidget);
	}

	/** The add-a-skin tabs (import, catalog, apps). Returns the x right of the last tab. */
	static int addSkinTabs(Screen screen, Screen parent, AddSkinScreen.Importer importer, AddTab current, Consumer<AbstractWidget> addWidget) {
		return strip(List.of(AddTab.values()).stream().map(t -> new Entry(Component.translatable(t.key), t == current, () -> switch (t) {
			case IMPORT -> new AddSkinScreen(parent, importer);
			case CATALOG -> new CatalogScreen(parent, importer);
			case APPS -> new ExternalImportScreen(parent, importer);
		})).toList(), addWidget);
	}

	private static int strip(List<Entry> entries, Consumer<AbstractWidget> addWidget) {
		var font = Minecraft.getInstance().font;
		int x = Chrome.titleEnd(font);
		for (Entry e : entries) {
			Ui.FlatButton b = Ui.button(e.label(), Ui.Style.TAB, btn -> {
				if (!e.selected()) {
					Minecraft.getInstance().setScreenAndShow(e.open().get());
				}
			});
			b.setSelected(e.selected());
			b.setWidth(font.width(e.label()) + 16);
			b.setPosition(x, (Chrome.HEADER - 20) / 2);
			addWidget.accept(b);
			x += b.getWidth() + 2;
		}
		return x;
	}
}
