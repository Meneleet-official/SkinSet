package dev.skinset.gui;

import dev.skinset.core.SkinException;
import dev.skinset.core.SkinSources;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Add a skin. Tabs: Import (one field for nickname, UUID, https link or file path with its Import button right next to
 * it; paste; my own skin; open the file explorer and pick several PNGs; drop files), Catalog (standard Minecraft
 * characters) and Apps (bring skins over from launchers and other mods). What is fetched goes through a review screen
 * first, where each skin can be renamed and given the other arm model.
 */
final class AddSkinScreen extends Screen {
	/** Receives a fetched skin on the render thread; throws with a translation key if it cannot be kept. */
	@FunctionalInterface
	interface Importer {
		void accept(SkinSources.Fetched fetched) throws SkinException;
	}

	private final Screen parent;
	private final Importer importer;
	private EditBox input;
	private Button importButton;
	private StringWidget status;
	private boolean busy;

	AddSkinScreen(Screen parent, Importer importer) {
		super(Component.translatable("skinset.add.title"));
		this.parent = parent;
		this.importer = importer;
	}

	/** Only the library adds several skins and lets them be adjusted; the editor's "change skin" takes one as it is. */
	private boolean reviews() {
		return parent instanceof SkinSetScreen;
	}

	@Override
	protected void init() {
		TabBar.addSkinTabs(this, parent, importer, TabBar.AddTab.IMPORT, this::addRenderableWidget);
		Button cancel = Chrome.button("gui.cancel", b -> onClose(), this::addRenderableWidget);
		Chrome.footer(this, font, List.of(), List.of(cancel));

		// One field for everything, centred in the panel, with Import beside it; dropping files anywhere works too.
		int fieldW = Math.min(420, width - 4 * Chrome.PAD);
		int importW = Math.max(70, Chrome.buttonWidth(font, Component.translatable("skinset.import")));
		LinearLayout column = LinearLayout.vertical().spacing(6);
		// Wrapped to the width of the field: a long translation must not run off the screen.
		column.addChild(new net.minecraft.client.gui.components.MultiLineTextWidget(Component.translatable("skinset.add.hint").withStyle(ChatFormatting.GRAY), font)
				.setMaxWidth(fieldW).setCentered(true));
		LinearLayout row = column.addChild(LinearLayout.horizontal().spacing(4));
		String old = input == null ? "" : input.getValue();
		input = row.addChild(new Ui.FlatEditBox(font, fieldW - importW - 4, 20, Component.translatable("skinset.add.title")));
		input.setMaxLength(512);
		input.setValue(old);
		importButton = row.addChild(Ui.button(Component.translatable("skinset.import"), Ui.Style.PRIMARY, b -> submit()));
		importButton.setWidth(importW);
		importButton.active = !old.isBlank() && !busy;
		input.setResponder(s -> importButton.active = !s.isBlank() && !busy);

		LinearLayout quick = column.addChild(LinearLayout.horizontal().spacing(4));
		int third = (fieldW - 8) / 3;
		quick.addChild(Ui.builder(Component.translatable("skinset.add.paste"), b -> {
			input.setValue(minecraft.keyboardHandler.getClipboard().trim());
			setFocused(input);
		}).width(third).build());
		quick.addChild(Ui.builder(Component.translatable("skinset.add.mine"), b -> {
			input.setValue(minecraft.getUser().getName());
			importOne();
		}).width(third).build());
		quick.addChild(Ui.builder(Component.translatable("skinset.add.browse"), b -> openExplorer()).width(third).build());
		Component oldStatus = status == null ? Component.empty() : status.getMessage(); // a resize must not wipe "Loading"
		status = column.addChild(new StringWidget(fieldW, 9, oldStatus, font));
		column.addChild(new Ui.DropZone(fieldW, 36, Component.translatable("skinset.drop.zone")));

		column.visitWidgets(this::addRenderableWidget);
		column.arrangeElements();
		int top = Chrome.contentTop();
		column.setPosition((width - column.getWidth()) / 2, top + (Chrome.footerTop(this) - top - column.getHeight()) / 2);
		setInitialFocus(input);
	}

	@Override
	public void extractBackground(net.minecraft.client.gui.GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, 0);
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}

	@Override
	public void onFilesDrop(List<Path> files) {
		if (busy) {
			return;
		}
		if (files.size() > 1 && reviews()) {
			load(files);
		} else if (!files.isEmpty()) {
			input.setValue(files.get(0).toString());
			submit();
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
				importButton.active = !input.getValue().isBlank();
				status.setMessage(Component.empty());
				if (files.isEmpty()) {
					return;
				}
				if (files.size() == 1 && !reviews()) {
					input.setValue(files.get(0).toString());
					submit();
				} else {
					load(files);
				}
			});
		} catch (Throwable t) {
			busy = false;
			fail("skinset.error.io");
		}
	}

	/** Reads picture files off-thread, then opens the review. */
	private void load(List<Path> files) {
		busy = true;
		importButton.active = false;
		status.setMessage(Component.translatable("skinset.add.loading"));
		dev.skinset.core.Net.supply(() -> {
			List<SkinSources.Fetched> out = new ArrayList<>();
			for (Path file : files) {
				try {
					out.add(SkinSources.fromFile(file));
				} catch (SkinException ignored) {
					// Not a usable file: skipped.
				}
			}
			return out;
		}).whenComplete((list, error) -> minecraft.execute(() -> {
			busy = false;
			importButton.active = !input.getValue().isBlank();
			if (error != null || list == null || list.isEmpty()) {
				fail("skinset.error.not_png");
				return;
			}
			if (minecraft.gui.screen() != this) {
				return;
			}
			status.setMessage(Component.empty());
			minecraft.setScreenAndShow(new ImportReviewScreen(this, parent, list, importer));
		}));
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

	/** Exactly what the field names: a link, a file, or the skin a player wears now. */
	private void importOne() {
		String text = input.getValue();
		if (busy || text.isBlank()) {
			return;
		}
		busy = true;
		importButton.active = false;
		status.setMessage(Component.translatable("skinset.add.loading"));
		dev.skinset.core.Net.supply(() -> {
			try {
				return SkinSources.fetch(text);
			} catch (SkinException e) {
				throw new java.util.concurrent.CompletionException(e);
			}
		}).whenComplete((fetched, error) -> minecraft.execute(() -> {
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
			if (reviews()) {
				importButton.active = true;
				status.setMessage(Component.empty());
				minecraft.setScreenAndShow(new ImportReviewScreen(this, parent, List.of(fetched), importer));
				return;
			}
			try {
				importer.accept(fetched);
				minecraft.setScreenAndShow(parent);
			} catch (SkinException e) {
				fail(e.key());
			}
		}));
	}

	private static boolean isPlayer(String text) {
		return text.matches("[A-Za-z0-9_]{1,16}|[0-9a-fA-F]{32}|[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
	}

	/** The skins a player has worn (or at least the one worn now), to pick from on the review screen. */
	private void lookup(String player) {
		busy = true;
		importButton.active = false;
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
			importButton.active = true;
			status.setMessage(Component.empty());
			Component notice = switch (found.note()) {
				case NONE -> null;
				case PARTIAL -> Component.translatable("skinset.review.partial", found.skins().size());
				case CRAFTY_FAILED -> Component.translatable("skinset.review.crafty_failed");
				case CRAFTY_KEY -> Component.translatable("skinset.error.crafty_key");
			};
			// A long history is picked from; a single skin is what was asked for, so it is already chosen.
			minecraft.setScreenAndShow(new ImportReviewScreen(this, parent, found.skins(), importer, notice, found.skins().size() == 1));
		}));
	}

	private void fail(String key) {
		status.setMessage(Component.translatable(key).withStyle(ChatFormatting.RED));
		importButton.active = !input.getValue().isBlank();
	}
}
