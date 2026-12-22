package com.example.loggersystem;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renames the finished file to {@code <name>.<date>.<n>.<extension>}, e.g. {@code app.log} to
 * {@code app.2026-12-21.0.log}, then deletes the archives its {@link RetentionPolicy} no longer keeps.
 * The date is the day the file started, in the given zone; n counts the archives of that day, since
 * a size trigger can roll several times a day.
 *
 * <p><b>The folder is the source of truth.</b> Archives are found by listing the folder on every
 * rollover, never kept in a list in memory. So a restarted app continues numbering after the last
 * archive instead of overwriting it, still deletes archives written before the restart, and retries
 * next time an archive it could not delete. Only names that match this log's archive pattern
 * exactly are ever touched: {@code app.log.bak} or {@code notes.txt} in the same folder are safe.
 *
 * <p>Listing and deleting a few files takes milliseconds, so this runs on the writing thread, under
 * the sink's lock. Compressing takes seconds and must not (next step).
 */
public final class DatedArchiveStrategy implements RolloverStrategy {
	private static final Comparator<ArchivedFile> NEWEST_FIRST = Comparator.comparing(ArchivedFile::date)
			.thenComparingInt(ArchivedFile::number)
			.reversed();

	private final ZoneId zone;
	private final RetentionPolicy retention;
	private final InstantSource clock;

	/** Keeps every archive. */
	public DatedArchiveStrategy(ZoneId zone) {
		this(zone, RetentionPolicy.keepAll());
	}

	public DatedArchiveStrategy(ZoneId zone, RetentionPolicy retention) {
		this(zone, retention, InstantSource.system());
	}

	/** The clock only tells retention what "today" is; tests pass a fixed one. */
	public DatedArchiveStrategy(ZoneId zone, RetentionPolicy retention, InstantSource clock) {
		this.zone = Objects.requireNonNull(zone, "zone");
		this.retention = Objects.requireNonNull(retention, "retention");
		this.clock = Objects.requireNonNull(clock, "clock");
	}

	@Override
	public void rollOver(ActiveFile finished) throws IOException {
		Path active = finished.path().toAbsolutePath();
		Path directory = active.getParent();
		ArchiveNames names = ArchiveNames.of(active.getFileName().toString());

		LocalDate date = LocalDate.ofInstant(finished.startedAt(), zone);
		int number = archives(directory, names).stream()
				.filter(archive -> archive.date().equals(date))
				.mapToInt(ArchivedFile::number)
				.max()
				.orElse(-1) + 1;
		Files.move(active, directory.resolve(names.of(date, number))); // no REPLACE_EXISTING: never overwrite

		deleteExpired(archives(directory, names));
	}

	/** This log's archives in the folder, newest first. */
	private static List<ArchivedFile> archives(Path directory, ArchiveNames names) throws IOException {
		List<ArchivedFile> archives = new ArrayList<>();
		try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
			for (Path file : files) {
				Matcher matcher = names.pattern().matcher(file.getFileName().toString());
				if (!matcher.matches()) {
					continue;
				}
				LocalDate date;
				try {
					date = LocalDate.parse(matcher.group(1));
				} catch (DateTimeParseException notARealDate) {
					continue;
				}
				archives.add(new ArchivedFile(file, date, Integer.parseInt(matcher.group(2)), Files.size(file)));
			}
		}
		archives.sort(NEWEST_FIRST);
		return archives;
	}

	/** Tries every expired archive, even after a failure: one stuck file must not protect all the others. */
	private void deleteExpired(List<ArchivedFile> archives) throws IOException {
		LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
		IOException failure = null;
		for (ArchivedFile expired : retention.toDelete(archives, today)) {
			try {
				Files.deleteIfExists(expired.path());
			} catch (IOException exception) {
				if (failure == null) {
					failure = new IOException("Cannot delete old log archives; will try again at the next rollover");
				}
				failure.addSuppressed(exception);
			}
		}
		if (failure != null) {
			throw failure;
		}
	}

	/** How the archives of one log file are named: {@code app.log} gives {@code app.<date>.<n>.log}. */
	private record ArchiveNames(String baseName, String extension, Pattern pattern) {

		static ArchiveNames of(String activeFileName) {
			int dot = activeFileName.lastIndexOf('.');
			String baseName = dot > 0 ? activeFileName.substring(0, dot) : activeFileName;
			String extension = dot > 0 ? activeFileName.substring(dot) : "";
			// At most 9 digits, so the number always fits in an int.
			Pattern pattern = Pattern.compile(Pattern.quote(baseName + ".") + "(\\d{4}-\\d{2}-\\d{2})\\.(\\d{1,9})"
					+ Pattern.quote(extension));
			return new ArchiveNames(baseName, extension, pattern);
		}

		String of(LocalDate date, int number) {
			return baseName + "." + date + "." + number + extension;
		}
	}
}
