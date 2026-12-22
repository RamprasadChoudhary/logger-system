package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Like triggering policies, retention policies are pure functions: this log's archives (newest
 * first) and today's date in, the archives to delete out. No files are needed to test them.
 */
class RetentionPolicyTests {

	private static final LocalDate TODAY = LocalDate.parse("2026-12-22");

	private static ArchivedFile archive(String date, int number, long size) {
		return new ArchivedFile(Path.of("app." + date + "." + number + ".log"), LocalDate.parse(date), number, size);
	}

	private static ArchivedFile archive(String date) {
		return archive(date, 0, 10);
	}

	@Test
	void keepAllDeletesNothing() {
		assertEquals(List.of(), RetentionPolicy.keepAll().toDelete(List.of(archive("2020-01-01")), TODAY));
	}

	@Test
	void rejectsNegativeLimits() {
		assertThrows(IllegalArgumentException.class, () -> RetentionPolicy.maxAge(-1));
		assertThrows(IllegalArgumentException.class, () -> RetentionPolicy.maxFiles(-1));
		assertThrows(IllegalArgumentException.class, () -> RetentionPolicy.totalSizeCap(-1));
	}

	@Nested
	class MaxAge {

		@Test
		void keepsTheLastNDaysAndDeletesTheRest() {
			var dec21 = archive("2026-12-21");
			var dec15 = archive("2026-12-15");
			var dec14 = archive("2026-12-14");
			var dec01 = archive("2026-12-01");

			assertEquals(List.of(dec14, dec01),
					RetentionPolicy.maxAge(7).toDelete(List.of(dec21, dec15, dec14, dec01), TODAY),
					"7 days before the 22nd is the 15th: the 15th stays, the 14th goes");
		}

		@Test
		void zeroDaysKeepsOnlyTodaysArchives() {
			var today = archive("2026-12-22");
			var yesterday = archive("2026-12-21");

			assertEquals(List.of(yesterday), RetentionPolicy.maxAge(0).toDelete(List.of(today, yesterday), TODAY));
		}
	}

	@Nested
	class MaxFiles {

		@Test
		void keepsTheNewestNArchives() {
			var newest = archive("2026-12-21", 1, 10);
			var second = archive("2026-12-21", 0, 10);
			var third = archive("2026-12-20");
			var oldest = archive("2026-12-19");

			assertEquals(List.of(third, oldest),
					RetentionPolicy.maxFiles(2).toDelete(List.of(newest, second, third, oldest), TODAY));
		}
	}

	@Nested
	class TotalSizeCap {

		@Test
		void keepsTheNewestArchivesThatFitAndNeverLeavesAGap() {
			var newest = archive("2026-12-21", 1, 40);
			var second = archive("2026-12-21", 0, 40);
			var third = archive("2026-12-20", 0, 30);
			var oldest = archive("2026-12-19", 0, 10);

			// 40 + 40 = 80 fits into 100, the third would make 110. The oldest alone would still fit,
			// but keeping it would leave a hole in the history, so it goes too.
			assertEquals(List.of(third, oldest),
					RetentionPolicy.totalSizeCap(100).toDelete(List.of(newest, second, third, oldest), TODAY));
		}

		@Test
		void archivesThatAddUpToExactlyTheCapAreKept() {
			assertEquals(List.of(), RetentionPolicy.totalSizeCap(100)
					.toDelete(List.of(archive("2026-12-21", 0, 60), archive("2026-12-20", 0, 40)), TODAY));
		}
	}

	/** Composite: an archive is kept only if every policy keeps it. */
	@Nested
	class AllOf {

		@Test
		void deletesWhatAnyPolicyWouldDelete() {
			var small = archive("2026-12-21", 1, 20);
			var big = archive("2026-12-21", 0, 40);
			var old = archive("2026-12-01", 0, 1);

			// maxAge removes the old one; the size cap removes the big one and, behind it, the old one again.
			List<ArchivedFile> deleted = RetentionPolicy.allOf(RetentionPolicy.maxAge(7), RetentionPolicy.totalSizeCap(50))
					.toDelete(List.of(small, big, old), TODAY);

			assertEquals(Set.of(big, old), Set.copyOf(deleted));
			assertEquals(2, deleted.size(), "each archive is listed once");
		}

		@Test
		void needsAtLeastOnePolicy() {
			assertThrows(IllegalArgumentException.class, RetentionPolicy::allOf);
		}
	}
}
