package dev.skinset.client;

import dev.skinset.core.ExpectedLook;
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
import java.util.function.BooleanSupplier;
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

	private static final ExpectedLook NEW = new ExpectedLook("bb", false, false, null);

	private static SessionProfile profile(String skin) {
		return new SessionProfile(value(skin, null), "joined-sig");
	}

	/** A scripted join handshake that notes what happened and when. */
	private static final class Join implements SessionPoller.Handshake {
		final List<String> serverIds = new ArrayList<>();
		final List<Long> times = new ArrayList<>();
		int asked;
		private final Fake fake;
		private final Function<Integer, SessionProfile> answers;
		Runnable duringJoin = () -> {
		};

		Join(Fake fake, Function<Integer, SessionProfile> answers) {
			this.fake = fake;
			this.answers = answers;
		}

		@Override
		public void join(String serverId) {
			serverIds.add(serverId);
			times.add(fake.now);
			duringJoin.run();
		}

		@Override
		public SessionProfile hasJoined(String serverId) {
			assertEquals(serverIds.get(serverIds.size() - 1), serverId);
			asked++;
			return answers.apply(asked);
		}
	}

	private static SessionPoller expecting(Fake f, SessionFetcher fetcher, SessionPoller.Handshake join, BooleanSupplier cancelled) {
		return new SessionPoller(fetcher, ID, null, null, () -> f.now, f::sleep, cancelled).expecting(NEW, join);
	}

	@Test
	void theJoinAnswerIsTakenBeforeAnySessionProbe() {
		Fake f = new Fake();
		Join join = new Join(f, n -> profile("bb"));
		SessionPoller poller = expecting(f, f.fetcher(n -> answer("bb", null)), join, () -> false);
		AtomicReference<SessionProfile> got = new AtomicReference<>();
		assertEquals(SessionPoller.Result.CHANGED, poller.run(got::set));
		assertEquals(SessionPoller.Source.JOIN, poller.source());
		assertEquals("joined-sig", got.get().signature());
		assertEquals(List.of(0L), join.times);
		assertEquals(0, f.fetchTimes.size());
		assertEquals(0, f.sleeps.size());
	}

	@Test
	void twoJoinsAtMostWithFreshRandomIdsBetweenTheSessionProbes() {
		Fake f = new Fake();
		Join join = new Join(f, n -> profile("aa"));
		SessionPoller poller = expecting(f, f.fetcher(n -> answer("aa", null)), join, () -> false);
		assertEquals(SessionPoller.Result.TIMEOUT, poller.run(p -> {
			throw new AssertionError("never the expected skin");
		}));
		assertEquals(List.of(0L, 3000L), join.times);
		assertEquals(List.of(400L, 1100L, 2100L, 3600L), f.fetchTimes.subList(0, 4));
		assertTrue(join.serverIds.get(0).matches("[0-9a-f]{40}"));
		assertTrue(join.serverIds.get(1).matches("[0-9a-f]{40}"));
		assertFalse(join.serverIds.get(0).equals(join.serverIds.get(1)));
	}

	@Test
	void onlyTheExpectedLookIsTakenFromEitherSource() {
		Fake f = new Fake();
		Join join = new Join(f, n -> profile("aa"));
		// The first answer already differs from anything known and still is not it.
		SessionPoller poller = expecting(f, f.fetcher(n -> n < 3 ? answer("cc", null) : answer("bb", null)), join, () -> false);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(p -> {
		}));
		assertEquals(SessionPoller.Source.SESSION, poller.source());
		assertEquals(3, f.fetchTimes.size());
	}

	@Test
	void theSecondJoinCanWin() {
		Fake f = new Fake();
		Join join = new Join(f, n -> n == 1 ? null : profile("bb"));
		SessionPoller poller = expecting(f, f.fetcher(n -> answer("aa", null)), join, () -> false);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(p -> {
		}));
		assertEquals(SessionPoller.Source.JOIN, poller.source());
		assertEquals(3000L, f.now);
		assertEquals(3, f.fetchTimes.size());
	}

	@Test
	void aFailingJoinFallsThroughWithoutThePause() {
		Fake f = new Fake();
		int[] tries = {0};
		SessionPoller.Handshake failing = new SessionPoller.Handshake() {
			@Override
			public void join(String serverId) throws Exception {
				tries[0]++;
				throw new java.io.IOException("429");
			}

			@Override
			public SessionProfile hasJoined(String serverId) {
				throw new AssertionError("the join failed");
			}
		};
		SessionPoller poller = expecting(f, f.fetcher(n -> n < 5 ? answer("aa", null) : answer("bb", null)), failing, () -> false);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(p -> {
		}));
		assertEquals(2, tries[0]);
		assertEquals(List.of(400L, 1100L, 2100L, 3600L, 5600L), f.fetchTimes);
	}

	@Test
	void theSecondJoinDoesNotWaitOutARateLimitPause() {
		Fake f = new Fake();
		Join join = new Join(f, n -> n == 1 ? null : profile("bb"));
		SessionPoller poller = expecting(f, f.fetcher(n -> SessionFetcher.Answer.RATE_LIMITED), join, () -> false);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(p -> {
		}));
		assertEquals(3000L, f.now);
		assertEquals(1, f.fetchTimes.size());
	}

	@Test
	void cancelledDuringTheJoinAsksNothingMore() {
		Fake f = new Fake();
		boolean[] cancelled = {false};
		Join join = new Join(f, n -> profile("bb"));
		join.duringJoin = () -> cancelled[0] = true;
		SessionPoller poller = expecting(f, f.fetcher(n -> answer("bb", null)), join, () -> cancelled[0]);
		assertEquals(SessionPoller.Result.CANCELLED, poller.run(p -> {
			throw new AssertionError("cancelled");
		}));
		assertEquals(0, join.asked);
		assertEquals(0, f.fetchTimes.size());
	}

	@Test
	void cancelledDuringHasJoinedReportsNothing() {
		Fake f = new Fake();
		boolean[] cancelled = {false};
		Join join = new Join(f, n -> {
			cancelled[0] = true;
			return profile("bb");
		});
		SessionPoller poller = expecting(f, f.fetcher(n -> answer("bb", null)), join, () -> cancelled[0]);
		assertEquals(SessionPoller.Result.CANCELLED, poller.run(p -> {
			throw new AssertionError("cancelled");
		}));
	}

	@Test
	void cancelledBeforeTheFirstJoinMakesNone() {
		Fake f = new Fake();
		Join join = new Join(f, n -> profile("bb"));
		assertEquals(SessionPoller.Result.CANCELLED, expecting(f, f.fetcher(n -> answer("bb", null)), join, () -> true).run(p -> {
		}));
		assertEquals(0, join.serverIds.size());
	}

	@Test
	void withoutAnExpectedLookThereIsNoJoin() {
		Fake f = new Fake();
		Join join = new Join(f, n -> profile("bb"));
		SessionPoller poller = new SessionPoller(f.fetcher(n -> answer("bb", null)), ID, null, "aa", () -> f.now, f::sleep, () -> false)
				.expecting(null, join);
		assertEquals(SessionPoller.Result.CHANGED, poller.run(p -> {
		}));
		assertEquals(0, join.serverIds.size());
		assertEquals(SessionPoller.Source.SESSION, poller.source());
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
