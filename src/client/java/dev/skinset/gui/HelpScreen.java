package dev.skinset.gui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.skinset.client.ScreenHooks;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Every click and key of the library on one page (the "?" button and F1), so the bottom bar needs only a short line.
 * The page is a block in the middle of the window: in groups with headings and striped rows when there is room,
 * tighter and at last in two columns when there is not.
 */
final class HelpScreen extends Screen {
	/** A row; {@code keys} is null for the heading of a group. */
	private record Row(Component keys, Component what) {
	}

	private final Screen parent;
	private final List<Row> rows = new ArrayList<>();

	HelpScreen(Screen parent) {
		super(Component.translatable("skinset.help.title"));
		this.parent = parent;
		heading("mouse");
		row(Component.translatable("skinset.help.key.click"), "select");
		row(Component.translatable("skinset.help.key.double"), "wear");
		row(Component.translatable("skinset.help.key.right"), "edit");
		row(Component.translatable("skinset.help.key.mark"), "mark");
		row(Component.translatable("skinset.help.key.drag"), "drag");
		row(Component.translatable("skinset.help.key.drop"), "drop");
		heading("keys");
		row(Ui.keyName(InputConstants.KEY_F), "favorite");
		row(Ui.keyName(InputConstants.KEY_W), "wheel");
		row(Ui.keyName(InputConstants.KEY_DELETE), "delete");
		row(withCtrl(InputConstants.KEY_V), "paste");
		row(withCtrl(InputConstants.KEY_F), "search");
		row(Ui.keyName(InputConstants.KEY_F5), "reload");
		row(Component.translatable("skinset.help.key.watch"), "watch");
		row(Ui.keyName(InputConstants.KEY_ESCAPE), "escape");
		heading("game");
		row(ScreenHooks.OPEN.getTranslatedKeyMessage(), "open");
		row(ScreenHooks.QUICK.getTranslatedKeyMessage(), "quick");
		row(Component.translatable("skinset.help.key.hold", ScreenHooks.QUICK.getTranslatedKeyMessage()), "hold");
	}

	/** Ctrl and a key, the key named as the game names it. */
	private static Component withCtrl(int key) {
		return Component.literal("Ctrl+").append(Ui.keyName(key));
	}

	private void heading(String group) {
		rows.add(new Row(null, Component.translatable("skinset.help.group." + group)));
	}

	private void row(Component keys, String what) {
		rows.add(new Row(keys, Component.translatable("skinset.help." + what)));
	}

	@Override
	protected void init() {
		Button done = Chrome.button("gui.done", b -> onClose(), this::addRenderableWidget);
		Chrome.footer(this, font, List.of(), List.of(done));
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, 0);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		Ui.centeredText(g, font, title, width / 2, (Chrome.HEADER - 8) / 2, Chrome.WHITE);
		int top = Chrome.contentTop() + 4 + Chrome.PAD;
		int room = Chrome.footerTop(this) - 4 - Chrome.PAD - top;
		// The roomiest way that fits: striped rows under headings, then tighter rows, then no headings, then two columns.
		List<Row> shown = rows;
		int line = 14;
		int columns = 1;
		if (shown.size() * line > room) {
			line = 11;
		}
		if (shown.size() * line > room) {
			shown = rows.stream().filter(r -> r.keys() != null).toList();
		}
		if (shown.size() * line > room) {
			columns = 2;
		}
		int perColumn = (shown.size() + columns - 1) / columns;
		// A block no wider than is good to read, in the middle of the window and of the height that is left.
		int blockW = Math.min(width - 2 * (4 + Chrome.PAD + 4), columns == 1 ? 440 : 760);
		int left = (width - blockW) / 2;
		int columnWidth = (blockW - (columns - 1) * 12) / columns;
		int blockH = perColumn * line;
		top += Math.max(0, Math.min(24, (room - blockH) / 3));
		int keysWidth = 0;
		for (Row r : shown) {
			keysWidth = Math.max(keysWidth, r.keys() == null ? 0 : font.width(r.keys()));
		}
		keysWidth = Math.min(keysWidth, columnWidth * 2 / 5);
		boolean stripes = line >= 14;
		int striped = 0;
		for (int i = 0; i < shown.size(); i++) {
			Row r = shown.get(i);
			int x = left + (i / perColumn) * (columnWidth + 12);
			int y = top + (i % perColumn) * line;
			if (y + 8 > top + room) {
				continue; // a window too small even for two columns: the rest is cut off, never drawn over the bar
			}
			int textY = y + (line - 8) / 2;
			if (r.keys() == null) {
				Ui.text(g, font, r.what(), x + 4, textY + 1, columnWidth - 8, Ui.accent());
				g.fill(x, y + line - 1, x + columnWidth, y + line, Ui.BORDER);
				striped = 0;
				continue;
			}
			if (stripes) {
				g.fill(x, y, x + columnWidth, y + line - 1, striped++ % 2 == 0 ? Ui.ROW : Ui.ROW_ALT);
			}
			int whatWidth = columnWidth - keysWidth - 20;
			Ui.text(g, font, r.keys(), x + 6, textY, keysWidth, Ui.TEXT);
			Ui.text(g, font, r.what(), x + keysWidth + 16, textY, whatWidth, Ui.MUTED);
			boolean cut = font.width(r.what()) > whatWidth || font.width(r.keys()) > keysWidth;
			if (cut && mouseX >= x && mouseX < x + columnWidth && mouseY >= y && mouseY < y + line) {
				// A row that did not fit shows in full under the mouse.
				g.setTooltipForNextFrame(font, font.split(Component.empty().append(r.keys()).append(": ").append(r.what()), 220), mouseX, mouseY);
			}
		}
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}
}
