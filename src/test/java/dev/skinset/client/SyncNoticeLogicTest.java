package dev.skinset.client;

import dev.skinset.protocol.Frames;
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
		assertNull(SyncNotice.pick(true, false, null, null));
		assertNull(SyncNotice.pick(true, true, true, true));
	}

	@Test
	void noChannelMeansOthersSeeItAfterRejoin() {
		assertEquals("skinset.sync.no_server", SyncNotice.pick(false, false, null, null));
		assertEquals("skinset.sync.no_server", SyncNotice.pick(false, false, true, true));
	}

	@Test
	void anOldServerKeepsTheOldText() {
		assertEquals("skinset.toast.rejoin.server", SyncNotice.pick(false, true, null, null));
	}

	@Test
	void relayWithoutRefreshSaysRejoin() {
		assertEquals("skinset.sync.relay_only", SyncNotice.pick(false, true, true, false));
		assertEquals("skinset.sync.relay_only", SyncNotice.pick(false, true, false, false));
	}

	@Test
	void refreshSaysWaiting() {
		assertEquals("skinset.sync.waiting", SyncNotice.pick(false, true, true, true));
		assertEquals("skinset.sync.waiting", SyncNotice.pick(false, true, false, true));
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
						String key = SyncNotice.pick(single, channel, relay, refresh);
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
		assertEquals(Set.of("skinset.sync.no_server", "skinset.toast.rejoin.server", "skinset.sync.relay_only", "skinset.sync.waiting",
				"skinset.sync.shown", "skinset.sync.gave_up", "skinset.sync.not_possible"), keys);
		assertTrue(keys.stream().noneMatch(k -> k.contains("connect") || k.contains("kick")));
	}

	@Test
	void aRefreshIsBelievedOnlyShortlyAfterOurOwnApplied() {
		assertTrue(SyncNotice.withinRefreshWindow(1_000, 1_000 + 59_000));
		assertTrue(SyncNotice.withinRefreshWindow(1_000, 1_000));
		assertFalse(SyncNotice.withinRefreshWindow(1_000, 1_000 + 61_000));
		assertFalse(SyncNotice.withinRefreshWindow(0, 5_000)); // never applied on this connection: a fake frame
		assertFalse(SyncNotice.withinRefreshWindow(5_000, 1_000)); // the clock went back
	}
}
