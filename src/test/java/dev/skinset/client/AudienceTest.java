package dev.skinset.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Who sees the look about to be worn: pure choice, no game needed. */
class AudienceTest {
	private static final Boolean[] STATES = {null, true, false};
	private static final boolean[] BOTH = {false, true};

	/** A multiplayer server, an online account. */
	private static String server(boolean share, boolean channel, Boolean relay, Boolean refresh) {
		return Audience.key(true, false, false, false, share, channel, relay, refresh);
	}

	@Test
	void notConnectedSaysNothing() {
		for (boolean single : BOTH) {
			for (boolean offline : BOTH) {
				assertNull(Audience.key(false, single, false, offline, true, true, true, true));
			}
		}
	}

	@Test
	void anUnpublishedWorldIsYoursAlone() {
		for (boolean offline : BOTH) {
			assertEquals("skinset.audience.single", Audience.key(true, true, false, offline, true, true, true, true));
		}
	}

	@Test
	void aPublishedWorldCountsAsAServer() {
		assertEquals("skinset.audience.rejoin", Audience.key(true, true, true, false, true, false, null, null));
		assertEquals("skinset.audience.everyone_soon", Audience.key(true, true, true, false, true, true, true, true));
	}

	@Test
	void anOfflineAccountReachesOnlyARelay() {
		for (boolean share : BOTH) {
			for (boolean channel : BOTH) {
				for (Boolean relay : STATES) {
					for (Boolean refresh : STATES) {
						String want = channel && share && !Boolean.FALSE.equals(relay) ? "skinset.audience.skinset_only" : "skinset.audience.only_you";
						assertEquals(want, Audience.key(true, false, false, true, share, channel, relay, refresh));
					}
				}
			}
		}
	}

	@Test
	void withoutTheChannelOthersSeeItAfterRejoin() {
		for (boolean share : BOTH) {
			assertEquals("skinset.audience.rejoin", server(share, false, null, null));
			assertEquals("skinset.audience.rejoin", server(share, false, true, true));
		}
	}

	@Test
	void aRefreshingServerShowsEveryoneWhateverIsShared() {
		for (Boolean relay : STATES) {
			assertEquals("skinset.audience.everyone_soon", server(true, true, relay, true));
			assertEquals("skinset.audience.everyone_wait", server(false, true, relay, true));
		}
	}

	@Test
	void aServerThatSaidNothing() {
		assertEquals("skinset.audience.skinset_then_rejoin", server(true, true, null, null));
		assertEquals("skinset.audience.rejoin", server(false, true, null, null));
	}

	@Test
	void aRelayAloneNeedsSharing() {
		assertEquals("skinset.audience.skinset_then_rejoin", server(true, true, true, false));
		assertEquals("skinset.audience.rejoin", server(false, true, true, false));
	}

	@Test
	void neitherRelayNorRefresh() {
		assertEquals("skinset.audience.rejoin", server(true, true, false, false));
		assertEquals("skinset.audience.rejoin", server(false, true, false, false));
	}
}
