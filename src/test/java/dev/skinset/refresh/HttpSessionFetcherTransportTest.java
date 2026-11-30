package dev.skinset.refresh;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link HttpSessionFetcher} against a loopback server that answers with fixed bytes and then holds the connection open. */
@Timeout(20)
class HttpSessionFetcherTransportTest {
	private static final Duration LONG = Duration.ofSeconds(10);

	private static SessionFetcher.Answer fetch(String response, Duration timeout) throws Exception {
		try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			Thread thread = new Thread(() -> {
				try (Socket socket = server.accept()) {
					socket.getInputStream().read(new byte[4096]);
					OutputStream out = socket.getOutputStream();
					out.write(response.getBytes(StandardCharsets.UTF_8));
					out.flush();
					while (socket.getInputStream().read() >= 0) {
						// held open until the client hangs up
					}
				} catch (IOException ignored) {
					// the client aborting is expected
				}
			});
			thread.setDaemon(true);
			thread.start();
			return new HttpSessionFetcher("test").fetch(URI.create("http://127.0.0.1:" + server.getLocalPort() + "/"), timeout);
		}
	}

	private static String response(String status, int length, String body) {
		return "HTTP/1.1 " + status + "\r\nContent-Length: " + length + "\r\n\r\n" + body;
	}

	private static void assertQuick(String response, SessionFetcher.Answer expected) throws Exception {
		long start = System.nanoTime();
		assertEquals(expected, fetch(response, LONG));
		assertTrue(System.nanoTime() - start < Duration.ofSeconds(5).toNanos(), "answered without waiting for the deadline");
	}

	private static String profileResponse() {
		String value = Base64.getEncoder().encodeToString("{\"textures\":{}}".getBytes(StandardCharsets.UTF_8));
		String body = "{\"id\":\"x\",\"properties\":[{\"name\":\"textures\",\"value\":\"" + value + "\",\"signature\":\"c2ln\"}]}";
		return response("200 OK", body.length(), body);
	}

	@Test
	void aCompleteBodyIsRead() throws Exception {
		assertNotNull(fetch(profileResponse(), LONG).profile());
	}

	@Test
	void aBodyThatStallsAfterTheHeadersEndsAtTheDeadline() throws Exception {
		long start = System.nanoTime();
		assertEquals(SessionFetcher.Answer.NONE, fetch(response("200 OK", 1000, "{"), Duration.ofMillis(700)));
		assertTrue(System.nanoTime() - start < Duration.ofSeconds(5).toNanos());
	}

	@Test
	void anOversizeBodyIsAbandonedAtTheCap() throws Exception {
		assertQuick(response("200 OK", 10_000_000, "a".repeat(HttpSessionFetcher.MAX_BYTES + 1)), SessionFetcher.Answer.NONE);
	}

	@Test
	void theBodyOfAnErrorStatusIsNotWaitedFor() throws Exception {
		assertQuick(response("429 Too Many Requests", 1000, ""), SessionFetcher.Answer.RATE_LIMITED);
	}

	@Test
	void aRedirectIsNotFollowed() throws Exception {
		try (ServerSocket target = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			// Following the redirect would end in a profile from this second server.
			Thread thread = new Thread(() -> {
				try (Socket socket = target.accept()) {
					socket.getInputStream().read(new byte[4096]);
					socket.getOutputStream().write(profileResponse().getBytes(StandardCharsets.UTF_8));
					socket.getOutputStream().flush();
				} catch (IOException ignored) {
					// closed without ever being asked
				}
			});
			thread.setDaemon(true);
			thread.start();
			assertQuick("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:" + target.getLocalPort() + "/\r\nContent-Length: 0\r\n\r\n",
					SessionFetcher.Answer.NONE);
		}
	}
}
