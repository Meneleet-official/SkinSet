package dev.skinset.client;

import dev.skinset.cape.CapeTextures;
import dev.skinset.core.CapeApi;
import dev.skinset.core.SkinException;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Capes owned by the Minecraft account. Loaded once per game session and shared by every screen, so switching
 * tabs does not hit the network again and a failed load can simply be retried.
 */
public final class OwnedCapes {
	public record Cape(String id, String alias, CapeTextures.Tex tex) {
	}

	public enum State { NOT_LOADED, LOADING, LOADED, FAILED }

	private static volatile List<Cape> capes = List.of();
	private static volatile State state = State.NOT_LOADED;
	private static volatile String activeId;
	private static volatile Component error = Component.empty();

	private OwnedCapes() {
	}

	public static List<Cape> list() {
		return capes;
	}

	public static State state() {
		return state;
	}

	public static Component error() {
		return error;
	}

	/** Id of the cape that is active on the account, or null. */
	public static String activeId() {
		return activeId;
	}

	public static void setActive(String id) {
		activeId = id;
	}

	public static Cape byId(String id) {
		for (Cape c : capes) {
			if (c.id().equals(id)) {
				return c;
			}
		}
		return null;
	}

	/** The account the capes in the list belong to. */
	private static volatile String loadedFor;

	/**
	 * Render thread. Starts a load unless one is running or done (pass force to reload). When another Minecraft account
	 * is in use than the one the list was loaded for, nothing of the old account stays and the new one is loaded.
	 */
	public static void load(boolean force) {
		String account = dev.skinset.core.PresetStore.currentAccount();
		boolean other = loadedFor != null && !account.equals(loadedFor);
		if (other) {
			for (Cape c : capes) {
				CapeTextures.release("mojang/" + c.id().toLowerCase(Locale.ROOT)); // the old account's capes are not shown any more
			}
			capes = List.of();
			activeId = null;
			error = Component.empty();
			state = State.NOT_LOADED;
		}
		if (!other && (state == State.LOADING || (state == State.LOADED && !force))) {
			return;
		}
		loadedFor = account;
		state = State.LOADING;
		Minecraft mc = Minecraft.getInstance();
		String token = mc.getUser().getAccessToken();
		dev.skinset.core.Net.supply(() -> {
			try {
				List<CapeApi.Owned> list = CapeApi.list(token);
				List<byte[]> images = new ArrayList<>();
				for (CapeApi.Owned c : list) {
					try {
						images.add(CapeApi.download(c.url()));
					} catch (SkinException e) {
						images.add(null);
					}
				}
				return new Object[] { list, images };
			} catch (SkinException e) {
				throw new java.util.concurrent.CompletionException(e);
			}
		}).whenComplete((result, err) -> mc.execute(() -> {
			if (!account.equals(loadedFor)) {
				return; // the answer is for an account that is no longer in use; the load for the new one has its own
			}
			if (err != null) {
				Throwable cause = err.getCause() != null ? err.getCause() : err;
				error = Component.translatable(cause instanceof SkinException s ? s.key() : "skinset.error.network");
				state = State.FAILED;
				return;
			}
			@SuppressWarnings("unchecked")
			List<CapeApi.Owned> list = (List<CapeApi.Owned>) result[0];
			@SuppressWarnings("unchecked")
			List<byte[]> images = (List<byte[]>) result[1];
			List<Cape> built = new ArrayList<>();
			String active = null;
			for (int i = 0; i < list.size(); i++) {
				CapeApi.Owned c = list.get(i);
				CapeTextures.Tex tex = null;
				try {
					if (images.get(i) != null) {
						tex = CapeTextures.register("mojang/" + c.id().toLowerCase(Locale.ROOT), images.get(i));
					}
				} catch (java.io.IOException ignored) {
				}
				if (c.active()) {
					active = c.id();
				}
				built.add(new Cape(c.id(), c.alias(), tex));
			}
			capes = built;
			activeId = active;
			state = State.LOADED;
		}));
	}
}
