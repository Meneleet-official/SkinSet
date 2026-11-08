package dev.skinset.core;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * The proxy the browser uses (Windows "Proxy server" setting, or the HTTPS_PROXY variable). Java ignores it unless asked,
 * so a computer whose internet goes through a proxy opens sites in the browser but times out in the game. Used only by
 * requests to services the player may not reach directly.
 */
public final class SystemProxy {
	private static final String KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings";
	private static final long TTL_MS = 60_000;
	private static volatile long readAt;
	private static volatile ProxySelector cached;
	private static InetSocketAddress cachedAddress;

	private SystemProxy() {
	}

	/** The selector for the configured proxy, or null when requests should go out directly. */
	public static synchronized ProxySelector selector() {
		if (System.currentTimeMillis() - readAt < TTL_MS) {
			return cached;
		}
		InetSocketAddress address = null;
		try {
			address = fromEnvironment();
			if (address == null && System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
				address = fromWindows();
			}
		} catch (Exception e) {
			// No readable proxy setting: go direct.
		}
		// The same object while the setting stays the same, so that connections made through it can be kept.
		if (!java.util.Objects.equals(address, cachedAddress)) {
			cachedAddress = address;
			cached = address == null ? null : ProxySelector.of(address);
		}
		readAt = System.currentTimeMillis();
		return cached;
	}

	private static InetSocketAddress fromEnvironment() {
		for (String name : new String[] { "HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy" }) {
			String value = System.getenv(name);
			if (value != null && !value.isBlank()) {
				return parse(value);
			}
		}
		return null;
	}

	private static InetSocketAddress fromWindows() throws Exception {
		String enabled = query("ProxyEnable");
		if (enabled == null || !enabled.trim().equalsIgnoreCase("0x1")) {
			return null;
		}
		String server = query("ProxyServer");
		if (server == null || server.isBlank()) {
			return null;
		}
		// Either "host:port" or "http=host:port;https=host:port;...": prefer the https entry.
		String pick = null;
		for (String part : server.split(";")) {
			String p = part.trim();
			if (p.toLowerCase(Locale.ROOT).startsWith("https=")) {
				pick = p.substring(6);
				break;
			}
			if (p.toLowerCase(Locale.ROOT).startsWith("http=") && pick == null) {
				pick = p.substring(5);
			} else if (!p.contains("=") && pick == null) {
				pick = p;
			}
		}
		return pick == null ? null : parse(pick);
	}

	/** The data of one value of the Internet Settings key, or null. */
	private static String query(String value) throws Exception {
		Process process = new ProcessBuilder("reg", "query", KEY, "/v", value).redirectErrorStream(true).start();
		try {
			if (!process.waitFor(3, TimeUnit.SECONDS)) {
				return null; // its answer is a few lines, so a program still running is stuck
			}
			try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				String result = null;
				while ((line = in.readLine()) != null) {
					String t = line.trim();
					if (t.startsWith(value)) {
						String[] cells = t.split("\\s{2,}|\\t+", 3);
						if (cells.length == 3) {
							result = cells[2].trim();
						}
					}
				}
				return result;
			}
		} finally {
			process.destroyForcibly();
		}
	}

	private static InetSocketAddress parse(String hostPort) {
		// Without the "http://", a "user:password@" and a trailing path, whichever of them the setting has.
		String s = hostPort.trim().replaceFirst("^[a-zA-Z]+://", "").replaceFirst("^[^/@]*@", "").replaceAll("/.*$", "");
		int colon = s.lastIndexOf(':');
		if (colon <= 0) {
			return null;
		}
		try {
			return new InetSocketAddress(s.substring(0, colon), Integer.parseInt(s.substring(colon + 1)));
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
