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
import static org.junit.jupiter.api.Assertions.assertTrue;

class RefreshServiceTest {
	private static final UUID ID = UUID.fromString("0f4a2b3c-4d5e-46f7-a8b9-c0d1e2f3a4b5");
	private static final String HEX = "0f4a2b3c4d5e46f7a8b9c0d1e2f3a4b5";

	private static SessionProfile profile(String skin) {
		String json = "{\"timestamp\":1,\"profileId\":\"" + HEX + "\",\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/"
				+ skin + "\"}}}";
		return new SessionProfile(Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)), "sig-" + skin);
	}

	/** Time stands still until a test moves it; "background" tasks and "main" tasks run when the test says so. */
	private static final class World implements RefreshService.Scheduler, RefreshService.Applier, SessionFetcher {
		long now;
		final List<long[]> laterTimes = new ArrayList<>(); // {dueAt, delay}
		final List<Runnable> laterTasks = new ArrayList<>();
		final List<Runnable> mainTasks = new ArrayList<>();
		final Set<UUID> online = new HashSet<>(Set.of(ID));
		Textures shown = Textures.NONE;
		Answers answers;
		int fetches;
		final List<SessionProfile> applied = new ArrayList<>();
		final List<Outcome> reports = new ArrayList<>();
		final MojangGate gate = new MojangGate();
		final RefreshService service = new RefreshService(this, this, gate, () -> now, this, (id, outcome) -> reports.add(outcome));

		interface Answers {
			Answer next(int n);
		}

		@Override
		public void later(Runnable task, long millis) {
			laterTimes.add(new long[]{now + millis, millis});
			laterTasks.add(task);
		}

		@Override
		public void main(Runnable task) {
			mainTasks.add(task);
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
			return answers.next(fetches++);
		}

		/** Runs the oldest waiting background task at its due time, then the main-thread work it made. */
		boolean step() {
			if (laterTasks.isEmpty()) {
				return false;
			}
			now = Math.max(now, laterTimes.remove(0)[0]);
			laterTasks.remove(0).run();
			while (!mainTasks.isEmpty()) {
				mainTasks.remove(0).run();
			}
			return true;
		}

		void runAll() {
			int guard = 0;
			while (step() && guard++ < 500) {
				// until nothing is scheduled
			}
		}

		long lastDelay() {
			return laterTimes.isEmpty() ? -1 : laterTimes.get(laterTimes.size() - 1)[1];
		}
	}

	@Test
	void showsTheNewSkinOnceMojangHasIt() {
		World w = new World();
		SessionProfile fresh = profile("new");
		w.shown = Textures.decode(profile("old").value());
		w.answers = n -> n < 2 ? new SessionFetcher.Answer(profile("old"), false) : new SessionFetcher.Answer(fresh, false);
		w.service.request(ID);
		w.runAll();
		assertEquals(3, w.fetches);
		assertEquals(List.of(fresh), w.applied);
		assertEquals(List.of(Outcome.SHOWN), w.reports);
		assertTrue(w.laterTasks.isEmpty());
	}

	@Test
	void aNinthPlayerWhileEightArePolledIsToldGaveUpAtOnce() {
		World w = new World();
		w.answers = n -> new SessionFetcher.Answer(profile("old"), false);
		for (int i = 0; i < RefreshJobs.MAX_ACTIVE_POLLS; i++) {
			UUID other = UUID.randomUUID();
			w.online.add(other);
			w.service.request(other);
		}
		assertTrue(w.reports.isEmpty());
		w.service.request(ID);
		assertEquals(List.of(Outcome.GAVE_UP), w.reports);
		assertEquals(RefreshJobs.MAX_ACTIVE_POLLS, w.laterTasks.size()); // no poll was started for the ninth
	}

	@Test
	void givesUpWhenTheTriesRunOut() {
		World w = new World();
		w.shown = Textures.decode(profile("old").value());
		w.answers = n -> new SessionFetcher.Answer(profile("old"), false);
		w.service.request(ID);
		w.runAll();
		assertEquals(RefreshJobs.WAIT_SECONDS.length, w.fetches);
		assertTrue(w.applied.isEmpty());
		assertEquals(List.of(Outcome.GAVE_UP), w.reports);
	}

	@Test
	void anIdOfAnotherVersionIsNotPossibleAndNeverAsksMojang() {
		World w = new World();
		UUID offline = UUID.nameUUIDFromBytes("OfflinePlayer:Steve".getBytes(StandardCharsets.UTF_8));
		w.online.add(offline);
		w.answers = n -> {
			throw new AssertionError("must not ask Mojang");
		};
		w.service.request(offline);
		assertEquals(List.of(Outcome.NOT_POSSIBLE), w.reports);
		assertEquals(0, w.fetches);
		assertTrue(w.laterTasks.isEmpty());
	}

	@Test
	void tooManyRequestsPostponesTheNextTryByAtLeastThirtySeconds() {
		World w = new World();
		w.answers = n -> SessionFetcher.Answer.RATE_LIMITED;
		w.service.request(ID);
		w.step();
		assertEquals(1, w.fetches);
		assertTrue(w.lastDelay() >= 30_000, "delay " + w.lastDelay());
		assertTrue(w.reports.isEmpty());
	}

	@Test
	void theGateDelaysATryButDoesNotBurnIt() {
		World w = new World();
		SessionProfile fresh = profile("new");
		w.answers = n -> new SessionFetcher.Answer(fresh, false);
		w.service.request(ID);
		// Someone else used the second at the moment the first try is due.
		long due = RefreshJobs.WAIT_SECONDS[0] * 1000L;
		w.now = due;
		assertTrue(w.gate.tryAcquire(due));
		w.laterTimes.remove(0);
		w.laterTasks.remove(0).run();
		assertEquals(0, w.fetches);
		assertEquals(1000, w.lastDelay()); // asks again when the gate opens, not after WAIT_SECONDS[1]
		assertTrue(w.reports.isEmpty());
		w.runAll();
		assertEquals(1, w.fetches);
		assertEquals(List.of(Outcome.SHOWN), w.reports);
	}

	@Test
	void aPlayerWhoLeavesEndsThePollWithoutAReport() {
		World w = new World();
		w.answers = n -> SessionFetcher.Answer.NONE;
		w.service.request(ID);
		w.step();
		assertEquals(1, w.fetches);
		w.online.remove(ID);
		w.service.forget(ID);
		w.runAll();
		assertEquals(1, w.fetches);
		assertTrue(w.reports.isEmpty());
		assertTrue(w.applied.isEmpty());
	}

	@Test
	void aPlayerWhoWentOfflineBetweenAskAndAnswerEndsQuietly() {
		World w = new World();
		w.answers = n -> new SessionFetcher.Answer(profile("new"), false);
		w.service.request(ID);
		w.now = RefreshJobs.WAIT_SECONDS[0] * 1000L;
		w.laterTasks.remove(0).run(); // fetched, answer waits on the main thread
		w.online.remove(ID);
		while (!w.mainTasks.isEmpty()) {
			w.mainTasks.remove(0).run();
		}
		assertTrue(w.applied.isEmpty());
		assertTrue(w.reports.isEmpty());
		assertTrue(w.laterTasks.isEmpty());
	}

	@Test
	void aSecondRequestDuringAPollDoesNotStartASecondPoll() {
		World w = new World();
		w.answers = n -> SessionFetcher.Answer.NONE;
		w.service.request(ID);
		w.service.request(ID);
		assertEquals(1, w.laterTasks.size());
	}
}
