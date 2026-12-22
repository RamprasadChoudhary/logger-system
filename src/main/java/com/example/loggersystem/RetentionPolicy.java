package com.example.loggersystem;

import java.time.LocalDate;
import java.util.List;

/**
 * Strategy that decides which old archives to delete. Like {@link TriggeringPolicy}, a pure function:
 * this log's archives and today's date in, the archives to delete out. {@link DatedArchiveStrategy}
 * finds the archives on disk and does the deleting.
 *
 * <p>Usually two rules together: {@link #maxAge} keeps enough history for an investigation, and
 * {@link #totalSizeCap} protects the disk when an error loop writes gigabytes in one day.
 * (Logback calls them maxHistory and totalSizeCap.)
 */
@FunctionalInterface
public interface RetentionPolicy {

	/**
	 * @param archives this log's archives, newest first
	 * @param today    today's date, in the zone of the archive names
	 * @return the archives to delete
	 */
	List<ArchivedFile> toDelete(List<ArchivedFile> archives, LocalDate today);

	static RetentionPolicy keepAll() {
		return (archives, today) -> List.of();
	}

	/** Keeps the archives of the last {@code days} days; with 7 on the 22nd, the 15th is the oldest kept. */
	static RetentionPolicy maxAge(int days) {
		requireNotNegative(days, "days");
		return (archives, today) -> archives.stream()
				.filter(archive -> archive.date().isBefore(today.minusDays(days)))
				.toList();
	}

	/** Keeps the newest {@code count} archives. Bounds the disk only when every file has a size limit. */
	static RetentionPolicy maxFiles(int count) {
		requireNotNegative(count, "count");
		return (archives, today) -> archives.stream().skip(count).toList();
	}

	/**
	 * Keeps the newest archives while together they fit into {@code maxBytes}. Once one does not fit,
	 * it and every older one go, even a small one that would still fit: history without holes.
	 * The current file is not counted.
	 */
	static RetentionPolicy totalSizeCap(long maxBytes) {
		requireNotNegative(maxBytes, "maxBytes");
		return (archives, today) -> {
			long total = 0;
			int kept = 0;
			for (ArchivedFile archive : archives) {
				total += archive.size();
				if (total > maxBytes) {
					break;
				}
				kept++;
			}
			return List.copyOf(archives.subList(kept, archives.size()));
		};
	}

	/** Composite: an archive is kept only if every policy keeps it. */
	static RetentionPolicy allOf(RetentionPolicy... policies) {
		List<RetentionPolicy> all = List.of(policies);
		if (all.isEmpty()) {
			throw new IllegalArgumentException("allOf needs at least one policy");
		}
		return (archives, today) -> all.stream()
				.flatMap(policy -> policy.toDelete(archives, today).stream())
				.distinct()
				.toList();
	}

	private static void requireNotNegative(long value, String name) {
		if (value < 0) {
			throw new IllegalArgumentException(name + " must not be negative: " + value);
		}
	}
}
