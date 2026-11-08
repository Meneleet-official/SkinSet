package dev.skinset.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/** Asks Mojang whether the current session can change the profile. The token is used for one request and never stored. */
public final class SessionCheck {
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
	private static volatile Component status = Component.translatable("skinset.session.unknown");
	private static volatile boolean checking;

	private SessionCheck() {
	}

	public static Component status() {
		return status;
	}

	public static void check() {
		if (checking) {
			return;
		}
		if (OfflineMode.active()) {
			status = Component.translatable("skinset.session.offline_account");
			return;
		}
		checking = true;
		status = Component.translatable("skinset.session.checking");
		String token = Minecraft.getInstance().getUser().getAccessToken();
		CompletableFuture.runAsync(() -> {
			String key;
			try {
				int code = HTTP.send(HttpRequest.newBuilder(URI.create("https://api.minecraftservices.com/minecraft/profile"))
						.timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + token).GET().build(),
						HttpResponse.BodyHandlers.discarding()).statusCode();
				key = switch (code) {
					case 200 -> "skinset.session.valid";
					case 401, 403 -> "skinset.session.expired";
					case 404 -> "skinset.session.no_java";
					case 429 -> "skinset.session.limited";
					default -> "skinset.session.offline";
				};
			} catch (Exception e) {
				key = "skinset.session.offline";
			}
			status = Component.translatable(key);
			checking = false;
		});
	}
}
