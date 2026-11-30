package dev.skinset.refresh;

import dev.skinset.protocol.Frames.Outcome;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RefreshServiceSignedTest {
	private static final UUID ID = UUID.fromString("0f4a2b3c-4d5e-46f7-a8b9-c0d1e2f3a4b5");
	private static final String HEX = "0f4a2b3c4d5e46f7a8b9c0d1e2f3a4b5";
	private static final String GOOD = "sig-ok";

	private static SessionProfile profile(String profileId, String skinUrl, String signature) {
		return profile(profileId, skinUrl, signature, 1L);
	}

	private static SessionProfile profile(String profileId, String skinUrl, String signature, long timestamp) {
		String json = "{\"timestamp\":" + timestamp + ",\"profileId\":" + (profileId == null ? "null" : "\"" + profileId + "\"")
				+ ",\"textures\":{\"SKIN\":{\"url\":\"" + skinUrl + "\"}}}";
		return new SessionProfile(Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)), signature);
	}

	private static SessionProfile good(String hex) {
		return profile(HEX, "https://textures.minecraft.net/texture/" + hex, GOOD);
	}

	private static SessionProfile good(String hex, long timestamp) {
		return profile(HEX, "http://textures.minecraft.net/texture/" + hex, GOOD, timestamp);
	}

	private static final class World implements RefreshService.Scheduler, RefreshService.Applier, SessionFetcher {
		final List<Runnable> later = new ArrayList<>();
		final Set<UUID> online = new HashSet<>(Set.of(ID));
		Textures shown = Textures.NONE;
		int fetches;
		final List<SessionProfile> applied = new ArrayList<>();
		final List<Outcome> reports = new ArrayList<>();
		Answer answer = Answer.NONE;
		long now = 0L;
		final RefreshService service = new RefreshService(this, this, new MojangGate(), () -> now, this,
				(id, outcome) -> reports.add(outcome), (value, signature) -> GOOD.equals(signature));

		@Override
		public void later(Runnable task, long millis) {
			later.add(task);
		}

		@Override
		public void main(Runnable task) {
			task.run();
		}

		@Override
		public Textures current(UUID id) {
			return shown;
		}

		@Override
		public boolean online(UUID id) {
			return online.contains(id);
		}

		@Override
		public void apply(UUID id, SessionProfile profile) {
			applied.add(profile);
			shown = Textures.decode(profile.value());
		}

		@Override
		public Answer fetch(UUID id) {
			fetches++;
			return answer;
		}
	}

	@Test
	void aBadSignatureIsRejected() {
		World w = new World();
		SessionProfile p = profile(HEX, "https://textures.minecraft.net/texture/abc123", "forged");
		assertFalse(w.service.offerSigned(ID, p));
		assertTrue(w.applied.isEmpty());
		assertTrue(w.reports.isEmpty());
	}

	@Test
	void textureForAnotherPlayerIsRejected() {
		World w = new World();
		assertFalse(w.service.offerSigned(ID, profile("00000000000040008000000000000001", "https://textures.minecraft.net/texture/abc123", GOOD)));
		assertFalse(w.service.offerSigned(ID, profile(null, "https://textures.minecraft.net/texture/abc123", GOOD)));
		assertTrue(w.applied.isEmpty());
	}

	@Test
	void theProfileIdMayBeWrittenWithCapitals() {
		World w = new World();
		assertTrue(w.service.offerSigned(ID, profile(HEX.toUpperCase(), "https://textures.minecraft.net/texture/abc123", GOOD)));
	}

	@Test
	void aSkinOutsideMojangsTextureServerIsRejected() {
		World w = new World();
		for (String url : new String[]{"ftp://textures.minecraft.net/texture/abc123", "http://textures.minecraft.net:80/texture/abc123",
				"http://textures.minecraft.net/texture/abc123?x=1", "http://user@textures.minecraft.net/texture/abc123",
				"http://textures.minecraft.net/texture/abc123#f", "http://textures.minecraft.net.evil.example/texture/abc123",
				"https://evil.example/texture/abc123",
				"https://textures.minecraft.net.evil.example/texture/abc123", "https://textures.minecraft.net@evil.example/texture/abc123",
				"https://textures.minecraft.net/other/abc123", "https://textures.minecraft.net/texture/xyz",
				"https://textures.minecraft.net/texture/abc123?x=1", "https://textures.minecraft.net/texture/abc123/../x",
				"https://textures.minecraft.net:8443/texture/abc123", "file:///etc/passwd"}) {
			assertFalse(w.service.offerSigned(ID, profile(HEX, url, GOOD)), url);
		}
		assertTrue(w.applied.isEmpty());
	}

	@Test
	void bothHttpAndHttpsOnMojangsTextureServerAreAccepted() {
		// Mojang's real session answers carry http:// links.
		World w = new World();
		assertTrue(w.service.offerSigned(ID, profile(HEX, "http://textures.minecraft.net/texture/abc123", GOOD, 1)));
		w.now = 20_000;
		assertTrue(w.service.offerSigned(ID, profile(HEX, "https://textures.minecraft.net/texture/def456", GOOD, 2)));
	}

	@Test
	void acceptableChecksEverythingForTheConnectionsPlayer() {
		SessionProfile p = good("abc123");
		assertFalse(RefreshService.acceptable(ID, p), "the real verifier refuses a made-up signature");
		assertFalse(RefreshService.acceptable(null, p));
		assertFalse(RefreshService.acceptable(ID, null));
		assertFalse(RefreshService.acceptable(UUID.nameUUIDFromBytes("x".getBytes(StandardCharsets.UTF_8)), p));
	}

	@Test
	void anAppliedHeldBackBehindTheSignedApplyDoesNotReportGivingUp() {
		for (long after : new long[]{RefreshService.LATE_APPLIED_MILLIS - 1, RefreshService.LATE_APPLIED_MILLIS}) {
			World w = new World();
			assertTrue(w.service.offerSigned(ID, good("abc123")));
			w.answer = new SessionFetcher.Answer(good("abc123"), false);
			w.now = after;
			w.service.request(ID);
			while (!w.later.isEmpty()) {
				w.now += 60_000;
				w.later.remove(0).run();
			}
			assertEquals(after < RefreshService.LATE_APPLIED_MILLIS ? List.of(Outcome.SHOWN) : List.of(Outcome.SHOWN, Outcome.GAVE_UP),
					w.reports);
		}
	}

	@Test
	void anAppliedHeldBackBehindAPollThatShowedTheSkinDoesNotReportGivingUp() {
		World w = new World();
		w.answer = new SessionFetcher.Answer(good("abc123"), false);
		w.service.request(ID);
		w.later.remove(0).run();
		w.now = 3_000;
		w.service.request(ID);
		while (!w.later.isEmpty()) {
			w.now += 60_000;
			w.later.remove(0).run();
		}
		assertEquals(List.of(Outcome.SHOWN), w.reports);
	}

	@Test
	void aSecondSkinWornQuicklyThatMojangNeverAnswersForReportsGivingUp() {
		World w = new World(); // the fetcher answers nothing
		assertTrue(w.service.offerSigned(ID, good("abc123")));
		w.now = 1_000;
		w.service.request(ID);
		while (!w.later.isEmpty()) {
			w.now += 60_000;
			w.later.remove(0).run();
		}
		assertEquals(List.of(Outcome.SHOWN, Outcome.GAVE_UP), w.reports);
	}

	@Test
	void aRefusedPollIsReportedAlsoRightAfterASkinWasShown() {
		World w = new World();
		assertTrue(w.service.offerSigned(ID, good("abc123")));
		for (int i = 0; i < RefreshJobs.MAX_ACTIVE_POLLS; i++) {
			UUID other = UUID.randomUUID();
			w.online.add(other);
			w.service.request(other);
		}
		w.service.request(ID);
		assertEquals(List.of(Outcome.SHOWN, Outcome.GAVE_UP), w.reports);
	}

	@Test
	void anOfflinePlayerIsRejected() {
		World w = new World();
		w.online.clear();
		assertFalse(w.service.offerSigned(ID, good("abc123")));
		assertTrue(w.applied.isEmpty());
	}

	@Test
	void aValidProfileIsAppliedStopsThePollAndIsReported() {
		World w = new World();
		w.service.request(ID);
		assertEquals(1, w.later.size());
		SessionProfile p = good("abc123");
		assertTrue(w.service.offerSigned(ID, p));
		assertEquals(List.of(p), w.applied);
		assertEquals(List.of(Outcome.SHOWN), w.reports);
		w.later.remove(0).run(); // the poll's pending try finds its chain gone
		assertEquals(0, w.fetches);
		assertTrue(w.later.isEmpty()); // nothing new was scheduled
	}

	@Test
	void aSignedApplyIsNotSkippedBecauseTheUnsignedLookIsEqualButIsNotRepeated() {
		World w = new World();
		SessionProfile p = good("abc123");
		w.shown = Textures.decode(good("abc123", 1).value()); // the same look, but not known to be signed
		p = good("abc123", 2);
		assertTrue(w.service.offerSigned(ID, p));
		assertEquals(1, w.applied.size());
		w.now = 20_000;
		assertFalse(w.service.offerSigned(ID, good("abc123", 3)), "the same signed look again changes nothing");
		assertEquals(1, w.applied.size());
		assertTrue(w.service.offerSigned(ID, good("def456", 4)));
		assertEquals(2, w.applied.size());
	}

	@Test
	void sameLookTreatsASignedLookAsDifferentFromAnUnsignedOne() {
		Textures plain = Textures.decode(good("abc123").value());
		assertFalse(plain.asSigned().sameLook(plain));
		assertTrue(plain.sameLook(plain.asSigned()));
		assertTrue(plain.asSigned().sameLook(plain.asSigned()));
	}

	@Test
	void anOlderOrEqualTimestampIsRejectedANewerOneIsAccepted() {
		World w = new World();
		assertTrue(w.service.offerSigned(ID, good("abc123", 100)));
		w.now = 20_000;
		assertFalse(w.service.offerSigned(ID, good("def456", 100)), "equal");
		assertFalse(w.service.offerSigned(ID, good("def456", 99)), "older");
		assertEquals(1, w.applied.size());
		assertTrue(w.service.offerSigned(ID, good("def456", 101)), "newer");
		// a replay of the first one (older than the last applied) is a rollback
		w.now = 40_000;
		assertFalse(w.service.offerSigned(ID, good("abc123", 100)));
		assertEquals(2, w.applied.size());
	}

	@Test
	void aTimestampNotNewerThanWhatThePlayerShowsIsRejected() {
		World w = new World();
		w.shown = Textures.decode(good("abc123", 500).value());
		assertFalse(w.service.offerSigned(ID, good("def456", 500)));
		assertFalse(w.service.offerSigned(ID, good("def456", 400)));
		assertTrue(w.service.offerSigned(ID, good("def456", 501)));
	}

	@Test
	void aProfileOlderThan24HoursIsRejected() {
		World w = new World();
		long day = 24L * 60 * 60 * 1000;
		w.now = 10 * day;
		assertFalse(w.service.offerSigned(ID, good("abc123", 9 * day - 1)));
		assertTrue(w.service.offerSigned(ID, good("abc123", 9 * day + 1)));
	}

	@Test
	void signedAppliesToOnePlayerAreTenSecondsApart() {
		World w = new World();
		assertTrue(w.service.offerSigned(ID, good("abc123", 1)));
		w.now = 9_999;
		assertFalse(w.service.offerSigned(ID, good("def456", 2)));
		w.now = 10_000;
		assertTrue(w.service.offerSigned(ID, good("def456", 2)));
		assertEquals(2, w.applied.size());
	}
}
