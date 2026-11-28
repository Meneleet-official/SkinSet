package dev.skinset.client;

import dev.skinset.refresh.SessionFetcher;
import dev.skinset.refresh.SessionProfile;
import dev.skinset.refresh.Textures;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The polling schedule and its stop conditions, with a fake clock and a scripted fetcher. */
class SessionPollerTest {
	private static final UUID ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

	private static String value(String skin, String cape) {
		String json = "{\"profileId\":\"11111111222233334444555555555555\",\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + skin + "\"}"
				+ (cape == null ? "" : ",\"CAPE\":{\"url\":\"http://textures.minecraft.net/texture/" + cape + "\"}") + "}}";
		return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
	}

	private static SessionFetcher.Answer answer(String skin, String cape) {
		return new SessionFetcher.Answer(new SessionProfile(value(skin, cape), "sig"), false);
	}

	private static Textures textures(String skin, String cape) {
		return Textures.decode(value(skin, cape));
	}

	/** Fake time: sleeping only moves the clock. */
	private static final class Fake {
		long now;
		final List<Long> sleeps = new ArrayList<>();
		final List<Long> fetchTimes = new ArrayList<>();

		void sleep(long ms) {
			sleeps.add(ms);
			now += ms;
		}

		SessionFetcher fetcher(Function<Integer, SessionFetcher.Answer> script) {
			return id -> {
				fetchTimes.add(now);
				return script.apply(fetchTimes.size());
			};
		}
	}

	@Test
	void scheduleThenEveryTwentySecondsUntilTimeout() {
		Fake f = new Fake();
		SessionPoller poller = new SessionPoller(f.fetcher(n -> answer("old", null)), ID, textures("old", null), () -> f.now, f::sleep, () -> false);
		assertEquals(SessionPoller.Result.TIMEOUT, poller.run(p -> {
			throw new AssertionError("nothing changed");
		}));
		List<Long> head = f.sleeps.subList(0, 9);
		assertEquals(List.of(400L, 700L, 1000L, 1500L, 2000L, 3000L, 5000L, 8000L, 12000L), head);
		assertEquals(20_000L, (long) f.sleeps.get(9));
		assertEquals(20_000L, (long) f.sleeps.get(f.sleeps.size() - 1));
		assertEquals(400L, (long) f.fetchTimes.get(0));
		assertEquals(1100L, (long) f.fetchTimes.get(1));
		assertEquals(true, f.now > SessionPoller.TOTAL_MS && f.now <= SessionPoller.TOTAL_MS + SessionPoller.LATER_MS);
	}

	@Test
	void stopsAtTheFirstProbeThatShowsANewSkinAndHandsItOver() {
		Fake f = new Fake();
		AtomicReference<SessionProfile> got = new AtomicReference<>();
		SessionPoller poller = new SessionPoller(f.fetcher(n -> n < 3 ? answer("old", null) : answer("new", null)), ID, textures("old", null),
				() -> f.now, f::sleep, () -> false);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(got::set));
		assertEquals(3, f.fetchTimes.size());
		assertEquals(2100L, (long) f.fetchTimes.get(2));
		assertNotNull(got.get());
		assertEquals("sig", got.get().signature());
	}

	@Test
	void aNewCapeAloneCounts() {
		Fake f = new Fake();
		SessionPoller poller = new SessionPoller(f.fetcher(n -> answer("old", "cape")), ID, textures("old", null), () -> f.now, f::sleep, () -> false);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(p -> {
		}));
		assertEquals(1, f.fetchTimes.size());
	}

	@Test
	void rateLimitAndErrorsPauseThirtySecondsAndGoOn() {
		Fake f = new Fake();
		SessionPoller poller = new SessionPoller(f.fetcher(n -> switch (n) {
			case 1 -> SessionFetcher.Answer.RATE_LIMITED;
			case 2 -> SessionFetcher.Answer.NONE;
			default -> answer("new", null);
		}), ID, textures("old", null), () -> f.now, f::sleep, () -> false);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(p -> {
		}));
		assertEquals(List.of(400L, 30_000L, 30_000L), f.sleeps);
	}

	@Test
	void unknownBeforeTakesTheFirstAnswerAsTheBaseline() {
		Fake f = new Fake();
		SessionPoller poller = new SessionPoller(f.fetcher(n -> n == 1 ? answer("old", null) : answer("new", null)), ID, null,
				() -> f.now, f::sleep, () -> false);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(p -> {
		}));
		assertEquals(2, f.fetchTimes.size());
	}

	@Test
	void cancelledBeforeAProbeFetchesNothing() {
		Fake f = new Fake();
		SessionPoller poller = new SessionPoller(f.fetcher(n -> answer("new", null)), ID, textures("old", null), () -> f.now, f::sleep, () -> true);
		assertEquals(SessionPoller.Result.CANCELLED, poller.run(p -> {
			throw new AssertionError("cancelled");
		}));
		assertEquals(0, f.fetchTimes.size());
	}

	@Test
	void cancelledWhileFetchingDoesNotReportTheChange() {
		Fake f = new Fake();
		int[] epoch = {0}; // a new connection or apply arrives while the request is in flight
		SessionFetcher fetcher = id -> {
			epoch[0]++;
			return answer("new", null);
		};
		SessionPoller poller = new SessionPoller(fetcher, ID, textures("old", null), () -> f.now, f::sleep, () -> epoch[0] != 0);
		AtomicReference<SessionProfile> got = new AtomicReference<>();
		assertEquals(SessionPoller.Result.CANCELLED, poller.run(got::set));
		assertNull(got.get());
	}

	@Test
	void interruptedSleepCancels() {
		SessionPoller poller = new SessionPoller(id -> SessionFetcher.Answer.NONE, ID, null, () -> 0, ms -> {
			throw new InterruptedException();
		}, () -> false);
		assertEquals(SessionPoller.Result.CANCELLED, poller.run(p -> {
		}));
		Thread.interrupted(); // clear the flag for other tests
	}

	@Test
	void unknownBeforeButAKnownHashDifferingAtTheFirstProbeIsAChange() {
		Fake f = new Fake();
		SessionPoller poller = new SessionPoller(f.fetcher(n -> answer("new", null)), ID, null, "old",
				() -> f.now, f::sleep, () -> false);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(p -> {
		}));
		assertEquals(1, f.fetchTimes.size());
	}

	@Test
	void unknownBeforeAndTheKnownHashStillShownKeepsWaiting() {
		Fake f = new Fake();
		SessionPoller poller = new SessionPoller(f.fetcher(n -> n < 3 ? answer("old", null) : answer("new", null)), ID, null, "old",
				() -> f.now, f::sleep, () -> false);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(p -> {
		}));
		assertEquals(3, f.fetchTimes.size());
	}

	@Test
	void pollsOnlyForAServerStillToAnswerOrOneThatTakesSignedTextures() {
		assertTrue(SessionPoller.wanted(null));
		assertTrue(SessionPoller.wanted(new dev.skinset.protocol.Frames.Caps(true, true, true)));
		assertFalse(SessionPoller.wanted(new dev.skinset.protocol.Frames.Caps(true, true, false)));
	}

	@Test
	void hashIsTheLastPartOfTheLink() {
		assertEquals("abc", SessionPoller.hashOf("http://textures.minecraft.net/texture/abc"));
	}
}
