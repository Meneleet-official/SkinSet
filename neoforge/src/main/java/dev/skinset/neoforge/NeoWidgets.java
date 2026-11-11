package dev.skinset.neoforge;

import dev.skinset.neoforge.mixin.ScreenAccess;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;

import java.util.AbstractList;
import java.util.List;

/**
 * A screen's buttons as a list to add to and replace in, the way Fabric's Screens.getWidgets gives them: only the
 * widgets (not other children), in the order the screen keeps them.
 */
final class NeoWidgets extends AbstractList<AbstractWidget> {
	private final Screen screen;

	NeoWidgets(Screen screen) {
		this.screen = screen;
	}

	private ScreenAccess access() {
		return (ScreenAccess) screen;
	}

	private List<AbstractWidget> view() {
		return access().skinset$children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast).toList();
	}

	@Override
	public AbstractWidget get(int index) {
		return view().get(index);
	}

	@Override
	public int size() {
		return view().size();
	}

	@Override
	public void add(int index, AbstractWidget widget) {
		access().skinset$addRenderableWidget(widget);
	}

	@Override
	public AbstractWidget set(int index, AbstractWidget widget) {
		AbstractWidget old = get(index);
		replace(access().skinset$children(), old, widget);
		replace(access().skinset$renderables(), old, widget);
		replace(access().skinset$narratables(), old, widget);
		return old;
	}

	@SuppressWarnings("unchecked")
	private static <T> void replace(List<T> list, Object old, Object replacement) {
		int at = list.indexOf(old);
		if (at >= 0) {
			list.set(at, (T) replacement);
		}
	}

	@Override
	public AbstractWidget remove(int index) {
		AbstractWidget old = get(index);
		access().skinset$children().remove(old);
		access().skinset$renderables().remove(old);
		access().skinset$narratables().remove(old);
		return old;
	}
}
