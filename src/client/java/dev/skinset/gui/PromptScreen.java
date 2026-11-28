package dev.skinset.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/** A small dialog asking for one line of text (a folder name). OK or Enter confirms, Cancel or Esc goes back. */
final class PromptScreen extends Screen {
	private final Screen parent;
	private final Component prompt;
	private final String initial;
	private final Consumer<String> onOk;
	private Ui.FlatEditBox box;
	private Button ok;

	PromptScreen(Screen parent, Component title, Component prompt, String initial, Consumer<String> onOk) {
		super(title);
		this.parent = parent;
		this.prompt = prompt;
		this.initial = initial;
		this.onOk = onOk;
	}

	@Override
	protected void init() {
		int w = Math.min(240, width - 40);
		int x = (width - w) / 2;
		int y = height / 2 - 30;
		String typed = box == null ? initial : box.getValue(); // a resize builds the box again: what was typed stays
		box = addRenderableWidget(new Ui.FlatEditBox(font, x, y + 14, w, 18, prompt));
		box.setMaxLength(32);
		box.setValue(typed);
		box.setResponder(s -> ok.active = !s.isBlank());
		setInitialFocus(box);
		int half = (w - 4) / 2;
		ok = Chrome.button("gui.ok", Ui.Style.PRIMARY, b -> confirm(), this::addRenderableWidget);
		ok.setRectangle(half, 20, x, y + 40);
		Button cancel = Chrome.button("gui.cancel", b -> onClose(), this::addRenderableWidget);
		cancel.setRectangle(w - half - 4, 20, x + half + 4, y + 40);
		ok.active = !box.getValue().isBlank();
	}

	private void confirm() {
		String value = box.getValue().trim();
		if (value.isEmpty()) {
			return;
		}
		minecraft.setScreenAndShow(parent);
		onOk.accept(value);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN
				|| event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER) {
			confirm();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		int w = Math.min(240, width - 40);
		Ui.text(g, font, prompt, (width - w) / 2, height / 2 - 30, w, Ui.accent());
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}
}
