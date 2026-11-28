package dev.skinset.paper;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.logging.Level;

/**
 * {@code Player#setPlayerProfile} makes Paper take the player away from every observer and show them again, and respawn
 * them for their own client. A client that lost the entity also lost its riding links, so a player in a boat falls out (on
 * their screen and for the observers) although the server still has them seated. This sends the passenger lists of the
 * vehicle (and of the player) again afterwards.
 * <p>
 * It uses Minecraft's own packet class by reflection (Paper runs with Mojang names), guarded: if anything is missing, the
 * fallback is a plain Bukkit re-seat one tick later, which also makes the server send the lists. Never throws.
 */
final class RidingRestore {
	private RidingRestore() {
	}

	/** What was seated before the swap: bukkit entities, held only for the same tick. */
	record State(Entity vehicle, boolean carries) {
		static State of(Player player) {
			Entity vehicle = player.getVehicle();
			return new State(vehicle, !player.getPassengers().isEmpty());
		}

		boolean any() {
			return vehicle != null || carries;
		}
	}

	/** Main thread, right after the profile was swapped (the re-show is already queued by Paper at that point). */
	static void restore(SkinSetPlugin plugin, Player player, State state) {
		if (!state.any()) {
			return;
		}
		// One tick later: the observers have been shown the player again by then.
		Bukkit.getScheduler().runTask(plugin, () -> {
			try {
				if (!player.isOnline()) {
					return;
				}
				Entity vehicle = player.getVehicle();
				if (!resend(player, vehicle) && vehicle != null && vehicle.isValid()) {
					reseat(player, vehicle);
				}
			} catch (Throwable e) {
				plugin.getLogger().log(Level.FINE, "Could not restore the riding state of " + player.getName(), e);
			}
		});
	}

	/** Sends SetPassengers of the vehicle and of the player to the player and to everyone who can see them. */
	private static boolean resend(Player player, Entity vehicle) {
		try {
			Class<?> packetClass = Class.forName("net.minecraft.network.protocol.game.ClientboundSetPassengersPacket");
			Class<?> nmsEntity = Class.forName("net.minecraft.world.entity.Entity");
			Constructor<?> constructor = packetClass.getConstructor(nmsEntity);
			Method getHandle = player.getClass().getMethod("getHandle");
			Object nmsPlayer = getHandle.invoke(player);
			Object[] packets = new Object[2];
			if (vehicle != null) {
				packets[0] = constructor.newInstance(vehicle.getClass().getMethod("getHandle").invoke(vehicle));
			}
			if (!player.getPassengers().isEmpty()) {
				packets[1] = constructor.newInstance(nmsPlayer);
			}
			send(player, nmsPlayer, packets);
			for (Player other : player.getWorld().getPlayers()) {
				if (!other.equals(player) && other.canSee(player)) {
					send(other, other.getClass().getMethod("getHandle").invoke(other), packets);
				}
			}
			return true;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			return false;
		}
	}

	private static void send(Player target, Object nmsTarget, Object[] packets) throws ReflectiveOperationException {
		Object connection = nmsTarget.getClass().getField("connection").get(nmsTarget);
		Class<?> packetType = Class.forName("net.minecraft.network.protocol.Packet");
		Method send = connection.getClass().getMethod("send", packetType);
		for (Object packet : packets) {
			if (packet != null) {
				send.invoke(connection, packet);
			}
		}
	}

	/** Fallback: seat the player again through the API (plugins may veto it; then nothing changes). */
	private static void reseat(Player player, Entity vehicle) {
		if (vehicle.removePassenger(player)) {
			vehicle.addPassenger(player);
		}
	}
}
