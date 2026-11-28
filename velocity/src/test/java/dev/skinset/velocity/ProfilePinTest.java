package dev.skinset.velocity;

import dev.skinset.refresh.MojangGate;
import dev.skinset.refresh.SessionFetcher;
import dev.skinset.refresh.SessionProfile;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfilePinTest {
	private static final UUID ID = UUID.fromString("0f4a2b3c-4d5e-46f7-a8b9-c0d1e2f3a4b5");
	private static final SessionProfile PROFILE = new SessionProfile("value", "signature");

	/** A clock and a queue of timed tasks, run by hand. */
	private static final class World implements ProfilePin.Scheduler, ProfilePin.Target {
		long now;
		final List<long[]> delays = new ArrayList<>();
		final List<Runnable> queue = new ArrayList<>();
		final List<SessionProfile> pinned = new ArrayList<>();
		final Set<UUID> online = new HashSet<>(Set.of(ID));
		Function<Integer, SessionFetcher.Answer> answers = n -> new SessionFetcher.Answer(PROFILE, false);
		int fetches;
		final ProfilePin pin;

		World() {
			this(true);
		}

		World(boolean validSignature) {
			pin = new ProfilePin(this, id -> {
				fetches++;
				return answers.apply(fetches);
			}, new MojangGate(), () -> now, this, (value, signature) -> validSignature);
		}

		@Override
		public void later(Runnable task, long millis) {
			now += millis;
			delays.add(new long[]{millis});
			queue.add(task);
		}

		@Override
		public boolean online(UUID id) {
			return online.contains(id);
		}

		@Override
		public void pin(UUID id, SessionProfile profile) {
			pinned.add(profile);
		}

		void runAll() {
			while (!queue.isEmpty()) {
				queue.remove(0).run();
			}
		}
	}

	@Test
	void oneRequestKeepsTheProfile() {
		World w = new World();
		w.pin.request(ID);
		w.pin.request(ID); // while it runs: not asked twice
		w.runAll();
		assertEquals(1, w.fetches);
		assertEquals(List.of(PROFILE), w.pinned);
	}

	@Test
	void tooManyRequestsAreRetriedAfterAMinuteThreeTimesAtMost() {
		World w = new World();
		w.answers = n -> SessionFetcher.Answer.RATE_LIMITED;
		w.pin.request(ID);
		w.runAll();
		assertEquals(3, w.fetches);
		assertTrue(w.pinned.isEmpty());
		assertEquals(0, w.delays.get(0)[0]);
		assertEquals(ProfilePin.RETRY_MILLIS, w.delays.get(1)[0]);
		assertEquals(ProfilePin.RETRY_MILLIS, w.delays.get(2)[0]);
	}

	@Test
	void aSuccessAfterOneRetryEnds() {
		World w = new World();
		w.answers = n -> n == 1 ? SessionFetcher.Answer.RATE_LIMITED : new SessionFetcher.Answer(PROFILE, false);
		w.pin.request(ID);
		w.runAll();
		assertEquals(2, w.fetches);
		assertEquals(1, w.pinned.size());
	}

	@Test
	void anyOtherFailureEndsAtOnce() {
		World w = new World();
		w.answers = n -> SessionFetcher.Answer.NONE;
		w.pin.request(ID);
		w.runAll();
		assertEquals(1, w.fetches);
		assertTrue(w.pinned.isEmpty());
	}

	@Test
	void theGateDelaysWithoutUsingUpATry() {
		World w = new World();
		ProfilePin shared = new ProfilePin(w, id -> {
			w.fetches++;
			return new SessionFetcher.Answer(PROFILE, false);
		}, gateTakenAt0(), () -> w.now, w);
		shared.request(ID);
		w.runAll();
		assertEquals(1, w.fetches);
		assertEquals(1000, w.delays.get(1)[0]); // waited for the gate, did not count as a try
	}

	private static MojangGate gateTakenAt0() {
		MojangGate gate = new MojangGate();
		gate.tryAcquire(0);
		return gate;
	}

	@Test
	void aPlayerWhoLeftIsNotAsked() {
		World w = new World();
		w.online.clear();
		w.pin.request(ID);
		w.runAll();
		assertEquals(0, w.fetches);
	}

	private static SessionProfile signedFor(String profileId) {
		String json = "{\"profileId\":\"" + profileId + "\",\"textures\":{}}";
		return new SessionProfile(java.util.Base64.getEncoder().encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)), "sig");
	}

	@Test
	void aSignedProfileOfTheRightPlayerIsKeptAtOnceAndTheLaterShownAsksNothing() {
		World world = new World(true);
		SessionProfile profile = signedFor(ID.toString().replace("-", ""));
		assertTrue(world.pin.pinSigned(ID, profile));
		assertEquals(List.of(profile), world.pinned);
		world.pin.request(ID); // the backend's SHOWN right after
		world.runAll();
		assertEquals(0, world.fetches);
		world.pin.request(ID); // a later change goes through Mojang again
		world.runAll();
		assertEquals(1, world.fetches);
	}

	@Test
	void aSignedProfileWithABadSignatureOrAnotherPlayerOrNoIdIsNotKept() {
		World bad = new World(false);
		assertTrue(!bad.pin.pinSigned(ID, signedFor(ID.toString().replace("-", ""))));
		World world = new World(true);
		assertTrue(!world.pin.pinSigned(ID, signedFor("00000000000000000000000000000001")));
		assertTrue(!world.pin.pinSigned(ID, new SessionProfile("value", "sig")));
		assertTrue(!world.pin.pinSigned(ID, new SessionProfile(java.util.Base64.getEncoder()
				.encodeToString("{\"textures\":{}}".getBytes(java.nio.charset.StandardCharsets.UTF_8)), "sig"))); // names no one
		world.online.clear();
		assertTrue(!world.pin.pinSigned(ID, signedFor(ID.toString().replace("-", ""))));
		assertTrue(world.pinned.isEmpty() && bad.pinned.isEmpty());
	}

	@Test
	void aFetchThatFinishesAfterANewerSignedPinDoesNotOverwriteIt() {
		World w = new World(true);
		SessionProfile signed = signedFor(ID.toString().replace("-", ""));
		w.answers = n -> {
			w.pin.pinSigned(ID, signed); // the player's own signed profile arrives while Mojang is being asked
			return new SessionFetcher.Answer(PROFILE, false);
		};
		w.pin.request(ID);
		w.runAll();
		assertEquals(1, w.fetches);
		assertEquals(List.of(signed), w.pinned); // the older fetched profile was not pinned over it
	}

	@Test
	void aFetchThatFinishesAfterThePlayerLeftPinsNothing() {
		World w = new World();
		w.answers = n -> {
			w.pin.forget(ID);
			w.online.clear();
			return new SessionFetcher.Answer(PROFILE, false);
		};
		w.pin.request(ID);
		w.runAll();
		assertEquals(1, w.fetches);
		assertTrue(w.pinned.isEmpty());
	}

	@Test
	void aSecondShownRightAfterTheSignedPinIsAnotherChangeAndAsksMojang() {
		World w = new World(true);
		w.pin.pinSigned(ID, signedFor(ID.toString().replace("-", "")));
		w.pin.request(ID); // that signed profile being shown
		w.pin.request(ID); // still within the grace time, but a new SHOWN: not the signed pin any more
		w.runAll();
		assertEquals(1, w.fetches);
	}

	@Test
	void aSignedProfileOfANonMojangIdIsNotKept() {
		UUID offline = UUID.nameUUIDFromBytes("OfflinePlayer:x".getBytes(java.nio.charset.StandardCharsets.UTF_8));
		World w = new World(true);
		w.online.add(offline);
		assertTrue(!w.pin.pinSigned(offline, signedFor(offline.toString().replace("-", ""))));
		assertTrue(w.pinned.isEmpty());
	}

	@Test
	void aSignedProfileWithAForeignTextureHostIsNotKept() {
		World w = new World(true);
		String id = ID.toString().replace("-", "");
		for (String url : new String[]{"http://evil.example/texture/ab", "https://textures.minecraft.net:8443/texture/ab",
				"https://textures.minecraft.net/texture/ab?x=1", "https://u@textures.minecraft.net/texture/ab", "https://textures.minecraft.net/other/ab"}) {
			String json = "{\"profileId\":\"" + id + "\",\"textures\":{\"SKIN\":{\"url\":\"" + url + "\"}}}";
			assertTrue(!w.pin.pinSigned(ID, new SessionProfile(java.util.Base64.getEncoder()
					.encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)), "sig")), url);
		}
		String ok = "{\"profileId\":\"" + id + "\",\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/0aF9\"}}}";
		assertTrue(w.pin.pinSigned(ID, new SessionProfile(java.util.Base64.getEncoder()
				.encodeToString(ok.getBytes(java.nio.charset.StandardCharsets.UTF_8)), "sig")));
	}
}
