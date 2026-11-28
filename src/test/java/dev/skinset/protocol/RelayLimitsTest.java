package dev.skinset.protocol;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RelayLimitsTest {
	private static Look look(long seed) throws IOException {
		BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
		Random random = new Random(seed);
		for (int y = 0; y < 64; y++) {
			for (int x = 0; x < 64; x++) {
				image.setRGB(x, y, 0xFF000000 | random.nextInt(0xFFFFFF));
			}
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return new Look(out.toByteArray(), false, null, false);
	}

	private static final class Client implements Relay.Peer {
		final UUID id = UUID.randomUUID();
		final List<Frames.Message> got = new ArrayList<>();

		@Override
		public UUID id() {
			return id;
		}

		@Override
		public void send(byte[] frame) {
			try {
				got.add(Frames.fromServer(frame));
			} catch (Frames.BadFrame e) {
				throw new IllegalStateException(e);
			}
		}

		long count(Class<? extends Frames.Message> type) {
			return got.stream().filter(type::isInstance).count();
		}
	}

	@Test
	void capsIsAnsweredOnEveryHelloButNotMoreOftenThanEveryTwoSeconds() {
		Relay relay = new Relay(true, true, 0);
		Client a = new Client();
		relay.join(a);
		relay.handle(a, Frames.hello(), 0);
		relay.handle(a, Frames.hello(), 1_999); // too soon
		assertEquals(1, a.count(Frames.Caps.class));
		relay.handle(a, Frames.hello(), 2_000); // a retry of the client
		assertEquals(2, a.count(Frames.Caps.class));
	}

	@Test
	void aCapsThatCouldNotBeSentIsSentAtTheNextHello() {
		Relay relay = new Relay(true, true, 0);
		boolean[] broken = {true};
		List<byte[]> sent = new ArrayList<>();
		UUID id = UUID.randomUUID();
		Relay.Peer peer = new Relay.Peer() {
			@Override
			public UUID id() {
				return id;
			}

			@Override
			public void send(byte[] frame) {
				if (broken[0]) {
					throw new IllegalStateException("closing");
				}
				sent.add(frame);
			}
		};
		relay.join(peer);
		assertEquals(Relay.Result.OK, relay.handle(peer, Frames.hello(), 0));
		assertTrue(sent.isEmpty());
		broken[0] = false;
		relay.handle(peer, Frames.hello(), 100); // within 2 s of the failed one, but that one did not count
		assertEquals(1, sent.size());
	}

	@Test
	void capsIsAnsweredOncePerConnectionAlsoWithSharingOff() {
		Relay on = new Relay(true, true, 0);
		Client a = new Client();
		on.join(a);
		assertEquals(Relay.Result.OK, on.handle(a, Frames.hello(), 0));
		assertEquals(Relay.Result.OK, on.handle(a, Frames.hello(), 1));
		assertEquals(List.of(new Frames.Caps(true, true)), a.got);

		Relay off = new Relay(false, 0);
		Client b = new Client();
		off.join(b);
		assertEquals(Relay.Result.OK, off.handle(b, Frames.hello(), 0));
		assertEquals(List.of(new Frames.Caps(false, false)), b.got);

		off.leave(b.id, 100);
		off.join(b); // a new connection: told again
		off.handle(b, Frames.hello(), 200);
		assertEquals(2, b.got.size());
	}

	@Test
	void theAppliedCooldownSurvivesLeavingAndJoiningAgain() {
		Relay relay = new Relay(true, 0);
		relay.configure(15_000); // the old cooldown, to keep the times below readable
		List<UUID> asked = new ArrayList<>();
		relay.onApplied(asked::add);
		Client a = new Client();
		relay.join(a);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 1_000));
		relay.leave(a.id, 2_000);
		relay.join(a);
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.applied(), 5_000));
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 16_000));
		assertEquals(2, asked.size());
		// The note is dropped once the cooldown has passed.
		relay.tick(40_000);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 40_001));
	}

	@Test
	void aFrameAfterLeaveDoesNotMakeAGhost() throws Exception {
		Relay relay = new Relay(true, 0);
		Client a = new Client();
		Client b = new Client();
		relay.join(a);
		relay.join(b);
		relay.handle(b, Frames.hello(), 0);
		relay.handle(a, Frames.hello(), 0);
		relay.leave(a.id);
		assertEquals(Relay.Result.IGNORED, relay.handle(a, Frames.share(look(1)), 1_000));
		assertEquals(0, relay.sharing());
		relay.tick(32_000);
		assertEquals(0, relay.sharing());
		assertEquals(0, b.count(Frames.Remote.class));
		// After the quiet time the id is free again: a rejoin works as usual.
		relay.join(a);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.share(look(2)), 40_000));
		assertEquals(1, relay.sharing());
	}

	@Test
	void aGhostWhoNeverJoinedIsForgottenAfterThirtySeconds() throws Exception {
		Relay relay = new Relay(true, 0);
		Client b = new Client();
		Client ghost = new Client();
		relay.join(b);
		relay.handle(b, Frames.hello(), 0);
		relay.handle(ghost, Frames.share(look(3)), 0); // a frame before join is kept on purpose...
		assertEquals(1, relay.sharing());
		assertEquals(1, b.count(Frames.Remote.class));
		relay.tick(20_000);
		assertEquals(1, relay.sharing());
		relay.tick(31_000); // ...but not for ever
		assertEquals(0, relay.sharing());
		assertEquals(1, b.count(Frames.Gone.class));
	}

	@Test
	void aHeldBackShareIsSentByTickAndOnlyTheLastOne() throws Exception {
		Relay relay = new Relay(true, 5_000);
		Client a = new Client();
		Client b = new Client();
		relay.join(a);
		relay.join(b);
		relay.handle(b, Frames.hello(), 0);
		Look first = look(4);
		Look second = look(5);
		Look third = look(6);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.share(first), 10_000));
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.share(second), 11_000));
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.share(third), 12_000));
		relay.tick(13_000);
		assertEquals(1, b.count(Frames.Remote.class)); // too soon still
		relay.tick(15_000);
		assertEquals(2, b.count(Frames.Remote.class));
		assertEquals(third, assertInstanceOf(Frames.Remote.class, b.got.get(b.got.size() - 1)).look());
		relay.tick(30_000);
		assertEquals(2, b.count(Frames.Remote.class)); // nothing left to send
	}

	@Test
	void aHeldBackShareGoesAwayWithAStopOrALeave() throws Exception {
		Relay relay = new Relay(true, 5_000);
		Client a = new Client();
		Client b = new Client();
		relay.join(a);
		relay.join(b);
		relay.handle(b, Frames.hello(), 0);
		relay.handle(a, Frames.share(look(7)), 10_000);
		relay.handle(a, Frames.share(look(8)), 11_000);
		relay.handle(a, Frames.stop(), 12_000);
		relay.tick(20_000);
		assertEquals(0, relay.sharing());
		assertEquals(1, b.count(Frames.Remote.class));
	}

	@Test
	void hideSendsGoneAndSilencesShareUntilShow() throws Exception {
		Relay relay = new Relay(true, 0);
		Client a = new Client();
		Client b = new Client();
		relay.join(a);
		relay.join(b);
		relay.handle(b, Frames.hello(), 0);
		relay.handle(a, Frames.share(look(9)), 1_000);
		assertEquals(1, b.count(Frames.Remote.class));

		relay.hide(a.id);
		assertEquals(Set.of(a.id), relay.hidden());
		assertEquals(1, b.count(Frames.Gone.class));
		assertEquals(0, relay.sharing());
		assertEquals(Relay.Result.IGNORED, relay.handle(a, Frames.share(look(10)), 2_000));
		assertEquals(1, b.count(Frames.Remote.class));
		assertEquals(0, relay.sharing());

		relay.show(a.id);
		assertTrue(relay.hidden().isEmpty());
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.share(look(10)), 3_000));
		assertEquals(2, b.count(Frames.Remote.class));
	}

	@Test
	void hidingSomeoneWithNoLookSendsNothingAndTheHidingSurvivesLeavingAndJoining() throws Exception {
		Relay relay = new Relay(true, 0);
		Client a = new Client();
		Client b = new Client();
		relay.join(a);
		relay.join(b);
		relay.handle(b, Frames.hello(), 0);
		relay.hide(a.id);
		assertEquals(0, b.count(Frames.Gone.class));
		relay.leave(a.id, 100);
		assertEquals(Set.of(a.id), relay.hidden());
		relay.join(a);
		relay.handle(a, Frames.hello(), 40_000);
		assertEquals(Relay.Result.IGNORED, relay.handle(a, Frames.share(look(11)), 40_001));
		assertEquals(0, relay.sharing());
		assertEquals(0, b.count(Frames.Remote.class));
		relay.show(a.id);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.share(look(11)), 40_002));
		assertEquals(1, b.count(Frames.Remote.class));
	}

	@Test
	void appliedFromAHiddenPlayerIsIgnored() {
		Relay relay = new Relay(true, 0);
		List<UUID> asked = new ArrayList<>();
		relay.onApplied(asked::add);
		Client a = new Client();
		relay.join(a);
		relay.hide(a.id);
		assertEquals(Relay.Result.IGNORED, relay.handle(a, Frames.applied(), 1_000));
		assertTrue(asked.isEmpty());
		relay.show(a.id);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 1_001));
		assertEquals(List.of(a.id), asked);
	}

	@Test
	void anAppliedThatCameTooSoonIsHandledByTickAfterTheCooldown() {
		Relay relay = new Relay(true, 0);
		relay.configure(15_000); // the old cooldown, to keep the times below readable
		List<UUID> asked = new ArrayList<>();
		relay.onApplied(asked::add);
		Client a = new Client();
		relay.join(a);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 1_000));
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.applied(), 5_000));
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.applied(), 6_000));
		relay.tick(10_000);
		assertEquals(1, asked.size()); // still cooling down
		relay.tick(16_000);
		assertEquals(2, asked.size()); // the note of the second skin change is not lost, and only one
		relay.tick(40_000);
		assertEquals(2, asked.size());
	}

	@Test
	void aPendingAppliedIsDroppedWhenThePlayerLeavesOrIsHidden() {
		Relay relay = new Relay(true, 0);
		relay.configure(15_000); // the old cooldown, to keep the times below readable
		List<UUID> asked = new ArrayList<>();
		relay.onApplied(asked::add);
		Client a = new Client();
		Client b = new Client();
		relay.join(a);
		relay.join(b);
		relay.handle(a, Frames.applied(), 1_000);
		relay.handle(a, Frames.applied(), 2_000);
		relay.handle(b, Frames.applied(), 1_000);
		relay.handle(b, Frames.applied(), 2_000);
		relay.leave(a.id, 3_000);
		relay.hide(b.id);
		relay.tick(30_000);
		assertEquals(2, asked.size()); // only the first of each
	}
}
