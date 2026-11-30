package dev.skinset.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/** Applies a skin to the signed-in account. The access token is used for one request and never stored or logged. */
public final class SkinUploader {
	private static final long MIN_INTERVAL_MS = 15_000;
	private static volatile long lastUpload;

	private SkinUploader() {
	}

	/** Seconds until the next upload is allowed; 0 when ready. */
	public static int secondsLeft() {
		long left = MIN_INTERVAL_MS - (System.currentTimeMillis() - lastUpload);
		return left <= 0 ? 0 : (int) ((left + 999) / 1000);
	}

	/**
	 * Blocking. Call off the render thread.
	 *
	 * @return the look the account has now, or null when Mojang's answer does not tell (the upload still succeeded)
	 */
	public static ExpectedLook upload(String accessToken, boolean slim, byte[] png) throws SkinException {
		if (secondsLeft() > 0) {
			throw new SkinException("skinset.error.cooldown");
		}
		String boundary = "skinset" + UUID.randomUUID().toString().replace("-", "");
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		try {
			part(body, boundary, "form-data; name=\"variant\"", null, (slim ? "slim" : "classic").getBytes(StandardCharsets.UTF_8));
			part(body, boundary, "form-data; name=\"file\"; filename=\"skin.png\"", "image/png", png);
			body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
			HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.minecraftservices.com/minecraft/profile/skins"))
					.timeout(Duration.ofSeconds(20))
					.header("Authorization", "Bearer " + accessToken)
					.header("Content-Type", "multipart/form-data; boundary=" + boundary)
					.POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
					.build();
			HttpResponse<InputStream> response = Net.HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
			int code = response.statusCode();
			// Any answer from Mojang counts against the cooldown, including rejections; only network failures are exempt.
			lastUpload = System.currentTimeMillis();
			if (code / 100 == 2) {
				return ExpectedLook.read(response.body());
			}
			try {
				response.body().close();
			} catch (IOException e) {
				Log.LOG.debug("Could not close an answer: {}", e.getClass().getSimpleName()); // the status still counts
			}
			if (code == 429) {
				throw SkinException.rateLimited(response.headers());
			}
			if (code == 401 || code == 403) {
				throw new SkinException("skinset.error.auth");
			}
			throw new SkinException("skinset.error.upload");
		} catch (IOException e) {
			throw new SkinException("skinset.error.network", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SkinException("skinset.error.network", e);
		}
	}

	private static void part(ByteArrayOutputStream out, String boundary, String disposition, String type, byte[] data) throws IOException {
		StringBuilder h = new StringBuilder("--").append(boundary).append("\r\nContent-Disposition: ").append(disposition).append("\r\n");
		if (type != null) {
			h.append("Content-Type: ").append(type).append("\r\n");
		}
		out.write(h.append("\r\n").toString().getBytes(StandardCharsets.UTF_8));
		out.write(data);
		out.write("\r\n".getBytes(StandardCharsets.UTF_8));
	}
}
