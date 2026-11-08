package dev.skinset.gui;

import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLDialog;
import org.lwjgl.sdl.SDL_DialogFileCallback;
import org.lwjgl.sdl.SDL_DialogFileFilter;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The system "open files" window, through SDL (the game's own windowing layer, so it needs nothing extra). It does not
 * block: the answer comes back on the render thread, as the picked paths (empty when cancelled).
 */
final class FilePicker {
	private FilePicker() {
	}

	/** Asks for PNG files (several at once). {@code done} gets the paths, or an empty list. */
	static void pickPngs(Consumer<List<Path>> done) {
		Minecraft mc = Minecraft.getInstance();
		ByteBuffer name = MemoryUtil.memUTF8("PNG");
		ByteBuffer pattern = MemoryUtil.memUTF8("png");
		SDL_DialogFileFilter.Buffer filters = SDL_DialogFileFilter.calloc(1);
		filters.name(name).pattern(pattern);
		SDL_DialogFileCallback[] callback = new SDL_DialogFileCallback[1];
		callback[0] = SDL_DialogFileCallback.create((userdata, fileList, filter) -> {
			List<Path> picked = new ArrayList<>();
			if (fileList != 0) {
				for (long i = 0;; i++) {
					long entry = MemoryUtil.memGetAddress(fileList + i * Long.BYTES);
					if (entry == 0) {
						break;
					}
					picked.add(Path.of(MemoryUtil.memUTF8(entry)));
				}
			}
			mc.execute(() -> {
				callback[0].free();
				filters.free();
				MemoryUtil.memFree(name);
				MemoryUtil.memFree(pattern);
				done.accept(picked);
			});
		});
		SDLDialog.SDL_ShowOpenFileDialog(callback[0], 0L, mc.getWindow().handle(), filters, (CharSequence) null, true);
	}
}
