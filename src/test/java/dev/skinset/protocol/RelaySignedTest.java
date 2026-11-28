package dev.skinset.protocol;

import dev.skinset.refresh.SessionProfile;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RelaySignedTest {
	private static final class Client implements Relay.Peer {
		final UUID id = UUID.randomUUID();
		final List<byte[]> sent = new ArrayList<>();

		@Override
		public UUID id() {
			return id;
		}

		@Override
		public void send(byte[] frame) {
			sent.add(frame);
		}
	}

	private static final class Heard {
		final List<UUID> who = new ArrayList<>();
		final List<SessionProfile> what = new ArrayList<>();
	}

	private static Heard listen(Relay relay) {
		Heard heard = new Heard();
		relay.onSigned((id, profile) -> {
			heard.who.add(id);
			heard.what.add(profile);
		});
		return heard;
	}

	@Test
	void signedTexturesAreForwardedWithTheConnectionsId() {
		Relay relay = new Relay(true, true, true, 0);
		Heard heard = listen(relay);
		Client a = new Client();
		Client b = new Client();
		relay.join(a);
		relay.join(b);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.signedTextures("v1", "s1"), 1_000));
		assertEquals(List.of(a.id), heard.who);
		assertEquals(List.of(new SessionProfile("v1", "s1")), heard.what);
		// The frame has no player in it, so another player cannot be named: b's own connection is b.
		assertEquals(Relay.Result.OK, relay.handle(b, Frames.signedTextures("v2", "s2"), 1_000));
		assertEquals(List.of(a.id, b.id), heard.who);
	}

	@Test
	void ignoredWhenHiddenOrNotJoinedButHeardWithSharingOff() {
		Relay relay = new Relay(true, true, true, 0);
		Heard heard = listen(relay);
		Client a = new Client();
		Client ghost = new Client();
		relay.join(a);
		assertEquals(Relay.Result.IGNORED, relay.handle(ghost, Frames.signedTextures("v", "s"), 1_000)); // never joined
		relay.hide(a.id);
		assertEquals(Relay.Result.IGNORED, relay.handle(a, Frames.signedTextures("v", "s"), 2_000));
		relay.show(a.id);
		assertTrue(heard.who.isEmpty());
		relay.configure(false, 0);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.signedTextures("v", "s"), 3_000)); // sharing off: heard like "applied"
		assertEquals(List.of(a.id), heard.who);
		relay.hide(a.id);
		assertEquals(Relay.Result.IGNORED, relay.handle(a, Frames.signedTextures("v", "s"), 3_500)); // still not from a hidden player
		relay.show(a.id);
		relay.configure(true, 0);
		relay.leave(a.id, 4_000);
		assertEquals(Relay.Result.IGNORED, relay.handle(a, Frames.signedTextures("v", "s"), 4_001)); // left
		assertEquals(1, heard.who.size());
	}

	@Test
	void aPlayerIsHeldToOneSignedFramePerSecondAndNoAppliedCooldown() {
		Relay relay = new Relay(true, true, true, 0);
		Heard heard = listen(relay);
		List<UUID> applied = new ArrayList<>();
		relay.onApplied(applied::add);
		Client a = new Client();
		relay.join(a);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.signedTextures("v", "s"), 10_000));
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.signedTextures("v", "s"), 10_999));
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.signedTextures("v", "s"), 11_000));
		assertEquals(2, heard.who.size());
		// The "applied" cooldown does not touch it, and "applied" is not held back by it.
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 11_001));
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.signedTextures("v", "s"), 12_001));
		assertEquals(List.of(a.id), applied);
	}

	@Test
	void appliedCooldownIsConfigurableAndDefaultsToFourSeconds() {
		Relay relay = new Relay(true, 0);
		List<UUID> applied = new ArrayList<>();
		relay.onApplied(applied::add);
		Client a = new Client();
		relay.join(a);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 1_000));
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.applied(), 4_999));
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 5_000));
		relay.configure(10_000);
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.applied(), 14_999));
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 15_000));
		assertEquals(2, applied.size() - 1);
		Relay custom = new Relay(true, true, true, 0, 1_000);
		custom.onApplied(applied::add);
		Client b = new Client();
		custom.join(b);
		assertEquals(Relay.Result.OK, custom.handle(b, Frames.applied(), 0));
		assertEquals(Relay.Result.OK, custom.handle(b, Frames.applied(), 1_000));
	}

	@Test
	void capsStillSaysSignedWhenSharingIsOff() throws Exception {
		Relay relay = new Relay(false, true, true, 0);
		Client a = new Client();
		relay.join(a);
		relay.handle(a, Frames.hello(), 0);
		assertEquals(new Frames.Caps(false, true, true), Frames.fromServer(a.sent.get(0)));
	}

	@Test
	void capsTellsClientsThatSignedIsWanted() throws Exception {
		Relay relay = new Relay(true, true, true, 0);
		Client a = new Client();
		relay.join(a);
		relay.handle(a, Frames.hello(), 0);
		assertEquals(new Frames.Caps(true, true, true), Frames.fromServer(a.sent.get(0)));
		Relay old = new Relay(true, true, 0);
		Client b = new Client();
		old.join(b);
		old.handle(b, Frames.hello(), 0);
		assertEquals(new Frames.Caps(true, true, false), Frames.fromServer(b.sent.get(0)));
	}

	@Test
	void hasModIsTrueAfterHelloEvenWithSharingOff() {
		Relay relay = new Relay(false, 0);
		Client a = new Client();
		Client b = new Client();
		relay.join(a);
		relay.join(b);
		relay.handle(a, Frames.hello(), 0);
		assertTrue(relay.hasMod(a.id));
		assertFalse(relay.hasMod(b.id));
		assertFalse(relay.hasMod(UUID.randomUUID()));
		relay.leave(a.id);
		assertFalse(relay.hasMod(a.id));
	}
}
