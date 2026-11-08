package dev.skinset.gui;

import dev.skinset.client.OwnedCapes;
import dev.skinset.client.SessionCheck;
import dev.skinset.core.PresetStore;
import dev.skinset.core.Settings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.ScrollableLayout;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.List;

/**
 * The vanilla "Skin Customization" options (visible outfit layers, main hand), moved here, plus SkinSet's own switches,
 * in titled sections that scroll when the window is small.
 */
public final class AppearanceScreen extends Screen {
	private final Screen parent;
	private int leftWidth;
	private LookPreview preview;
	private Component status = Component.empty();

	public AppearanceScreen(Screen parent) {
		super(Component.translatable("skinset.title"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		leftWidth = Chrome.stageWidth(this);
		int top = Chrome.contentTop();
		int bottom = Chrome.footerTop(this);
		TabBar.add(this, parent, TabBar.Tab.APPEARANCE, this::addRenderableWidget);

		Button done = Chrome.button("gui.done", b -> onClose(), this::addRenderableWidget);
		Chrome.footer(this, font, List.of(), List.of(done));

		int previewHeight = Math.max(60, Math.min(210, bottom - top - 2 * Chrome.PAD - 26));
		int previewWidth = previewHeight * 3 / 4;
		preview = addRenderableWidget(new LookPreview(previewWidth, previewHeight, -35f, () -> new LookPreview.Look(LookPreview.ownSkin(), LookPreview.currentLayers(), false)).followHead());
		preview.setX((leftWidth - previewWidth) / 2);
		preview.setY(top + Math.max(Chrome.PAD, (bottom - top - previewHeight - 26) / 2));

		int panelX = leftWidth + Chrome.PAD;
		int panelW = width - panelX - Chrome.PAD;
		int fullW = Math.min(360, panelW - 14); // room for the scrollbar
		int half = (fullW - 4) / 2;
		Settings s = Settings.get();

		LinearLayout column = LinearLayout.vertical().spacing(2);

		// Interface colour: the account's Locator Bar colour, a preset, or any #RRGGBB typed in.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.look")));
		LinearLayout colours = column.addChild(LinearLayout.horizontal().spacing(6));
		int hexW = 70;
		colours.addChild(new Ui.AccentPicker(fullW - hexW - 6));
		Ui.FlatEditBox hex = colours.addChild(new Ui.FlatEditBox(font, hexW, 18, Component.translatable("skinset.opt.accent")));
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

		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.layers")));
		column.addChild(new LayerDoll(fullW, true, minecraft.options::isModelPartEnabled, part -> {
			minecraft.options.setModelPart(part, !minecraft.options.isModelPartEnabled(part));
			minecraft.options.save();
		}, () -> true));

		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.character")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.hand.name"),
				() -> Component.translatable(minecraft.options.mainHand().get() == HumanoidArm.LEFT ? "options.mainHand.left" : "options.mainHand.right"),
				() -> null,
				() -> {
					HumanoidArm now = minecraft.options.mainHand().get();
					minecraft.options.mainHand().set(now == HumanoidArm.LEFT ? HumanoidArm.RIGHT : HumanoidArm.LEFT);
					minecraft.options.save();
				}, false));
		// OptiFine, as in the Capes mod: its cape editor, and wearing your own OptiFine cape in one click.
		column.addChild(new Ui.Heading(fullW, Component.literal("OptiFine")));
		LinearLayout optifine = column.addChild(LinearLayout.horizontal().spacing(4));
		Ui.FlatButton editor = optifine.addChild(Ui.button(Component.translatable("skinset.cape.optifine_editor"), Ui.Style.ACTION,
				btn -> OptifineEditor.open(this, c -> status = c)));
		editor.setWidth(half);
		Ui.FlatButton wearOwn = optifine.addChild(Ui.button(Component.translatable("skinset.cape.wear_own_optifine"), Ui.Style.PRIMARY,
				btn -> wearOwnOptifine()));
		wearOwn.setWidth(half);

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
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.elytra_from_cape"),
				() -> Component.translatable(s.elytraFromCape ? "options.on" : "options.off"), () -> s.elytraFromCape,
				() -> {
					s.elytraFromCape = !s.elytraFromCape;
					s.save();
				}, altRow));

		// Menu preview placement, per screen: off -> left -> right -> off.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.menus")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.title_preview.name"),
				() -> placement(s.titlePreview), () -> null,
				() -> {
					s.titlePreview = next(s.titlePreview);
					s.save();
				}, false));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.pause_preview.name"),
				() -> placement(s.pausePreview), () -> null,
				() -> {
					s.pausePreview = next(s.pausePreview);
					s.save();
				}, true));

		if (dev.skinset.client.SkinLayers3D.present()) {
			// 3D Skin Layers is installed: the previews can show the outer layers as boxes, like in the world.
			column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.opt.layers3d"),
					() -> Component.translatable(s.layers3d ? "options.on" : "options.off"), () -> s.layers3d,
					() -> {
						s.layers3d = !s.layers3d;
						s.save();
					}, false));
		}

		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.library")));
		LinearLayout library = column.addChild(LinearLayout.horizontal().spacing(4));
		Ui.FlatButton folder = library.addChild(Ui.button(Component.translatable("skinset.folder"), Ui.Style.ACTION, btn -> {
			if (!SkinSetScreen.openSkinsFolder()) {
				status = Component.translatable("skinset.error.io").withStyle(ChatFormatting.RED);
			}
		}));
		folder.setWidth(half);
		// How many cards stand in a row on the Looks and Capes tabs: Auto, then 2 to 8 (a click goes to the next).
		column.addChild(new Ui.Slider(fullW, Component.translatable("skinset.opt.skin_columns"), 1, 16,
				() -> Math.max(1, s.skinColumns), v -> {
					s.skinColumns = v <= 1 ? 0 : v;
					s.save();
				}, AppearanceScreen::columns, true));
		column.addChild(new Ui.Slider(fullW, Component.translatable("skinset.opt.cape_columns"), 1, 16,
				() -> Math.max(1, s.capeColumns), v -> {
					s.capeColumns = v <= 1 ? 0 : v;
					s.save();
				}, AppearanceScreen::columns, false));
		Ui.FlatButton reload = library.addChild(Ui.button(Component.translatable("skinset.reload"), Ui.Style.ACTION, btn -> {
			PresetStore.get().reload();
			OwnedCapes.load(true);
			status = Component.translatable("skinset.reloaded", PresetStore.get().all().size());
		}));
		reload.setWidth(half);

		// Minecraft session status, so "why is nothing syncing" has an answer on screen.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.session.title")));
		column.addChild(new Ui.TextBlock(fullW, 3, SessionCheck::status));
		Ui.FlatButton check = column.addChild(Ui.button(Component.translatable("skinset.session.refresh"), Ui.Style.ACTION, btn -> SessionCheck.check()));
		check.setWidth(half);
		SessionCheck.check();

		// Crafty.gg key: optional, only raises the limit of skin history lookups; made at crafty.gg/settings.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.section.crafty")));
		Ui.FlatEditBox craftyKey = column.addChild(new Ui.FlatEditBox(font, fullW, 18, Component.translatable("skinset.section.crafty")));
		craftyKey.setMaxLength(128);
		craftyKey.setHint(Component.translatable("skinset.opt.crafty_key").withStyle(ChatFormatting.DARK_GRAY));
		craftyKey.setValue(s.craftyKey == null ? "" : s.craftyKey);
		craftyKey.setResponder(v -> {
			s.craftyKey = v.trim();
			s.save();
		});

		ScrollableLayout scroll = new ScrollableLayout(minecraft, column, bottom - top - 2 * Chrome.PAD);
		scroll.setMinWidth(panelW);
		scroll.arrangeElements();
		scroll.setX(panelX);
		scroll.setY(top + Chrome.PAD);
		smooth.attach(scroll, this::addRenderableWidget);
	}

	private final SmoothScroll smooth = new SmoothScroll();

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		return smooth.wheel(x, y, scrollY) || super.mouseScrolled(x, y, scrollX, scrollY);
	}

	/** The slider's left end is "Auto" (as many as fit), then 2 to 8 cards per row. */
	private static Component columns(int n) {
		return n <= 1 ? Component.translatable("skinset.opt.auto") : Component.literal(String.valueOf(n));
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

	@Override
	public void tick() {
	}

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

	private PlayerSkin ownSkin() {
		return minecraft.getSkinManager().createLookup(minecraft.getGameProfile(), false).get();
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, leftWidth);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		smooth.update();
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		int y = preview.getY() + preview.getHeight() + 4;
		g.centeredText(font, Component.translatable("skinset.rotate"), leftWidth / 2, y, Chrome.MUTED);
		Chrome.centeredWrapped(g, font, status, leftWidth / 2, y + 11, leftWidth - 2 * Chrome.PAD, Chrome.WHITE, 2);
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}
}
