package dev.skinset.client;

import com.mojang.authlib.minecraft.SessionService;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.services.ProfileResult;
import dev.skinset.core.ExpectedLook;
import dev.skinset.core.Log;
import dev.skinset.core.Net;
import dev.skinset.protocol.Frames;
import dev.skinset.refresh.HttpSessionFetcher;
import dev.skinset.refresh.SessionFetcher;
import dev.skinset.refresh.SessionProfile;
import dev.skinset.refresh.Textures;
import net.minecraft.client.Minecraft;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Glue for {@link SessionPoller}: after a new skin reached the account, fetches our own signed profile from Mojang (from
 * this machine's address) and hands it to the server, so it need not ask Mojang itself. The frame holds only what the
 * session server shows to anyone, so it is sent whatever the "share looks" setting says. The join handshake it also
 * tries is the game's own (authlib): the access token goes to Mojang only and is never logged.
 */
public final class SessionRefresh {
	/**
	 * @param expected what the account shows now, or null when Mojang's answers did not tell
	 * @param at       {@link System#nanoTime} when the last change reached the account
	 */
	private record Uploaded(ExpectedLook expected, long at) {
	}

	private static final SessionFetcher FETCHER = new HttpSessionFetcher("SkinSet-Client (https://github.com/Meneleet-official/SkinSet)");
	private static final AtomicInteger RUN = new AtomicInteger();
	/** Skins put on the account since the game started: the profile held from login is only a fair hint up to the first. */
	private static final AtomicInteger SKINS = new AtomicInteger();
	/** Set (off the render thread) once the account was changed; consumed by the next {@link #begin()}. */
	private static volatile Uploaded uploaded;

	private SessionRefresh() {
	}

	/** A skin picture reached the account. */
	static void skinUploaded() {
		SKINS.incrementAndGet();
	}

	/** Every change of this apply reached the account. Call from the upload thread, right after the last one. */
	static void accountChanged(ExpectedLook expected) {
		uploaded = new Uploaded(expected, System.nanoTime());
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

	/**
	 * Is there anyone to hand our signed profile to: a multiplayer server with the channel, which takes signed textures or
	 * has not sent CAPS yet.
	 */
	static boolean wanted(boolean singleplayer, boolean channel, Frames.Caps caps) {
		return !singleplayer && channel && SessionPoller.wanted(caps);
	}

	/** {@link #wanted(boolean, boolean, Frames.Caps)} for the current game. Render thread. */
	static boolean wanted(Minecraft mc) {
		return wanted(mc.hasSingleplayerServer(), LookSharing.serverHasChannel(), LookSharing.serverCaps());
	}

	/** The apply finished: starts polling, once, replacing an older poll. Render thread. */
	static void begin() {
		int run = RUN.incrementAndGet();
		Uploaded was = uploaded;
		uploaded = null;
		Minecraft mc = Minecraft.getInstance();
		// Poll only for a server that takes the result: one still to answer with CAPS (decided again when it does) or one that signs.
		if (was == null || mc.getUser() == null || mc.getUser().getProfileId() == null || !wanted(mc)) {
			return;
		}
		UUID id = mc.getUser().getProfileId();
		int epoch = LookSharing.epoch();
		String knownHash = SKINS.get() <= 1 ? localSkinHash(mc) : null;
		SessionPoller poller = new SessionPoller(FETCHER, id, null, knownHash, System::currentTimeMillis, Thread::sleep,
				() -> run != RUN.get() || epoch != LookSharing.epoch() || !SessionPoller.wanted(LookSharing.serverCaps()))
				.expecting(was.expected(), handshake(mc, id));
		Net.run(() -> {
			SessionPoller.Result result = poller.run(profile -> {
				SessionPoller.Source source = poller.source();
				mc.execute(() -> {
					if (run != RUN.get() || epoch != LookSharing.epoch()) {
						return;
					}
					LocalPlayerSkinRefresh.reset();
					if (LookSharing.sendSigned(epoch, profile.value(), profile.signature())) {
						Log.LOG.info("Signed profile sent to the server: source {}, {} ms after the upload", source, millisSince(was.at()));
					}
				});
			});
			if (result == SessionPoller.Result.TIMEOUT) {
				Log.LOG.info("No signed profile with the new look in time, none sent: gave up {} ms after the upload", millisSince(was.at()));
			}
			Log.LOG.debug("Session poll ended: {}", result);
		});
	}

	private static long millisSince(long nanos) {
		return (System.nanoTime() - nanos) / 1_000_000;
	}

	/** The game's own session service for our own account. Render thread; the calls it returns block. */
	private static SessionPoller.Handshake handshake(Minecraft mc, UUID id) {
		SessionService service = mc.services().sessionService();
		String name = mc.getUser().getName();
		String token = mc.getUser().getAccessToken();
		return new SessionPoller.Handshake() {
			@Override
			public void join(String serverId) throws Exception {
				// Mojang keeps one join per account: while the game is logging in to a server, ours could replace its own.
				if (mc.player == null || mc.getConnection() == null) {
					throw new IllegalStateException("not in a game");
				}
				service.joinServer(id, token, serverId);
			}

			@Override
			public SessionProfile hasJoined(String serverId) throws Exception {
				return signedTextures(service.hasJoinedServer(name, serverId, null), id);
			}
		};
	}

	/** The signed textures property of a hasJoined answer about this account, or null. */
	static SessionProfile signedTextures(ProfileResult answer, UUID id) {
		if (answer == null || !id.equals(answer.profile().id())) {
			return null;
		}
		for (Property property : answer.profile().properties().get("textures")) {
			Textures textures = Textures.decode(property.value());
			if (property.hasSignature() && textures != null && textures.isFor(id)) {
				return new SessionProfile(property.value(), property.signature());
			}
		}
		return null;
	}
}
