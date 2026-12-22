package com.example.loggersystem;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Objects;

/**
 * One archive of a rolling log, as {@link RetentionPolicy} sees it, read from its name and the disk.
 *
 * @param path   its complete copy on disk: {@code logs/app.2026-12-21.0.log}, or the {@code .log.gz} once compressed
 * @param date   the day in its name: the day the file started
 * @param number its number within that day
 * @param size   its size on disk in bytes (compressed, once it is)
 */
public record ArchivedFile(Path path, LocalDate date, int number, long size) {

	public ArchivedFile {
		Objects.requireNonNull(path, "path");
		Objects.requireNonNull(date, "date");
		if (number < 0 || size < 0) {
			throw new IllegalArgumentException("number and size must not be negative: " + number + ", " + size);
		}
	}
}
