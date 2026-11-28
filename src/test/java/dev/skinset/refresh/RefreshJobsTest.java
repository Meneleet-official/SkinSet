package dev.skinset.refresh;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RefreshJobsTest {
	private static final UUID MOJANG = UUID.fromString("0f4a2b3c-4d5e-46f7-a8b9-c0d1e2f3a4b5");

	@Test
	void onlyMojangIdsAreAskedAbout() {
		assertTrue(RefreshJobs.isMojangId(MOJANG));
		assertTrue(RefreshJobs.isMojangId(UUID.randomUUID()));
		// What an offline-mode server makes from a name.
		assertFalse(RefreshJobs.isMojangId(UUID.nameUUIDFromBytes("OfflinePlayer:Steve".getBytes())));
		// A Bedrock (Floodgate) style id.
		assertFalse(RefreshJobs.isMojangId(new UUID(0, 0x0009_01f6_4f65_aa4dL)));
		assertFalse(RefreshJobs.isMojangId(null));
	}

	@Test
	void appliesTheFirstAnswerThatShowsSomethingNew() {
		RefreshJobs jobs = new RefreshJobs();
		long chain = jobs.requested(MOJANG);
		assertTrue(chain >= 0);
		int gen = jobs.fetching(MOJANG, chain);
		assertEquals(new RefreshJobs.Step(false, RefreshJobs.WAIT_SECONDS[1]), jobs.answered(MOJANG, chain, gen, false, false));
		gen = jobs.fetching(MOJANG, chain);
		assertEquals(new RefreshJobs.Step(true, -1), jobs.answered(MOJANG, chain, gen, true, false));
		assertFalse(jobs.running(MOJANG));
		assertEquals(-1, jobs.fetching(MOJANG, chain));
	}

	@Test
	void givesUpAfterTheLastTry() {
		RefreshJobs jobs = new RefreshJobs();
		long chain = jobs.requested(MOJANG);
		int total = RefreshJobs.WAIT_SECONDS[0];
		for (int i = 1; i < RefreshJobs.WAIT_SECONDS.length; i++) {
			RefreshJobs.Step step = jobs.answered(MOJANG, chain, jobs.fetching(MOJANG, chain), false, false);
			assertEquals(RefreshJobs.WAIT_SECONDS[i], step.nextDelaySeconds());
			total += step.nextDelaySeconds();
		}
		assertEquals(RefreshJobs.Step.STOP, jobs.answered(MOJANG, chain, jobs.fetching(MOJANG, chain), false, false));
		assertFalse(jobs.running(MOJANG));
		// Long enough to get past Mojang's cache of about a minute several times over, but not forever.
		assertTrue(total >= 120 && total <= 300, "total " + total);
	}

	@Test
	void aSecondApplyDuringAPollIsNotLost() {
		RefreshJobs jobs = new RefreshJobs();
		long chain = jobs.requested(MOJANG);
		int gen = jobs.fetching(MOJANG, chain);
		jobs.answered(MOJANG, chain, gen, false, false);
		jobs.answered(MOJANG, chain, jobs.fetching(MOJANG, chain), false, false);
		// The player wears another skin while the poll is waiting: no second poll, the running one starts over.
		assertEquals(-1, jobs.requested(MOJANG));
		RefreshJobs.Step step = jobs.answered(MOJANG, chain, jobs.fetching(MOJANG, chain), false, false);
		assertEquals(RefreshJobs.WAIT_SECONDS[1], step.nextDelaySeconds());
	}

	@Test
	void aSkinFoundForAnOlderApplyIsShownAndThePollGoesOn() {
		RefreshJobs jobs = new RefreshJobs();
		long chain = jobs.requested(MOJANG);
		int gen = jobs.fetching(MOJANG, chain); // asks Mojang...
		jobs.requested(MOJANG); // ...while the player applies yet another skin
		RefreshJobs.Step step = jobs.answered(MOJANG, chain, gen, true, false);
		assertTrue(step.apply());
		assertTrue(step.nextDelaySeconds() > 0);
		assertTrue(jobs.running(MOJANG));
		// The next answer, asked after the newer apply, ends it.
		assertEquals(new RefreshJobs.Step(true, -1), jobs.answered(MOJANG, chain, jobs.fetching(MOJANG, chain), true, false));
	}

	@Test
	void aClientSayingAppliedOverAndOverCannotKeepAPollGoing() {
		RefreshJobs jobs = new RefreshJobs();
		long chain = jobs.requested(MOJANG);
		int fetches = 0;
		RefreshJobs.Step step;
		do {
			jobs.requested(MOJANG); // starts the tries over each time
			step = jobs.answered(MOJANG, chain, jobs.fetching(MOJANG, chain), false, false);
			fetches++;
		} while (step.nextDelaySeconds() >= 0 && fetches < 1000);
		assertTrue(fetches <= RefreshJobs.MAX_FETCHES, "fetches " + fetches);
		assertFalse(jobs.running(MOJANG));
	}

	@Test
	void atMostEightPlayersArePolledAtOnce() {
		RefreshJobs jobs = new RefreshJobs();
		UUID first = UUID.randomUUID();
		assertTrue(jobs.requested(first) >= 0);
		for (int i = 1; i < RefreshJobs.MAX_ACTIVE_POLLS; i++) {
			assertTrue(jobs.requested(UUID.randomUUID()) >= 0);
		}
		UUID extra = UUID.randomUUID();
		assertEquals(RefreshJobs.REFUSED, jobs.requested(extra));
		assertFalse(jobs.running(extra));
		assertEquals(-1, jobs.requested(first)); // a player who is polled already is not refused: their poll starts over
		jobs.forget(first);
		assertTrue(jobs.requested(extra) >= 0); // a place is free again
	}

	@Test
	void retriesAreNeverCloserThanTheMinimumSpacingAndJitterIsSmall() {
		RefreshJobs jobs = new RefreshJobs();
		long chain = jobs.requested(MOJANG);
		for (int i = 1; i < RefreshJobs.WAIT_SECONDS.length; i++) {
			RefreshJobs.Step step = jobs.answered(MOJANG, chain, jobs.fetching(MOJANG, chain), false, false);
			assertTrue(step.nextDelaySeconds() >= RefreshJobs.MIN_SPACING_SECONDS);
		}
		for (int i = 0; i < 200; i++) {
			long jitter = RefreshJobs.jitterMillis();
			assertTrue(jitter >= 0 && jitter < RefreshJobs.MAX_JITTER_MILLIS, "jitter " + jitter);
		}
	}

	@Test
	void waitsLongerWhenMojangSaysTooMany() {
		RefreshJobs jobs = new RefreshJobs();
		long chain = jobs.requested(MOJANG);
		RefreshJobs.Step step = jobs.answered(MOJANG, chain, jobs.fetching(MOJANG, chain), false, true);
		assertEquals(RefreshJobs.RATE_LIMITED_WAIT_SECONDS, step.nextDelaySeconds());
	}

	@Test
	void aPollOfAPlayerWhoLeftEnds() {
		RefreshJobs jobs = new RefreshJobs();
		long chain = jobs.requested(MOJANG);
		int gen = jobs.fetching(MOJANG, chain);
		jobs.forget(MOJANG);
		assertEquals(RefreshJobs.Step.STOP, jobs.answered(MOJANG, chain, gen, true, false));
		// They come back and apply again: the old poll's tasks find their chain gone and stop.
		long again = jobs.requested(MOJANG);
		assertTrue(again >= 0 && again != chain);
		assertEquals(-1, jobs.fetching(MOJANG, chain));
		assertEquals(RefreshJobs.Step.STOP, jobs.answered(MOJANG, chain, gen, true, false));
		assertTrue(jobs.running(MOJANG));
	}
}
