package dev.skinset.client;

import dev.skinset.core.CapeApi;
import dev.skinset.core.PresetStore;
import dev.skinset.core.Settings;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinPreset;
import dev.skinset.core.SkinUploader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerModelPart;

import java.util.concurrent.CompletableFuture;

/**
 * Applies a look: instantly on this machine (skin, cape, outer layers), then to the Minecraft account in the background.
 * Temporary limits (rate limit, network) are retried automatically, less and less often, with the latest choice only;
 * after a few failures, and on hard errors, it stops and tells the player.
 */
public final class AppearanceService {
	private static final long RETRY_MS = 30_000;
	private static final long MAX_RETRY_MS = 8 * 60_000;
	private static final long MAX_SERVER_WAIT_MS = 60 * 60_000;
	/** The first try and five retries, about a quarter of an hour in all. */
	private static final int MAX_FAILURES = 6;

	private static int failures;
	/** The picture and arm model that already reached Mojang: a retry after a failed cape change must not send them again. */
	private static volatile String skinSent;
	private static volatile SkinPreset pending;
	private static volatile boolean working;
	private static boolean restored;
	private static volatile long nextTry;
	private static volatile Component status = Component.empty();

	private AppearanceService() {
	}

	public static Component status() {
		return status;
	}

	public static boolean syncing() {
		return pending != null;
	}

	/** Render thread. */
	public static void apply(SkinPreset p) {
		LocalAppearance.show(p);
		applyLayers(p);
		if (OfflineMode.active()) {
			// Nothing to change at Mojang for an offline account: the look stays on this client, and is put back at launch.
			pending = null;
			PresetStore.get().setAppliedId(p.id);
			Settings.get().save();
			status = Component.translatable("skinset.status.offline", p.name).withStyle(ChatFormatting.GREEN);
			return;
		}
		pending = p;
		nextTry = 0;
		failures = 0;
		skinSent = null;
		status = Component.translatable("skinset.status.local");
	}

	/** How long to wait after the given number of failures in a row: doubling from 30 s, or longer if the server asked for it. */
	public static long retryDelayMs(int failures, long retryAfterMs) {
		long backoff = Math.min(MAX_RETRY_MS, RETRY_MS << Math.max(0, Math.min(failures - 1, 10)));
		return Math.max(backoff, Math.min(retryAfterMs, MAX_SERVER_WAIT_MS));
	}

	private static void applyLayers(SkinPreset p) {
		if (p.layersOn == null) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		for (PlayerModelPart part : PlayerModelPart.values()) {
			if (part != PlayerModelPart.CAPE) {
				mc.options.setModelPart(part, p.layersOn.contains(part.getSerializedName()));
			}
		}
		mc.options.save();
	}

	/** A look was deleted: do not sync it and do not keep showing it. */
	public static void forget(SkinPreset p) {
		if (pending != null && pending.id.equals(p.id)) {
			pending = null;
		}
		LocalAppearance.forget(p);
	}

	/** Client tick. Starts the account sync when it is allowed to. */
	public static void tick(Minecraft mc) {
		if (!restored && mc.getUser() != null) {
			restored = true;
			if (OfflineMode.active()) {
				// An offline account has no skin of its own at Mojang: wear the one it wore last.
				SkinPreset known = LocalAppearance.knownLook();
				if (known != null) {
					LocalAppearance.show(known);
				}
			}
		}
		SkinPreset p = pending;
		if (p == null || working || System.currentTimeMillis() < nextTry || SkinUploader.secondsLeft() > 0) {
			return;
		}
		working = true;
		status = Component.translatable("skinset.applying");
		String token = mc.getUser().getAccessToken();
		// Snapshot everything on the render thread so an edit made meanwhile can never produce a torn upload.
		byte[] png;
		try {
			png = PresetStore.get().read(p);
		} catch (java.io.IOException e) {
			working = false;
			pending = null;
			status = Component.translatable("skinset.status.local_only", Component.translatable("skinset.error.io")).withStyle(ChatFormatting.RED);
			return;
		}
		boolean slim = p.slim();
		String cape = p.cape;
		CompletableFuture.runAsync(() -> {
			try {
				String skin = PresetStore.hash(png) + (slim ? ":slim" : ":wide");
				if (!skin.equals(skinSent)) {
					SkinUploader.upload(token, slim, png);
					skinSent = skin;
				}
				if (cape != null && (cape.startsWith("mojang:") || SkinPreset.NO_CAPE.equals(cape))) {
					CapeApi.setActive(token, cape.startsWith("mojang:") ? cape.substring(7) : null);
				}
				finish(p, null);
			} catch (SkinException e) {
				finish(p, e);
			} catch (Exception e) {
				finish(p, new SkinException("skinset.error.io", e));
			}
		});
	}

	private static void finish(SkinPreset p, SkinException error) {
		Minecraft.getInstance().execute(() -> {
			working = false;
			if (pending != p) {
				return; // a newer choice replaced this one while it was in flight; it syncs next
			}
			if (error == null) {
				pending = null;
				Settings s = Settings.get();
				PresetStore.get().setAppliedId(p.id);
				s.save();
				status = Component.translatable("skinset.applied", p.name).withStyle(ChatFormatting.GREEN);
				return;
			}
			String key = error.key();
			dev.skinset.core.Log.LOG.warn("Account sync failed: {}", key, error.getCause());
			boolean cooldown = key.equals("skinset.error.cooldown");
			boolean temporary = cooldown || key.equals("skinset.error.rate_limited") || key.equals("skinset.error.network");
			if (temporary && !cooldown) {
				failures++;
			}
			if (temporary && failures < MAX_FAILURES) {
				nextTry = System.currentTimeMillis() + retryDelayMs(failures, error.retryAfterMs());
				status = Component.translatable("skinset.status.retry", Component.translatable(key));
			} else {
				// Not temporary, or it has gone on too long: keep the local look, stop trying, tell the player why.
				pending = null;
				status = Component.translatable("skinset.status.local_only", Component.translatable(key)).withStyle(ChatFormatting.RED);
			}
		});
	}
}
