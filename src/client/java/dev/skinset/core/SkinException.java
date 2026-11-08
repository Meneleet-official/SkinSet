package dev.skinset.core;

/** A failure with a translation key the UI can show as-is. Never carries tokens or URLs with secrets. */
public final class SkinException extends Exception {
	private static final long MAX_RETRY_AFTER_SECONDS = 24 * 60 * 60;

	private final String key;
	private long retryAfterMs;

	public SkinException(String key) {
		super(key);
		this.key = key;
	}

	public SkinException(String key, Throwable cause) {
		super(key, cause);
		this.key = key;
	}

	/** A 429 answer, with the wait the server asked for in its Retry-After header (seconds; 0 when it named none). */
	public static SkinException rateLimited(java.net.http.HttpHeaders headers) {
		SkinException e = new SkinException("skinset.error.rate_limited");
		try {
			long seconds = Long.parseLong(headers.firstValue("Retry-After").orElse("0").trim());
			e.retryAfterMs = Math.max(0, Math.min(seconds, MAX_RETRY_AFTER_SECONDS)) * 1000;
		} catch (NumberFormatException notSeconds) {
			// Retry-After can also be a date: the normal backoff applies.
		}
		return e;
	}

	public String key() {
		return key;
	}

	public long retryAfterMs() {
		return retryAfterMs;
	}
}
