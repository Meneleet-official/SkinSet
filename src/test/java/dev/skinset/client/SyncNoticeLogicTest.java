package dev.skinset.client;

import dev.skinset.protocol.Frames;
import dev.skinset.refresh.RefreshJobs;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which sentence the player gets after a new skin: pure choice, no game needed. */
class SyncNoticeLogicTest {
	@Test
	void singleplayerSaysNothing() {
		assertNull(SyncNotice.pick(true, true, false, null, null));
		assertNull(SyncNotice.pick(true, true, true, true, true));
	}

	@Test
	void noChannelMeansOthersSeeItAfterRejoin() {
		assertEquals("skinset.sync.no_server", SyncNotice.pick(false, true, false, null, null));
		assertEquals("skinset.sync.no_server", SyncNotice.pick(false, true, false, true, true));
	}

	@Test
	void aServerThatSaidNothingIsPromisedWhatAudiencePromises() {
		assertEquals("skinset.sync.relay_only", SyncNotice.pick(false, true, true, null, null));
		assertEquals("skinset.audience.skinset_then_rejoin", Audience.key(true, false, false, false, true, true, null, null));
	}

	@Test
	void withoutRefreshOnlyARelayShowsItNow() {
		assertEquals("skinset.sync.relay_only", SyncNotice.pick(false, true, true, true, false));
		assertEquals("skinset.sync.no_server", SyncNotice.pick(false, true, true, false, false));
	}

	@Test
	void refreshSaysWaiting() {
		assertEquals("skinset.sync.waiting", SyncNotice.pick(false, true, true, true, true));
		assertEquals("skinset.sync.waiting", SyncNotice.pick(false, true, true, false, true));
	}

	@Test
	void withSharingOffNobodyIsSaidToSeeItBeforeTheServerHasIt() {
		for (Boolean relay : new Boolean[]{null, true, false}) {
			assertEquals("skinset.sync.waiting_unshared", SyncNotice.pick(false, false, true, relay, true));
			assertEquals("skinset.sync.no_server", SyncNotice.pick(false, false, true, relay, false));
			assertEquals("skinset.sync.no_server", SyncNotice.pick(false, false, true, relay, null));
		}
		assertEquals("skinset.sync.no_server", SyncNotice.pick(false, false, false, null, null));
		assertNull(SyncNotice.pick(true, false, true, true, true));
		assertEquals("skinset.sync.shown", SyncNotice.pick(Frames.Outcome.SHOWN, false));
		assertEquals("skinset.sync.no_server", SyncNotice.pick(Frames.Outcome.GAVE_UP, false));
		assertEquals("skinset.sync.no_server", SyncNotice.pick(Frames.Outcome.DISABLED, false));
		assertEquals("skinset.audience.only_you", SyncNotice.pick(Frames.Outcome.NOT_POSSIBLE, false));
		for (Frames.Outcome outcome : Frames.Outcome.values()) {
			assertEquals(SyncNotice.pick(outcome), SyncNotice.pick(outcome, true));
		}
	}

	@Test
	void everyOutcomeHasItsOwnKey() {
		assertEquals("skinset.sync.shown", SyncNotice.pick(Frames.Outcome.SHOWN));
		assertEquals("skinset.sync.gave_up", SyncNotice.pick(Frames.Outcome.GAVE_UP));
		assertEquals("skinset.sync.not_possible", SyncNotice.pick(Frames.Outcome.NOT_POSSIBLE));
		assertEquals("skinset.sync.relay_only", SyncNotice.pick(Frames.Outcome.DISABLED));
	}

	/** The only texts there are: all informing, none about reconnecting. */
	@Test
	void noTextAsksForOrDoesAReconnect() {
		Set<String> keys = new HashSet<>();
		Boolean[] states = {null, true, false};
		for (boolean single : new boolean[]{false, true}) {
			for (boolean channel : new boolean[]{false, true}) {
				for (Boolean relay : states) {
					for (Boolean refresh : states) {
						String key = SyncNotice.pick(single, true, channel, relay, refresh);
						if (key != null) {
							keys.add(key);
						}
					}
				}
			}
		}
		for (Frames.Outcome outcome : Frames.Outcome.values()) {
			keys.add(SyncNotice.pick(outcome));
		}
		assertEquals(Set.of("skinset.sync.no_server", "skinset.sync.relay_only", "skinset.sync.waiting",
				"skinset.sync.shown", "skinset.sync.gave_up", "skinset.sync.not_possible"), keys);
		assertTrue(keys.stream().noneMatch(k -> k.contains("connect") || k.contains("kick")));
	}

	@Test
	void aRefreshIsAwaitedThroughTheWholeServerSchedule() {
		SyncNotice.Awaiting awaiting = new SyncNotice.Awaiting();
		awaiting.sent(1_000);
		assertTrue(awaiting.answered(1_000 + 150_000)); // the server's last try comes after about 140 s
		awaiting.sent(1_000);
		assertTrue(awaiting.answered(1_000));
		awaiting.sent(1_000);
		assertTrue(awaiting.answered(1_000 + SyncNotice.AWAIT_CEILING_MS));
		awaiting.sent(1_000);
		assertFalse(awaiting.answered(1_000 + SyncNotice.AWAIT_CEILING_MS + 1));
		awaiting.sent(5_000);
		assertFalse(awaiting.answered(1_000)); // the clock went back
	}

	@Test
	void theCeilingCoversTheScheduleWithEveryTryRateLimited() {
		long slowest = 0;
		for (int wait : RefreshJobs.WAIT_SECONDS) {
			slowest += Math.max(wait, RefreshJobs.RATE_LIMITED_WAIT_SECONDS) * 1000L;
		}
		assertTrue(SyncNotice.AWAIT_CEILING_MS > slowest);
		assertTrue(SyncNotice.AWAIT_CEILING_MS >= 200_000);
	}

	@Test
	void twoQuickAppliedsAreEachAnswered() {
		SyncNotice.Awaiting awaiting = new SyncNotice.Awaiting();
		awaiting.sent(1_000);
		awaiting.sent(2_000); // held by the server's cooldown, answered after the first
		assertTrue(awaiting.answered(3_000));
		assertTrue(awaiting.answered(100_000));
		assertFalse(awaiting.answered(101_000));
	}

	@Test
	void theCeilingCountsFromTheNewestAppliedAndEndsAllWaiting() {
		SyncNotice.Awaiting awaiting = new SyncNotice.Awaiting();
		awaiting.sent(1_000);
		awaiting.sent(50_000);
		assertTrue(awaiting.answered(50_000 + SyncNotice.AWAIT_CEILING_MS)); // one merged poll
		assertFalse(awaiting.answered(50_001 + SyncNotice.AWAIT_CEILING_MS)); // the left-over one expired
		awaiting.sent(1_000);
		long later = 2_000 + SyncNotice.AWAIT_CEILING_MS;
		awaiting.sent(later); // the expired one is not carried over
		assertTrue(awaiting.answered(later));
		assertFalse(awaiting.answered(later));
		awaiting.sent(1_000);
		awaiting.sent(2_000);
		awaiting.clear(); // disconnected
		assertFalse(awaiting.answered(3_000));
	}

	@Test
	void onlyAsManyRefreshesAsOurOwnAppliedsAreBelieved() {
		SyncNotice.Awaiting awaiting = new SyncNotice.Awaiting();
		assertFalse(awaiting.answered(5_000)); // never applied on this connection: a fake frame
		awaiting.sent(1_000);
		assertTrue(awaiting.answered(2_000));
		assertFalse(awaiting.answered(3_000));
		awaiting.sent(4_000);
		awaiting.clear(); // disconnected
		assertFalse(awaiting.answered(5_000));
	}
}
