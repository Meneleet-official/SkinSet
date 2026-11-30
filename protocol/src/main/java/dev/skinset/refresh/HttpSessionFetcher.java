package dev.skinset.refresh;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

/**
 * {@link SessionFetcher} over HTTPS to sessionserver.mojang.com: no redirects, 15 s for the whole request including the body,
 * answer of 64 KB at most.
 */
public final class HttpSessionFetcher implements SessionFetcher {
	static final int MAX_BYTES = 64 * 1024;
	private static final Duration TIMEOUT = Duration.ofSeconds(15);
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.NEVER).build();
	private final String userAgent;

	/** @param userAgent for example {@code "SkinSet-Paper/1.0.0 (https://github.com/Meneleet-official/SkinSet)"} */
	public HttpSessionFetcher(String userAgent) {
		this.userAgent = userAgent;
	}

	@Override
	public Answer fetch(UUID id) {
		return fetch(URI.create("https://sessionserver.mojang.com/session/minecraft/profile/"
				+ id.toString().replace("-", "") + "?unsigned=false"), TIMEOUT);
	}

	/** One GET of {@code uri}; {@link Answer#NONE} if headers and body are not all there within {@code timeout}. */
	Answer fetch(URI uri, Duration timeout) {
		CompletableFuture<HttpResponse<byte[]>> future = null;
		try {
			HttpRequest request = HttpRequest.newBuilder(uri)
					.timeout(timeout)
					.header("User-Agent", userAgent)
					.GET().build();
			// HttpRequest.timeout stops counting once the headers are in, so the deadline on the future is what covers the body.
			future = http.sendAsync(request, info -> new CappedBody(info.statusCode() == 200 ? MAX_BYTES + 1 : 0));
			HttpResponse<byte[]> response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
			return answer(response.statusCode(), new ByteArrayInputStream(response.body()));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return Answer.NONE;
		} catch (Exception e) {
			return Answer.NONE;
		} finally {
			if (future != null) {
				future.cancel(true); // aborts an unfinished exchange; no effect on a finished one
			}
		}
	}

	/** Collects at most {@code limit} bytes of a body, then drops the rest of the transfer. */
	private static final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {
		private final int limit;
		private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		private final CompletableFuture<byte[]> body = new CompletableFuture<>();
		private Flow.Subscription subscription;

		CappedBody(int limit) {
			this.limit = limit;
		}

		@Override
		public CompletionStage<byte[]> getBody() {
			return body;
		}

		@Override
		public void onSubscribe(Flow.Subscription subscription) {
			this.subscription = subscription;
			if (limit == 0) {
				finish();
			} else {
				subscription.request(Long.MAX_VALUE);
			}
		}

		@Override
		public void onNext(List<ByteBuffer> buffers) {
			if (body.isDone()) {
				return;
			}
			for (ByteBuffer buffer : buffers) {
				byte[] chunk = new byte[Math.min(buffer.remaining(), limit - bytes.size())];
				buffer.get(chunk);
				bytes.write(chunk, 0, chunk.length);
			}
			if (bytes.size() >= limit) {
				finish();
			}
		}

		@Override
		public void onError(Throwable error) {
			body.completeExceptionally(error);
		}

		@Override
		public void onComplete() {
			body.complete(bytes.toByteArray());
		}

		private void finish() {
			body.complete(bytes.toByteArray());
			subscription.cancel();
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
