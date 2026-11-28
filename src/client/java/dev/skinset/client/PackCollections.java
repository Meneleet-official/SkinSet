package dev.skinset.client;

import dev.skinset.cape.CapeTextures;
import dev.skinset.core.CapeImages;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Skin and cape collections that resource packs bring, in the layout NCL Skins uses (so packs made for it work here):
 * {@code assets/<collection>/textures/entity/player/{wide,slim}/<skin>.png} and
 * {@code assets/<collection>/textures/entity/cape/<cape>.png}, named by {@code nclskins.<collection>...} language keys.
 * SkinSet's own catalog files ({@code skinset/catalog/*.json}) work alongside. Capes are used as "pack:COLLECTION:ID".
 */
public final class PackCollections {
	public record Skin(String collection, String id, boolean slim, Identifier tex) {
	}

	public record Cape(String collection, String id, Identifier tex) {
		public String ref() {
			return "pack:" + collection + ":" + id;
		}
	}

	private static final Pattern SKIN = Pattern.compile("textures/entity/player/(wide|slim)/([a-z0-9_\\-]+)\\.png");
	private static final Pattern CAPE = Pattern.compile("textures/entity/cape/([a-z0-9_\\-]+)\\.png");

	private static String scanned;
	private static boolean stale = true;
	private static long checkedAt;
	/** Packs change only through a resource reload, which takes seconds: looking at them more than twice a second is pointless. */
	private static final long CHECK_EVERY_MS = 500;
	private static List<Skin> skins = List.of();
	private static List<Cape> capes = List.of();

	private PackCollections() {
	}

	/** Called when resources were reloaded (the next lookup scans the packs again). */
	public static void invalidate() {
		stale = true;
	}

	/** Looks through the active packs again only after a resource reload: the pack list is compared at most twice a second. */
	private static void scan() {
		long now = System.currentTimeMillis();
		if (!stale && now - checkedAt < CHECK_EVERY_MS) {
			return;
		}
		checkedAt = now;
		stale = false;
		ResourceManager manager = Minecraft.getInstance().getResourceManager();
		// The game keeps one resource manager and swaps the packs inside it on a reload, so the active packs are the key.
		String packs = manager.listPacks().map(net.minecraft.server.packs.PackResources::packId).collect(java.util.stream.Collectors.joining("|"));
		if (packs.equals(scanned)) {
			return;
		}
		scanned = packs;
		CapeTextures.clearFailures();
		List<Skin> s = new ArrayList<>();
		for (Identifier file : manager.listResources("textures/entity/player", id -> id.getPath().endsWith(".png")).keySet()) {
			Matcher m = SKIN.matcher(file.getPath());
			if (m.matches() && !"minecraft".equals(file.getNamespace())) {
				s.add(new Skin(file.getNamespace(), m.group(2), "slim".equals(m.group(1)), file));
			}
		}
		s.sort(java.util.Comparator.comparing(Skin::collection).thenComparing(Skin::id).thenComparing(Skin::slim));
		List<Cape> c = new ArrayList<>();
		for (Identifier file : manager.listResources("textures/entity/cape", id -> id.getPath().endsWith(".png")).keySet()) {
			Matcher m = CAPE.matcher(file.getPath());
			if (m.matches() && !"minecraft".equals(file.getNamespace())) {
				c.add(new Cape(file.getNamespace(), m.group(1), file));
			}
		}
		c.sort(java.util.Comparator.comparing(Cape::collection).thenComparing(Cape::id));
		skins = s;
		capes = c;
	}

	public static List<Skin> skins() {
		scan();
		return skins;
	}

	public static List<Cape> capes() {
		scan();
		return capes;
	}

	public static String collectionName(String collection) {
		return translated("nclskins." + collection + ".name", pretty(collection));
	}

	public static String skinName(Skin s) {
		return translated("nclskins." + s.collection + ".skin." + s.id + ".name", pretty(s.id));
	}

	public static String capeName(Cape c) {
		return translated("nclskins." + c.collection + ".cape." + c.id + ".name", pretty(c.id));
	}

	/** The cape for a "pack:COLLECTION:ID" reference, or null. */
	public static Cape capeOf(String ref) {
		if (ref == null || !ref.startsWith("pack:")) {
			return null;
		}
		for (Cape c : capes()) {
			if (c.ref().equals(ref)) {
				return c;
			}
		}
		return null;
	}

	/** Render thread. The cape's picture (first frame of a stacked animation), or null if it cannot be read. */
	public static CapeTextures.Tex capeTexture(String ref) {
		Cape cape = capeOf(ref);
		if (cape == null) {
			return null;
		}
		String key = "pack/" + cape.collection + "/" + cape.id;
		CapeTextures.Tex cached = CapeTextures.get(key);
		if (cached != null || CapeTextures.failed(key)) {
			return cached;
		}
		try (var in = Minecraft.getInstance().getResourceManager().getResourceOrThrow(cape.tex).open()) {
			byte[] png = in.readAllBytes();
			BufferedImage image = dev.skinset.core.SkinImages.decode(png, 16_000_000, "skinset.error.too_large");
			if (image != null && image.getHeight() >= image.getWidth()) {
				// Stacked frames: only the first one.
				BufferedImage first = image.getSubimage(0, 0, image.getWidth(), image.getWidth() / 2);
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				javax.imageio.ImageIO.write(first, "png", out);
				png = out.toByteArray();
			}
			return CapeTextures.register(key, CapeImages.padToCapeCanvas(png));
		} catch (Exception e) {
			CapeTextures.markFailed(key); // not decoded again every frame, until the packs change
			return null;
		}
	}

	private static String translated(String key, String fallback) {
		return net.minecraft.locale.Language.getInstance().has(key) ? I18n.get(key) : fallback;
	}

	/** "my_cool-skin" -> "My Cool Skin". */
	private static String pretty(String id) {
		StringBuilder out = new StringBuilder();
		for (String word : id.split("[_\\-]+")) {
			if (!word.isEmpty()) {
				out.append(out.length() == 0 ? "" : " ").append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1));
			}
		}
		return out.toString();
	}
}
