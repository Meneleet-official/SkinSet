package dev.skinset.protocol;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RelayCatchUpTest {
	private static Look look(int rgb) throws IOException {
		BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
		image.setRGB(0, 0, rgb);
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

		/** Whose looks arrived since the last call. */
		List<UUID> takeLooks() {
			List<UUID> who = new ArrayList<>();
			for (Frames.Message message : got) {
				if (message instanceof Frames.Remote remote) {
					who.add(remote.who());
				}
			}
			got.clear();
			return who;
		}
	}

	private final Client a = new Client();
	private final Client b = new Client();

	private Relay relayWhereAShares(boolean enabled) throws IOException {
		Relay relay = new Relay(enabled, 0);
		relay.join(a);
		relay.join(b);
		relay.handle(a, Frames.share(look(1)), 0);
		return relay;
	}

	@Test
	void repeatedHellosAreAnsweredLessAndLessOften() throws Exception {
		Relay relay = relayWhereAShares(true);
		relay.handle(b, Frames.hello(), 0);
		assertEquals(List.of(a.id), b.takeLooks());
		long last = 0;
		for (long wait : new long[]{10_000, 30_000, 60_000, 60_000}) {
			for (long now = last + 100; now < last + wait; now += 100) {
				relay.handle(b, Frames.hello(), now); // a flood
				relay.tick(now);
			}
			assertEquals(List.of(), b.takeLooks());
			last += wait;
			relay.tick(last);
			assertEquals(List.of(a.id), b.takeLooks());
		}
		assertEquals(List.of(), a.takeLooks()); // nobody else is sent anything, and never one's own look
	}

	@Test
	void aHelloThatCameTooSoonIsAnsweredOnceByTick() throws Exception {
		Relay relay = relayWhereAShares(true);
		relay.handle(b, Frames.hello(), 0);
		b.takeLooks();
		relay.handle(b, Frames.hello(), 1_000); // joined with sharing off, switched on right away
		relay.handle(b, Frames.hello(), 5_000); // and a retry
		assertEquals(List.of(), b.takeLooks());
		relay.tick(9_999);
		assertEquals(List.of(), b.takeLooks());
		relay.tick(10_000);
		assertEquals(List.of(a.id), b.takeLooks());
		relay.tick(100_000);
		assertEquals(List.of(), b.takeLooks());
	}

	@Test
	void theLooksSentForAFirstShareCountToo() throws Exception {
		Relay relay = relayWhereAShares(true);
		relay.handle(b, Frames.share(look(2)), 0);
		assertEquals(List.of(a.id), b.takeLooks());
		relay.handle(b, Frames.hello(), 5_000);
		assertEquals(List.of(), b.takeLooks());
		relay.tick(10_000);
		assertEquals(List.of(a.id), b.takeLooks());
	}

	@Test
	void aQuietMinuteStartsTheWaitsAgain() throws Exception {
		Relay relay = relayWhereAShares(true);
		relay.handle(b, Frames.hello(), 0);
		relay.handle(b, Frames.hello(), 10_000);
		relay.handle(b, Frames.hello(), 40_000);
		b.takeLooks();
		relay.handle(b, Frames.hello(), 100_000);
		assertEquals(List.of(a.id), b.takeLooks());
		relay.handle(b, Frames.hello(), 105_000);
		relay.tick(129_999);
		assertEquals(List.of(), b.takeLooks());
		relay.tick(130_000);
		assertEquals(List.of(a.id), b.takeLooks()); // half a minute, as the second repeat of a new connection, not a minute
	}

	@Test
	void aRejoinStartsTheWaitsAgain() throws Exception {
		Relay relay = relayWhereAShares(true);
		relay.handle(b, Frames.hello(), 0);
		relay.handle(b, Frames.hello(), 10_000);
		relay.handle(b, Frames.hello(), 40_000);
		relay.leave(b.id, 41_000);
		b.takeLooks();
		relay.join(b);
		relay.handle(b, Frames.hello(), 42_000);
		assertEquals(List.of(a.id), b.takeLooks());
		relay.handle(b, Frames.hello(), 43_000);
		relay.tick(52_000);
		assertEquals(List.of(a.id), b.takeLooks());
	}

	@Test
	void afterAServerSwitchTheLooksComeAfterFiveSecondsAndTheWaitsStartAgain() throws Exception {
		Relay relay = relayWhereAShares(true);
		relay.handle(b, Frames.hello(), 0);
		relay.handle(b, Frames.hello(), 10_000);
		relay.handle(b, Frames.hello(), 40_000);
		b.takeLooks();
		relay.handle(b, Frames.hello(), 41_000); // arrives before the proxy tells of the switch
		relay.switched(b.id);
		relay.tick(44_999);
		assertEquals(List.of(), b.takeLooks());
		relay.tick(45_000);
		assertEquals(List.of(a.id), b.takeLooks());
		relay.handle(b, Frames.hello(), 46_000);
		relay.tick(54_999);
		assertEquals(List.of(), b.takeLooks());
		relay.tick(55_000);
		assertEquals(List.of(a.id), b.takeLooks());
		relay.handle(b, Frames.hello(), 56_000);
		relay.tick(84_999);
		assertEquals(List.of(), b.takeLooks());
		relay.tick(85_000);
		assertEquals(List.of(a.id), b.takeLooks());
	}

	@Test
	void hoppingBetweenServersIsStillSpacedByFiveSeconds() throws Exception {
		Relay relay = relayWhereAShares(true);
		relay.handle(b, Frames.hello(), 0);
		b.takeLooks();
		int sent = 0;
		for (long now = 100; now <= 20_000; now += 100) {
			relay.switched(b.id);
			relay.handle(b, Frames.hello(), now);
			relay.tick(now);
			sent += b.takeLooks().size();
		}
		assertEquals(4, sent);
	}

	@Test
	void hiddenAndStoppedLooksAreNotSentAgain() throws Exception {
		Relay relay = relayWhereAShares(true);
		relay.handle(b, Frames.hello(), 0);
		b.takeLooks();
		relay.hide(a.id);
		b.takeLooks();
		relay.handle(b, Frames.hello(), 10_000);
		assertEquals(List.of(), b.takeLooks());
		relay.show(a.id);
		relay.handle(a, Frames.share(look(2)), 11_000);
		relay.handle(a, Frames.stop(), 12_000);
		b.takeLooks();
		relay.handle(b, Frames.hello(), 100_000);
		assertEquals(List.of(), b.takeLooks());
	}

	@Test
	void nothingIsSentAgainWhileRelayingIsOff() throws Exception {
		Relay relay = relayWhereAShares(true);
		relay.handle(b, Frames.hello(), 0);
		b.takeLooks();
		relay.configure(false, 0);
		relay.handle(b, Frames.hello(), 10_000);
		assertEquals(List.of(), b.takeLooks());
	}
}
