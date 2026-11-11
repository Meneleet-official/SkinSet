package dev.skinset.neoforge.mixin;

import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/** What a screen keeps its widgets in: the NeoForge build needs it to add to and replace buttons, as Fabric's Screens does. */
@Mixin(Screen.class)
public interface ScreenAccess {
	@Accessor("children")
	List<GuiEventListener> skinset$children();

	@Accessor("renderables")
	List<Renderable> skinset$renderables();

	@Accessor("narratables")
	List<NarratableEntry> skinset$narratables();

	@Invoker("addRenderableWidget")
	<T extends GuiEventListener & Renderable & NarratableEntry> T skinset$addRenderableWidget(T widget);
}
