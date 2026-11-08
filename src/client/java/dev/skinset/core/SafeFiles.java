package dev.skinset.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Writes that cannot leave a half-written file behind. */
public final class SafeFiles {
	private SafeFiles() {
	}

	/** Writes through a temporary file next to the target: a crash leaves either the old file or the new one. */
	public static void write(Path file, String text) throws IOException {
		Files.createDirectories(file.getParent());
		Path tmp = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
		try {
			Files.writeString(tmp, text, StandardCharsets.UTF_8);
			try {
				Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(tmp);
		}
	}

	/** Like {@link #write}, keeping the previous version as {@link #backupOf}. */
	public static void writeKeepingBackup(Path file, String text) throws IOException {
		if (Files.isRegularFile(file)) {
			Files.copy(file, backupOf(file), StandardCopyOption.REPLACE_EXISTING);
		}
		write(file, text);
	}

	public static Path backupOf(Path file) {
		return file.resolveSibling(file.getFileName() + ".bak");
	}

	/** Moves a damaged file aside, so that nothing overwrites what may still be rescued from it by hand. */
	public static void quarantine(Path file) {
		try {
			Files.move(file, file.resolveSibling(file.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			Log.LOG.warn("Could not move aside the damaged file {}", file.getFileName(), e);
		}
	}
}
