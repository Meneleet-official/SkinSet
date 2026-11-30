package dev.skinset.velocity;

import dev.skinset.protocol.Frames;
import dev.skinset.protocol.Look;
import dev.skinset.protocol.Relay;
import dev.skinset.refresh.SessionProfile;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProxyRelayTest {
	private static final class FakePeer implements Relay.Peer {
		final UUID id = UUID.randomUUID();
		final List<byte[]> got = new ArrayList<>();

		@Override
		public UUID id() {
			return id;
		}

		@Override
		public void send(byte[] frame) {
			got.add(frame);
		}

		List<Frames.Message> messages() throws Frames.BadFrame {
			List<Frames.Message> out = new ArrayList<>();
			for (byte[] frame : got) {
				out.add(Frames.fromServer(frame));
			}
			return out;
		}
	}

	private static Look look(int rgb) throws IOException {
		BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
		image.setRGB(0, 0, rgb);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return new Look(out.toByteArray(), false, null, false);
	}

	private final ProxyRelay relay = new ProxyRelay(true, true, 3000);
	private final FakePeer alice = new FakePeer();
	private final FakePeer bob = new FakePeer();

	private void bothJoinAndSayHello() {
		relay.join(alice);
		relay.join(bob);
		assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(alice, Frames.hello(), 0));
		assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(bob, Frames.hello(), 0));
		alice.got.clear(); // the CAPS answers, see helloIsAnsweredWithCapsByTheProxy
		bob.got.clear();
	}

	@Test
	void aLookGoesToTheOthersAndNotToTheBackend() throws Exception {
		bothJoinAndSayHello();
		Look look = look(0xFF112233);
		assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(alice, Frames.share(look), 1000));
		assertEquals(1, bob.got.size());
		Frames.Remote remote = assertInstanceOf(Frames.Remote.class, bob.messages().get(0));
		assertEquals(alice.id, remote.who());
		assertEquals(look, remote.look());
		assertTrue(alice.got.isEmpty());
	}

	@Test
	void afterAServerSwitchAHelloGetsTheLooksAgainAfterFiveSeconds() throws Exception {
		bothJoinAndSayHello();
		relay.fromClient(alice, Frames.share(look(0xFF112233)), 1_000);
		bob.got.clear();
		relay.switched(bob.id);
		relay.fromClient(bob, Frames.hello(), 5_000);
		assertEquals(1, bob.messages().stream().filter(Frames.Remote.class::isInstance).count());
	}

	@Test
	void appliedGoesOnToTheBackendAsANewCanonicalFrameNotTheClientsBytes() {
		List<UUID> asked = new ArrayList<>();
		relay.onApplied(asked::add);
		bothJoinAndSayHello();
		byte[] withTail = java.util.Arrays.copyOf(Frames.applied(), Frames.applied().length + 20);
		assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(alice, withTail, 0));
		assertEquals(List.of(alice.id), asked); // the plugin sends Frames.applied() itself
		assertTrue(bob.got.isEmpty());
	}

	@Test
	void appliedHasACooldownHereAndTheSecondOneIsSentByTick() {
		ProxyRelay slow = new ProxyRelay(true, true, 3000, 15_000);
		List<UUID> asked = new ArrayList<>();
		slow.onApplied(asked::add);
		slow.join(alice);
		slow.join(bob);
		slow.fromClient(alice, Frames.hello(), 0);
		slow.fromClient(bob, Frames.hello(), 0);
		slow.fromClient(alice, Frames.applied(), 1_000);
		assertEquals(ProxyRelay.Route.HANDLED, slow.fromClient(alice, Frames.applied(), 5_000));
		assertEquals(1, asked.size());
		slow.tick(10_000);
		assertEquals(1, asked.size());
		slow.tick(16_000);
		assertEquals(2, asked.size());
	}

	@Test
	void theDefaultCooldownOfAppliedIsFourSeconds() {
		List<UUID> asked = new ArrayList<>();
		relay.onApplied(asked::add);
		bothJoinAndSayHello();
		relay.fromClient(alice, Frames.applied(), 1_000);
		relay.fromClient(alice, Frames.applied(), 3_000);
		assertEquals(1, asked.size());
		relay.tick(5_000);
		assertEquals(2, asked.size());
	}

	@Test
	void signedTexturesAreHandedOnAsAParsedProfileNotTheClientsBytes() {
		relay.checkOn(Runnable::run, (id, profile) -> true);
		List<UUID> ids = new ArrayList<>();
		List<SessionProfile> profiles = new ArrayList<>();
		relay.onSigned((id, profile) -> {
			ids.add(id);
			profiles.add(profile);
		});
		bothJoinAndSayHello();
		byte[] withTail = java.util.Arrays.copyOf(Frames.signedTextures("v", "s"), Frames.signedTextures("v", "s").length + 5);
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromClient(alice, withTail, 0)); // trailing bytes: not a frame
		assertTrue(ids.isEmpty());
		assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(alice, Frames.signedTextures("value", "signature"), 1_000));
		assertEquals(List.of(alice.id), ids);
		assertEquals(new SessionProfile("value", "signature"), profiles.get(0));
		assertTrue(bob.got.isEmpty());
	}

	@Test
	void signedTexturesAreSpacedAndHiddenOnesDropped() {
		relay.checkOn(Runnable::run, (id, profile) -> true);
		List<UUID> ids = new ArrayList<>();
		relay.onSigned((id, profile) -> ids.add(id));
		bothJoinAndSayHello();
		relay.fromClient(alice, Frames.signedTextures("a", "b"), 5_000);
		assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(alice, Frames.signedTextures("a", "b"), 5_100)); // too soon
		assertEquals(1, ids.size());
		relay.fromClient(alice, Frames.signedTextures("a", "b"), 7_000);
		assertEquals(2, ids.size());
		relay.hide(alice.id);
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromClient(alice, Frames.signedTextures("a", "b"), 20_000));
		assertEquals(2, ids.size());
	}

	@Test
	void signedTexturesAreIgnoredWhenTheNetworkDoesNotRefresh() {
		ProxyRelay noRefresh = new ProxyRelay(true, false, 3000);
		noRefresh.checkOn(Runnable::run, (id, profile) -> true);
		List<UUID> ids = new ArrayList<>();
		noRefresh.onSigned((id, profile) -> ids.add(id));
		noRefresh.join(alice);
		noRefresh.fromClient(alice, Frames.hello(), 0);
		noRefresh.fromClient(alice, Frames.signedTextures("a", "b"), 5_000);
		assertTrue(ids.isEmpty());
	}

	@Test
	void capsTellTheClientsThatSignedTexturesAreTaken() throws Exception {
		relay.join(alice);
		relay.fromClient(alice, Frames.hello(), 0);
		assertTrue(assertInstanceOf(Frames.Caps.class, alice.messages().get(0)).signed());
	}

	@Test
	void appliedOfAHiddenPlayerIsDropped() {
		List<UUID> asked = new ArrayList<>();
		relay.onApplied(asked::add);
		bothJoinAndSayHello();
		relay.hide(alice.id);
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromClient(alice, Frames.applied(), 0));
		assertTrue(asked.isEmpty());
	}

	@Test
	void badFramesAreDropped() {
		relay.join(alice);
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromClient(alice, new byte[]{1}, 0));
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromClient(alice, new byte[]{1, 99}, 0));
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromClient(alice, new byte[]{99, 1}, 0)); // another version
	}

	@Test
	void tooSoonIsKeptHereAndNotRelayed() throws Exception {
		bothJoinAndSayHello();
		relay.fromClient(alice, Frames.share(look(1)), 1000);
		assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(alice, Frames.share(look(2)), 2000));
		assertEquals(1, bob.got.size());
	}

	@Test
	void theProxyIsTheOnlyRelayWhileItShares() throws Exception {
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromBackend(alice.id, Frames.remote(bob.id, look(9))));
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromBackend(alice.id, Frames.caps(true, true)));
	}

	@Test
	void theBackendsRefreshReachesTheClientAndTheProxyHearsShown() {
		List<UUID> shown = new ArrayList<>();
		relay.onShown(shown::add);
		assertEquals(ProxyRelay.Route.FORWARD, relay.fromBackend(alice.id, Frames.refresh(Frames.Outcome.SHOWN)));
		assertEquals(List.of(alice.id), shown);
		assertEquals(ProxyRelay.Route.FORWARD, relay.fromBackend(alice.id, Frames.refresh(Frames.Outcome.GAVE_UP)));
		assertEquals(List.of(alice.id), shown);
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromBackend(alice.id, new byte[]{1})); // garbage
	}

	@Test
	void helloIsAnsweredWithCapsByTheProxy() throws Exception {
		relay.join(alice);
		relay.fromClient(alice, Frames.hello(), 0);
		Frames.Caps caps = assertInstanceOf(Frames.Caps.class, alice.messages().get(0));
		assertTrue(caps.relay());
		assertTrue(caps.refresh());
		assertEquals(1, alice.got.size());
	}

	@Test
	void hideSilencesShareAndShowLiftsIt() throws Exception {
		bothJoinAndSayHello();
		relay.fromClient(alice, Frames.share(look(10)), 1000);
		bob.got.clear();
		relay.hide(alice.id);
		assertInstanceOf(Frames.Gone.class, bob.messages().get(0));
		bob.got.clear();
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromClient(alice, Frames.share(look(11)), 10_000));
		assertTrue(bob.got.isEmpty());
		assertEquals(0, relay.sharing());

		relay.show(alice.id);
		assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(alice, Frames.share(look(12)), 20_000));
		assertEquals(1, bob.got.size());
	}

	@Test
	void aLookHeldBackByTheIntervalIsSentByTick() throws Exception {
		bothJoinAndSayHello();
		relay.fromClient(alice, Frames.share(look(13)), 1000);
		relay.fromClient(alice, Frames.share(look(14)), 2000);
		bob.got.clear();
		relay.tick(4000);
		assertEquals(1, bob.got.size());
		assertInstanceOf(Frames.Remote.class, bob.messages().get(0));
	}

	@Test
	void switchedOffItPassesEverythingOn() throws Exception {
		ProxyRelay off = new ProxyRelay(false, true, 3000);
		off.join(alice);
		assertEquals(ProxyRelay.Route.FORWARD, off.fromClient(alice, Frames.hello(), 0));
		assertEquals(ProxyRelay.Route.FORWARD, off.fromClient(alice, Frames.applied(), 0));
		assertEquals(ProxyRelay.Route.FORWARD, off.fromBackend(alice.id, Frames.remote(bob.id, look(15))));
		assertTrue(alice.got.isEmpty());
	}

	@Test
	void aSecondHelloAfterAServerSwitchBringsThePlayerUpToDateAgain() throws Exception {
		bothJoinAndSayHello();
		Look aliceLook = look(3);
		Look bobLook = look(4);
		relay.fromClient(alice, Frames.share(aliceLook), 1000);
		relay.fromClient(bob, Frames.share(bobLook), 1000);
		bob.got.clear();
		alice.got.clear();

		relay.fromClient(bob, Frames.hello(), 10_000); // bob moved to another server
		assertEquals(2, bob.got.size());
		assertInstanceOf(Frames.Caps.class, bob.messages().get(0));
		Frames.Remote remote = assertInstanceOf(Frames.Remote.class, bob.messages().get(1));
		assertEquals(alice.id, remote.who());
		assertEquals(aliceLook, remote.look());
		assertTrue(alice.got.isEmpty());
	}

	@Test
	void aFirstHelloIsNotAnsweredTwice() throws Exception {
		relay.join(alice);
		relay.fromClient(alice, Frames.hello(), 0);
		Look look = look(5);
		relay.fromClient(alice, Frames.share(look), 1000);
		relay.join(bob);
		relay.fromClient(bob, Frames.hello(), 2000);
		assertEquals(2, bob.got.size());
		assertInstanceOf(Frames.Caps.class, bob.messages().get(0));
		assertArrayEquals(Frames.remote(alice.id, look), bob.got.get(1));
	}

	@Test
	void stoppedOrGoneLooksAreNotSentAgain() throws Exception {
		FakePeer carol = new FakePeer();
		bothJoinAndSayHello();
		relay.join(carol);
		relay.fromClient(carol, Frames.hello(), 0);
		relay.fromClient(alice, Frames.share(look(6)), 1000);
		relay.fromClient(carol, Frames.share(look(7)), 1000);
		relay.fromClient(alice, Frames.stop(), 2000);
		relay.leave(carol.id);
		bob.got.clear();

		relay.fromClient(bob, Frames.hello(), 10_000);
		assertEquals(1, bob.got.size()); // only the CAPS
		assertInstanceOf(Frames.Caps.class, bob.messages().get(0));
		assertEquals(0, relay.sharing());
	}

	@Test
	void leavingTellsTheOthers() throws Exception {
		bothJoinAndSayHello();
		relay.fromClient(alice, Frames.share(look(8)), 1000);
		bob.got.clear();
		relay.leave(alice.id);
		Frames.Gone gone = assertInstanceOf(Frames.Gone.class, bob.messages().get(0));
		assertEquals(alice.id, gone.who());
	}

	@Test
	void unverifiedSignedTexturesAreNotPassedOn() {
		List<UUID> ids = new ArrayList<>();
		relay.onSigned((id, profile) -> ids.add(id));
		relay.checkOn(Runnable::run, (id, profile) -> false); // not Mojang's signature, another player's profile, a foreign host...
		bothJoinAndSayHello();
		assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(alice, Frames.signedTextures("value", "signature"), 1_000));
		assertTrue(ids.isEmpty());
		assertTrue(bob.got.isEmpty());
		// the default check (Mojang's keys) takes nothing made up either
		ProxyRelay real = new ProxyRelay(true, true, 3000);
		real.onSigned((id, profile) -> ids.add(id));
		real.join(alice);
		real.fromClient(alice, Frames.hello(), 0);
		real.fromClient(alice, Frames.signedTextures("value", "signature"), 1_000);
		assertTrue(ids.isEmpty());
	}

	@Test
	void theCheckGetsTheConnectionsPlayerAndAnAcceptedFrameIsHandedOnOnce() {
		List<UUID> checked = new ArrayList<>();
		List<UUID> ids = new ArrayList<>();
		relay.onSigned((id, profile) -> ids.add(id));
		relay.checkOn(Runnable::run, (id, profile) -> checked.add(id));
		bothJoinAndSayHello();
		relay.fromClient(alice, Frames.signedTextures("v", "s"), 1_000);
		assertEquals(List.of(alice.id), checked);
		assertEquals(List.of(alice.id), ids);
	}

	@Test
	void aSlowCheckDoesNotBlockAnotherPlayersFrameNorTheListenerRunUnderTheLock() throws Exception {
		java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
		try {
			java.util.concurrent.CountDownLatch inCheck = new java.util.concurrent.CountDownLatch(1);
			java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
			List<UUID> ids = java.util.Collections.synchronizedList(new ArrayList<>());
			relay.onSigned((id, profile) -> ids.add(id));
			relay.checkOn(pool, (id, profile) -> {
				inCheck.countDown();
				try {
					release.await();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				return true;
			});
			bothJoinAndSayHello();
			assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(alice, Frames.signedTextures("v", "s"), 1_000)); // returns at once
			assertTrue(inCheck.await(5, java.util.concurrent.TimeUnit.SECONDS));
			// the check of alice is running and unfinished: bob's frames still pass through the relay's lock
			org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
				assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(bob, Frames.share(look(0xFF010203)), 1_000));
				relay.tick(2_000);
			});
			assertEquals(1, alice.got.size()); // bob's look reached alice meanwhile
			assertTrue(ids.isEmpty());
			// a second frame of alice while the first is being checked is dropped, not queued
			assertEquals(ProxyRelay.Route.HANDLED, relay.fromClient(alice, Frames.signedTextures("v", "s"), 1_500));
			release.countDown();
			pool.shutdown();
			assertTrue(pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS));
			assertEquals(List.of(alice.id), ids);
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	void signedTexturesOfAHiddenPlayerAreNotEvenChecked() {
		List<UUID> checked = new ArrayList<>();
		relay.checkOn(Runnable::run, (id, profile) -> checked.add(id));
		bothJoinAndSayHello();
		relay.hide(alice.id);
		assertEquals(ProxyRelay.Route.DROPPED, relay.fromClient(alice, Frames.signedTextures("v", "s"), 1_000));
		assertTrue(checked.isEmpty());
	}
}
