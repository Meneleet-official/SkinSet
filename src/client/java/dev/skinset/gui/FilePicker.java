package dev.skinset.gui;

import dev.skinset.core.Log;
import dev.skinset.core.Net;
import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinPacks;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;
import org.lwjgl.sdl.SDLDialog;
import org.lwjgl.sdl.SDL_DialogFileCallback;
import org.lwjgl.sdl.SDL_DialogFileFilter;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The system "open file" and "save file" windows, through SDL (the game's own windowing layer, so it needs nothing extra).
 * They do not block: the answer comes back on the render thread.
 */
final class FilePicker {
	/**
	 * One native callback for every window, made on first use and never freed: SDL may call it on a thread of its own, so
	 * there is no moment at which it is known to have returned.
	 */
	private static SDL_DialogFileCallback callback;
	/** What waits for each open window, by the number SDL hands back to the callback. */
	private static final Map<Long, Consumer<List<Path>>> waiting = new ConcurrentHashMap<>();
	private static long windows;

	private FilePicker() {
	}

	/** Asks for PNG files (several at once). {@code done} gets the paths, or an empty list. */
	static void pickPngs(Consumer<List<Path>> done) {
		pickOpen("PNG", "png", true, done);
	}

	/**
	 * Asks for files with an extension of {@code pattern} ("zip", or "png;jpg"). {@code done} gets the paths, or an empty
	 * list when cancelled or when the window cannot be shown.
	 */
	static void pickOpen(String filterName, String pattern, boolean many, Consumer<List<Path>> done) {
		long window = Minecraft.getInstance().getWindow().handle();
		show(filterName, pattern, (callback, id, filters) -> SDLDialog.SDL_ShowOpenFileDialog(callback, id, window, filters, (CharSequence) null, many),
				picked -> done.accept(picked == null ? List.of() : picked));
	}

	/**
	 * Asks for a folder. {@code done} gets it, or nothing happens when cancelled or when the window cannot be shown. A folder
	 * picked here is also one that a sandboxed launcher lets the game reach, for this session.
	 */
	static void pickFolder(Consumer<Path> done) {
		long window = Minecraft.getInstance().getWindow().handle();
		// A folder window takes no filters; the ones made for show() are only freed again.
		show("", "*", (callback, id, filters) -> SDLDialog.SDL_ShowOpenFolderDialog(callback, id, window, (CharSequence) null, false), picked -> {
			if (picked != null && !picked.isEmpty()) {
				done.accept(picked.get(0));
			}
		});
	}

	/**
	 * Asks where to save a file, offering {@code defaultName}. {@code done} gets the path, with the extension added when it
	 * is missing, or null when cancelled. When the window cannot be shown, the path is a new file in the "backups" folder
	 * next to the skin packs, and that folder is opened.
	 */
	static void pickSave(String defaultName, String filterName, String pattern, Consumer<Path> done) {
		long window = Minecraft.getInstance().getWindow().handle();
		String extension = pattern.split(";")[0];
		ByteBuffer start = MemoryUtil.memUTF8(Path.of(System.getProperty("user.home", "."), defaultName).toString());
		show(filterName, pattern, (callback, id, filters) -> SDLDialog.SDL_ShowSaveFileDialog(callback, id, window, filters, start), picked -> {
			MemoryUtil.memFree(start);
			if (picked == null) {
				done.accept(fallback(withExtension(defaultName, extension)));
			} else if (picked.isEmpty()) {
				done.accept(null);
			} else {
				Path chosen = picked.get(0);
				String name = chosen.getFileName().toString();
				String full = withExtension(name, extension);
				// The window asked about replacing the name as typed, not the one with the extension added.
				done.accept(full.equals(name) ? chosen : unused(chosen.resolveSibling(full)));
			}
		});
	}

	private interface Dialog {
		void open(SDL_DialogFileCallback callback, long id, SDL_DialogFileFilter.Buffer filters);
	}

	/** Shows a window; {@code done} gets the picked paths (empty: cancelled), or null when the window failed. */
	private static void show(String filterName, String pattern, Dialog dialog, Consumer<List<Path>> done) {
		ByteBuffer name = MemoryUtil.memUTF8(filterName);
		ByteBuffer extensions = MemoryUtil.memUTF8(pattern);
		SDL_DialogFileFilter.Buffer filters = SDL_DialogFileFilter.calloc(1);
		filters.name(name).pattern(extensions);
		long id = ++windows;
		Consumer<List<Path>> finish = picked -> {
			filters.free();
			MemoryUtil.memFree(name);
			MemoryUtil.memFree(extensions);
			done.accept(picked);
		};
		waiting.put(id, finish);
		try {
			if (callback == null) {
				callback = SDL_DialogFileCallback.create((userdata, fileList, filter) -> answer(userdata, fileList));
			}
			dialog.open(callback, id, filters);
		} catch (RuntimeException | LinkageError e) {
			Log.LOG.warn("Could not show the file window", e);
			if (waiting.remove(id) != null) {
				finish.accept(null);
			}
		}
	}

	/** SDL's answer, on whichever thread it comes. */
	private static void answer(long id, long fileList) {
		List<Path> picked = null; // no list at all means an error
		if (fileList != 0) {
			try {
				List<Path> found = new ArrayList<>();
				for (long i = 0;; i++) {
					long entry = MemoryUtil.memGetAddress(fileList + i * Long.BYTES);
					if (entry == 0) {
						break;
					}
					found.add(Path.of(MemoryUtil.memUTF8(entry)));
				}
				picked = found;
			} catch (RuntimeException e) {
				Log.LOG.warn("Could not read the picked file names", e);
			}
		}
		Consumer<List<Path>> finish = waiting.remove(id);
		if (finish != null) {
			List<Path> result = picked;
			Minecraft mc = Minecraft.getInstance();
			// By way of another thread, so that an answer given at once is not handled inside the call that asked.
			Net.IO.execute(() -> mc.execute(() -> finish.accept(result)));
		}
	}

	private static String withExtension(String name, String extension) {
		return name.toLowerCase(Locale.ROOT).endsWith("." + extension.toLowerCase(Locale.ROOT)) ? name : name + "." + extension;
	}

	/** {@code file}, or "name (2).ext" and so on when it is taken. */
	private static Path unused(Path file) {
		String name = file.getFileName().toString();
		int dot = name.lastIndexOf('.');
		String stem = dot < 0 ? name : name.substring(0, dot);
		String end = dot < 0 ? "" : name.substring(dot);
		Path out = file;
		for (int n = 2; Files.exists(out); n++) {
			out = file.resolveSibling(stem + " (" + n + ")" + end);
		}
		return out;
	}

	private static Path fallback(String name) {
		Path folder = SkinPacks.folder(PresetStore.get()).resolveSibling("backups");
		try {
			Files.createDirectories(folder);
			String dir = folder.toString();
			String[] command = switch (Util.getPlatform()) {
				case WINDOWS -> new String[] { "explorer", dir };
				case OSX -> new String[] { "open", dir };
				default -> new String[] { "xdg-open", dir };
			};
			new ProcessBuilder(command).start();
		} catch (IOException | RuntimeException e) {
			Log.LOG.warn("Could not open the backups folder", e);
		}
		return unused(folder.resolve(name));
	}
}
