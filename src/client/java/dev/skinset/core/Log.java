package dev.skinset.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The mod's log channel. Never log access tokens. */
public final class Log {
	public static final Logger LOG = LoggerFactory.getLogger("skinset");

	private Log() {
	}
}
