package com.example.loggersystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Renames the finished file to {@code <name>.<date>.<n>.<extension>}, e.g. {@code app.log} to
 * {@code app.2026-12-21.0.log}. The date is the day the file started, in the given zone; n counts the
 * archives of that day, since a size trigger can roll several times a day.
 *
 * <p>n comes from the archives already on disk, not from a counter in memory, so a restarted app
 * continues after the last archive instead of overwriting it. The move itself also refuses to
 * replace an existing file, as a last line of defence.
 */
public final class DatedArchiveStrategy implements RolloverStrategy {
	/** At most 9 digits, so the number always fits in an int. */
	private static final Pattern NUMBER = Pattern.compile("\\d{1,9}");

	private final ZoneId zone;

	public DatedArchiveStrategy(ZoneId zone) {
		this.zone = Objects.requireNonNull(zone, "zone");
	}

	@Override
	public void rollOver(ActiveFile finished) throws IOException {
		Path active = finished.path().toAbsolutePath();
		String name = active.getFileName().toString();
		int dot = name.lastIndexOf('.');
		String baseName = dot > 0 ? name.substring(0, dot) : name;
		String extension = dot > 0 ? name.substring(dot) : "";
		String prefix = baseName + "." + LocalDate.ofInstant(finished.startedAt(), zone) + ".";

		Path directory = active.getParent();
		int number = nextNumber(directory, prefix, extension);
		Files.move(active, directory.resolve(prefix + number + extension)); // no REPLACE_EXISTING: never overwrite
	}

	private static int nextNumber(Path directory, String prefix, String extension) throws IOException {
		try (Stream<Path> files = Files.list(directory)) {
			return files.map(file -> file.getFileName().toString())
					.filter(name -> name.length() > prefix.length() + extension.length())
					.filter(name -> name.startsWith(prefix) && name.endsWith(extension))
					.map(name -> name.substring(prefix.length(), name.length() - extension.length()))
					.filter(NUMBER.asMatchPredicate())
					.mapToInt(Integer::parseInt)
					.max()
					.orElse(-1) + 1;
		}
	}
}
