package dev.skinset.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** When HELLO goes to the server: pure schedule, no game needed. */
class LookSharingGreetingTest {
	private final LookSharing.Greeting greeting = new LookSharing.Greeting();

	@Test
	void onceWhenConnectedWhateverTheSetting() {
		assertFalse(greeting.due(false, true, false, 1));
		assertTrue(greeting.due(true, false, false, 2));
		assertFalse(greeting.due(true, false, true, 3));
		greeting.reset();
		assertTrue(greeting.due(true, true, false, 4));
		assertFalse(greeting.due(true, true, true, 5));
	}

	@Test
	void retriedAFewTimesWhileNoCapsCame() {
		int sent = 0;
		for (int tick = 1; tick <= 10 * LookSharing.HELLO_RETRY_TICKS; tick++) {
			if (greeting.due(true, false, false, tick)) {
				sent++;
			}
		}
		assertTrue(sent == LookSharing.HELLO_MAX_TRIES, "sent " + sent);
	}

	@Test
	void everySwitchBackOnSaysItAgainOnce() {
		assertTrue(greeting.due(true, true, false, 1));
		for (int tick = 10; tick <= 30; tick += 10) {
			assertFalse(greeting.due(true, false, true, tick));
			assertTrue(greeting.due(true, true, true, tick + 1));
			assertFalse(greeting.due(true, true, true, tick + 2));
		}
	}

	@Test
	void switchedOnAfterJoiningWithItOff() {
		assertTrue(greeting.due(true, false, false, 1));
		assertTrue(greeting.due(true, true, true, 2));
		assertFalse(greeting.due(true, true, true, 3));
	}

	@Test
	void aSwitchWhileNotConnectedIsSaidOnceConnected() {
		assertTrue(greeting.due(true, true, true, 1));
		assertFalse(greeting.due(false, false, true, 2));
		assertFalse(greeting.due(false, true, true, 3));
		assertTrue(greeting.due(true, true, true, 4));
	}

	@Test
	void aNewConnectionForgetsTheOldOne() {
		assertTrue(greeting.due(true, true, true, 1));
		greeting.due(true, false, true, 2);
		greeting.reset();
		assertFalse(greeting.due(false, true, false, 3));
		assertTrue(greeting.due(true, true, false, 4));
		assertFalse(greeting.due(true, true, true, 5));
	}
}
