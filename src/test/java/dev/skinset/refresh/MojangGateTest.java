package dev.skinset.refresh;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MojangGateTest {
	@Test
	void theFirstAskPassesAndASecondInTheSameMillisecondDoesNot() {
		MojangGate gate = new MojangGate();
		assertEquals(0, gate.millisUntilNext(5_000));
		assertTrue(gate.tryAcquire(5_000));
		assertFalse(gate.tryAcquire(5_000));
		assertFalse(gate.tryAcquire(5_999));
		assertEquals(1000, gate.millisUntilNext(5_000));
		assertEquals(1, gate.millisUntilNext(5_999));
	}

	@Test
	void aThousandMillisecondsLaterItIsOpenAgain() {
		MojangGate gate = new MojangGate();
		assertTrue(gate.tryAcquire(0));
		assertTrue(gate.tryAcquire(1_000));
		assertFalse(gate.tryAcquire(1_500));
		assertTrue(gate.tryAcquire(2_000));
		assertEquals(0, gate.millisUntilNext(3_000));
	}

	@Test
	void aLongPauseDoesNotSaveUpAnythingToSpendInABurst() {
		MojangGate gate = new MojangGate();
		assertTrue(gate.tryAcquire(0));
		assertTrue(gate.tryAcquire(600_000));
		assertFalse(gate.tryAcquire(600_001));
	}

	@Test
	void oneGateServesEveryPlayer() {
		// The gate does not know players: whoever asks first in a second gets it.
		MojangGate shared = new MojangGate();
		assertTrue(shared.tryAcquire(10));
		assertFalse(shared.tryAcquire(10));
		assertFalse(shared.tryAcquire(500));
	}
}
