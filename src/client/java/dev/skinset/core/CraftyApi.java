package dev.skinset.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.ConnectException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The skins a player has worn, from Crafty.gg's public API (https://crafty.gg/public-api). Reading works without a key
 * (150 requests a minute); a personal key from crafty.gg/settings, if the player entered one, raises the limit. The key
 * is sent only to api.crafty.gg. Requests say who is asking, as Crafty asks API users to.
 * <p>
 * The player's page carries only the latest few skins; the whole list comes page by page from the player's id. The
 * totals Crafty reports run short of what it lists, so a list ends at a page that is not full, not at the reported total.
 */
public final class CraftyApi {
	private static final String BASE = "https://api.crafty.gg/api/v2";
	/** Contact shown to Crafty in the User-Agent: an address and the project page, as Crafty asks. */
	private static final String CONTACT = "meneleet1706@gmail.com; https://github.com/Meneleet-official/SkinSet";
	/** How many skins the player's page shows at most; as many there means there may be more. */
	private static final int PREVIEW_SKINS = 6;
	/** The largest page Crafty serves. */
	private static final int PAGE_SIZE = 20;
	private static final int MAX_PAGES = 100;
	private static final int PARALLEL_PAGES = 4;
	private static final int ATTEMPTS = 3;
	/** Fewer for the first request: the skin from Minecraft is waiting behind it. */
	private static final int LOOKUP_ATTEMPTS = 2;
	private static final long MAX_WAIT_MS = 10_000;
	private static final long CACHE_MS = 5 * 60_000;
	private static final long DOWN_MS = 60_000;
	private static final int CACHE_PLAYERS = 32;
	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(8);

	/** Honours the proxy settings the player gave Java itself, if any. */
	private static final HttpClient DEFAULT = client(null);
	/** Straight out, whatever the settings say: the other way when the system proxy cannot connect. */
	private static final HttpClient DIRECT = client(HttpClient.Builder.NO_PROXY);
	/** Its own threads: the shared pool can be held up by other mods waiting on the network. */
	private static final ExecutorService WORK = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("skinset-crafty-", 0).factory());
	private static final Map<String, Cached> CACHE = new LinkedHashMap<>(16, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
			return size() > CACHE_PLAYERS;
		}
	};

	private static HttpClient proxied;
	private static ProxySelector proxiedFor;
	/** Crafty could not be reached: until this moment lookups go straight to the skin from Minecraft. */
	private static volatile long downUntil;
	/** The computer has a proxy, yet the direct way was the one that worked last. */
	private static volatile boolean preferDirect;

	private CraftyApi() {
	}

	/** The skins found, newest first and without repeats; not complete when part of the list could not be fetched. */
	public record History(List<SkinSources.Fetched> skins, boolean complete) {
	}

	@FunctionalInterface
	public interface Progress {
		/** Called from worker threads as pages arrive. */
		void loaded(int done, int expected);
	}

	private record Cached(History history, long at) {
	}

	/** In the background: every visible skin of {@code username}. Fails with a {@link SkinException} as the cause. */
	public static CompletableFuture<History> skinHistory(String username, Progress progress) {
		return CompletableFuture.supplyAsync(() -> {
			String key = username.toLowerCase(Locale.ROOT);
			synchronized (CACHE) {
				Cached hit = CACHE.get(key);
				if (hit != null && System.currentTimeMillis() - hit.at < CACHE_MS) {
					return hit.history;
				}
			}
			if (System.currentTimeMillis() < downUntil) {
				throw new CompletionException(new SkinException("skinset.error.crafty_unreachable"));
			}
			try {
				History history = fetch(BASE, username, progress);
				downUntil = 0;
				if (history.complete()) {
					synchronized (CACHE) {
						CACHE.put(key, new Cached(history, System.currentTimeMillis()));
					}
				}
				return history;
			} catch (SkinException e) {
				if (e.key().equals("skinset.error.crafty_unreachable")) {
					downUntil = System.currentTimeMillis() + DOWN_MS; // no point in making the player wait for it every time
				}
				throw new CompletionException(e);
			}
		}, WORK);
	}

	/** Blocking. {@code base} is a parameter so that paging can be tested against a local server. */
	public static History fetch(String base, String username, Progress progress) throws SkinException {
		JsonObject root = getJson(base, base + "/players/" + URLEncoder.encode(username, StandardCharsets.UTF_8), false);
		JsonObject player = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : null;
		if (player == null) {
			throw new SkinException("skinset.error.no_skins");
		}
		String id = text(player, "id");
		String name = text(player, "username");
		JsonArray newest = player.has("skins") && player.get("skins").isJsonArray() ? player.getAsJsonArray("skins") : new JsonArray();
		int count = player.has("skins_count") && !player.get("skins_count").isJsonNull() ? player.get("skins_count").getAsInt() : newest.size();

		Collector found = new Collector(name != null ? name : username);
		found.add(newest);
		progress.loaded(newest.size(), Math.max(count, newest.size()));
		boolean whole = newest.size() < PREVIEW_SKINS && count <= newest.size();
		if (!whole && id != null) {
			whole = loadPages(base, id, count, newest.size(), found, progress);
		}
		if (found.skins.isEmpty()) {
			throw new SkinException(whole ? "skinset.error.no_skins" : "skinset.error.network");
		}
		return new History(List.copyOf(found.skins), whole && !found.unreadable);
	}

	/** Fills {@code found} from the player's pages; false when part of the list could not be fetched. */
	private static boolean loadPages(String base, String id, int count, int shown, Collector found, Progress progress) {
		// The reported count is short but close, so all the pages it implies are asked for at once.
		int wave = Math.clamp((count + PAGE_SIZE - 1) / PAGE_SIZE, 1, MAX_PAGES);
		JsonArray[] pages = new JsonArray[wave + 1];
		AtomicBoolean failed = new AtomicBoolean();
		AtomicInteger done = new AtomicInteger();
		try (ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_PAGES, Thread.ofVirtual().factory())) {
			for (int p = 1; p <= wave; p++) {
				int page = p;
				pool.execute(() -> {
					if (failed.get()) {
						return; // the list is already incomplete: no use spending more of the request limit
					}
					try {
						pages[page] = page(base, id, page);
						int now = done.addAndGet(pages[page].size());
						progress.loaded(Math.max(shown, now), Math.max(count, Math.max(shown, now)));
					} catch (SkinException | RuntimeException e) {
						failed.set(true);
					}
				});
			}
		}
		boolean lost = failed.get();
		for (int p = 1; p <= wave; p++) {
			if (pages[p] != null) {
				found.add(pages[p]);
			} else {
				lost = true;
			}
		}
		if (lost) {
			return false;
		}
		// The rest, one at a time, as long as pages keep coming full.
		JsonArray last = pages[wave];
		for (int p = wave + 1; last.size() >= PAGE_SIZE; p++) {
			if (p > MAX_PAGES) {
				return false;
			}
			try {
				last = page(base, id, p);
			} catch (SkinException e) {
				return false;
			}
			found.add(last);
			int now = done.addAndGet(last.size());
			progress.loaded(now, Math.max(count, now));
		}
		return true;
	}

	private static JsonArray page(String base, String id, int page) throws SkinException {
		return getJson(base, base + "/players/" + URLEncoder.encode(id, StandardCharsets.UTF_8) + "/skins?page=" + page + "&limit=" + PAGE_SIZE, true)
				.getAsJsonArray("data");
	}

	/** Skins in the order they are added, each picture once; hidden and banned ones are left out. */
	private static final class Collector {
		final String name;
		final Set<String> seen = new HashSet<>();
		final List<SkinSources.Fetched> skins = new ArrayList<>();
		boolean unreadable;

		Collector(String name) {
			this.name = name;
		}

		void add(JsonArray list) {
			for (JsonElement el : list) {
				try {
					JsonObject o = el.getAsJsonObject();
					if (flag(o, "hidden") || flag(o, "banned")) {
						continue;
					}
					String texture = text(o, "texture");
					if (texture == null) {
						unreadable = true;
						continue;
					}
					String hash = text(o, "hash");
					if (!seen.add(hash != null ? hash : texture)) {
						continue;
					}
					String when = text(o, "changed_at");
					String label = when != null && when.length() >= 10 ? name + " " + when.substring(0, 10) : name;
					skins.add(new SkinSources.Fetched(label, flag(o, "slim") ? "slim" : "wide", Base64.getDecoder().decode(texture)));
				} catch (RuntimeException e) {
					unreadable = true; // this skin is left out, the list says it is not whole
				}
			}
		}
	}

	private static boolean flag(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() && o.get(key).getAsBoolean();
	}

	private static String text(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
	}

	static String userAgent() {
		String version = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("skinset")
				.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
		return "SkinSet/" + version + " (" + CONTACT + ")";
	}

	private static HttpClient client(ProxySelector proxy) {
		HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).followRedirects(HttpClient.Redirect.NEVER);
		return proxy == null ? builder.build() : builder.proxy(proxy).build();
	}

	/** The ways out, best first: through the system proxy when the computer has one (as the browser does), and directly. */
	private static synchronized List<HttpClient> routes(String base) {
		if (!BASE.equals(base)) {
			return List.of(DIRECT); // a local test server
		}
		ProxySelector proxy = SystemProxy.selector();
		if (proxy == null) {
			return List.of(DEFAULT);
		}
		if (proxiedFor != proxy) {
			proxied = client(proxy);
			proxiedFor = proxy;
		}
		return preferDirect ? List.of(DIRECT, proxied) : List.of(proxied, DIRECT);
	}

	/** Tries the next way out when one fails (these are plain reads), and remembers the one that worked. */
	private static HttpResponse<String> send(String base, HttpRequest request) throws IOException, InterruptedException {
		List<HttpClient> routes = routes(base);
		for (int i = 0; ; i++) {
			HttpClient route = routes.get(i);
			try {
				HttpResponse<String> response = route.send(request, HttpResponse.BodyHandlers.ofString());
				if (routes.size() > 1 && response.statusCode() < 400) {
					preferDirect = route == DIRECT;
				}
				return response;
			} catch (IOException | UnresolvedAddressException e) {
				if (i == routes.size() - 1) {
					throw e;
				}
			}
		}
	}

	/**
	 * {@code listing}: a page of a list, which must carry its array. Several tries, with room for a slow VPN; a repeat
	 * goes over HTTP/1.1, which gets through some VPNs and proxies that break HTTP/2. What went wrong is logged, so a
	 * player whose lookups fail can send the line.
	 */
	private static JsonObject getJson(String base, String url, boolean listing) throws SkinException {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(listing ? 15 : 10))
				.header("User-Agent", userAgent()).header("Accept", "application/json").GET();
		String key = Settings.get().craftyKey;
		boolean keyed = BASE.equals(base) && key != null && key.trim().startsWith("crafty_");
		if (keyed) {
			builder.header("Authorization", "Bearer " + key.trim());
		}
		int attempts = listing ? ATTEMPTS : LOOKUP_ATTEMPTS;
		for (int attempt = 1; ; attempt++) {
			String failure = "skinset.error.network";
			String problem;
			long wait = 400L * attempt * attempt;
			try {
				HttpResponse<String> r = send(base, builder.version(attempt > 1 ? HttpClient.Version.HTTP_1_1 : HttpClient.Version.HTTP_2).build());
				int code = r.statusCode();
				problem = describe(r);
				if (code == 200) {
					JsonObject json = JsonParser.parseString(r.body()).getAsJsonObject();
					if (!listing || (json.has("data") && json.get("data").isJsonArray())) {
						return json;
					}
					// A page without its list is a failed page, never an empty one.
				}
				if (code == 404) {
					throw new SkinException("skinset.error.no_player");
				}
				if (code == 401 || code == 403) {
					// With a key: the key is wrong. Without one: the address is turned away, which no repeat changes.
					report(base, attempt, problem);
					throw new SkinException(keyed ? "skinset.error.crafty_key" : "skinset.error.network");
				}
				if (code == 429) {
					failure = "skinset.error.rate_limited";
					wait = Math.max(wait, retryAfter(r));
				} else if (code != 200 && code < 500) {
					report(base, attempt, problem);
					throw new SkinException("skinset.error.network");
				}
			} catch (ConnectException | HttpConnectTimeoutException | UnresolvedAddressException | UnknownHostException e) {
				// No connection by any way out: a blocked address, a firewall, a VPN or DNS problem on this computer.
				failure = "skinset.error.crafty_unreachable";
				problem = e.getClass().getSimpleName() + ": " + e.getMessage();
			} catch (IOException | RuntimeException e) {
				// A dropped connection, a timeout or a garbled answer: worth another try.
				problem = e.getClass().getSimpleName() + ": " + e.getMessage();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new SkinException("skinset.error.network", e);
			}
			if (attempt >= attempts) {
				report(base, attempt, problem);
				throw new SkinException(failure);
			}
			try {
				Thread.sleep(wait);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new SkinException("skinset.error.network", e);
			}
		}
	}

	private static String describe(HttpResponse<String> r) {
		boolean cloudflare = r.headers().firstValue("cf-mitigated").isPresent()
				|| (r.statusCode() != 200 && r.body().regionMatches(true, 0, "<!doctype html", 0, 14) && r.body().contains("Cloudflare"));
		return "status " + r.statusCode() + (cloudflare ? " from Cloudflare's protection" : "");
	}

	private static void report(String base, int attempts, String problem) {
		Log.LOG.warn("Crafty.gg request failed after {} attempt(s), system proxy {}: {}", attempts,
				BASE.equals(base) && SystemProxy.selector() != null ? "on" : "off", problem);
	}

	/** The wait a 429 asks for, within reason; 0 when it names none. */
	private static long retryAfter(HttpResponse<String> response) {
		try {
			return Math.min(MAX_WAIT_MS, Math.max(0, Long.parseLong(response.headers().firstValue("Retry-After").orElse("0").trim()) * 1000));
		} catch (NumberFormatException e) {
			return 0;
		}
	}
}
