package dev.skinset.server;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import dev.skinset.mixin.server.ChunkMapAccess;
import dev.skinset.mixin.server.PlayerProfileAccess;
import dev.skinset.mixin.server.TrackedEntityAccess;
import dev.skinset.protocol.Frames.Outcome;
import dev.skinset.refresh.HttpSessionFetcher;
import dev.skinset.refresh.MojangGate;
import dev.skinset.refresh.Generations;
import dev.skinset.refresh.RefreshPlan;
import dev.skinset.refresh.RefreshService;
import dev.skinset.refresh.SessionProfile;
import dev.skinset.refresh.Textures;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * After a SkinSet player applied a new skin to their Mojang account, shows it to players without the mod on a Fabric or
 * NeoForge server: the shared {@link RefreshService} waits for Mojang's answer, this class swaps the player's profile
 * and shows the player again to everyone, and the player stays connected. Only vanilla classes (Mojang names) are used,
 * so it is the same code for both loaders.
 * <p>
 * Order matters: the profile is replaced, then everyone gets "remove player info" and "add player info" with the new
 * textures, and only then the entity is taken away from its observers and shown again, so the client has the new
 * {@code PlayerInfo} before it creates the player entity. The player is never removed from the level (that would unload
 * their own chunks), and is not shown again to themselves: the player who applies the skin has SkinSet and sees it.
 * <p>
 * The profile field is final and the entity tracker is private: they are reached through the non-required mixin
 * accessors of {@code skinset.mixins.json}. If a Minecraft patch breaks one, only this refresh is off (it answers
 * DISABLED), the server runs on.
 */
public final class ServerRefresh {
	private static final Logger LOG = LoggerFactory.getLogger("skinset");

	private final MinecraftServer server;
	private final BiConsumer<UUID, Outcome> report;
	/** Observers with SkinSet get the new skin in place (the client resets its cached PlayerInfo), so they are not respawned. */
	private final Predicate<UUID> hasMod;
	/** A few threads: one slow request to Mojang (up to 15 s) must not hold up the tries of other players. */
	private final ScheduledExecutorService background = Executors.newScheduledThreadPool(3, task -> {
		Thread thread = new Thread(task, "SkinSet refresh");
		thread.setDaemon(true);
		return thread;
	});
	private final RefreshService service;
	private final Generations generations = new Generations();
	/** Observers without the mod handled per server tick: keeps a big server from one long tick. */
	private static final int VANILLA_PER_TICK = 16;
	private boolean warned;

	/**
	 * @param report    called on the server thread with the end of a poll: tells the player (if they are online)
	 * @param userAgent for the requests to Mojang, e.g. {@code "SkinSet-Fabric/1.0.0 (https://github.com/Meneleet-official/SkinSet)"}
	 */
	public ServerRefresh(MinecraftServer server, BiConsumer<UUID, Outcome> report, String userAgent) {
		this(server, report, userAgent, id -> false);
	}

	/** @param hasMod true for a player whose client has SkinSet: they are not shown the entity again, only the new tab-list entry */
	public ServerRefresh(MinecraftServer server, BiConsumer<UUID, Outcome> report, String userAgent, Predicate<UUID> hasMod) {
		this.server = server;
		this.report = report;
		this.hasMod = hasMod;
		this.service = new RefreshService(new RefreshService.Scheduler() {
			@Override
			public void later(Runnable task, long millis) {
				try {
					background.schedule(task, millis, TimeUnit.MILLISECONDS);
				} catch (RejectedExecutionException stopped) {
					// the server is stopping
				}
			}

			@Override
			public void main(Runnable task) {
				server.execute(task);
			}
		}, new HttpSessionFetcher(userAgent), new MojangGate(), System::currentTimeMillis, new RefreshService.Applier() {
			@Override
			public Textures current(UUID id) {
				return shown(server.getPlayerList().getPlayer(id));
			}

			@Override
			public boolean online(UUID id) {
				return server.getPlayerList().getPlayer(id) != null;
			}

			@Override
			public void apply(UUID id, SessionProfile profile) {
				ServerRefresh.this.apply(server.getPlayerList().getPlayer(id), profile);
			}
		}, report);
	}

	/** Where a refresh makes sense: a dedicated server, or a world opened to LAN. Not in single player. */
	public static boolean usable(MinecraftServer server) {
		return server.isDedicatedServer() || server.isPublished();
	}

	/** Usable, and the server has Mojang accounts (an offline-mode server makes its own ids): what CAPS tells clients. */
	public static boolean possible(MinecraftServer server) {
		return usable(server) && server.usesAuthentication();
	}

	/** Server thread. The player said they applied a new skin. */
	public void request(UUID id) {
		ServerPlayer player = server.getPlayerList().getPlayer(id);
		if (player == null) {
			return;
		}
		if (!usable(server) || !accessorsWork(player)) {
			report.accept(id, Outcome.DISABLED);
			return;
		}
		service.request(id);
	}

	/**
	 * The player sent their signed textures. Hops to the server thread when called from another one; used only when Mojang's
	 * signature and the owner check out (see {@link RefreshService#offerSigned}).
	 */
	public void offerSigned(UUID id, SessionProfile profile) {
		if (server.isSameThread()) {
			offerSignedNow(id, profile);
		} else {
			server.execute(() -> offerSignedNow(id, profile));
		}
	}

	private void offerSignedNow(UUID id, SessionProfile profile) {
		ServerPlayer player = server.getPlayerList().getPlayer(id);
		if (player != null && usable(server) && accessorsWork(player)) {
			service.offerSigned(id, profile);
		}
	}

	/** Server thread. The refresh is switched off in the config: just tell the player. */
	public void disabled(UUID id) {
		report.accept(id, Outcome.DISABLED);
	}

	/** Server thread. The player left. */
	public void forget(UUID id) {
		service.forget(id);
		generations.forget(id);
	}

	public void stop() {
		background.shutdownNow();
	}

	private boolean accessorsWork(ServerPlayer player) {
		boolean works = player instanceof PlayerProfileAccess && player.level().getChunkSource().chunkMap instanceof ChunkMapAccess;
		if (!works && !warned) {
			warned = true;
			LOG.warn("SkinSet: the mixin accessors for the player profile did not apply (another Minecraft version?): "
					+ "players without the mod will not see new skins until they rejoin");
		}
		return works;
	}

	private static Textures shown(ServerPlayer player) {
		if (player == null) {
			return Textures.NONE;
		}
		for (Property property : player.getGameProfile().properties().get("textures")) {
			Textures textures = Textures.decode(property.value());
			return textures == null ? Textures.NONE : textures;
		}
		return Textures.NONE;
	}

	/**
	 * Removing an entity from a viewer also drops its riding links on that client (the boat's passenger list is sent only by
	 * the boat's own tracker, when the boat itself is shown). After the re-add, send them again: the player in a boat or
	 * on a horse, and whoever rides the player. Equipment, attributes and the actor's own passengers come with the pairing
	 * data of the re-add.
	 */
	private static void restoreLinks(ServerPlayer player, ServerPlayer viewer) {
		try {
			Entity vehicle = player.getVehicle();
			for (int id : RefreshPlan.linkResends(vehicle == null ? -1 : vehicle.getId(), player.isVehicle(), player.getId())) {
				viewer.connection.send(new ClientboundSetPassengersPacket(vehicle != null && id == vehicle.getId() ? vehicle : player));
			}
		} catch (RuntimeException | LinkageError e) {
			LOG.debug("SkinSet: could not restore the passengers for {}: {}", viewer.getName().getString(), e.toString());
		}
	}

	/** One observer without the mod: the entity goes away and comes back; it always comes back, whatever fails. */
	private static void respawnFor(TrackedEntityAccess entity, ServerPlayer player, ServerPlayer viewer) {
		try {
			entity.skinset$removePlayer(viewer);
		} catch (RuntimeException | LinkageError e) {
			LOG.debug("SkinSet: could not take {} away from {}: {}", player.getName().getString(), viewer.getName().getString(), e.toString());
		} finally {
			try {
				entity.skinset$updatePlayer(viewer);
				restoreLinks(player, viewer);
			} catch (RuntimeException | LinkageError e) {
				LOG.warn("SkinSet: could not show {} to {} again: {}", player.getName().getString(), viewer.getName().getString(), e.toString());
			}
		}
	}

	/** Server thread. Observers without the mod, a few per tick; a newer refresh of the same player makes this one stop. */
	private void respawnSlice(UUID id, int generation, List<ServerPlayer> viewers, int from) {
		ServerPlayer player = server.getPlayerList().getPlayer(id);
		if (player == null || !generations.isCurrent(id, generation)) {
			return;
		}
		try {
			Object tracked = ((ChunkMapAccess) player.level().getChunkSource().chunkMap).skinset$entityMap().get(player.getId());
			if (!(tracked instanceof TrackedEntityAccess entity)) {
				return;
			}
			for (ServerPlayer viewer : RefreshPlan.slice(viewers, from, VANILLA_PER_TICK)) {
				if (viewer.connection != null && server.getPlayerList().getPlayer(viewer.getUUID()) == viewer) {
					respawnFor(entity, player, viewer);
				}
			}
			if (from + VANILLA_PER_TICK < viewers.size()) {
				server.execute(() -> respawnSlice(id, generation, viewers, from + VANILLA_PER_TICK));
			}
		} catch (RuntimeException | LinkageError e) {
			LOG.warn("SkinSet: could not show the new skin of {} to some players: {}", player.getName().getString(), e.toString());
		}
	}

	private boolean modded(ServerPlayer viewer) {
		try {
			return hasMod.test(viewer.getUUID());
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** Server thread. */
	private void apply(ServerPlayer player, SessionProfile fresh) {
		if (player == null) {
			return;
		}
		try {
			GameProfile old = player.getGameProfile();
			ImmutableMultimap.Builder<String, Property> properties = ImmutableMultimap.builder();
			old.properties().forEach((name, property) -> {
				if (!"textures".equals(name)) {
					properties.put(name, property);
				}
			});
			properties.put("textures", new Property("textures", fresh.value(), fresh.signature()));
			((PlayerProfileAccess) player).skinset$setGameProfile(
					new GameProfile(old.id(), old.name(), new PropertyMap(properties.build())));

			UUID id = player.getUUID();
			server.getPlayerList().broadcastAll(new ClientboundPlayerInfoRemovePacket(List.of(id)));
			server.getPlayerList().broadcastAll(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(player)));

			// SkinSet observers swap the skin in place (the tab-list entry above, their client resets the cached skin) and the
			// player himself is never respawned; only vanilla observers need the entity shown again.
			RefreshPlan.Split<ServerPlayer> split = RefreshPlan.partition(player.level().players(), player, this::modded);
			if (!split.respawn().isEmpty()) {
				int generation = generations.begin(id);
				respawnSlice(id, generation, new java.util.ArrayList<>(split.respawn()), 0);
			}
			LOG.debug("SkinSet: showing the new skin of {} to everyone", player.getName().getString());
		} catch (RuntimeException | LinkageError e) {
			LOG.warn("SkinSet: could not show the new skin of {}: {}", player.getName().getString(), e.toString());
		}
	}
}
