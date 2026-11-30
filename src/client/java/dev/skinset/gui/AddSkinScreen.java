package dev.skinset.gui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinSources;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Add a skin: one screen for everything you can point at. One field takes a nickname, UUID, https link, file path or
 * folder path (Enter or Import); "My skin" and "Explorer..." sit under it; the apps SkinSet knows (Minecraft Launcher,
 * Prism, SkinShuffle) are one click each below; PNG files can be dropped anywhere and Ctrl+V pastes into the field.
 * The second tab is the catalog. One skin goes straight into the library (rename it later in the editor); a list (a
 * folder, an app, several files, a player's history) is shown on the review screen first to pick from.
 * Nothing is fetched or scanned before the player asks, and nothing is put on the Minecraft account here.
 */
final class AddSkinScreen extends Screen {
	/** Receives a fetched skin on the render thread; throws with a translation key if it cannot be kept. */
	@FunctionalInterface
	interface Importer {
		void accept(SkinSources.Fetched fetched) throws SkinException;
	}

	/** The apps SkinSet knows where to look in, with their labels. The Modrinth App waits until its storage is checked. */
	private static final String[][] SOURCES = { { "launcher", "skinset.apps.launcher" }, { "prism", "skinset.apps.prism" },
			{ "skinshuffle", "skinset.apps.skinshuffle" } };

	private final Screen parent;
	private final Importer importer;
	private EditBox input;
	private Button importButton;
	private final List<Button> sources = new ArrayList<>();
	private StringWidget status;
	private boolean busy;
	private List<FormattedCharSequence> hint = List.of();
	private int hintY;
	/** The how-to was cut to one line (a low window): the whole of it shows under the mouse. */
	private boolean hintCut;
	private int appsY;
	private int fieldW;
	/** The widgets that scroll (everything between the tabs and the bottom bar) and where each stands with no scroll. */
	private final List<AbstractWidget> scrolling = new ArrayList<>();
	private final List<Integer> baseY = new ArrayList<>();
	/** How far the content is taller than the room it has (a low window at a big scale); 0 when it all fits. */
	private int overflow;
	private double scroll;
	private double scrollTarget;
	private long scrollAt;

	AddSkinScreen(Screen parent, Importer importer) {
		super(Component.translatable("skinset.add.title"));
		this.parent = parent;
		this.importer = importer;
	}

	/** Only the library adds several skins and asks once about Crafty.gg; the editor's "change skin" takes one as it is. */
	private boolean reviews() {
		return parent instanceof SkinSetScreen;
	}

	@Override
	protected void init() {
		scrolling.clear();
		baseY.clear();
		TabBar.addSkinTabs(this, parent, importer, TabBar.AddTab.IMPORT, false, this::addRenderableWidget);
		Button cancel = Chrome.button("gui.cancel", b -> onClose(), this::addRenderableWidget);
		Chrome.footer(this, font, List.of(), List.of(cancel));

		fieldW = Math.min(420, width - 4 * Chrome.PAD);
		int left = (width - fieldW) / 2;
		hint = font.split(Component.translatable("skinset.add.hint"), fieldW);
		int importW = Math.max(70, Chrome.buttonWidth(font, Component.translatable("skinset.import")));

		// The apps, in as many centred rows as the width needs.
		sources.clear();
		List<List<Button>> rows = new ArrayList<>();
		int rowW = 0;
		for (String[] src : SOURCES) {
			String id = src[0];
			Button b = Ui.builder(Component.translatable(src[1]), btn -> scanApp(id)).bounds(0, 0, 0, 20).build();
			b.setWidth(Math.min(fieldW, Chrome.buttonWidth(font, b.getMessage())));
			if (rows.isEmpty() || rowW + 4 + b.getWidth() > fieldW) {
				rows.add(new ArrayList<>());
				rowW = -4;
			}
			rows.get(rows.size() - 1).add(b);
			rowW += 4 + b.getWidth();
			sources.add(b);
		}

		// hint, field + Import, My skin | Explorer, status, "From apps" and its buttons: centred in the panel.
		int top = Chrome.contentTop();
		int room = Chrome.footerTop(this) - top - 2 * Chrome.PAD;
		int statusGap = 10;
		int height = hint.size() * 9 + 6 + 20 + 4 + 20 + 4 + 9 + statusGap + 9 + 3 + rows.size() * 24 - 4;
		// A low window (a big interface scale): the how-to gets one line (all of it under the mouse), then the gaps shrink.
		hintCut = height > room && hint.size() > 1;
		if (hintCut) {
			String full = Component.translatable("skinset.add.hint").getString();
			hint = List.of(Component.literal(Ui.ellipsize(font, full, fieldW)).getVisualOrderText());
			height = hint.size() * 9 + 6 + 20 + 4 + 20 + 4 + 9 + statusGap + 9 + 3 + rows.size() * 24 - 4;
		}
		if (height > room) {
			statusGap = 2;
			height -= 8;
		}
		int y = Math.max(top + Chrome.PAD, top + (Chrome.footerTop(this) - top - height) / 2);
		hintY = y;
		y += hint.size() * 9 + 6;

		String old = input == null ? "" : input.getValue();
		input = new Ui.FlatEditBox(font, fieldW - importW - 4, 20, Component.translatable("skinset.add.title"));
		input.setPosition(left, y);
		scrolled(input); // after setPosition: scrolled() remembers where the widget stands
		input.setMaxLength(512);
		input.setValue(old);
		importButton = Ui.button(Component.translatable("skinset.import"), Ui.Style.PRIMARY, b -> submit());
		importButton.setRectangle(importW, 20, left + fieldW - importW, y);
		scrolled(importButton);
		y += 24;

		int half = (fieldW - 4) / 2;
		scrolled(Ui.builder(Component.translatable("skinset.add.mine"), b -> {
			input.setValue(minecraft.getUser().getName());
			importOne();
		}).bounds(left, y, half, 20).build());
		scrolled(Ui.builder(Component.translatable("skinset.add.browse"), b -> openExplorer())
				.bounds(left + fieldW - half, y, half, 20).build());
		y += 24;

		Component oldStatus = status == null ? Component.empty() : status.getMessage(); // a resize must not wipe "Loading"
		// Centred like the hint above and the apps below (the vanilla widget only draws from the left edge).
		status = scrolled(new StringWidget(left, y, fieldW, 9, oldStatus, font) {
			@Override
			public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
				Ui.centeredText(g, AddSkinScreen.this.font, getMessage(), AddSkinScreen.this.width / 2, getY(), 0xFFFFFFFF); // not getWidth(): StringWidget reports the text's own width
			}
		});
		y += 9 + statusGap;

		appsY = y;
		y += 9 + 3;
		for (List<Button> row : rows) {
			int w = row.stream().mapToInt(Button::getWidth).sum() + 4 * (row.size() - 1);
			int x = (width - w) / 2;
			for (Button b : row) {
				b.setPosition(x, y);
				scrolled(b);
				x += b.getWidth() + 4;
			}
			y += 24;
		}
		// What does not fit scrolls (the same easing as the card grids); a window that holds it all stays as it was.
		overflow = Math.max(0, y - 4 - (Chrome.footerTop(this) - Chrome.PAD));
		scrollTarget = Math.min(scrollTarget, overflow);
		scroll = Math.min(scroll, overflow);
		placeScrolled();
		refresh();
		setInitialFocus(input);
	}

	/** Adds a widget that scrolls with the content; it is drawn by this screen, inside the content area only. */
	private <T extends AbstractWidget> T scrolled(T widget) {
		scrolling.add(widget);
		baseY.add(widget.getY());
		return addWidget(widget);
	}

	private void placeScrolled() {
		for (int i = 0; i < scrolling.size(); i++) {
			scrolling.get(i).setY(baseY.get(i) - (int) Math.round(scroll));
		}
	}

	/** Keeps a focused widget inside the content area. */
	@Override
	public void setFocused(GuiEventListener focused) {
		super.setFocused(focused);
		int at = focused instanceof AbstractWidget w ? scrolling.indexOf(w) : -1;
		if (at >= 0 && overflow > 0) {
			int top = Chrome.contentTop() + Chrome.PAD;
			int bottom = Chrome.footerTop(this) - Chrome.PAD;
			int y = baseY.get(at);
			int h = scrolling.get(at).getHeight();
			if (y - scrollTarget < top) {
				scrollTarget = y - top;
			} else if (y + h - scrollTarget > bottom) {
				scrollTarget = y + h - bottom;
			}
			scrollTarget = Math.max(0, Math.min(scrollTarget, overflow));
		}
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		if (overflow > 0 && y >= Chrome.contentTop() && y < Chrome.footerTop(this)) {
			scrollTarget = Math.max(0, Math.min(scrollTarget - scrollY * 24, overflow));
			return true;
		}
		return super.mouseScrolled(x, y, scrollX, scrollY);
	}

	private void refresh() {
		importButton.active = !busy && !input.getValue().isBlank();
		for (Button b : sources) {
			b.active = !busy;
		}
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, 0);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		refresh();
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		long now = System.nanoTime();
		double dt = scrollAt == 0 ? 0 : Math.min(0.1, (now - scrollAt) / 1e9);
		scrollAt = now;
		if (scroll != scrollTarget) {
			scroll += (scrollTarget - scroll) * (1 - Math.exp(-dt * 14));
			if (Math.abs(scrollTarget - scroll) < 0.4) {
				scroll = scrollTarget;
			}
			placeScrolled();
		}
		int shift = (int) Math.round(scroll);
		int clipTop = Chrome.contentTop();
		int clipBottom = Chrome.footerTop(this);
		g.enableScissor(0, clipTop, width, clipBottom);
		for (AbstractWidget w : scrolling) {
			w.extractRenderState(g, mouseX, mouseY, partialTick);
		}
		int y = hintY - shift;
		for (FormattedCharSequence line : hint) {
			Ui.centeredText(g, font, line, width / 2, y, Chrome.MUTED);
			y += 9;
		}
		if (hintCut && mouseX >= (width - fieldW) / 2 && mouseX < (width + fieldW) / 2 && mouseY >= hintY - shift && mouseY < hintY - shift + 9 && mouseY >= clipTop && mouseY < clipBottom) {
			g.setTooltipForNextFrame(font, font.split(Component.translatable("skinset.add.hint"), 260), mouseX, mouseY);
		}
		Ui.centeredText(g, font, Component.translatable("skinset.add.tab.apps"), width / 2, appsY - shift, Chrome.MUTED);
		g.disableScissor();
		if (overflow > 0) {
			int track = clipBottom - clipTop;
			int thumb = Math.max(20, track * track / (track + overflow));
			int ty = clipTop + (int) ((track - thumb) * scroll / overflow);
			int bx = width - Chrome.PAD / 2 - CardGrid.BAR;
			g.fill(bx, clipTop, bx + CardGrid.BAR, clipBottom, 0x66000000);
			g.fill(bx, ty, bx + CardGrid.BAR, ty + thumb, 0xFFC0C0C0);
		}
		// Dropping works on the whole window: said once, at the left of the bottom bar.
		Ui.text(g, font, Component.translatable("skinset.catalog.drop"), Chrome.PAD, Chrome.footerTop(this) + (Chrome.FOOTER - 8) / 2,
				width - 3 * Chrome.PAD - 80, Ui.DIM);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if ((event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)
				&& (getFocused() == input || getFocused() == null) && !input.getValue().isBlank()) {
			submit(); // Enter is enough, the Import button is only for the mouse
			return true;
		}
		if (event.isPaste() && getFocused() != input) { // Ctrl+V anywhere on the screen fills the field
			input.setValue(minecraft.keyboardHandler.getClipboard().trim());
			setFocused(input);
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}

	@Override
	public void onFilesDrop(List<Path> files) {
		if (busy || files.isEmpty()) {
			return;
		}
		boolean pack = files.stream().anyMatch(f -> f.getFileName() != null && f.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip"));
		if (pack && parent instanceof SkinSetScreen library) {
			// Skin packs are the library's business: it imports them (and any PNGs with them) as when dropped there.
			minecraft.setScreenAndShow(library);
			library.onFilesDrop(files);
		} else if (files.size() == 1) {
			input.setValue(files.get(0).toString());
			importOne(); // a file or a folder: no Crafty question, it is no player name
		} else {
			load(files);
		}
	}

	/** The system file dialog, several PNGs at once (it does not block the game). */
	private void openExplorer() {
		if (busy) {
			return;
		}
		busy = true;
		status.setMessage(Component.translatable("skinset.add.explorer_open"));
		try {
			FilePicker.pickPngs(files -> {
				busy = false;
				status.setMessage(Component.empty());
				if (files.size() == 1) {
					input.setValue(files.get(0).toString());
					importOne();
				} else if (!files.isEmpty()) {
					load(files);
				}
			});
		} catch (Throwable t) {
			busy = false;
			fail("skinset.error.io");
		}
	}

	/** Reads several picture files off-thread (each a regular file up to 1 MB, checked by SkinSources). */
	private void load(List<Path> files) {
		work(Component.translatable("skinset.add.loading"), () -> {
			List<SkinSources.Fetched> out = new ArrayList<>();
			for (Path file : files) {
				try {
					out.add(SkinSources.fromFile(file));
				} catch (SkinException ignored) {
					// Not a usable file: skipped.
				}
			}
			if (out.isEmpty()) {
				throw new SkinException("skinset.error.not_png");
			}
			return new AppSkins.Found(out, Set.of());
		}, null);
	}

	/** One of the apps: looked through only now, on this click. */
	private void scanApp(String app) {
		work(Component.translatable("skinset.apps.searching"), () -> AppSkins.scanApp(app), "apps");
	}

	private void submit() {
		String text = input.getValue().trim();
		if (busy || !reviews() || !isPlayer(text)) {
			importOne();
			return;
		}
		dev.skinset.core.Settings s = dev.skinset.core.Settings.get();
		if (s.craftyAsked) {
			lookUpOrImport(s, text);
			return;
		}
		// Once: looking a nickname up tells Crafty.gg whom the player is searching for.
		minecraft.setScreenAndShow(new net.minecraft.client.gui.screens.ConfirmScreen(yes -> {
			s.craftyAsked = true;
			s.craftyHistory = yes;
			s.save();
			minecraft.setScreenAndShow(this);
			lookUpOrImport(s, text);
		}, Component.translatable("skinset.crafty_consent.title"), Component.translatable("skinset.crafty_consent.text")));
	}

	private void lookUpOrImport(dev.skinset.core.Settings s, String player) {
		if (s.craftyHistory) {
			lookup(player);
		} else {
			importOne();
		}
	}

	/** Exactly what the field names: a link, a file, a folder of skins, or the skin a player wears now. */
	private void importOne() {
		String text = input.getValue().trim();
		if (busy || text.isEmpty()) {
			return;
		}
		work(Component.translatable("skinset.add.loading"), () -> {
			Path folder = folderOf(text);
			if (folder != null) {
				return AppSkins.scanFolder(folder);
			}
			return new AppSkins.Found(List.of(SkinSources.fetch(text)), Set.of());
		}, "folder");
	}

	/** The folder the text names, or null: links, UUIDs and names are never taken for paths. */
	private static Path folderOf(String text) {
		if (text.regionMatches(true, 0, "http", 0, 4) || isPlayer(text)) {
			return null;
		}
		try {
			Path p = Path.of(text.replace("\"", ""));
			return Files.isDirectory(p) ? p : null;
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static boolean isPlayer(String text) {
		return text.matches("[A-Za-z0-9_]{1,16}|[0-9a-fA-F]{32}|[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
	}

	@FunctionalInterface
	private interface Job {
		AppSkins.Found run() throws Exception;
	}

	/**
	 * Runs a fetch or a scan off the render thread, then: one skin goes straight in, a list goes to the review.
	 * {@code kind} "apps" or "folder" says the list came from somewhere that may hold skins the library already has.
	 */
	private void work(Component loading, Job job, String kind) {
		if (busy) {
			return;
		}
		busy = true;
		status.setMessage(loading);
		dev.skinset.core.Net.supply(() -> {
			try {
				return job.run();
			} catch (SkinException e) {
				throw new java.util.concurrent.CompletionException(e);
			} catch (Exception e) {
				throw new java.util.concurrent.CompletionException(new SkinException("skinset.error.io", e));
			}
		}).whenComplete((found, error) -> minecraft.execute(() -> {
			busy = false;
			if (error != null) {
				Throwable cause = error.getCause() != null ? error.getCause() : error;
				fail(cause instanceof SkinException s ? s.key() : "skinset.error.io");
				return;
			}
			// The store is only touched here, on the render thread, and only if this screen is still the one on show.
			if (minecraft.gui.screen() != this) {
				return;
			}
			status.setMessage(Component.empty());
			Component notice = kind != null && found.skins().size() > 1
					? Component.translatable("skinset.apps.found", found.fresh(), found.have().size()) : null;
			deliver(found, notice);
		}));
	}

	/** One new skin: into the library at once. Anything else: the review, where the new ones start out chosen. */
	private void deliver(AppSkins.Found found, Component notice) {
		if (found.skins().size() == 1 && found.have().isEmpty()) {
			try {
				importer.accept(found.skins().get(0));
				minecraft.setScreenAndShow(parent);
			} catch (SkinException e) {
				fail(e.key());
			}
			return;
		}
		minecraft.setScreenAndShow(new ImportReviewScreen(this, parent, found.skins(), importer, notice, found.have()));
	}

	/** The skins a player has worn (or at least the one worn now): one goes straight in, a history is picked from. */
	private void lookup(String player) {
		busy = true;
		status.setMessage(Component.translatable("skinset.add.loading"));
		dev.skinset.core.SkinLookup.find(player, (done, expected) -> minecraft.execute(() -> {
			if (busy) {
				status.setMessage(Component.translatable("skinset.add.loading_count", done, expected));
			}
		})).whenComplete((found, error) -> minecraft.execute(() -> {
			busy = false;
			if (error != null) {
				Throwable cause = error.getCause() != null ? error.getCause() : error;
				fail(cause instanceof SkinException s ? s.key() : "skinset.error.io");
				return;
			}
			if (minecraft.gui.screen() != this) {
				return;
			}
			status.setMessage(Component.empty());
			Component notice = switch (found.note()) {
				case NONE -> null;
				case PARTIAL -> Component.translatable("skinset.review.partial", found.skins().size());
				case CRAFTY_FAILED -> Component.translatable("skinset.review.crafty_failed");
				case CRAFTY_KEY -> Component.translatable("skinset.error.crafty_key");
			};
			if (found.skins().size() == 1 && notice == null) {
				deliver(new AppSkins.Found(found.skins(), Set.of()), null);
				return;
			}
			// A long history is picked from; a single skin is what was asked for, so it is already chosen.
			minecraft.setScreenAndShow(new ImportReviewScreen(this, parent, found.skins(), importer, notice, found.skins().size() == 1));
		}));
	}

	private void fail(String key) {
		status.setMessage(Component.translatable(key).withStyle(ChatFormatting.RED));
	}
}
