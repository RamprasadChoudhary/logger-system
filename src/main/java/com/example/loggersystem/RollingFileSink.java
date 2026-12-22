package com.example.loggersystem;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;

/**
 * Appends events to a file and, when its {@link TriggeringPolicy} says so, hands the finished file to
 * its {@link RolloverStrategy} and starts a new one at the same path. So {@code logs/app.log} is
 * always the current file, which is what {@code tail -f} and log shippers expect.
 *
 * <ul>
 * <li><b>One lock</b> covers checking the trigger, closing, renaming, reopening and writing. A thread
 * can never write into a file that is being renamed, or into one that was already archived.
 * Rendering happens before taking the lock. Behind an {@link AsyncSink} only its worker thread
 * writes, so the lock is never contended.</li>
 * <li><b>Close, then rename.</b> On Linux and macOS a write to an open file that was renamed would
 * silently land in the archive; on Windows the rename fails while the file is open.</li>
 * <li><b>Sizes are counted in bytes</b> (UTF-8, line separator included) in memory. The disk is
 * asked only when a file is opened: after a restart, or after a rollover.</li>
 * <li><b>Housekeeping never costs an event.</b> If the rollover fails, the event is still written
 * to the current file, and only then is the failure thrown, so the logger's error handler reports
 * it. The next triggering event tries again.</li>
 * </ul>
 *
 * This sink opens the file, so its {@link #close()} closes it. It also owns its strategy, like a
 * decorator owns what it wraps, and closes it too: that waits for background compression.
 */
public final class RollingFileSink implements LogSink {
	private final Path file;
	private final LogLayout layout;
	private final TriggeringPolicy trigger;
	private final RolloverStrategy rollover;
	private final Object lock = new Object();

	// All guarded by lock.
	private OutputStream out; // null between a rollover and the next successful open
	private long size;
	private Instant startedAt; // null while the file is empty
	private boolean closed;

	public RollingFileSink(Path file, LogLayout layout, TriggeringPolicy trigger, RolloverStrategy rollover) {
		this.file = Objects.requireNonNull(file, "file");
		this.layout = Objects.requireNonNull(layout, "layout");
		this.trigger = Objects.requireNonNull(trigger, "trigger");
		this.rollover = Objects.requireNonNull(rollover, "rollover");
		synchronized (lock) {
			try {
				open();
			} catch (IOException exception) {
				throw new UncheckedIOException("Cannot open log file " + file, exception);
			}
		}
	}

	@Override
	public void write(LogEvent event) {
		byte[] line = (layout.render(event) + System.lineSeparator()).getBytes(StandardCharsets.UTF_8);

		synchronized (lock) {
			if (closed) {
				throw new IllegalStateException("Log file is closed: " + file);
			}
			RuntimeException rolloverFailure = null;
			try {
				if (out == null) {
					open(); // an earlier open failed: try again, and re-read the size from disk
				}
				if (size > 0 && trigger.isTriggered(new ActiveFile(file, size, startedAt), event, line.length)) {
					rolloverFailure = rollOver();
					open(); // a new empty file, or the same file again if the rollover failed
				}
				out.write(line);
				out.flush();
			} catch (IOException exception) {
				UncheckedIOException writeFailure = new UncheckedIOException("Cannot write to log file " + file, exception);
				if (rolloverFailure != null) {
					writeFailure.addSuppressed(rolloverFailure);
				}
				throw writeFailure;
			}
			if (startedAt == null) {
				startedAt = event.timestamp();
			}
			size += line.length;

			if (rolloverFailure != null) {
				throw rolloverFailure; // the event is safe in the file; now report the problem
			}
		}
	}

	/** Closes the file and hands it to the strategy. Returns a failure instead of throwing it: the event still has to be written. */
	private RuntimeException rollOver() {
		ActiveFile finished = new ActiveFile(file, size, startedAt);
		try {
			out.close();
			rollover.rollOver(finished);
			return null;
		} catch (IOException exception) {
			return new UncheckedIOException("Rollover failed for " + file, exception);
		} catch (RuntimeException exception) {
			return exception;
		} finally {
			out = null;
		}
	}

	/** Opens (or creates) the file for appending. The only place the sink asks the disk how big the file is. */
	private void open() throws IOException {
		Path directory = file.toAbsolutePath().getParent();
		if (directory != null) {
			Files.createDirectories(directory);
		}
		out = Files.newOutputStream(file, CREATE, APPEND, WRITE);
		size = Files.size(file);
		if (size == 0) {
			startedAt = null;
		} else if (startedAt == null) {
			// Left by an earlier run: its last write is the best clue to which day it belongs to.
			startedAt = Files.getLastModifiedTime(file).toInstant();
		}
	}

	@Override
	public void close() {
		IOException failure = null;
		synchronized (lock) {
			if (closed) {
				return;
			}
			closed = true;
			if (out != null) {
				try {
					out.close();
				} catch (IOException exception) {
					failure = exception;
				}
			}
		}
		rollover.close(); // outside the lock: it may wait for background compression
		if (failure != null) {
			throw new UncheckedIOException("Cannot close log file " + file, failure);
		}
	}
}
