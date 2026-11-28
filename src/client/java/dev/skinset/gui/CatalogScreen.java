package dev.skinset.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinImages;
import dev.skinset.core.SkinSources;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.ChatFormatting;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Catalog of ready-made skins, in sections. "Mojang Studios" is the standard characters shipped with the game; resource
 * packs add their own sections with a file {@code assets/<namespace>/skinset/catalog/<name>.json}:
 * <pre>
 * { "name": "My section", "skins": [ { "name": "Hero", "model": "slim", "texture": "mypack:textures/skins/hero.png" } ] }
 * </pre>
 * ("model" is "wide" or "slim" and may be left out, then it is worked out from the picture; the texture must be a 64x64
 * skin under {@code textures/} so the game loads it). Nothing is downloaded. Search and Classic/Slim filter apply to
 * every section. Dropping PNG files on the window adds your own skins, as on the Import tab. On the skin library a click
 * marks a skin, Shift/Ctrl-click marks a range, a double click adds at once and "Add (N)" adds all the marked ones; from
 * the look editor a click picks one skin immediately.
 */
final class CatalogScreen extends Screen {
	private static final String[] NAMES = { "steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri" };
	private static final String PACK_FOLDER = "skinset/catalog";

	private record Entry(String label, boolean slim, Identifier tex, int section) {
	}

	private record Section(String name, List<Entry> entries) {
	}

	private final Screen parent;
	private final AddSkinScreen.Importer importer;
	private final List<Section> sections = new ArrayList<>();
	private final List<Entry> all = new ArrayList<>();
	private final List<Entry> shown = new ArrayList<>();
	/** -1 = every section. Kept while the game runs, so coming back shows the section you were in. */
	private static int section = -1;
	private int filter; // 0 all, 1 classic, 2 slim
	private String query = "";
	private EditBox search;
	private Grid grid;
	private Component status = Component.empty();
	/** Skins marked for adding together (multi mode only). Kept across sections, search and resizes. */
	private final java.util.Set<Entry> marked = new java.util.LinkedHashSet<>();
	private Button addButton;
	private Button back;
	private int lastClicked = -1;
	/** Where the divider before the arm model stands, the top of that row, and whether its name fits. */
	private int dividerX;
	private int modelTop;
	private boolean caption;

	CatalogScreen(Screen parent, AddSkinScreen.Importer importer) {
		super(Component.translatable("skinset.add.title"));
		this.parent = parent;
		this.importer = importer;
		loadSections();
		if (section >= sections.size()) {
			section = -1;
		}
		refilter();
	}

	/** The built-in section first, then one per catalog file in the resource packs. */
	private void loadSections() {
		Section mojang = new Section(Component.translatable("skinset.catalog.mojang").getString(), new ArrayList<>());
		sections.add(mojang);
		for (String n : NAMES) {
			for (boolean slim : new boolean[] { false, true }) {
				mojang.entries().add(new Entry(Character.toUpperCase(n.charAt(0)) + n.substring(1), slim, Identifier.fromNamespaceAndPath("minecraft",
						"textures/entity/player/" + (slim ? "slim" : "wide") + "/" + n + ".png"), 0));
			}
		}
		var manager = net.minecraft.client.Minecraft.getInstance().getResourceManager();
		List<Identifier> files = new ArrayList<>(manager.listResources(PACK_FOLDER, id -> id.getPath().endsWith(".json")).keySet());
		files.sort(java.util.Comparator.comparing(Identifier::toString));
		for (Identifier file : files) {
			try (var reader = new InputStreamReader(manager.getResourceOrThrow(file).open(), StandardCharsets.UTF_8)) {
				Section s = readSection(manager, JsonParser.parseReader(reader).getAsJsonObject(), sections.size());
				if (!s.entries().isEmpty()) {
					sections.add(s);
				}
			} catch (Exception e) {
				// A broken catalog file of a pack is skipped; the others still show.
			}
		}
		// Collections in the NCL Skins layout (wide/slim folders), one section per pack collection.
		Section current = null;
		String currentCollection = null;
		for (dev.skinset.client.PackCollections.Skin skin : dev.skinset.client.PackCollections.skins()) {
			if (!skin.collection().equals(currentCollection)) {
				currentCollection = skin.collection();
				current = new Section(dev.skinset.client.PackCollections.collectionName(currentCollection), new ArrayList<>());
				sections.add(current);
			}
			current.entries().add(new Entry(dev.skinset.client.PackCollections.skinName(skin), skin.slim(), skin.tex(), sections.size() - 1));
		}
		for (Section s : sections) {
			all.addAll(s.entries());
		}
	}

	private static Section readSection(net.minecraft.server.packs.resources.ResourceManager manager, JsonObject json, int index) {
		String name = json.has("name") ? json.get("name").getAsString() : "?";
		List<Entry> entries = new ArrayList<>();
		for (JsonElement el : json.getAsJsonArray("skins")) {
			try {
				JsonObject o = el.getAsJsonObject();
				Identifier tex = Identifier.tryParse(o.get("texture").getAsString());
				if (tex == null) {
					continue;
				}
				boolean slim;
				if (o.has("model")) {
					slim = "slim".equalsIgnoreCase(o.get("model").getAsString());
				} else {
					try (var in = manager.getResourceOrThrow(tex).open()) {
						slim = SkinImages.normalize(in.readAllBytes()).slimGuess();
					}
				}
				entries.add(new Entry(o.get("name").getAsString(), slim, tex, index));
			} catch (Exception e) {
				// This skin of the pack is skipped.
			}
		}
		return new Section(name, entries);
	}

	@Override
	protected void init() {
		int x = Chrome.PAD;
		int w = width - 2 * Chrome.PAD;
		int top = Chrome.contentTop() + Chrome.PAD;
		int tabsEnd = TabBar.addSkinTabs(this, parent, importer, TabBar.AddTab.CATALOG, true, this::addRenderableWidget);
		back = Chrome.button("gui.cancel", b -> onClose(), this::addRenderableWidget); // as on the Import tab of the same flow
		addButton = Chrome.button("skinset.review.import", Ui.Style.PRIMARY, b -> addMarked(), this::addRenderableWidget);
		// Sized for a big count, so the footer reserves enough width whatever the number grows to.
		addButton.setMessage(Component.translatable("skinset.review.import", 999));
		Chrome.footer(this, font, List.of(), multi() ? List.of(addButton, back) : List.of(back));
		addButton.visible = false;

		// Search in the top bar, right of the tabs, where every tab with a list has it.
		String old = search == null ? "" : search.getValue();
		search = addRenderableWidget(Chrome.searchBox(this, font, tabsEnd, Component.translatable("skinset.search"), 32));
		search.setValue(old);
		search.setResponder(s -> {
			query = s.trim().toLowerCase(Locale.ROOT);
			refilter();
		});

		// The sections at the left, as on every screen with a list (in more rows when there are many).
		List<SectionBar.Item> items = new ArrayList<>();
		for (int i = -1; i < sections.size(); i++) {
			int index = i;
			items.add(new SectionBar.Item(i < 0 ? Component.translatable("skinset.catalog.all") : Component.literal(sections.get(i).name()), i < 0 ? Icon.ALL : null, i == section, () -> {
				section = index;
				refilter();
				rebuildWidgets();
			}));
		}
		// The arm model at the right end of the same row, set apart by a divider and its name: a choice of three with one
		// always lit ("All" = no filter), the same control as the arm model in the editor and the main hand.
		Ui.Choice<Integer> models = new Ui.Choice<>(List.of(0, 1, 2),
				k -> Component.translatable(k == 0 ? "skinset.filter.all" : k == 1 ? "skinset.model.wide" : "skinset.model.slim"),
				() -> filter, k -> {
					filter = k;
					refilter();
				});
		int modelsW = models.naturalWidth(font);
		int modelsX = x + w - modelsW;
		// The name ("Arm model") tells this "All" from the sections' one; on a narrow window it gives way to the sections.
		int captionW = font.width(Component.translatable("skinset.editor.model")) + 6;
		// When the sections do not fit beside the arm model and too little room is left there for them to wrap in (a narrow
		// window), the arm model gets a row of its own under the sections.
		boolean ownRow = SectionBar.naturalWidth(items) + 9 + modelsW > w && modelsX - 9 - x < 100;
		caption = (ownRow ? 0 : SectionBar.naturalWidth(items) + 9) + captionW + modelsW <= w;
		dividerX = modelsX - (caption ? captionW : 0) - 5;
		// Sections first, so the row of sections starts exactly as on the other screens.
		SectionBar.Row bar = SectionBar.add(this::addRenderableWidget, x, top, ownRow ? x + w : dividerX - 4, items);
		modelTop = ownRow ? bar.bottom() + SectionBar.BELOW : top;
		models.layout(modelsX, modelTop, modelsW, SectionBar.HEIGHT).addTo(this::addRenderableWidget);
		int gridTop = (ownRow ? modelTop + SectionBar.HEIGHT : bar.bottom()) + SectionBar.BELOW;

		grid = addRenderableWidget(new Grid(font));
		grid.setX(x);
		grid.setY(gridTop);
		grid.setWidth(w);
		grid.setHeight(Math.max(32 + 28, Chrome.footerTop(this) - Chrome.PAD - grid.getY())); // room for one whole card at least
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, 0);
	}

	private void refilter() {
		shown.clear();
		for (Entry e : all) {
			if ((section < 0 || e.section() == section) && (filter == 0 || (filter == 1) != e.slim())
					&& (query.isEmpty() || e.label().toLowerCase(Locale.ROOT).contains(query))) {
				shown.add(e);
			}
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		addButton.visible = multi() && !marked.isEmpty();
		addButton.setMessage(Component.translatable("skinset.review.import", marked.size()));
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		// The divider before the arm model, like the one before the library's path, and the choice's name.
		g.fill(dividerX, modelTop + 3, dividerX + 1, modelTop + SectionBar.HEIGHT - 3, Ui.BORDER);
		if (caption) {
			g.text(font, Component.translatable("skinset.editor.model"), dividerX + 5, modelTop + (SectionBar.HEIGHT - 8) / 2, Ui.DIM, false);
		}
		if (shown.isEmpty()) {
			// In the middle of the list, as on the library.
			Ui.centered(g, font, Component.translatable("skinset.no_match"), grid.getX() + grid.getWidth() / 2, grid.getY() + grid.getHeight() / 2 - 10,
					grid.getWidth(), Ui.MUTED);
		}
		// The hint (how to add your own skins) or an error on the left of the footer, where it does not cover any card or button.
		boolean error = !status.getString().isEmpty();
		Component text = error ? status : Component.translatable("skinset.catalog.drop");
		int leftmost = back.getX();
		if (addButton.visible) {
			leftmost = Math.min(leftmost, addButton.getX());
		}
		Chrome.hint(g, font, this, text, Chrome.PAD, leftmost - Chrome.PAD, error ? Ui.MUTED : Ui.DIM);
	}

	/** Files dropped on the catalog go to the import, as on its own tab. */
	@Override
	public void onFilesDrop(List<Path> files) {
		AddSkinScreen add = new AddSkinScreen(parent, importer);
		minecraft.setScreenAndShow(add);
		add.onFilesDrop(files);
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}

	/** Several skins can be marked and added at once only on the skin library; the look editor picks one at a click. */
	private boolean multi() {
		return parent instanceof SkinSetScreen;
	}

	private SkinSources.Fetched fetched(Entry e) throws Exception {
		byte[] png;
		try (java.io.InputStream in = minecraft.getResourceManager().getResourceOrThrow(e.tex()).open()) {
			png = in.readAllBytes();
		}
		return new SkinSources.Fetched(e.label(), e.slim() ? "slim" : "wide", png);
	}

	private void fail(Exception ex) {
		status = ex instanceof SkinException se
				? Component.translatable(se.key()).withStyle(ChatFormatting.RED)
				: Component.translatable("skinset.error.io").withStyle(ChatFormatting.RED);
	}

	private void pick(Entry e) {
		try {
			importer.accept(fetched(e));
			minecraft.setScreenAndShow(parent);
		} catch (Exception ex) {
			fail(ex);
		}
	}

	/** Adds every marked skin, in catalog order; one that fails is skipped. Back to the library when at least one went in. */
	private void addMarked() {
		int added = 0;
		Exception failure = null;
		for (Entry e : all) {
			if (!marked.contains(e)) {
				continue;
			}
			try {
				importer.accept(fetched(e));
				added++;
			} catch (Exception ex) {
				failure = ex;
			}
		}
		if (added > 0) {
			minecraft.setScreenAndShow(parent);
		} else if (failure != null) {
			fail(failure);
		}
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == InputConstants.KEY_ESCAPE && search != null && search.isFocused() && !search.getValue().isEmpty()) {
			search.setValue(""); // Esc empties the search first, as on the library
			setFocused(null);
			return true;
		}
		if (event.key() == InputConstants.KEY_ESCAPE && !marked.isEmpty() && !(search != null && search.isFocused())) {
			marked.clear();
			lastClicked = -1;
			return true;
		}
		return super.keyPressed(event);
	}

	private final class Grid extends CardGrid {
		private final CardFigure figure = new CardFigure();

		Grid(Font font) {
			super(font);
		}

		@Override
		int cardCount() {
			return shown.size();
		}

		@Override
		void clicked(int index) {
			Entry e = shown.get(index);
			if (multi()) {
				if (!marked.remove(e)) {
					marked.add(e);
				}
				lastClicked = index;
			} else {
				pick(e);
			}
		}

		@Override
		boolean cardClicked(int cell, boolean left, boolean modifier, boolean doubleClick) {
			if (!left) {
				return super.cardClicked(cell, left, modifier, doubleClick);
			}
			if (!multi()) {
				pick(shown.get(cell));
				return true;
			}
			if (doubleClick) {
				marked.add(shown.get(cell));
				addMarked();
			} else if (modifier && lastClicked >= 0 && lastClicked < shown.size()) {
				int from = Math.min(lastClicked, cell);
				int to = Math.max(lastClicked, cell);
				for (int i = from; i <= to; i++) {
					marked.add(shown.get(i));
				}
				lastClicked = cell;
			} else {
				clicked(cell);
			}
			return true;
		}

		@Override
		void drawCard(GuiGraphicsExtractor g, int index, int x, int y, int w, int h, boolean hover) {
			Entry e = shown.get(index);
			boolean isMarked = multi() && marked.contains(e);
			if (multi()) {
				drawStates(g, x, y, w, h, false, isMarked, false, !marked.isEmpty(), hover);
				drawMarks(g, x, y, true, isMarked, false, false, false, false);
			}
			int boxTop = y + 4;
			int boxBottom = y + h - 24;
			figure.draw(g, e.tex(), e.slim(), x, w, boxTop, boxBottom, hover);
			Ui.centered(g, font, Component.literal(e.label()), x + w / 2, y + h - 21, w - 6, nameColor(false, false, isMarked, hover));
			Ui.centered(g, font, Component.translatable(e.slim() ? "skinset.model.slim" : "skinset.model.wide"), x + w / 2, y + h - 11, w - 6, Ui.DIM);
		}
	}
}
