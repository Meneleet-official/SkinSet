package dev.skinset.client;

import dev.skinset.core.Log;
import dev.skinset.core.Net;
import dev.skinset.refresh.HttpSessionFetcher;
import dev.skinset.refresh.SessionFetcher;
import dev.skinset.refresh.Textures;
import net.minecraft.client.Minecraft;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Glue for {@link SessionPoller}: after a new skin reached the account, fetches our own signed profile from Mojang (from
 * this machine's address) and hands it to the server, so it need not ask Mojang itself. The frame holds only what the
 * session server shows to anyone, so it is sent whatever the "share looks" setting says.
 */
public final class SessionRefresh {
	private record Armed(Textures before) {
	}

	private static final SessionFetcher FETCHER = new HttpSessionFetcher("SkinSet-Client (https://github.com/Meneleet-official/SkinSet)");
	private static final AtomicInteger RUN = new AtomicInteger();
	/** Set (off the render thread) just before something is uploaded; consumed by the next {@link #begin()}. */
	private static volatile Armed armed;

	private SessionRefresh() {
	}

	/** Remembers the look the account has now. Blocking: call from the upload thread, before the upload. */
	static void arm(UUID id) {
		Textures before = null;
		try {
			SessionFetcher.Answer answer = id == null ? null : FETCHER.fetch(id);
			before = answer == null || answer.profile() == null ? null : Textures.decode(answer.profile().value());
		} catch (RuntimeException e) {
			Log.LOG.debug("Could not read the current profile: {}", e.toString());
		}
		armed = new Armed(before);
	}

	/** Nothing is going to the account: nothing to poll for. */
	static void disarm() {
		armed = null;
	}

	/** The skin hash of the account profile the game holds (from login), or null; only a hint for {@link SessionPoller}. */
	private static String localSkinHash(Minecraft mc) {
		try {
			for (var property : mc.getGameProfile().properties().get("textures")) {
				Textures local = Textures.decode(property.value());
				if (local != null && local.skinUrl() != null) {
					return SessionPoller.hashOf(local.skinUrl());
				}
			}
		} catch (RuntimeException e) {
			Log.LOG.debug("Could not read the local profile: {}", e.toString());
		}
		return null;
	}

	/** Stops a running poll (connection ended, or a new apply). */
	static void cancel() {
		RUN.incrementAndGet();
	}

	/** The apply finished: starts polling, once, replacing an older poll. Render thread. */
	static void begin() {
		int run = RUN.incrementAndGet();
		Armed was = armed;
		armed = null;
		Minecraft mc = Minecraft.getInstance();
		if (was == null || mc.getUser() == null || mc.getUser().getProfileId() == null
				|| mc.hasSingleplayerServer() || !LookSharing.serverHasChannel()) {
			return;
		}
		// Poll only for a server that takes the result: one still to answer with CAPS (decided again when it does) or one that signs.
		if (!SessionPoller.wanted(LookSharing.serverCaps())) {
			return;
		}
		UUID id = mc.getUser().getProfileId();
		int epoch = LookSharing.epoch();
		SessionPoller poller = new SessionPoller(FETCHER, id, was.before(), localSkinHash(mc), System::currentTimeMillis, Thread::sleep,
				() -> run != RUN.get() || epoch != LookSharing.epoch() || !SessionPoller.wanted(LookSharing.serverCaps()));
		Net.run(() -> {
			SessionPoller.Result result = poller.run(profile -> mc.execute(() -> {
				if (run != RUN.get() || epoch != LookSharing.epoch()) {
					return;
				}
				LocalPlayerSkinRefresh.reset();
				LookSharing.sendSigned(epoch, profile.value(), profile.signature());
			}));
			Log.LOG.debug("Session poll ended: {}", result);
		});
	}
}
