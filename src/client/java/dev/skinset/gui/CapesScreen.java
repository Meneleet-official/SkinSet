package dev.skinset.gui;

import dev.skinset.cape.CapeTextures;
import dev.skinset.client.CapeChoices;
import dev.skinset.client.LocalAppearance;
import dev.skinset.client.OwnedCapes;
import dev.skinset.core.CapeApi;
import dev.skinset.core.CapeStore;
import dev.skinset.core.Settings;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinPreset;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.ClientAsset;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.concurrent.CompletionException;

/**
 * Capes from every provider in one grid: the ones on your account (applied through Mojang), capes imported from files,
 * and OptiFine capes by nickname (both only visible to you, and to OptiFine users for the latter).
 * Drop a cape image on this screen to import it.
 */
public final class CapesScreen extends Screen {
	private static final int MARGIN = 12;
	private static final int ROW = 24;

	private final Screen parent;

	/** What the grid shows now: the capes of the chosen group. */
	private List<CapeChoices.Choice> choices = List.of();
	private String selected = SkinPreset.NO_CAPE;
	private CapeGrid grid;
	private LookPreview preview;
	private final Toast toasts = new Toast();
	private Button apply;
	private Button remove;
	private int leftWidth;
	private boolean busy;
	private boolean elytra;
	/** Capes marked with Ctrl/Shift + click, for deleting together. */
	private final Set<String> marked = new LinkedHashSet<>();
	private int hintRight;
	private int hintLeft;
	private int buttonsY;
	private int statusY;
	private int dockTop;

	public CapesScreen(Screen parent) {
		super(Component.translatable("skinset.title"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		OwnedCapes.load(false);
		leftWidth = Chrome.stageWidth(this);
		int top = Chrome.contentTop();
		int bottom = Chrome.footerTop(this);
		int tabsEnd = TabBar.add(this, parent, TabBar.Tab.CAPES, true, this::addRenderableWidget);

		// Top bar: type a name and its OptiFine cape is looked up by itself and added to the list when found.
		String oldNick = nick == null ? "" : nick.getValue();
		nick = addRenderableWidget(Chrome.searchBox(this, font, tabsEnd, Component.translatable("skinset.cape.nick_check"), 16));
		nick.setValue(oldNick);
		nick.setResponder(v -> nickTypedAt = System.currentTimeMillis());

		Button optifine = Chrome.button("skinset.cape.optifine_editor", b -> openOptifineEditor(), this::addRenderableWidget);
		Button done = Chrome.button("gui.done", b -> onClose(), this::addRenderableWidget);
		Chrome.footer(this, font, List.of(optifine), List.of(done));
		hintLeft = optifine.getX() + optifine.getWidth() + Chrome.PAD;
		hintRight = done.getX() - Chrome.PAD;

		// Stage, centred vertically: the player seen from behind, the elytra switch, name, state and status.
		// The buttons live in a dock fixed to the bottom of the panel; the preview takes what is left above.
		dockTop = bottom - 8 - 44;
		int statusBlock = 14; // a plate (see Toast)
		// On a small screen (a big interface scale) the mannequin shrinks to end above the dock (name, state, buttons) and the
		// plates stand on its feet instead of under it, as on the skins tab.
		boolean tight = dockTop - 26 - top - 8 - statusBlock - 4 < 60;
		int previewHeight = tight ? Math.max(20, dockTop - 30 - 2 - top - 2)
				: Math.max(60, Math.min(Chrome.PREVIEW_MAX, dockTop - 26 - top - 8 - statusBlock - 4));
		previewHeight = Math.min(previewHeight, (leftWidth - 2 * Chrome.PAD) * 4 / 3); // never wider than the stage
		int previewWidth = previewHeight * 3 / 4;
		int blockTop = tight ? top + 2 : top + Math.max(8, (dockTop - 26 - top - statusBlock - previewHeight) / 2);
		preview = addRenderableWidget(new LookPreview(previewWidth, previewHeight, 155f, this::previewLook).playful().followHead());
		preview.setX((leftWidth - previewWidth) / 2);
		preview.setY(blockTop);
		// The same on/off row as in the settings, so it reads as a switch even when it is off.
		Ui.OptionRow elytraToggle = addRenderableWidget(new Ui.OptionRow(leftWidth - 24, Component.translatable("skinset.cape.elytra"),
				() -> Component.translatable(elytra ? "options.on" : "options.off"), () -> elytra, () -> elytra = !elytra, false));
		elytraToggle.setPosition(12, dockTop + 24);

		// Wear and Delete under the name, like Wear and Edit on the skins tab.
		int inner = leftWidth - 2 * 12;
		int half = (inner - 4) / 2;
		buttonsY = dockTop;
		// Under the mannequin, or on its feet where there is no room: the plate ends above the dock line (dockTop - 30).
		statusY = Math.min(blockTop + previewHeight + 3, dockTop - 30 - Toast.ROW - 2);
		apply = Chrome.button("skinset.apply", Ui.Style.PRIMARY, b -> applySelected(), this::addRenderableWidget);
		apply.setRectangle(half, 20, 12, buttonsY);
		remove = Chrome.button("skinset.delete", Ui.Style.DANGER, b -> confirmRemove(), this::addRenderableWidget);
		remove.setRectangle(inner - half - 4, 20, 12 + half + 4, buttonsY);

		int panelX = leftWidth + Chrome.PAD;
		// The sections over the grid, the same row as on the other screens with a list.
		List<SectionBar.Item> sections = new java.util.ArrayList<>();
		for (Category c : Category.values()) {
			sections.add(new SectionBar.Item(Component.translatable(c.key), c.icon, c == category, () -> {
				category = c;
				rebuild();
				rebuildWidgets();
			}));
		}
		SectionBar.Row bar = SectionBar.add(this::addRenderableWidget, panelX, top + Chrome.PAD, width - Chrome.PAD - 4, sections);
		grid = addRenderableWidget(new CapeGrid(font));
		grid.setX(panelX);
		grid.setY(bar.bottom() + SectionBar.BELOW);
		grid.setWidth(width - panelX - Chrome.PAD);
		grid.setHeight(bottom - Chrome.PAD - grid.getY());
		rebuild();
		refreshButtons();
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, leftWidth);
		Chrome.dock(g, leftWidth, dockTop - 30, Chrome.footerTop(this) - 4);
	}

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
		if (nick.isFocused() && (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN
				|| event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER)) {
			nickTypedAt = 0; // Enter searches at once and in every cape service, not only OptiFine
			findCapes(nick.getValue().trim());
			return true;
		}
		if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE && !marked.isEmpty()) {
			marked.clear(); // Esc first drops the marks, then closes
			return true;
		}
		if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_DELETE && !nick.isFocused() && remove.active) {
			confirmRemove();
			return true;
		}
		if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_F5) { // F5: ask Mojang for the account capes again
			OwnedCapes.load(true);
			return true;
		}
		return super.keyPressed(event);
	}

	/** Which choice is on right now, as a ref. */
	private String activeRef() {
		String local = LocalAppearance.capeRef();
		if (local != null) {
			return local;
		}
		String mojang = OwnedCapes.activeId();
		return mojang == null ? SkinPreset.NO_CAPE : "mojang:" + mojang;
	}

	/** Cape groups shown as tabs over the grid. "No cape" is in every group. */
	private enum Category {
		ALL("skinset.cape.cat.all", Icon.ALL),
		MINECRAFT("skinset.cape.cat.minecraft", Icon.MINECRAFT),
		OPTIFINE("skinset.cape.cat.optifine", Icon.OPTIFINE),
		SERVICES("skinset.cape.cat.services", Icon.MORE);

		final String key;
		final Icon icon;

		Category(String key, Icon icon) {
			this.key = key;
			this.icon = icon;
		}

		boolean has(String ref) {
			if (SkinPreset.NO_CAPE.equals(ref) || this == ALL) {
				return true;
			}
			return switch (this) {
				case MINECRAFT -> ref.startsWith("mojang:");
				case OPTIFINE -> ref.startsWith("optifine:");
				case SERVICES -> dev.skinset.cape.CapeProviders.Provider.ofRef(ref) != null && !ref.startsWith("optifine:");
				default -> true;
			};
		}
	}

	/** Remembered while the game runs, so switching tabs and coming back keeps the group. */
	private static Category category = Category.ALL;
	private int allCount = -1;

	private void rebuild() {
		// "Keep current" only makes sense inside a look, so it is not shown here.
		List<CapeChoices.Choice> all = CapeChoices.all();
		allCount = all.size();
		choices = all.stream().filter(c -> c.ref() != null && category.has(c.ref())).toList();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		if (OwnedCapes.state() != OwnedCapes.State.LOADING && CapeChoices.all().size() != allCount) {
			rebuild();
		}
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		int centerX = leftWidth / 2;
		int textWidth = leftWidth - 2 * Chrome.PAD;
		int y = dockTop - 26;
		Ui.centeredText(g, font, Component.literal(font.plainSubstrByWidth(CapeChoices.label(selected).getString(), textWidth)), centerX, y, Chrome.WHITE);
		y += 11;
		boolean on = selected.equals(activeRef());
		Ui.centeredText(g, font, Component.translatable(on ? "skinset.cape.worn" : "skinset.rotate"), centerX, y, on ? Ui.accent() : Chrome.MUTED);
		y = statusY;
		if (busy) {
			toasts.pin(Toast.Kind.INFO, Icon.RECENT, Component.translatable("skinset.applying"), null);
		}
		if (OwnedCapes.state() == OwnedCapes.State.LOADING) {
			toasts.pin(Toast.Kind.INFO, Icon.RECENT, Component.translatable("skinset.add.loading"), null);
		} else if (OwnedCapes.state() == OwnedCapes.State.FAILED) {
			// A short label that fits the narrow stage; the reason is read in full under the mouse.
			toasts.pin(Toast.Kind.ERROR, Icon.CROSS, Component.translatable("skinset.cape.load_failed"), OwnedCapes.error());
		}
		toasts.render(g, font, mouseX, mouseY, centerX, y, textWidth);
		Chrome.hint(g, font, this, Component.translatable("skinset.cape.hint"), hintLeft, hintRight);
		refreshButtons();
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}

	private LookPreview.Look previewLook() {
		var options = minecraft.options;
		PlayerSkin own = LookPreview.ownSkin();
		// The cape is always shown here, whatever the cape layer option says: that is what this tab is for.
		return new LookPreview.Look(LookPreview.withCape(own, selected, own),
				part -> part == net.minecraft.world.entity.player.PlayerModelPart.CAPE || options.isModelPartEnabled(part), elytra);
	}

	private PlayerSkin previewSkin() {
		PlayerSkin base = minecraft.getSkinManager().createLookup(minecraft.getGameProfile(), false).get();
		CapeTextures.Tex t = CapeChoices.texture(selected);
		if (t == null) {
			return SkinPreset.NO_CAPE.equals(selected) ? new PlayerSkin(base.body(), null, null, base.model(), base.secure()) : base;
		}
		ClientAsset.ResourceTexture texture = new ClientAsset.ResourceTexture(t.id(), t.id());
		return base.with(PlayerSkin.Patch.create(Optional.empty(), Optional.of(texture), Optional.of(texture), Optional.empty()));
	}

	private boolean removable(String ref) {
		return ref.startsWith("local:") || Settings.get().providerCapes.containsKey(ref) || ref.startsWith("optifine:")
				&& Settings.get().optifineCapes.stream().anyMatch(n -> n.equalsIgnoreCase(ref.substring(9)));
	}

	private List<String> doomed() {
		List<String> out = new java.util.ArrayList<>();
		for (String ref : marked.isEmpty() ? List.of(selected) : List.copyOf(marked)) {
			if (removable(ref)) {
				out.add(ref);
			}
		}
		return out;
	}

	private void refreshButtons() {
		apply.active = !busy && !selected.equals(activeRef());
		int n = doomed().size();
		remove.active = n > 0;
		remove.setMessage(n > 1 || !marked.isEmpty() ? Component.translatable("skinset.delete_marked", n) : Component.translatable("skinset.delete"));
	}

	private void applySelected() {
		String ref = selected;
		if (busy) {
			return;
		}
		if (ref.startsWith("local:") || ref.startsWith("pack:") || dev.skinset.cape.CapeProviders.Provider.ofRef(ref) != null) {
			// Client-side only: instant, works offline, never touches the account.
			LocalAppearance.setCape(ref);
			Settings s = Settings.get();
			s.activeCapeRef = ref;
			s.save();
			toasts.show(Toast.Kind.OK, Icon.CHECK, Component.translatable("skinset.toast.cape", CapeChoices.label(ref)),
					Component.translatable("skinset.cape.applied_local", CapeChoices.label(ref)));
			return;
		}
		if (SkinPreset.NO_CAPE.equals(ref) && dev.skinset.client.OfflineMode.active()) {
			// An offline account has no cape at Mojang and its token is refused there: "No cape" only takes the
			// client-side cape off. Asking Mojang would fail every time and leave an OptiFine cape stuck on.
			LocalAppearance.setCape(SkinPreset.NO_CAPE);
			Settings s = Settings.get();
			s.activeCapeRef = null;
			s.save();
			toasts.show(Toast.Kind.OK, Icon.CHECK, Component.translatable("skinset.toast.cape", CapeChoices.label(ref)),
					Component.translatable("skinset.cape.applied_local", CapeChoices.label(ref)));
			return;
		}
		String token = minecraft.getUser().getAccessToken();
		String capeId = ref.startsWith("mojang:") ? ref.substring(7) : null;
		busy = true;
		dev.skinset.core.Net.run(() -> {
			try {
				CapeApi.setActive(token, capeId);
			} catch (SkinException e) {
				throw new CompletionException(e);
			}
		}).whenComplete((v, error) -> minecraft.execute(() -> {
			busy = false;
			if (error != null) {
				Throwable cause = error.getCause() != null ? error.getCause() : error;
				say(Component.translatable(cause instanceof SkinException e ? e.key() : "skinset.error.network").withStyle(ChatFormatting.RED));
				return;
			}
			OwnedCapes.setActive(capeId);
			// The account cape is now the truth, but the game keeps showing the skin it cached until it asks Mojang
			// again: show the new cape at once from the picture we already have (a restart shows the account's own).
			LocalAppearance.setCape(capeId == null ? SkinPreset.NO_CAPE : "mojang:" + capeId);
			Settings s = Settings.get();
			s.activeCapeRef = null;
			s.save();
			toasts.show(Toast.Kind.OK, Icon.CHECK, Component.translatable("skinset.toast.cape", CapeChoices.label(ref)),
					Component.translatable("skinset.cape.applied", CapeChoices.label(ref)));
		}));
	}

	private void confirmRemove() {
		List<String> refs = doomed();
		if (refs.isEmpty()) {
			return;
		}
		minecraft.setScreenAndShow(new ConfirmScreen(yes -> {
			minecraft.setScreenAndShow(this);
			if (yes) {
				remove(refs);
			}
		}, Component.translatable("skinset.delete.title"), refs.size() == 1
				? Component.translatable("skinset.delete.text", CapeChoices.label(refs.get(0)))
				: Component.translatable("skinset.delete_many.text", refs.size())));
	}

	private void remove(List<String> refs) {
		Settings s = Settings.get();
		for (String ref : refs) {
			if (ref.startsWith("local:")) {
				CapeStore.LocalCape c = CapeStore.get().byId(ref.substring(6));
				if (c != null) {
					CapeStore.get().remove(c);
				}
			} else if (ref.startsWith("optifine:")) {
				String nick = ref.substring(9);
				s.optifineCapes.removeIf(n -> n.equalsIgnoreCase(nick));
			} else if (s.providerCapes.remove(ref) == null) {
				continue;
			}
			if (ref.equals(s.activeCapeRef) || ref.equals(LocalAppearance.capeRef())) {
				// Also when a look put this cape on: a deleted cape must not stay on the player.
				s.activeCapeRef = null;
				LocalAppearance.setCape(null);
			}
		}
		s.save();
		marked.clear();
		selected = SkinPreset.NO_CAPE;
		rebuild();
	}

	private Ui.FlatEditBox nick;
	private long nickTypedAt;

	@Override
	public void tick() {
		// Check the typed name once typing pauses, not on every key.
		if (nickTypedAt != 0 && System.currentTimeMillis() - nickTypedAt > 450) {
			nickTypedAt = 0;
			checkOptifine(nick.getValue().trim());
		}
	}

	/** Looks the name up on OptiFine; a cape that exists is added to the list and selected (not worn). */
	private record Found(dev.skinset.cape.CapeProviders.Provider provider, String key, byte[] png) {
	}

	/**
	 * Enter in the name box: looks the player up in every cape service (OptiFine by name, the others by the UUID Mojang
	 * gives for it) and adds each cape found to the list; the last one is selected (not worn).
	 */
	private void findCapes(String name) {
		if (name.isEmpty()) {
			return;
		}
		if (!dev.skinset.cape.OptifineCapes.validNick(name)) {
			say(Component.translatable("skinset.error.no_player").withStyle(ChatFormatting.RED));
			return;
		}
		toasts.show(Toast.Kind.INFO, Icon.RECENT, Component.translatable("skinset.add.loading"));
		dev.skinset.core.Net.supply(() -> {
			List<Found> found = new java.util.ArrayList<>();
			String uuid = null;
			try {
				uuid = dev.skinset.core.SkinSources.uuidOf(name);
			} catch (SkinException ignored) {
				// Without a UUID only OptiFine (by name) can be asked.
			}
			for (var p : dev.skinset.cape.CapeProviders.Provider.values()) {
				String key = p.byName() ? name : uuid;
				if (key == null) {
					continue;
				}
				try {
					found.add(new Found(p, key, dev.skinset.cape.CapeProviders.fetch(p, key)));
				} catch (SkinException | RuntimeException ignored) {
					// This service has no cape for the player.
				}
			}
			return found;
		}).whenComplete((found, err) -> minecraft.execute(() -> {
			if (!name.equals(nick.getValue().trim())) {
				return; // the name changed meanwhile
			}
			if (err != null || found == null || found.isEmpty()) {
				say(Component.translatable("skinset.cape.none_found", name).withStyle(ChatFormatting.RED));
				return;
			}
			Settings s = Settings.get();
			String last = null;
			List<String> labels = new java.util.ArrayList<>();
			for (Found f : found) {
				String ref = f.provider().prefix + ":" + f.key();
				if (f.provider().byName()) {
					try {
						CapeTextures.register("optifine/" + name.toLowerCase(java.util.Locale.ROOT), f.png());
					} catch (java.io.IOException e) {
						continue;
					}
					if (s.optifineCapes.stream().noneMatch(n -> n.equalsIgnoreCase(name))) {
						s.optifineCapes.add(name);
					}
				} else if (!f.key().equalsIgnoreCase(dev.skinset.cape.CapeProviders.ownKey(f.provider()))) {
					s.providerCapes.put(ref, name); // its picture loads by itself when the card is drawn
				}
				labels.add(f.provider().label);
				last = ref;
			}
			s.save();
			rebuild();
			if (last != null) {
				selected = last;
				grid.scrollToEnd();
			}
			say(Component.translatable("skinset.cape.found_many", name, String.join(", ", labels)));
		}));
	}

	private void checkOptifine(String name) {
		if (name.isEmpty()) {
			return;
		}
		if (!dev.skinset.cape.OptifineCapes.validNick(name)) {
			say(Component.translatable("skinset.error.no_player").withStyle(ChatFormatting.RED));
			return;
		}
		toasts.show(Toast.Kind.INFO, Icon.RECENT, Component.translatable("skinset.add.loading"));
		dev.skinset.core.Net.supply(() -> {
			try {
				return dev.skinset.cape.OptifineCapes.fetch(name);
			} catch (SkinException e) {
				throw new CompletionException(e);
			}
		}).whenComplete((png, err) -> minecraft.execute(() -> {
			if (!name.equals(nick.getValue().trim())) {
				return; // the name changed meanwhile
			}
			if (err != null) {
				Throwable cause = err.getCause() != null ? err.getCause() : err;
				say(Component.translatable(cause instanceof SkinException s ? s.key() : "skinset.error.network").withStyle(ChatFormatting.RED));
				return;
			}
			try {
				CapeTextures.register("optifine/" + name.toLowerCase(java.util.Locale.ROOT), png);
			} catch (java.io.IOException e) {
				say(Component.translatable("skinset.error.not_png").withStyle(ChatFormatting.RED));
				return;
			}
			Settings s = Settings.get();
			if (s.optifineCapes.stream().noneMatch(n -> n.equalsIgnoreCase(name))) {
				s.optifineCapes.add(name);
				s.save();
			}
			rebuild();
			selected = "optifine:" + name;
			grid.scrollToEnd();
			say(Component.translatable("skinset.cape.found", name));
		}));
	}

	private void openOptifineEditor() {
		OptifineEditor.open(this, this::say);
	}

	/** Shows what happened as a plate: red text means a failure (a red plate), anything else a calm one. */
	private void say(Component text) {
		var color = text.getStyle().getColor();
		boolean bad = color != null && color.getValue() == net.minecraft.network.chat.TextColor.fromLegacyFormat(ChatFormatting.RED).getValue();
		toasts.show(bad ? Toast.Kind.ERROR : Toast.Kind.OK, bad ? Icon.CROSS : Icon.CHECK, text, text);
	}

	private final class CapeGrid extends CardGrid {
		private int lastCell = -1;
		private long lastClickAt;

		CapeGrid(Font font) {
			super(font);
		}

		@Override
		int cardCount() {
			return choices.size();
		}

		@Override
		int selectedIndex() {
			for (int i = 0; i < choices.size(); i++) {
				if (java.util.Objects.equals(choices.get(i).ref(), selected)) {
					return i;
				}
			}
			return -1;
		}

		@Override
		Component cardName(int index) {
			return choices.get(index).label();
		}

		/** A click chooses a cape, two in a row wear it (Ctrl/Shift do nothing special: capes are not marked). */
		@Override
		boolean cardClicked(int cell, boolean left, boolean modifier, boolean ignoredDoubleClick) {
			long now = System.currentTimeMillis();
			boolean twice = cell == lastCell && now - lastClickAt < 450;
			lastCell = twice ? -1 : cell;
			lastClickAt = now;
			String ref = choices.get(cell).ref();
			selected = ref;
			if (twice) { // no marking of several capes: a click chooses one, two in a row wear it
				applySelected();
			}
			return true;
		}

		@Override
		void clicked(int index) {
			selected = choices.get(index).ref();
		}

		@Override
		void moved(int index) {
			selected = choices.get(index).ref();
		}

		@Override
		void activated(int index) {
			applySelected();
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			anyMarks = !marked.isEmpty();
			super.extractWidgetRenderState(g, mouseX, mouseY, partialTick);
		}

		private boolean anyMarks;


		@Override
		void drawCard(GuiGraphicsExtractor g, int index, int x, int y, int w, int h, boolean hover) {
			CapeChoices.Choice c = choices.get(index);
			boolean isSelected = java.util.Objects.equals(c.ref(), selected);
			boolean isMarked = marked.contains(c.ref());
			boolean isWorn = java.util.Objects.equals(c.ref(), activeRef());
			drawStates(g, x, y, w, h, isSelected, isMarked, isWorn, anyMarks, hover);
			CapeTextures.Tex t = CapeChoices.texture(c.ref());
			int artH = h - 30;
			if (t != null && elytra) {
				// Elytra made from this cape: each wing's outer face is 10x20 at (36,2) (where Mojang capes paint it);
				// the right wing is the mirror image.
				int k = Math.max(1, t.width() / 64);
				int scale = Math.max(1, Math.min(artH / 20, (w - 10) / 20));
				int cx = x + w / 2;
				int top = y + 7 + (artH - 20 * scale) / 2;
				g.blit(RenderPipelines.GUI_TEXTURED, t.id(), cx - 10 * scale - 1, top, 36 * k, 2 * k, 10 * scale, 20 * scale,
						10 * k, 20 * k, t.width(), t.height());
				// The right wing: same pixels with u running backwards. (A negative pose scale would flip the quad's
				// winding and the GUI pipeline drops it, which is why only one wing showed.) 2px apart, so they read as two.
				float u0 = 46f * k / t.width();
				float u1 = 36f * k / t.width();
				float v0 = 2f * k / t.height();
				float v1 = 22f * k / t.height();
				g.blit(t.id(), cx + 1, top, cx + 1 + 10 * scale, top + 20 * scale, u0, u1, v0, v1);
			} else if (t != null) {
				int k = Math.max(1, t.width() / 64);
				// Front face of the cape: 10x16 at (1,1) in a 64x32 layout, scaled by the texture's resolution factor.
				int scale = Math.max(1, Math.min(artH / 16, (w - 16) / 10));
				g.blit(RenderPipelines.GUI_TEXTURED, t.id(), x + (w - 10 * scale) / 2, y + 7 + (artH - 16 * scale) / 2, k, k,
						10 * scale, 16 * scale, 10 * k, 16 * k, t.width(), t.height());
			} else if (SkinPreset.NO_CAPE.equals(c.ref())) {
				// An empty frame the size a cape would have on this card, crossed out.
				int scale = Math.max(1, Math.min(artH / 16, (w - 16) / 10));
				int cx = x + w / 2;
				int cy = y + 7 + artH / 2;
				g.outline(cx - 5 * scale, cy - 8 * scale, 10 * scale, 16 * scale, Ui.FAINT);
				int k = Math.max(1, (scale + 1) / 2);
				Icon.CROSS.draw(g, cx - Icon.CROSS.w * k / 2, cy - Icon.CROSS.h * k / 2, k, 0xFFFFFFFF);
			}
			if (isWorn && w >= 40) {
				// The green check of drawStates again: the picture above may reach into its corner.
				g.fill(x + w - 12, y + 3, x + w - 3, y + 12, 0xA0101312);
				Icon.CHECK.draw(g, x + w - 11, y + 4, 0xFF8FE07A);
			}
			// One line sits where the skin names do; two lines sit higher, so they never reach the bar along the bottom.
			int lines = Math.min(2, font.split(c.label(), w - 6).size());
			wrapped(g, c.label(), x + w / 2, y + h - 3 - 10 * Math.max(1, lines), w - 6, nameColor(isWorn, isSelected, isMarked, hover), 2);
		}
	}
}
