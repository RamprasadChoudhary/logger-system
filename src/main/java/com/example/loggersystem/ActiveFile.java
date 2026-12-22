package com.example.loggersystem;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;

/**
 * The file a {@link RollingFileSink} is writing right now, as both of its strategies see it.
 *
 * @param path      where it is, e.g. {@code logs/app.log}
 * @param size      its size in bytes
 * @param startedAt when its first event was logged. For a file that already existed when the sink
 *                  opened it (a restart), its last-modified time: the best clue left about which day it belongs to.
 */
public record ActiveFile(Path path, long size, Instant startedAt) {

	public ActiveFile {
		Objects.requireNonNull(path, "path");
		Objects.requireNonNull(startedAt, "startedAt");
		if (size < 0) {
			throw new IllegalArgumentException("size must not be negative: " + size);
		}
	}
}
