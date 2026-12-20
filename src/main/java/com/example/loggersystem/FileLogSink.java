package com.example.loggersystem;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Appends each event to a file, one rendered event per line (plus its stack trace, if any).
 *
 * <ul>
 * <li><b>Append, never overwrite:</b> restarting the app must not wipe yesterday's logs.</li>
 * <li><b>Flush after every event:</b> if the process crashes, everything logged so far is already
 * in the file. That costs speed; pair this sink with the asynchronous logger to keep the cost off
 * the request thread. (Log4j2 calls this option {@code immediateFlush} and also defaults it to true.)</li>
 * <li><b>Thread-safe:</b> one lock guards the writer, so lines from different threads never mix.</li>
 * </ul>
 *
 * This sink opens the file, so its {@link #close()} closes it.
 */
public final class FileLogSink implements LogSink {
	private final Path file;
	private final LogLayout layout;
	private final Writer writer;
	private final Object lock = new Object();
	private boolean closed; // guarded by lock

	public FileLogSink(Path file) {
		this(file, new TextLayout());
	}

	public FileLogSink(Path file, LogLayout layout) {
		this.file = Objects.requireNonNull(file, "file");
		this.layout = Objects.requireNonNull(layout, "layout");
		this.writer = open(file);
	}

	private static Writer open(Path file) {
		try {
			Path directory = file.toAbsolutePath().getParent();
			if (directory != null) {
				Files.createDirectories(directory);
			}
			return Files.newBufferedWriter(file, StandardCharsets.UTF_8, CREATE, APPEND, WRITE);
		} catch (IOException exception) {
			throw new UncheckedIOException("Cannot open log file " + file, exception);
		}
	}

	@Override
	public void write(LogEvent event) {
		// Render outside the lock: only the actual file write needs to be exclusive.
		String text = layout.render(event) + System.lineSeparator();

		synchronized (lock) {
			if (closed) {
				throw new IllegalStateException("Log file is closed: " + file);
			}
			try {
				writer.write(text);
				writer.flush();
			} catch (IOException exception) {
				throw new UncheckedIOException("Cannot write to log file " + file, exception);
			}
		}
	}

	@Override
	public void close() {
		synchronized (lock) {
			if (closed) {
				return;
			}
			closed = true;
			try {
				writer.close();
			} catch (IOException exception) {
				throw new UncheckedIOException("Cannot close log file " + file, exception);
			}
		}
	}
}
