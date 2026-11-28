package dev.skinset.refresh;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class HttpSessionFetcherTest {
	private static ByteArrayInputStream body(String text) {
		return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
	}

	private static String profile(int padding) {
		String value = Base64.getEncoder().encodeToString("{\"textures\":{}}".getBytes(StandardCharsets.UTF_8));
		return "{\"id\":\"x\",\"properties\":[{\"name\":\"textures\",\"value\":\"" + value + "\",\"signature\":\"c2ln\"}],\"pad\":\""
				+ "a".repeat(padding) + "\"}";
	}

	@Test
	void readsAnAnswerWithinTheCap() throws Exception {
		assertNotNull(HttpSessionFetcher.answer(200, body(profile(100))).profile());
	}

	@Test
	void anAnswerOver64KbIsDropped() throws Exception {
		assertNull(HttpSessionFetcher.answer(200, body(profile(HttpSessionFetcher.MAX_BYTES))).profile());
	}

	@Test
	void statusCodesMapToRateLimitOrNothing() throws Exception {
		assertEquals(SessionFetcher.Answer.RATE_LIMITED, HttpSessionFetcher.answer(429, body("")));
		assertEquals(SessionFetcher.Answer.NONE, HttpSessionFetcher.answer(404, body(profile(1))));
	}
}
