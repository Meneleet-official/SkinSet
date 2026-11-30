package dev.skinset.refresh;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Mojang's profile-property signing keys, fetched from {@code https://api.minecraftservices.com/publickeys} on a daemon thread
 * (never on the caller's). {@link #keys()} returns whatever is loaded so far. A {@code yggdrasil_session_pubkey.der} resource
 * is not to be counted on, so normally that is empty until the first fetch succeeds.
 */
public final class MojangKeys {
	static final String URL = "https://api.minecraftservices.com/publickeys";
	static final String HOST = "api.minecraftservices.com";
	static final int MAX_BYTES = 64 * 1024;
	static final int MIN_MODULUS_BITS = 2048;
	static final long TIMEOUT_SECONDS = 10;
	/** One client for all fetches. */
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.NEVER).build();
	static final long REFRESH_MILLIS = 6L * 60 * 60 * 1000;
	private static final long[] BACKOFF_MILLIS = {5_000L, 30_000L, 5 * 60_000L};
	static final int WARN_AFTER_FAILURES = 3;
	/** Optional extra key looked up on the classpath; normally absent, leaving the fetched keys as the only ones. */
	private static final String KEY_RESOURCE = "yggdrasil_session_pubkey.der";

	private static final class Holder {
		static final MojangKeys INSTANCE = new MojangKeys(MojangKeys::fetchHttp, loadResourceKey());
	}

	private final Supplier<String> source;
	private final List<PublicKey> extra;
	private volatile List<PublicKey> fetched = List.of();
	private volatile boolean started;
	private final Consumer<String> warning;
	/** Consecutive failed fetches, counted no further than {@link #WARN_AFTER_FAILURES}. */
	private int failures;

	/** @param source returns the publickeys JSON, or throws / returns null on failure */
	MojangKeys(Supplier<String> source, List<PublicKey> extra) {
		this(source, extra, message -> System.getLogger("skinset").log(System.Logger.Level.WARNING, message));
	}

	/** @param warning receives the one warning of a run of failed fetches */
	MojangKeys(Supplier<String> source, List<PublicKey> extra, Consumer<String> warning) {
		this.source = source;
		this.extra = List.copyOf(extra);
		this.warning = warning;
	}

	/** The shared instance fetching from Mojang. */
	public static MojangKeys shared() {
		return Holder.INSTANCE;
	}

	/** Starts the background fetch if it is not running yet; returns at once. Call it at startup. */
	public static void warmUp() {
		Holder.INSTANCE.start();
	}

	/** Currently loaded keys (fetched ones, plus the resource key if one exists); starts the fetch on first use. Never blocks. */
	public List<PublicKey> keys() {
		start();
		return snapshot();
	}

	List<PublicKey> snapshot() {
		List<PublicKey> loaded = fetched;
		if (extra.isEmpty()) {
			return loaded;
		}
		List<PublicKey> all = new ArrayList<>(loaded);
		all.addAll(extra);
		return all;
	}

	private synchronized void start() {
		if (started) {
			return;
		}
		started = true;
		Thread thread = new Thread(this::loop, "SkinSet-MojangKeys");
		thread.setDaemon(true);
		thread.start();
	}

	private void loop() {
		while (!Thread.currentThread().isInterrupted()) {
			boolean ok = refreshNow();
			try {
				Thread.sleep(delayMillis(ok, failures));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
	}

	/**
	 * One fetch and parse. A failed fetch, or an answer without a single usable key, keeps the previous keys; a successful
	 * fetch with at least one valid key replaces them. The 3rd consecutive failure gives one warning. Never throws.
	 */
	boolean refreshNow() {
		if (fetchKeys()) {
			failures = 0;
			return true;
		}
		if (failures < WARN_AFTER_FAILURES && ++failures == WARN_AFTER_FAILURES) {
			warning.accept("SkinSet could not fetch Mojang's public keys " + WARN_AFTER_FAILURES + " times in a row; "
					+ (snapshot().isEmpty() ? "signed skins are rejected until a fetch succeeds."
					: "the keys already loaded stay in use.") + " Check the connection to " + HOST + ".");
		}
		return false;
	}

	private boolean fetchKeys() {
		try {
			List<PublicKey> parsed = parse(source.get());
			if (parsed.isEmpty()) {
				return false;
			}
			fetched = List.copyOf(parsed);
			return true;
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** Pause before the next fetch: 6 h after a success; 5 s, 30 s, then 5 min after the 1st, 2nd, 3rd+ consecutive failure. */
	static long delayMillis(boolean lastSucceeded, int consecutiveFailures) {
		if (lastSucceeded) {
			return REFRESH_MILLIS;
		}
		int index = Math.max(1, consecutiveFailures) - 1;
		return BACKOFF_MILLIS[Math.min(index, BACKOFF_MILLIS.length - 1)];
	}

	/** The {@code profilePropertyKeys} of the JSON as RSA public keys; malformed entries are skipped, bad JSON gives an empty list. */
	static List<PublicKey> parse(String json) {
		List<PublicKey> keys = new ArrayList<>();
		if (json == null) {
			return keys;
		}
		try {
			JsonElement root = JsonParser.parseString(json);
			if (!root.isJsonObject() || !root.getAsJsonObject().has("profilePropertyKeys")) {
				return keys;
			}
			JsonElement array = root.getAsJsonObject().get("profilePropertyKeys");
			if (!array.isJsonArray()) {
				return keys;
			}
			KeyFactory factory = KeyFactory.getInstance("RSA");
			for (JsonElement entry : array.getAsJsonArray()) {
				try {
					JsonObject object = entry.getAsJsonObject();
					byte[] der = Base64.getMimeDecoder().decode(object.get("publicKey").getAsString());
					PublicKey key = factory.generatePublic(new X509EncodedKeySpec(der));
					if (key instanceof RSAPublicKey rsa && rsa.getModulus().bitLength() >= MIN_MODULUS_BITS) {
						keys.add(key);
					}
				} catch (RuntimeException | GeneralSecurityException e) {
					// skip this entry
				}
			}
		} catch (RuntimeException | GeneralSecurityException e) {
			return new ArrayList<>();
		}
		return keys;
	}

	private static String fetchHttp() {
		CompletableFuture<HttpResponse<InputStream>> future = null;
		try {
			URI uri = URI.create(URL);
			if (!"https".equals(uri.getScheme()) || !HOST.equals(uri.getHost())) {
				return null;
			}
			HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
					.header("User-Agent", "SkinSet").GET().build();
			future = HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
			HttpResponse<InputStream> response = future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			InputStream in = response.body();
			if (response.statusCode() != 200) {
				in.close();
				return null;
			}
			// The body is read under its own deadline: a server that sends the headers and then stalls must not hold the thread.
			CompletableFuture<byte[]> body = CompletableFuture.supplyAsync(() -> {
				try (InputStream stream = in) {
					return stream.readNBytes(MAX_BYTES + 1);
				} catch (IOException e) {
					throw new java.io.UncheckedIOException(e);
				}
			});
			try {
				byte[] bytes = body.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
				return bytes.length > MAX_BYTES ? null : new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
			} catch (TimeoutException e) {
				body.cancel(true);
				in.close(); // unblocks the reader
				return null;
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (TimeoutException e) {
			future.cancel(true);
			return null;
		} catch (ExecutionException | IOException | RuntimeException e) {
			return null;
		}
	}

	private static List<PublicKey> loadResourceKey() {
		try (InputStream in = MojangKeys.class.getResourceAsStream("/" + KEY_RESOURCE)) {
			if (in == null) {
				return List.of();
			}
			return List.of(KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(in.readAllBytes())));
		} catch (IOException | GeneralSecurityException | RuntimeException e) {
			return List.of();
		}
	}
}
