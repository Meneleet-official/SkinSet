package dev.skinset.protocol;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FramesCapsTest {
	@Test
	void capsRoundTripsAllFlagCombinations() throws Exception {
		for (boolean relay : new boolean[]{false, true}) {
			for (boolean refresh : new boolean[]{false, true}) {
				Frames.Caps caps = assertInstanceOf(Frames.Caps.class, Frames.fromServer(Frames.caps(relay, refresh)));
				assertEquals(new Frames.Caps(relay, refresh), caps);
			}
		}
		assertArrayEquals(new byte[]{1, 7, 3}, Frames.caps(true, true));
		assertArrayEquals(new byte[]{1, 7, 0}, Frames.caps(false, false));
	}

	@Test
	void capsBitTwoIsSignedAndLegacyCapsStillDecode() throws Exception {
		for (int bits = 0; bits < 8; bits++) {
			boolean relay = (bits & 1) != 0, refresh = (bits & 2) != 0, signed = (bits & 4) != 0;
			byte[] frame = Frames.caps(relay, refresh, signed);
			assertArrayEquals(new byte[]{1, 7, (byte) bits}, frame);
			assertEquals(new Frames.Caps(relay, refresh, signed), Frames.fromServer(frame));
		}
		assertArrayEquals(Frames.caps(true, false, false), Frames.caps(true, false));
		assertEquals(new Frames.Caps(true, true, false), Frames.fromServer(new byte[]{1, 7, 3})); // a server from before SIGNED
		assertEquals(new Frames.Caps(true, true), new Frames.Caps(true, true, false));
	}

	@Test
	void signedTexturesRoundTripsWithStrictBounds() throws Exception {
		byte[] frame = Frames.signedTextures("dmFsdWU=", "c2ln");
		assertArrayEquals(new byte[]{1, 9, 0, 8, 'd', 'm', 'F', 's', 'd', 'W', 'U', '=', 0, 4, 'c', '2', 'l', 'n'}, frame);
		assertEquals(new Frames.SignedTextures("dmFsdWU=", "c2ln"), Frames.fromClient(frame));
		assertEquals(new Frames.SignedTextures("", ""), Frames.fromClient(Frames.signedTextures("", "")));
		// Cut short, trailing byte, a length that points past the end.
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(java.util.Arrays.copyOf(frame, frame.length - 1)));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(java.util.Arrays.copyOf(frame, frame.length + 1)));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(new byte[]{1, 9}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(new byte[]{1, 9, (byte) 0xFF, (byte) 0xFF, 1}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(new byte[]{1, 9, 0, 0, 0, 5, 1}));
	}

	@Test
	void signedTexturesIsCappedAtEightKilobytesInAll() throws Exception {
		int room = 8 * 1024 - (2 + 2 + 2);
		String value = "a".repeat(room - 100);
		byte[] max = Frames.signedTextures(value, "b".repeat(100));
		assertEquals(8 * 1024, max.length);
		assertEquals(new Frames.SignedTextures(value, "b".repeat(100)), Frames.fromClient(max));
		assertThrows(IllegalArgumentException.class, () -> Frames.signedTextures(value, "b".repeat(101)));
		assertThrows(IllegalArgumentException.class, () -> Frames.signedTextures(null, "x"));
		// A hand-made frame of 8 KB + 1 is refused by the reader too.
		byte[] big = new byte[8 * 1024 + 1];
		big[0] = 1;
		big[1] = 9;
		big[2] = (byte) ((room - 99) >> 8);
		big[3] = (byte) (room - 99);
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(big));
	}

	@Test
	void refreshRoundTripsEveryOutcome() throws Exception {
		for (Frames.Outcome outcome : Frames.Outcome.values()) {
			assertEquals(new Frames.Refresh(outcome), Frames.fromServer(Frames.refresh(outcome)));
		}
		assertArrayEquals(new byte[]{1, 8, 0}, Frames.refresh(Frames.Outcome.SHOWN));
		assertArrayEquals(new byte[]{1, 8, 3}, Frames.refresh(Frames.Outcome.DISABLED));
	}

	@Test
	void badCapsAndRefreshFramesAreRejected() {
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(new byte[]{1, 8, 4}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(new byte[]{1, 8, -1}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(new byte[]{1, 8}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(new byte[]{1, 7}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(new byte[]{1, 7, 3, 0}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(new byte[]{1, 8, 0, 0}));
	}

	@Test
	void anUnknownServerTypeIsUnknownButAnUnknownClientTypeIsBad() throws Exception {
		assertEquals(new Frames.Unknown(10), Frames.fromServer(new byte[]{1, 10}));
		assertEquals(new Frames.Unknown(100), Frames.fromServer(new byte[]{1, 100, 5, 5, 5}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(new byte[]{1, 10}));
		// SIGNED_TEXTURES (9) is a client-only type: a server frame of that type is bad, not unknown.
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(Frames.signedTextures("v", "s")));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(new byte[]{1, 9}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(Frames.caps(true, true)));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(Frames.refresh(Frames.Outcome.SHOWN)));
		// A client-only type is still not something a server sends, and a wrong version is still bad.
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(new byte[]{1, 1}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(new byte[]{1, 0}));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(new byte[]{2, 10}));
		assertEquals(1, Protocol.VERSION);
	}

	@Test
	void theOldFramesAreEncodedByteForByteAsBefore() throws Exception {
		assertArrayEquals(new byte[]{1, 1}, Frames.hello());
		assertArrayEquals(new byte[]{1, 3}, Frames.stop());
		assertArrayEquals(new byte[]{1, 6}, Frames.applied());
		UUID who = new UUID(0x0102030405060708L, 0x090A0B0C0D0E0F10L);
		assertArrayEquals(new byte[]{1, 5, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16}, Frames.gone(who));
		assertEquals(who, assertInstanceOf(Frames.Gone.class, Frames.fromServer(Frames.gone(who))).who());
	}
}
