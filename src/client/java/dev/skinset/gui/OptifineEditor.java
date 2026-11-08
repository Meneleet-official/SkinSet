package dev.skinset.gui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.math.BigInteger;
import java.net.URI;
import java.security.SecureRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/**
 * OptiFine's cape editor, opened the way OptiFine itself and the Capes mod do it: the game proves the session to
 * Mojang's session server with a random server id (the access token only ever goes to Mojang), then the editor page on
 * optifine.net checks that id. The game asks before opening the browser.
 */
final class OptifineEditor {
	private OptifineEditor() {
	}

	static void open(Screen from, Consumer<Component> status) {
		Minecraft mc = Minecraft.getInstance();
		var user = mc.getUser();
		String serverId = new BigInteger(128, new SecureRandom()).toString(16);
		status.accept(Component.translatable("skinset.add.loading"));
		CompletableFuture.runAsync(() -> {
			try {
				mc.services().sessionService().joinServer(user.getProfileId(), user.getAccessToken(), serverId);
			} catch (Exception e) {
				throw new CompletionException(e);
			}
		}).whenComplete((v, err) -> mc.execute(() -> {
			if (err != null) {
				status.accept(Component.translatable("skinset.error.auth").withStyle(ChatFormatting.RED));
				return;
			}
			status.accept(Component.empty());
			URI uri = URI.create("https://optifine.net/capeChange?u=" + user.getProfileId().toString().replace("-", "")
					+ "&n=" + user.getName() + "&s=" + serverId);
			ConfirmLinkScreen.confirmLinkNow(from, uri, true);
		}));
	}
}
