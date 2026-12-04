package dev.skinset.gui;

import dev.skinset.client.LibraryTransfer;
import dev.skinset.client.OwnedCapes;
import dev.skinset.client.SessionCheck;
import dev.skinset.core.PresetStore;
import dev.skinset.core.Settings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** How the mod works: the library, the Minecraft session, and every outside service it may talk to. */
public final class SettingsScreen extends OptionsScreen {
	public SettingsScreen(Screen parent) {
		super(parent, TabBar.Tab.SETTINGS);
	}

	@Override
	void build(LinearLayout column, int fullW, int half) {
		Settings s = Settings.get();
		PresetStore store = PresetStore.get();

		// How the mod looks: its colour, the card size, the previews on the game's menus.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.look")));
		// The hex box stands beside the swatches while all of them fit there, otherwise on a row of its own.
		int hexW = 70;
		boolean beside = fullW - hexW - 6 >= Ui.AccentPicker.ONE_ROW;
		LinearLayout colours = column.addChild(beside ? LinearLayout.horizontal().spacing(6) : LinearLayout.vertical().spacing(4));
		colours.addChild(new Ui.AccentPicker(beside ? fullW - hexW - 6 : fullW));
		Ui.FlatEditBox hex = colours.addChild(new Ui.FlatEditBox(font, beside ? hexW : fullW, 18, Component.translatable("skinset.opt.accent")));
		hex.setMaxLength(7);
		hex.setHint(Component.literal("#RRGGBB").withStyle(ChatFormatting.DARK_GRAY));
		if (s.accent != null && s.accent.startsWith("#")) {
			hex.setValue(s.accent);
		}
		hex.setResponder(v -> {
			String t = v.trim();
			if (t.matches("#?[0-9a-fA-F]{6}")) {
				s.accent = t.startsWith("#") ? t.toUpperCase(java.util.Locale.ROOT) : "#" + t.toUpperCase(java.util.Locale.ROOT);
				s.save();
			}
		});
		// One size for the cards of both tabs: the cards start from it, as many as fit, and stretch to fill the row.
		column.addChild(new Ui.Slider(fullW, Component.translatable("skinset.opt.card_size"), 0, dev.skinset.core.CardSizes.MAX,
				s::cardSize, v -> {
					s.cardSize = v;
					s.save();
				}, SettingsScreen::sizeName, false));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.title_preview.name"),
				() -> placement(s.titlePreview), () -> null,
				() -> {
					s.titlePreview = next(s.titlePreview);
					s.save();
				}, true));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.pause_preview.name"),
				() -> placement(s.pausePreview), () -> null,
				() -> {
					s.pausePreview = next(s.pausePreview);
					s.save();
				}, false));

		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.library")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.shared_library"),
				() -> Component.translatable(store.sharedLibrary() ? "options.on" : "options.off"), store::sharedLibrary,
				() -> {
					store.setSharedLibrary(!store.sharedLibrary());
					status = Component.translatable("skinset.reloaded", store.all().size());
				}, false));
		LinearLayout library = column.addChild(LinearLayout.horizontal().spacing(4));
		Ui.FlatButton folder = library.addChild(Ui.button(Component.translatable("skinset.folder.all"), Ui.Style.ACTION, btn -> {
			if (!SkinSetScreen.openSkinsFolder()) {
				status = Component.translatable("skinset.error.io").withStyle(ChatFormatting.RED);
			}
		}));
		folder.setWidth(half);
		Ui.FlatButton reload = library.addChild(Ui.button(Component.translatable("skinset.reload"), Ui.Style.ACTION, btn -> {
			store.reload();
			OwnedCapes.load(true);
			status = Component.translatable("skinset.reloaded", store.all().size());
		}));
		reload.setWidth(half);

		// The whole library as one file, to keep or to take to another computer; restoring only adds.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.backup")));
		LinearLayout backup = column.addChild(LinearLayout.horizontal().spacing(4));
		Ui.FlatButton export = backup.addChild(Ui.button(Component.translatable("skinset.backup.export"), Ui.Style.ACTION, btn -> exportBackup()));
		export.setWidth(half);
		Ui.FlatButton restore = backup.addChild(Ui.button(Component.translatable("skinset.backup.restore"), Ui.Style.ACTION, btn -> pickBackup()));
		restore.setWidth(half);
		column.addChild(new Ui.TextBlock(fullW, Ui.TextBlock.rows(font, Component.translatable("skinset.backup.hint"), fullW, 8),
				() -> Component.translatable("skinset.backup.hint")));

		// A folder that games which cannot share the library (a sandboxed launcher, another computer) all merge with.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.sync")));
		String syncPath = s.syncFolder;
		Ui.TextBlock where = column.addChild(new Ui.TextBlock(fullW, 1, () -> syncPath == null
				? Component.translatable("skinset.sync.none") : Component.literal(shortened(syncPath, fullW - 4))));
		if (syncPath != null) {
			where.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(syncPath)));
		}
		LinearLayout sync = column.addChild(LinearLayout.horizontal().spacing(4));
		Ui.FlatButton choose = sync.addChild(Ui.button(Component.translatable("skinset.sync.choose"), Ui.Style.ACTION, btn ->
				FilePicker.pickFolder(picked -> {
					dev.skinset.client.FolderSync.setFolder(picked);
					if (minecraft.gui.screen() == this) {
						rebuildWidgets(); // the path above is shown as it was when the rows were made
					}
				})));
		choose.setWidth(half);
		Ui.FlatButton now = sync.addChild(Ui.button(Component.translatable("skinset.sync.now"), Ui.Style.ACTION,
				btn -> dev.skinset.client.FolderSync.syncNow()));
		now.setWidth(half);
		now.active = syncPath != null;
		Ui.FlatButton off = column.addChild(Ui.button(Component.translatable("skinset.sync.turn_off"), Ui.Style.ACTION, btn -> {
			dev.skinset.client.FolderSync.setFolder(null);
			rebuildWidgets();
		}));
		off.setWidth(fullW);
		off.active = syncPath != null;
		// As tall as the longest thing it can say at this width, so nothing below it moves.
		int syncRows = 1;
		for (dev.skinset.core.LibrarySync.Outcome o : dev.skinset.core.LibrarySync.Outcome.values()) {
			for (String key : new String[] { o.key(), o.key() + ".sandbox" }) {
				if (net.minecraft.locale.Language.getInstance().has(key)) {
					syncRows = Math.max(syncRows, Ui.TextBlock.rows(font, Component.translatable(key, 999, 999), fullW, 4));
				}
			}
		}
		column.addChild(new Ui.TextBlock(fullW, syncRows, dev.skinset.client.FolderSync::status));
		column.addChild(new Ui.TextBlock(fullW, Ui.TextBlock.rows(font, Component.translatable("skinset.sync.hint"), fullW, 8),
				() -> Component.translatable("skinset.sync.hint")));
		if (dev.skinset.client.FolderSync.SANDBOX) {
			column.addChild(new Ui.TextBlock(fullW, Ui.TextBlock.rows(font, Component.translatable("skinset.sync.sandbox_hint"), fullW, 8),
					() -> Component.translatable("skinset.sync.sandbox_hint")));
		}

		// Servers with SkinSet: the worn look goes to them and other players' looks come back, at once.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.servers")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.share_looks"),
				() -> Component.translatable(s.shareLooks ? "options.on" : "options.off"), () -> s.shareLooks,
				() -> {
					s.shareLooks = !s.shareLooks;
					s.save();
				}, false));
		column.addChild(new Ui.TextBlock(fullW, Ui.TextBlock.rows(font, Component.translatable("skinset.opt.share_looks.hint"), fullW, 8),
				() -> Component.translatable("skinset.opt.share_looks.hint")));

		// Minecraft session status, so "why is nothing syncing" has an answer on screen.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.session.title")));
		// As tall as the longest thing it can say at this width, so nothing below it moves and no gap is left.
		int sessionRows = 1;
		for (String state : new String[] { "unknown", "checking", "valid", "expired", "offline", "offline_account", "limited", "no_java" }) {
			sessionRows = Math.max(sessionRows, Ui.TextBlock.rows(font, Component.translatable("skinset.session." + state), fullW, 4));
		}
		column.addChild(new Ui.TextBlock(fullW, sessionRows, SessionCheck::status));
		Ui.FlatButton check = column.addChild(Ui.button(Component.translatable("skinset.session.refresh"), Ui.Style.ACTION, btn -> SessionCheck.check()));
		check.setWidth(fullW);
		SessionCheck.check();

		// Other players' capes from the cape services. All off by default (OptiFine is asked about at first launch): each
		// lookup tells that service which player you are looking at.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.other_capes")));
		boolean altRow = false;
		for (dev.skinset.cape.CapeProviders.Provider p : dev.skinset.cape.CapeProviders.Provider.values()) {
			column.addChild(new Ui.OptionRow(fullW, Component.literal(p.label),
					() -> Component.translatable(dev.skinset.cape.CapeProviders.enabledForOthers(s, p) ? "options.on" : "options.off"),
					() -> dev.skinset.cape.CapeProviders.enabledForOthers(s, p),
					() -> {
						dev.skinset.cape.CapeProviders.setEnabledForOthers(s, p, !dev.skinset.cape.CapeProviders.enabledForOthers(s, p));
						s.save();
					}, altRow));
			altRow = !altRow;
		}

		// Crafty.gg key: optional, only raises the limit of skin history lookups; made at crafty.gg/settings.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.crafty")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.crafty_history"),
				() -> Component.translatable(s.craftyHistory ? "options.on" : "options.off"), () -> s.craftyHistory,
				() -> {
					s.craftyHistory = !s.craftyHistory;
					s.craftyAsked = true;
					s.save();
				}, false));
		Ui.FlatEditBox keyBox = column.addChild(new Ui.FlatEditBox(font, fullW, 18, Component.translatable("skinset.section.crafty")));
		keyBox.setMaxLength(128);
		keyBox.setHint(Component.translatable("skinset.opt.crafty_key").withStyle(ChatFormatting.DARK_GRAY));
		// Shown as noise of the same width, so the caret still fits and the key does not end up on a stream or a screenshot.
		keyBox.addFormatter((text, start) -> net.minecraft.util.FormattedCharSequence.forward(text, net.minecraft.network.chat.Style.EMPTY.withObfuscated(true)));
		keyBox.setValue(dev.skinset.core.Secrets.craftyKey());
		keyBox.setResponder(dev.skinset.core.Secrets::setCraftyKey); // kept outside config/, in the shared SkinSet folder

		// OptiFine, as in the Capes mod: its cape editor, and wearing your own OptiFine cape in one click.
		column.addChild(new Ui.Heading(fullW, Component.literal("OptiFine")));
		LinearLayout optifine = column.addChild(LinearLayout.horizontal().spacing(4));
		Ui.FlatButton editor = optifine.addChild(Ui.button(Component.translatable("skinset.cape.editor_short"), Ui.Style.ACTION,
				btn -> OptifineEditor.open(this, c -> status = c)));
		editor.setWidth(half);
		Ui.FlatButton wearOwn = optifine.addChild(Ui.button(Component.translatable("skinset.cape.wear_own_optifine"), Ui.Style.PRIMARY,
				btn -> wearOwnOptifine()));
		wearOwn.setWidth(half);

		// For bug reports: versions and the state of the session and the library, with nothing that names the player.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.diagnostics")));
		Ui.FlatButton diagnostics = column.addChild(Ui.button(Component.translatable("skinset.diagnostics.copy"), Ui.Style.ACTION, btn -> {
			minecraft.keyboardHandler.setClipboard(dev.skinset.client.Diagnostics.report());
			status = Component.translatable("skinset.diagnostics.copied");
		}));
		diagnostics.setWidth(fullW);
	}

	private void exportBackup() {
		if (LibraryTransfer.busy()) {
			say(Toast.Kind.WARN, Component.translatable("skinset.backup.busy"));
			return;
		}
		FilePicker.pickSave("skinset-backup-" + LocalDate.now() + ".zip", "ZIP", "zip", target -> {
			if (target == null) {
				return;
			}
			say(Toast.Kind.INFO, Component.translatable("skinset.backup.working"));
			LibraryTransfer.export(target, result -> {
				if (result.failure() != null) {
					say(Toast.Kind.ERROR, failureText(result.failure()));
					return;
				}
				Component saved = Component.translatable("skinset.backup.saved", result.written().looks(), result.written().capes());
				say(Toast.Kind.OK, withSkipped(saved, result.written().skipped()));
			});
		});
	}

	private void pickBackup() {
		FilePicker.pickOpen("ZIP", "zip", false, picked -> {
			// The screen may have been left while the file window was open.
			if (!picked.isEmpty() && minecraft.gui.screen() == this) {
				restore(picked.get(0), this, minecraft::setScreenAndShow, this::say);
			}
		});
	}

	private void say(Toast.Kind kind, Component text) {
		status = kind == Toast.Kind.ERROR ? text.copy().withStyle(ChatFormatting.RED) : text;
	}

	/**
	 * Restores a backup: reads it, asks with the counts, then adds what it holds. Also used for a backup dropped on the
	 * gallery.
	 *
	 * @param back   the screen that asked: the question is only put while it is still the one shown, and it comes back after it
	 * @param open   opens the question over that screen
	 * @param report what to say, and how it went
	 */
	static void restore(Path zip, Screen back, Consumer<Screen> open, BiConsumer<Toast.Kind, Component> report) {
		if (LibraryTransfer.busy()) {
			report.accept(Toast.Kind.WARN, Component.translatable("skinset.backup.busy"));
			return;
		}
		report.accept(Toast.Kind.INFO, Component.translatable("skinset.backup.working"));
		LibraryTransfer.read(zip, result -> {
			if (result.failure() != null) {
				report.accept(Toast.Kind.ERROR, failureText(result.failure()));
				return;
			}
			Minecraft mc = Minecraft.getInstance();
			if (mc.gui.screen() != back) {
				report.accept(Toast.Kind.INFO, Component.empty()); // "working" is over, also for who comes back
				return; // the player has moved on: no question pops up somewhere else
			}
			var plan = result.preview().plan();
			// Looks that are here already still count: restoring joins their tags and stars.
			if (plan.newLooks() == 0 && plan.duplicates() == 0 && plan.newCapes() == 0) {
				report.accept(Toast.Kind.INFO, withSkipped(Component.translatable("skinset.backup.nothing"), plan.skipped()));
				return;
			}
			open.accept(new ConfirmScreen(yes -> {
				mc.setScreenAndShow(back);
				if (!yes) {
					report.accept(Toast.Kind.INFO, Component.empty());
					return;
				}
				report.accept(Toast.Kind.INFO, Component.translatable("skinset.backup.working")); // before apply: it may answer at once
				LibraryTransfer.apply(result.preview(),
						(done, all) -> report.accept(Toast.Kind.INFO, Component.translatable("skinset.backup.progress", done, all)),
						end -> report.accept(end.status() == LibraryTransfer.Status.DONE ? Toast.Kind.OK : Toast.Kind.ERROR, restoredText(end)));
			}, Component.translatable("skinset.backup.confirm.title"),
					Component.translatable("skinset.backup.confirm.text", plan.newLooks(), plan.duplicates(), plan.newCapes())));
		});
	}

	private static Component restoredText(LibraryTransfer.Restored end) {
		Component text = switch (end.status()) {
			case DONE -> Component.translatable("skinset.backup.restored", end.added(), end.capes());
			case BUSY -> Component.translatable("skinset.backup.busy");
			case WRITE_FAILED -> Component.translatable("skinset.backup.blocked");
			case LIBRARY_CHANGED -> Component.translatable("skinset.backup.changed");
			case FAILED -> Component.translatable("skinset.backup.failed");
		};
		return withSkipped(text, end.skipped());
	}

	private static Component failureText(LibraryTransfer.Failure failure) {
		return Component.translatable(switch (failure) {
			case BAD -> "skinset.backup.bad";
			case TOO_BIG -> "skinset.backup.too_big";
			case IO -> "skinset.backup.io";
		});
	}

	private static Component withSkipped(Component text, int skipped) {
		return skipped == 0 ? text : text.copy().append(" ").append(Component.translatable("skinset.backup.skipped", skipped));
	}

	/** A path cut from the front to fit, so the folder's own name stays in sight. */
	private String shortened(String path, int width) {
		if (font.width(path) <= width) {
			return path;
		}
		return "…" + font.plainSubstrByWidth(path, Math.max(8, width - font.width("…")), true);
	}

	private static Component sizeName(int size) {
		return size <= 0 ? Component.translatable("skinset.opt.auto")
				: Component.translatable("skinset.size." + new String[] { "small", "medium", "large", "huge" }[Math.min(size, 4) - 1]);
	}

	/** Menu preview placement, per screen: off, then left, then right, then off again. */
	private static String next(String placement) {
		return switch (placement == null ? "off" : placement) {
			case "off" -> "left";
			case "left" -> "right";
			default -> "off";
		};
	}

	private static Component placement(String placement) {
		String p = "left".equals(placement) || "right".equals(placement) ? placement : "off";
		return Component.translatable("skinset.placement." + p);
	}

	/** Puts your own OptiFine cape on (client-side, like any service cape), if OptiFine has one for your name. */
	private void wearOwnOptifine() {
		var p = dev.skinset.cape.CapeProviders.Provider.OPTIFINE;
		String own = dev.skinset.cape.CapeProviders.ownKey(p);
		if (own == null) {
			return;
		}
		if (dev.skinset.cape.CapeProviders.get(p, own) == null) {
			// Not loaded yet (the lookup has just started) or there is none; say which once it is known.
			status = Component.translatable("skinset.cape.own_optifine_checking");
			return;
		}
		String ref = p.prefix + ":" + own;
		dev.skinset.client.LocalAppearance.setCape(ref);
		Settings s = Settings.get();
		s.activeCapeRef = ref;
		s.save();
		status = Component.translatable("skinset.cape.applied_local", Component.translatable("skinset.cape.own_provider", p.label));
	}
}
