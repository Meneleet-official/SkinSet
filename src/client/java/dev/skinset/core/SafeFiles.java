package dev.skinset.core;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Writes that cannot leave a half-written file behind. */
public final class SafeFiles {
	private static final int MOVE_TRIES = 4;
	private static final long MOVE_PAUSE_MS = 60;

	private SafeFiles() {
	}

	/** Writes through a temporary file next to the target: a crash leaves either the old file or the new one. */
	public static void write(Path file, String text) throws IOException {
		writeBytes(file, text.getBytes(StandardCharsets.UTF_8));
	}

	/** The same for bytes (a picture). */
	public static void writeBytes(Path file, byte[] bytes) throws IOException {
		writeBytes(file, bytes, false);
	}

	/**
	 * The same; with {@code ownerOnly} the temporary file is created readable by its owner alone (POSIX permissions, or
	 * an ACL on Windows where the file system allows it) before any data reaches it.
	 */
	public static void writeBytes(Path file, byte[] bytes, boolean ownerOnly) throws IOException {
		Files.createDirectories(file.getParent());
		Path tmp = ownerOnly ? createPrivateTemp(file) : Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
		try {
			if (ownerOnly) {
				restrictToOwner(tmp);
			}
			Files.write(tmp, bytes);
			moveInto(tmp, file);
		} finally {
			Files.deleteIfExists(tmp);
		}
	}

	private static Path createPrivateTemp(Path file) throws IOException {
		try {
			return Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp",
					java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
							java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
		} catch (UnsupportedOperationException e) {
			return Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp"); // not POSIX (Windows)
		}
	}

	/** Best effort: only the owner may read the file (Windows: an ACL with the owner alone). */
	private static void restrictToOwner(Path file) {
		try {
			java.nio.file.attribute.AclFileAttributeView acl = Files.getFileAttributeView(file, java.nio.file.attribute.AclFileAttributeView.class);
			if (acl == null) {
				return;
			}
			java.nio.file.attribute.UserPrincipal owner = acl.getOwner();
			java.nio.file.attribute.AclEntry entry = java.nio.file.attribute.AclEntry.newBuilder()
					.setType(java.nio.file.attribute.AclEntryType.ALLOW)
					.setPrincipal(owner)
					.setPermissions(java.util.EnumSet.allOf(java.nio.file.attribute.AclEntryPermission.class))
					.build();
			acl.setAcl(java.util.List.of(entry));
		} catch (IOException | RuntimeException e) {
			Log.LOG.debug("Could not restrict {} to its owner", file.getFileName(), e);
		}
	}

	/**
	 * Puts {@code tmp} over {@code file}. On Windows an antivirus scan or another game holding the target open makes the atomic
	 * move fail for a moment (access denied or another IOException): it is tried a few times, then done as a plain replacing move.
	 */
	static void moveInto(Path tmp, Path file) throws IOException {
		for (int i = 0; i < MOVE_TRIES; i++) {
			try {
				Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				return;
			} catch (AtomicMoveNotSupportedException e) {
				break;
			} catch (IOException e) {
				try {
					Thread.sleep(MOVE_PAUSE_MS);
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
					break;
				}
			}
		}
		Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
	}

	/** A held file lock; closing it releases the lock and closes the file. */
	public record Held(FileChannel channel, FileLock lock) implements AutoCloseable {
		@Override
		public void close() {
			try {
				channel.close(); // releases the lock too
			} catch (IOException e) {
				Log.LOG.warn("Could not release the library lock", e);
			}
		}
	}

	/** The lock on {@code lockFile} shared by all running games, or null when it was not free within {@code waitMs}. */
	public static Held lock(Path lockFile, long waitMs) {
		FileChannel channel = null;
		boolean ok = false;
		try {
			Files.createDirectories(lockFile.getParent());
			channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
			long until = System.nanoTime() + waitMs * 1_000_000L;
			while (true) {
				try {
					FileLock lock = channel.tryLock();
					if (lock != null) {
						ok = true;
						return new Held(channel, lock);
					}
				} catch (OverlappingFileLockException e) {
					// held by this very game (another save in progress): wait like for any other holder
				}
				if (System.nanoTime() > until) {
					return null;
				}
				Thread.sleep(15);
			}
		} catch (IOException e) {
			return null;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} finally {
			if (!ok && channel != null) {
				try {
					channel.close();
				} catch (IOException ignored) {
					// nothing more to do
				}
			}
		}
	}

	/** Like {@link #write}, keeping the previous version as {@link #backupOf}. */
	public static void writeKeepingBackup(Path file, String text) throws IOException {
		Path backup = backupOf(file);
		// An empty list never replaces a backup that still has something in it: that backup may be all that is left.
		if (Files.isRegularFile(file) && !(emptyList(file) && Files.isRegularFile(backup) && !emptyList(backup))) {
			Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
		}
		write(file, text);
	}

	/** Is the file blank or an empty JSON list? */
	private static boolean emptyList(Path file) throws IOException {
		if (Files.size(file) > 64) {
			return false;
		}
		String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replaceAll("\\s", "");
		return text.isEmpty() || text.equals("[]");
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
