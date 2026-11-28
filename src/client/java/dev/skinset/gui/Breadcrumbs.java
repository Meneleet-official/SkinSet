package dev.skinset.gui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The path above the library: "All skins › Anime › Girls". Click a name to go there; while looks or folders are
 * being dragged, the names are drop targets too (the grid asks {@link #pathAt}).
 */
final class Breadcrumbs extends AbstractWidget {
	static final int HEIGHT = 14;
	private static final String SEPARATOR = " › ";

	private final Supplier<Component> root;
	private final Supplier<String> current;
	private final Consumer<String> open;
	/** Where each name was drawn the last time: x, width. Index 0 is the root. */
	private final List<int[]> boxes = new ArrayList<>();
	private boolean dropping;

	/** {@code root} names the top of the path (it changes with the view of the library). */
	Breadcrumbs(Supplier<Component> root, Supplier<String> current, Consumer<String> open) {
		super(0, 0, 10, HEIGHT, Component.empty());
		this.root = root;
		this.current = current;
		this.open = open;
	}

	/** Names of the path: the root first, then each folder name. */
	private List<String> names() {
		List<String> out = new ArrayList<>();
		out.add(root.get().getString());
		String path = current.get();
		if (path != null) {
			for (String part : path.split("/")) {
				out.add(part);
			}
		}
		return out;
	}

	/** The folder path a name stands for; null for the root. */
	private String pathOf(int index) {
		String path = current.get();
		if (index <= 0 || path == null) {
			return null;
		}
		String[] parts = path.split("/");
		return String.join("/", java.util.Arrays.copyOf(parts, index));
	}

	private int indexAt(double mx, double my) {
		if (my < getY() || my >= getY() + getHeight()) {
			return -1;
		}
		for (int i = 0; i < boxes.size(); i++) {
			if (mx >= boxes.get(i)[0] && mx < boxes.get(i)[0] + boxes.get(i)[1]) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * The folder under a point for a drop: a folder path, "" for the root, or null when the point is not on a name
	 * (or is on the folder that is already open, where a drop would change nothing).
	 */
	String pathAt(double mx, double my) {
		int i = indexAt(mx, my);
		if (i < 0 || i == boxes.size() - 1) {
			return null;
		}
		String path = pathOf(i);
		return path == null ? "" : path;
	}

	void setDropping(boolean dropping) {
		this.dropping = dropping;
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		Font font = Minecraft.getInstance().font;
		List<String> names = names();
		// A long path gives up its leading names ("…") so the current folder always shows.
		int first = 0;
		while (first < names.size() - 1 && width(font, names, first) + 22 > getWidth()) {
			first++;
		}
		// The path stands on its own plate with a folder in front, set apart from the sections beside it by a divider.
		int plate = 16 + width(font, names, first) + 6;
		g.fill(getX() - 6, getY() + 3, getX() - 5, getBottom() - 3, Ui.BORDER);
		g.fill(getX(), getY(), Math.min(getRight(), getX() + plate), getBottom(), 0x40000000);
		g.fill(getX(), getBottom() - 1, Math.min(getRight(), getX() + plate), getBottom(), Ui.accent());
		Icon.FOLDER.draw(g, getX() + 5, getY() + (getHeight() - Icon.FOLDER.h) / 2, Ui.accent() | 0xFF000000);
		boxes.clear();
		for (int i = 0; i < first; i++) {
			boxes.add(new int[] { -1000, 0 });
		}
		int x = getX() + 16;
		int hover = indexAt(mouseX, mouseY);
		for (int i = first; i < names.size(); i++) {
			boolean last = i == names.size() - 1;
			String name = i == first && first > 0 && !last ? "…" : names.get(i);
			if (last && font.width(name) > getWidth() - 22) {
				name = font.plainSubstrByWidth(name, Math.max(8, getWidth() - 22 - font.width("…"))) + "…"; // the open folder always shows, cut if need be
			}
			int w = font.width(name);
			boxes.add(new int[] { x - 2, w + 4 });
			boolean target = dropping && !last && hover == i;
			if (target) {
				g.fill(x - 2, getY(), x + w + 2, getBottom(), Ui.selected());
				g.fill(x - 2, getBottom() - 2, x + w + 2, getBottom(), Ui.accent());
			}
			g.text(font, name, x, getY() + (getHeight() - 8) / 2, last ? Ui.TEXT : target || hover == i ? Ui.accent() : Ui.MUTED, false);
			x += w;
			if (!last) {
				g.text(font, SEPARATOR, x, getY() + (getHeight() - 8) / 2, Ui.DIM, false);
				x += font.width(SEPARATOR);
			}
		}
	}

	private static int width(Font font, List<String> names, int first) {
		int w = 0;
		for (int i = first; i < names.size(); i++) {
			w += font.width(i == first && first > 0 && i < names.size() - 1 ? "…" : names.get(i)) + (i < names.size() - 1 ? font.width(SEPARATOR) : 0);
		}
		return w;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return false;
		}
		int i = indexAt(event.x(), event.y());
		if (i < 0 || i == boxes.size() - 1) {
			return false;
		}
		playDownSound(Minecraft.getInstance().getSoundManager());
		open.accept(pathOf(i));
		return true;
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
	}
}
