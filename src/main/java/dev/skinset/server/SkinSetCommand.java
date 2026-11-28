package dev.skinset.server;

import com.mojang.brigadier.CommandDispatcher;
import dev.skinset.protocol.Relay;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;

/** {@code /skinset hide|show <players>}: an operator keeps a player's look from being shared, or lets it be shared again. */
public final class SkinSetCommand {
	private SkinSetCommand() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher, Relay relay) {
		dispatcher.register(Commands.literal("skinset")
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.then(Commands.literal("hide").then(Commands.argument("targets", EntityArgument.players()).executes(context -> {
					Collection<ServerPlayer> players = EntityArgument.getPlayers(context, "targets");
					players.forEach(player -> relay.hide(player.getUUID()));
					context.getSource().sendSuccess(() -> Component.literal("SkinSet: hidden " + players.size() + " player(s)"), true);
					return players.size();
				})))
				.then(Commands.literal("show").then(Commands.argument("targets", EntityArgument.players()).executes(context -> {
					Collection<ServerPlayer> players = EntityArgument.getPlayers(context, "targets");
					players.forEach(player -> relay.show(player.getUUID()));
					context.getSource().sendSuccess(() -> Component.literal("SkinSet: shown " + players.size() + " player(s)"), true);
					return players.size();
				}))));
	}
}
