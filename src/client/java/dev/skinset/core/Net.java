package dev.skinset.core;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/** What the mod's blocking work shares: its own threads, and the client for requests that must go only where they are sent. */
public final class Net {
	/** A virtual thread per task: work can wait on the network as long as it must, and the pool other mods share stays free. */
	public static final Executor IO = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("skinset-io-", 0).factory());
	/** Never follows redirects, so a token or a nickname cannot be carried to another host. */
	public static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(8))
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();

	private Net() {
	}

	public static <T> CompletableFuture<T> supply(Supplier<T> work) {
		return CompletableFuture.supplyAsync(work, IO);
	}

	public static CompletableFuture<Void> run(Runnable work) {
		return CompletableFuture.runAsync(work, IO);
	}
}
