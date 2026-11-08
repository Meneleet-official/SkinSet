package dev.skinset.gui;

import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinPreset;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Renames a saved skin. */
final class EditSkinScreen extends Screen {
	private final Screen parent;
	private final PresetStore store;
	private final SkinPreset preset;
	private EditBox name;
	private Button save;

	EditSkinScreen(Screen parent, PresetStore store, SkinPreset preset) {
		super(Component.translatable("skinset.edit.title"));
		this.parent = parent;
		this.store = store;
		this.preset = preset;
	}

	@Override
	protected void init() {
		LinearLayout column = LinearLayout.vertical().spacing(6);
		column.addChild(new StringWidget(title, font));
		name = column.addChild(new Ui.FlatEditBox(font, 240, 20, Component.translatable("skinset.edit.name")));
		name.setMaxLength(32);
		name.setValue(preset.name);
		name.setResponder(s -> save.active = !s.isBlank());
		LinearLayout buttons = column.addChild(LinearLayout.horizontal().spacing(4));
		save = buttons.addChild(Ui.builder(Component.translatable("skinset.save"), b -> save()).width(118).build());
		buttons.addChild(Ui.builder(Component.translatable("gui.cancel"), b -> onClose()).width(118).build());

		column.visitWidgets(this::addRenderableWidget);
		column.arrangeElements();
		column.setPosition((width - column.getWidth()) / 2, height / 2 - column.getHeight() / 2);
		setInitialFocus(name);
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}

	private void save() {
		String value = name.getValue().trim();
		if (!value.isEmpty()) {
			preset.name = value;
			store.save();
		}
		onClose();
	}
}
