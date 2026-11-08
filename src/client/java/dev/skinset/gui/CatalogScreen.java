package dev.skinset.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinImages;
import dev.skinset.core.SkinSources;
import net.minecraft.ChatFormatting;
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
 * every section. Dropping PNG files on the window adds your own skins, as on the Import tab.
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
	private Button filterButton;
	private Grid grid;
	private Component status = Component.empty();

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
		TabBar.addSkinTabs(this, parent, importer, TabBar.AddTab.CATALOG, this::addRenderableWidget);
		Button back = Chrome.button("gui.back", b -> onClose(), this::addRenderableWidget);
		Chrome.footer(this, font, List.of(), List.of(back));

		String old = search == null ? "" : search.getValue();
		search = addRenderableWidget(new Ui.FlatEditBox(font, x, top, Math.max(80, w - 100), 20, Component.translatable("skinset.search")));
		search.setHint(Component.translatable("skinset.search").withStyle(ChatFormatting.DARK_GRAY));
		search.setMaxLength(32);
		search.setValue(old);
		search.setResponder(s -> {
			query = s.trim().toLowerCase(Locale.ROOT);
			refilter();
		});
		filterButton = addRenderableWidget(Ui.builder(Component.empty(), b -> {
			filter = (filter + 1) % 3;
			refilter();
			updateFilterText();
		}).bounds(x + w - 96, top, 96, 20).build());
		updateFilterText();

		// Sections as tabs under the search (only when there is more than the built-in one).
		int gridTop = top + 26;
		if (sections.size() > 1) {
			int rowY = gridTop;
			int tabX = x;
			for (int i = -1; i < sections.size(); i++) {
				int index = i;
				Component label = i < 0 ? Component.translatable("skinset.catalog.all") : Component.literal(sections.get(i).name());
				Ui.FlatButton tab = Ui.button(label, Ui.Style.TAB, b -> {
					section = index;
					refilter();
					rebuildWidgets();
				});
				tab.setSelected(i == section);
				int tabW = Math.min(150, font.width(label) + 16);
				if (tabX + tabW > x + w && tabX > x) { // more sections than fit in a row: the tabs wrap
					tabX = x;
					rowY += 22;
				}
				tab.setRectangle(tabW, 18, tabX, rowY);
				addRenderableWidget(tab);
				tabX += tabW + 2;
			}
			gridTop = rowY + 22;
		}

		grid = addRenderableWidget(new Grid(font));
		grid.setX(x);
		grid.setY(gridTop);
		grid.setWidth(w);
		grid.setHeight(Chrome.footerTop(this) - Chrome.PAD - grid.getY());
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, 0);
	}

	private void updateFilterText() {
		filterButton.setMessage(Component.translatable(switch (filter) {
			case 1 -> "skinset.model.wide";
			case 2 -> "skinset.model.slim";
			default -> "skinset.filter.all";
		}));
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
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		if (shown.isEmpty()) {
			g.centeredText(font, Component.translatable("skinset.no_match"), width / 2, grid.getY() + 30, Chrome.MUTED);
		}
		// The hint (how to add your own skins) or an error on the left of the footer, where it does not cover any card.
		boolean error = !status.getString().isEmpty();
		Component text = error ? status : Component.translatable("skinset.catalog.drop");
		g.text(font, font.substrByWidth(text, width - 3 * Chrome.PAD - 80).getString(), Chrome.PAD,
				Chrome.footerTop(this) + (Chrome.FOOTER - 8) / 2, error ? Chrome.WHITE : Chrome.MUTED, false);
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

	private void pick(Entry e) {
		try {
			byte[] png;
			try (java.io.InputStream in = minecraft.getResourceManager().getResourceOrThrow(e.tex()).open()) {
				png = in.readAllBytes();
			}
			importer.accept(new SkinSources.Fetched(e.label(), e.slim() ? "slim" : "wide", png));
			minecraft.setScreenAndShow(parent);
		} catch (SkinException ex) {
			status = Component.translatable(ex.key()).withStyle(ChatFormatting.RED);
		} catch (Exception ex) {
			status = Component.translatable("skinset.error.io").withStyle(ChatFormatting.RED);
		}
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
			pick(shown.get(index));
		}

		@Override
		void drawCard(GuiGraphicsExtractor g, int index, int x, int y, int w, int h, boolean hover) {
			Entry e = shown.get(index);
			int boxTop = y + 4;
			int boxBottom = y + h - 24;
			figure.draw(g, e.tex(), e.slim(), x, w, boxTop, boxBottom, hover);
			g.centeredText(font, fit(e.label(), w - 6), x + w / 2, y + h - 21, hover ? ACCENT : MUTED);
			g.centeredText(font, fit(Component.translatable(e.slim() ? "skinset.model.slim" : "skinset.model.wide").getString(), w - 6),
					x + w / 2, y + h - 11, 0xFF707070);
		}
	}
}
