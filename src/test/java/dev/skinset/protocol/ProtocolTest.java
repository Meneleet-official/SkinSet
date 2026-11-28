package dev.skinset.protocol;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolTest {
	private static byte[] png(int w, int h, long seed) throws IOException {
		BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		Random random = new Random(seed);
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				image.setRGB(x, y, 0xFF000000 | random.nextInt(0xFFFFFF));
			}
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	private static Look look(long seed, boolean slim) throws IOException {
		return new Look(png(64, 64, seed), slim, null, false);
	}

	private static final class Client implements Relay.Peer {
		final UUID id;
		final List<byte[]> got = new ArrayList<>();
		/** CAPS frames (the answer to HELLO) are kept apart so the looks a test counts are only looks. */
		final List<byte[]> caps = new ArrayList<>();

		Client(UUID id) {
			this.id = id;
		}

		@Override
		public UUID id() {
			return id;
		}

		@Override
		public void send(byte[] frame) {
			(frame[1] == 7 ? caps : got).add(frame);
		}
	}

	@Test
	void shareRoundTripsWithCape() throws Exception {
		Look original = new Look(png(64, 64, 1), true, png(64, 32, 2), true);
		byte[] frame = Frames.share(original);
		assertTrue(frame.length <= Protocol.MAX_FRAME);
		Frames.Share read = assertInstanceOf(Frames.Share.class, Frames.fromClient(frame));
		assertEquals(original, read.look());
		assertEquals(original.key(), read.look().key());
	}

	@Test
	void remoteCarriesTheWhoAndGoneToo() throws Exception {
		UUID who = UUID.randomUUID();
		Look original = look(3, false);
		Frames.Remote remote = assertInstanceOf(Frames.Remote.class, Frames.fromServer(Frames.remote(who, original)));
		assertEquals(who, remote.who());
		assertEquals(original, remote.look());
		assertEquals(who, assertInstanceOf(Frames.Gone.class, Frames.fromServer(Frames.gone(who))).who());
	}

	@Test
	void aClientCannotSendServerFramesAndTheOtherWayAround() throws Exception {
		byte[] remote = Frames.remote(UUID.randomUUID(), look(4, false));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(remote));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(Frames.share(look(5, false))));
	}

	@Test
	void rejectsWrongSizesAndGarbage() throws Exception {
		assertNotNull(Look.problem(png(32, 32, 6), null));
		assertNotNull(Look.problem("not a png, but long enough to pass a length check......".getBytes(), null));
		assertNotNull(Look.problem(png(64, 64, 7), png(128, 64, 8)));
		assertNull(Look.problem(png(64, 64, 9), null));
		assertThrows(IllegalArgumentException.class, () -> Frames.share(new Look(png(32, 32, 10), false, null, false)));

		byte[] good = Frames.share(look(11, false));
		byte[] truncated = java.util.Arrays.copyOf(good, good.length - 10);
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(truncated));
		byte[] trailing = java.util.Arrays.copyOf(good, good.length + 1);
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(trailing));
		// A length that claims more than the frame holds must not allocate or read past the end.
		byte[] lying = good.clone();
		lying[3] = (byte) 0x7F;
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(lying));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(new byte[Protocol.MAX_FRAME + 100]));
		assertThrows(Frames.BadFrame.class, () -> Frames.fromClient(new byte[]{2, 1}));
	}

	@Test
	void relayTellsOthersAtOnceAndNeverEchoes() throws Exception {
		Relay relay = new Relay(true, 0);
		Client a = new Client(UUID.randomUUID());
		Client b = new Client(UUID.randomUUID());
		relay.join(a);
		relay.join(b);
		relay.handle(a, Frames.hello(), 0);
		relay.handle(b, Frames.hello(), 0);

		Look look = look(12, true);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.share(look), 1000));
		assertTrue(a.got.isEmpty());
		assertEquals(1, b.got.size());
		Frames.Remote remote = assertInstanceOf(Frames.Remote.class, Frames.fromServer(b.got.get(0)));
		assertEquals(a.id, remote.who());
		assertEquals(look, remote.look());
	}

	@Test
	void aPlayerWhoJoinsLaterGetsEveryoneElsesLook() throws Exception {
		Relay relay = new Relay(true, 0);
		Client a = new Client(UUID.randomUUID());
		Client b = new Client(UUID.randomUUID());
		relay.join(a);
		relay.handle(a, Frames.share(look(13, false)), 0);
		relay.join(b);
		assertTrue(b.got.isEmpty()); // not told anything before it says hello: a vanilla client is left alone
		relay.handle(b, Frames.hello(), 1);
		assertEquals(1, b.got.size());
		assertEquals(a.id, assertInstanceOf(Frames.Remote.class, Frames.fromServer(b.got.get(0))).who());
	}

	@Test
	void leavingAndStoppingTellOthersAndForgetTheLook() throws Exception {
		Relay relay = new Relay(true, 0);
		Client a = new Client(UUID.randomUUID());
		Client b = new Client(UUID.randomUUID());
		relay.join(a);
		relay.join(b);
		relay.handle(b, Frames.hello(), 0);
		relay.handle(a, Frames.share(look(14, false)), 0);
		assertEquals(1, relay.sharing());
		relay.handle(a, Frames.stop(), 1);
		assertEquals(0, relay.sharing());
		assertEquals(a.id, assertInstanceOf(Frames.Gone.class, Frames.fromServer(b.got.get(1))).who());

		relay.handle(a, Frames.share(look(15, false)), 2);
		relay.leave(a.id);
		assertEquals(0, relay.sharing());
		assertEquals(4, b.got.size()); // remote, gone, remote, gone
		assertInstanceOf(Frames.Gone.class, Frames.fromServer(b.got.get(b.got.size() - 1)));
	}

	@Test
	void rateLimitDisabledAndBadFramesAreAnsweredWithoutSideEffects() throws Exception {
		Relay relay = new Relay(true, 5000);
		Client a = new Client(UUID.randomUUID());
		Client b = new Client(UUID.randomUUID());
		relay.join(a);
		relay.join(b);
		relay.handle(b, Frames.hello(), 0);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.share(look(16, false)), 10_000));
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.share(look(17, false)), 12_000));
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.share(look(17, false)), 15_000));
		assertEquals(Relay.Result.BAD, relay.handle(a, new byte[]{1, 2, 0, 0}, 20_000));
		assertEquals(Relay.Result.IGNORED, relay.handle(a, new byte[]{9, 2}, 20_000));
		assertEquals(2, b.got.size());

		relay.configure(false, 0);
		assertEquals(Relay.Result.IGNORED, relay.handle(a, Frames.share(look(18, false)), 30_000));
		assertEquals(2, b.got.size());
	}

	@Test
	void aBrokenConnectionDoesNotStopTheOthers() throws Exception {
		Relay relay = new Relay(true, 0);
		Client a = new Client(UUID.randomUUID());
		Relay.Peer broken = new Relay.Peer() {
			final UUID id = UUID.randomUUID();

			@Override
			public UUID id() {
				return id;
			}

			@Override
			public void send(byte[] frame) {
				throw new IllegalStateException("closed");
			}
		};
		Client c = new Client(UUID.randomUUID());
		relay.join(broken);
		relay.join(c);
		relay.handle(broken, Frames.hello(), 0);
		relay.handle(c, Frames.hello(), 0);
		relay.handle(a, Frames.share(look(19, false)), 0);
		assertEquals(1, c.got.size());
	}

	@Test
	void appliedReachesTheServerOnceInAWhile() throws Exception {
		Relay relay = new Relay(true, 0);
		relay.configure(15_000); // the old cooldown, to keep the times below readable
		List<UUID> asked = new ArrayList<>();
		relay.onApplied(asked::add);
		Client a = new Client(UUID.randomUUID());
		relay.join(a);
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 1_000));
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.applied(), 5_000));
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 20_000));
		assertEquals(List.of(a.id, a.id), asked);
		assertThrows(Frames.BadFrame.class, () -> Frames.fromServer(Frames.applied()));
	}

	@Test
	void appliedIsHeardWithSharingOff() throws Exception {
		Relay relay = new Relay(false, 0);
		relay.configure(15_000); // the old cooldown, to keep the times below readable
		List<UUID> asked = new ArrayList<>();
		relay.onApplied(asked::add);
		Client a = new Client(UUID.randomUUID());
		Client b = new Client(UUID.randomUUID());
		relay.join(a);
		relay.join(b);
		// Behaviour changed on purpose: HELLO is answered with CAPS even with sharing off (and nothing else is done).
		assertEquals(Relay.Result.OK, relay.handle(b, Frames.hello(), 0));
		assertEquals(Frames.Caps.class, Frames.fromServer(b.caps.get(0)).getClass());
		assertEquals(Relay.Result.IGNORED, relay.handle(a, Frames.share(look(22, false)), 0));
		assertEquals(Relay.Result.OK, relay.handle(a, Frames.applied(), 1_000));
		assertEquals(Relay.Result.RATE_LIMITED, relay.handle(a, Frames.applied(), 5_000));
		assertEquals(List.of(a.id), asked);
		assertEquals(0, relay.sharing());
		assertTrue(b.got.isEmpty());
	}

	@Test
	void aFrameThatCameBeforeJoinIsNotForgotten() throws Exception {
		Relay relay = new Relay(true, 0);
		List<UUID> aware = new ArrayList<>();
		relay.onAware(aware::add);
		Client a = new Client(UUID.randomUUID());
		Client b = new Client(UUID.randomUUID());
		relay.join(b);
		relay.handle(b, Frames.hello(), 0);
		relay.handle(a, Frames.share(look(21, false)), 0); // the first frame, before the server called join
		relay.join(a);
		assertEquals(1, relay.sharing());
		assertEquals(List.of(b.id, a.id), aware);
		assertEquals(1, b.got.size());
	}

	@Test
	void pngHeaderReaderOnlyTrustsARealHeader() throws Exception {
		assertArrayEquals(new int[]{64, 64}, Png.size(png(64, 64, 20)));
		assertNull(Png.size(new byte[40]));
		assertNull(Png.size(null));
	}
}
