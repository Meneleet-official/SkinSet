package dev.skinset.refresh;

import dev.skinset.protocol.Frames.Outcome;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.LongSupplier;

/**
 * After a SkinSet player applied a new skin to their Mojang account, shows it to everyone (also players without the
 * mod): asks Mojang's session server for the player's signed profile until it shows another skin than the player wears
 * here, then has the platform swap it in. One logic for Paper, Fabric, NeoForge and Velocity, with no Minecraft in it.
 * <p>
 * {@link #request} and {@link #forget} are for the main thread. A try runs on a background thread through the shared
 * {@link MojangGate} (a refused gate delays the try, it does not use it up), its answer is judged on the main thread.
 * Every poll ends in one report to the player: SHOWN, GAVE_UP or NOT_POSSIBLE. A poll of a player who left
 * ends without a report. DISABLED is for the caller to report when the server has the refresh switched off.
 */
public final class RefreshService {
	/** The platform's threads. */
	public interface Scheduler {
		/** Runs the task on a background thread after this many milliseconds. */
		void later(Runnable task, long millis);

		/** Runs the task on the main thread. */
		void main(Runnable task);
	}

	/** What the platform does with players. All of it on the main thread. */
	public interface Applier {
		/** What the player shows now on this server. {@link Textures#NONE} when nothing. */
		Textures current(UUID id);

		boolean online(UUID id);

		/** Puts the profile on the player and shows them to everyone again. */
		void apply(UUID id, SessionProfile profile);
	}

	private final Scheduler scheduler;
	private final SessionFetcher fetcher;
	private final MojangGate gate;
	private final LongSupplier clock;
	private final Applier applier;
	private final BiConsumer<UUID, Outcome> report;
	private final BiPredicate<String, String> verifier;
	private final RefreshJobs jobs = new RefreshJobs();
	/** Players whose new skin was already shown by the running poll (main thread). */
	private final Set<UUID> shown = new HashSet<>();
	/**
	 * Players whose running poll was asked for right after their new skin was shown: it ends without GAVE_UP if Mojang
	 * still answers with that skin.
	 */
	private final Set<UUID> late = new HashSet<>();
	/** The textures last put on each player, by a poll or from signed textures (main thread). */
	private final Map<UUID, Textures> lastShown = new HashMap<>();
	/** What {@link #offerSigned} applied to each player last (main thread). */
	private final Map<UUID, Textures> signedApplied = new HashMap<>();
	/** When {@link #offerSigned} last applied to each player (main thread). */
	private final Map<UUID, Long> signedAt = new HashMap<>();
	/** When a new skin was last put on each player, by a poll or from signed textures (main thread). */
	private final Map<UUID, Long> shownAt = new HashMap<>();
	/** A signed profile older than this is not taken. */
	static final long MAX_AGE_MILLIS = 24L * 60 * 60 * 1000;
	/** The least time between two signed applies to one player. */
	static final long MIN_SIGNED_INTERVAL_MILLIS = 10_000L;
	/**
	 * An "applied" held back by the cooldown can arrive after the same skin was already shown (by the poll before it, or
	 * from signed textures). A poll asked for this soon after that, which ends with Mojang still showing that skin, does not
	 * report that it gave up. It covers the default cooldown of 4 s and a tick.
	 */
	static final long LATE_APPLIED_MILLIS = 5_000L;

	/**
	 * @param clock  milliseconds, for the gate
	 * @param report called on the main thread with the end of a poll
	 */
	public RefreshService(Scheduler scheduler, SessionFetcher fetcher, MojangGate gate, LongSupplier clock, Applier applier,
						  BiConsumer<UUID, Outcome> report) {
		this(scheduler, fetcher, gate, clock, applier, report, SignatureVerifier::verify);
	}

	/** {@code verifier}: (value, signature) is signed by Mojang; for tests with their own key, production uses {@link SignatureVerifier#verify}. */
	public RefreshService(Scheduler scheduler, SessionFetcher fetcher, MojangGate gate, LongSupplier clock, Applier applier,
						  BiConsumer<UUID, Outcome> report, BiPredicate<String, String> verifier) {
		this.verifier = verifier;
		this.scheduler = scheduler;
		this.fetcher = fetcher;
		this.gate = gate;
		this.clock = clock;
		this.applier = applier;
		this.report = report;
	}

	/** Main thread. The player says they applied a new skin. */
	public void request(UUID id) {
		if (!RefreshJobs.isMojangId(id)) {
			report.accept(id, Outcome.NOT_POSSIBLE);
			return;
		}
		if (!applier.online(id)) {
			return;
		}
		long chain = jobs.requested(id);
		Long last = shownAt.get(id);
		if (last != null && clock.getAsLong() - last < LATE_APPLIED_MILLIS) {
			late.add(id);
		} else {
			late.remove(id);
		}
		if (chain == RefreshJobs.REFUSED) {
			report.accept(id, Outcome.GAVE_UP); // too many players are being polled: try again later
		} else if (chain >= 0) {
			scheduler.later(() -> attempt(id, chain), RefreshJobs.WAIT_SECONDS[0] * 1000L);
		}
	}

	/**
	 * Main thread. The player sent their signed textures property. It is used only when Mojang's signature is valid, it was
	 * made for this connection's player, and the pictures are on Mojang's texture server; then the poll (if any) stops and the
	 * profile is applied. Returns whether it was applied. A profile whose timestamp is not newer than what the player
	 * shows and what was applied before, is older than 24 h, or comes within 10 s of the last signed apply, is refused.
	 */
	public boolean offerSigned(UUID id, SessionProfile profile) {
		if (id == null || profile == null || !applier.online(id)) {
			return false;
		}
		Textures fresh = checked(id, profile, verifier);
		if (fresh == null) {
			return false;
		}
		long now = clock.getAsLong();
		Textures current = applier.current(id);
		Textures last = signedApplied.get(id);
		// Only a newer answer than the one the player shows and than the last one applied here counts, and not an old one: this
		// stops a replay of an older signed profile (a rollback to a skin the player dropped, or spam of the same ones).
		if (fresh.timestamp() <= (current == null ? 0L : current.timestamp()) || (last != null && fresh.timestamp() <= last.timestamp())
				|| (fresh.timestamp() < now - MAX_AGE_MILLIS)) {
			return false;
		}
		Textures plain = fresh;
		fresh = fresh.asSigned();
		// The platform only knows the look, not whether it came signed: what this method applied last counts as signed.
		boolean already = current != null && last != null && last.sameLook(fresh) && current.sameLook(plain);
		if (already || (current != null && fresh.sameLook(current))) {
			return false;
		}
		Long at = signedAt.get(id);
		if (at != null && now - at < MIN_SIGNED_INTERVAL_MILLIS) {
			return false;
		}
		jobs.forget(id);
		applier.apply(id, profile);
		signedApplied.put(id, fresh);
		signedAt.put(id, now);
		shownAt.put(id, now);
		lastShown.put(id, plain);
		shown.remove(id);
		report.accept(id, Outcome.SHOWN);
		return true;
	}

	/**
	 * Whether a signed profile may be used for this connection's player: Mojang's signature is valid, it was made for this
	 * player (and names a profile), the pictures are on Mojang's texture server and the id is a Mojang one. For the proxies too.
	 */
	public static boolean acceptable(UUID id, SessionProfile p) {
		return checked(id, p, SignatureVerifier::verify) != null;
	}

	/** The textures of an acceptable profile, or null. */
	private static Textures checked(UUID id, SessionProfile p, BiPredicate<String, String> verifier) {
		if (id == null || p == null || p.value() == null || p.signature() == null || !RefreshJobs.isMojangId(id)) {
			return null;
		}
		if (!verifier.test(p.value(), p.signature())) {
			return null;
		}
		Textures t = Textures.decode(p.value());
		if (t == null || t.profileId() == null || !t.isFor(id) || !onMojangTextureServer(t.skinUrl())
				|| !onMojangTextureServer(t.capeUrl())) {
			return null;
		}
		return t;
	}

	/** A picture of Mojang's texture server: http(s)://textures.minecraft.net/texture/&lt;hex&gt; and nothing else. A missing one is fine. */
	static boolean onMojangTextureServer(String url) {
		if (url == null) {
			return true;
		}
		try {
			java.net.URI uri = new java.net.URI(url);
			String scheme = uri.getScheme();
			return ("https".equals(scheme) || "http".equals(scheme)) && "textures.minecraft.net".equalsIgnoreCase(uri.getHost())
					&& uri.getPort() == -1 && uri.getUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
					&& uri.getRawPath() != null && uri.getRawPath().matches("/texture/[0-9a-fA-F]{1,128}");
		} catch (java.net.URISyntaxException e) {
			return false;
		}
	}

	/** Main thread. The player left: their poll ends without a report. */
	public void forget(UUID id) {
		jobs.forget(id);
		shown.remove(id);
		late.remove(id);
		lastShown.remove(id);
		signedApplied.remove(id);
		signedAt.remove(id);
		shownAt.remove(id);
	}

	/** Background thread. */
	private void attempt(UUID id, long chain) {
		int generation = jobs.fetching(id, chain);
		if (generation < 0) {
			return;
		}
		long now = clock.getAsLong();
		if (!gate.tryAcquire(now)) {
			scheduler.later(() -> attempt(id, chain), Math.max(1, gate.millisUntilNext(now)));
			return;
		}
		SessionFetcher.Answer answer;
		try {
			answer = fetcher.fetch(id);
		} catch (RuntimeException e) {
			answer = SessionFetcher.Answer.NONE;
		}
		SessionFetcher.Answer fetched = answer == null ? SessionFetcher.Answer.NONE : answer;
		scheduler.main(() -> decide(id, chain, generation, fetched));
	}

	/** Main thread. */
	private void decide(UUID id, long chain, int generation, SessionFetcher.Answer answer) {
		if (jobs.fetching(id, chain) < 0) {
			return; // another poll took over, or the player left
		}
		if (!applier.online(id)) {
			forget(id);
			return;
		}
		Textures fresh = answer.profile() == null ? null : Textures.decode(answer.profile().value());
		Textures current = applier.current(id);
		boolean changed = fresh != null && fresh.isFor(id) && !fresh.sameLook(current == null ? Textures.NONE : current);
		RefreshJobs.Step step = jobs.answered(id, chain, generation, changed, answer.rateLimited());
		if (step.apply()) {
			applier.apply(id, answer.profile());
			shownAt.put(id, clock.getAsLong());
			lastShown.put(id, fresh);
			if (shown.add(id)) {
				report.accept(id, Outcome.SHOWN);
			}
		}
		if (step.nextDelaySeconds() >= 0) {
			scheduler.later(() -> attempt(id, chain), step.nextDelaySeconds() * 1000L + RefreshJobs.jitterMillis());
		} else if (!shown.remove(id) && !step.apply()) {
			boolean nothingNewer = late.remove(id) && fresh != null && fresh.isFor(id) && fresh.sameLook(lastShown.get(id));
			if (!nothingNewer) {
				report.accept(id, Outcome.GAVE_UP);
			}
		}
	}
}
