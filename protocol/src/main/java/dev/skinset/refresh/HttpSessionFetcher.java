package dev.skinset.refresh;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

/** {@link SessionFetcher} over HTTPS to sessionserver.mojang.com: no redirects, 15 s timeout, answer of 64 KB at most. */
public final class HttpSessionFetcher implements SessionFetcher {
	static final int MAX_BYTES = 64 * 1024;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.NEVER).build();
	private final String userAgent;

	/** @param userAgent for example {@code "SkinSet-Paper/1.0.0 (https://github.com/Meneleet-official/SkinSet)"} */
	public HttpSessionFetcher(String userAgent) {
		this.userAgent = userAgent;
	}

	@Override
	public Answer fetch(UUID id) {
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create("https://sessionserver.mojang.com/session/minecraft/profile/"
							+ id.toString().replace("-", "") + "?unsigned=false"))
					.timeout(Duration.ofSeconds(15))
					.header("User-Agent", userAgent)
					.GET().build();
			HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
			try (InputStream in = response.body()) {
				return answer(response.statusCode(), in);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return Answer.NONE;
		} catch (Exception e) {
			return Answer.NONE;
		}
	}

	/** The answer for a status and a body; a body over {@link #MAX_BYTES} is not read further and gives {@link Answer#NONE}. */
	static Answer answer(int status, InputStream in) throws java.io.IOException {
		if (status == 429) {
			return Answer.RATE_LIMITED;
		}
		if (status != 200) {
			return Answer.NONE;
		}
		byte[] body = in.readNBytes(MAX_BYTES + 1);
		return body.length > MAX_BYTES ? Answer.NONE
				: new Answer(SessionProfile.parse(new String(body, java.nio.charset.StandardCharsets.UTF_8)), false);
	}
}
