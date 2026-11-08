package dev.skinset.gui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A drop-down list under a button (existing tags or folders). Each editable row has a rename and a delete mark, and the
 * last row creates a new entry. A screen owns one: it forwards clicks, the wheel and Esc to it first and draws it last.
 */
final class PickList {
	/** {@code value} is handed to the callbacks; {@code editable} rows show the rename and delete marks. */
	record Row(String value, String label, boolean editable) {
	}

	private static final int ROW = 16;
	private static final int MAX_ROWS = 7;
	private static final int MARK = 16;

	private List<Row> rows = List.of();
	private boolean open;
	private boolean multi;
	private int x;
	private int y;
	private int w;
	private int visible;
	private int scroll;
	private Predicate<String> chosen = v -> false;
	private Consumer<String> pick = v -> { };
	private Consumer<String> rename = v -> { };
	private Consumer<String> delete = v -> { };
	private Component createLabel = Component.empty();
	private Runnable create = () -> { };

	boolean isOpen() {
		return open;
	}

	void close() {
		open = false;
	}

	/** x, y, width, height of the open list, or null. */
	int[] bounds() {
		return open ? new int[] { x, y, w, visible * ROW + 4 } : null;
	}

	/** Opens the list under a button (or above it when there is no room). A multi list stays open after a pick. */
	void open(Screen screen, int bx, int by, int bw, int bh, List<Row> list, boolean multiple, Predicate<String> isChosen,
			Consumer<String> onPick, Consumer<String> onRename, Consumer<String> onDelete, Component newLabel, Runnable onCreate) {
		rows = list;
		multi = multiple;
		chosen = isChosen;
		pick = onPick;
		rename = onRename;
		delete = onDelete;
		createLabel = newLabel;
		create = onCreate;
		visible = Math.min(MAX_ROWS, list.size() + 1);
		scroll = 0;
		w = bw;
		x = Math.max(4, Math.min(bx, screen.width - w - 4));
		int h = visible * ROW + 4;
		y = by + bh + h > screen.height - 4 ? Math.max(4, by - h) : by + bh;
		open = true;
	}

	private int total() {
		return rows.size() + 1;
	}

	private boolean inside(double mx, double my) {
		return mx >= x && mx < x + w && my >= y && my < y + visible * ROW + 4;
	}

	private int entryAt(double my) {
		int i = (int) ((my - y - 2) / ROW) + scroll;
		return i >= 0 && i < total() && i < scroll + visible ? i : -1;
	}

	void render(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY) {
		if (!open) {
			return;
		}
		g.nextStratum();
		int h = visible * ROW + 4;
		Ui.popup(g, x, y, w, h);
		int hover = inside(mouseX, mouseY) ? entryAt(mouseY) : -1;
		for (int n = 0; n < visible; n++) {
			int i = scroll + n;
			int top = y + 2 + n * ROW;
			boolean on = i == hover;
			Ui.popupRow(g, x + 2, top, w - 4, ROW, on, i < rows.size() && chosen.test(rows.get(i).value()));
			if (i == rows.size()) {
				Ui.text(g, font, createLabel, x + 9, top + (ROW - 8) / 2, w - 14, on ? Ui.TEXT : Ui.accent());
				continue;
			}
			Row row = rows.get(i);
			boolean isChosen = chosen.test(row.value());
			int right = x + w - 4 - (row.editable() ? 2 * MARK : 0);
			String label = (multi && isChosen ? "✔ " : "") + row.label();
			Ui.text(g, font, Component.literal(label), x + 9, top + (ROW - 8) / 2, right - x - 12,
					isChosen ? Ui.accent() : on ? Ui.TEXT : Ui.MUTED);
			if (row.editable()) {
				boolean overRename = on && mouseX >= x + w - 2 * MARK - 2 && mouseX < x + w - MARK - 2;
				boolean overDelete = on && mouseX >= x + w - MARK - 2;
				g.centeredText(font, "✎", x + w - 2 * MARK + 4, top + (ROW - 8) / 2, overRename ? Ui.TEXT : Ui.DIM);
				g.centeredText(font, "✕", x + w - MARK + 4, top + (ROW - 8) / 2, overDelete ? Ui.RED : Ui.DIM);
			}
		}
		if (total() > visible) {
			int track = h - 4;
			int thumb = Math.max(10, track * visible / total());
			int ty = y + 2 + (track - thumb) * scroll / Math.max(1, total() - visible);
			g.fill(x + w - 3, ty, x + w - 1, ty + thumb, 0xFFC0C0C0);
		}
	}

	/** A click closes the list; on a row it also does what the row says. Returns true when the list used the click. */
	boolean mouseClicked(MouseButtonEvent event) {
		if (!open) {
			return false;
		}
		if (!inside(event.x(), event.y()) || event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			close();
			return true;
		}
		int i = entryAt(event.y());
		if (i < 0) {
			return true;
		}
		if (i == rows.size()) {
			close();
			create.run();
			return true;
		}
		Row row = rows.get(i);
		if (row.editable() && event.x() >= x + w - MARK - 2) {
			close();
			delete.accept(row.value());
		} else if (row.editable() && event.x() >= x + w - 2 * MARK - 2) {
			close();
			rename.accept(row.value());
		} else {
			if (!multi) {
				close();
			}
			pick.accept(row.value());
		}
		return true;
	}

	/** The wheel over the list scrolls it; anywhere else it closes the list. Returns true when it was used. */
	boolean wheel(double mx, double my, double amount) {
		if (!open) {
			return false;
		}
		if (!inside(mx, my)) {
			close();
			return false;
		}
		scroll = Math.max(0, Math.min(scroll - (int) Math.signum(amount), total() - visible));
		return true;
	}

	boolean keyPressed(KeyEvent event) {
		if (open && event.key() == InputConstants.KEY_ESCAPE) {
			close();
			return true;
		}
		return false;
	}
}
