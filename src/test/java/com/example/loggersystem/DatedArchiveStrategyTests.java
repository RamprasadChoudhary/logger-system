package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatedArchiveStrategyTests {

	@TempDir
	Path directory;

	private final RolloverStrategy strategy = new DatedArchiveStrategy(ZoneOffset.UTC);

	private ActiveFile activeFile(String name, String content, String startedAt) throws IOException {
		Path file = directory.resolve(name);
		Files.writeString(file, content);
		return new ActiveFile(file, Files.size(file), Instant.parse(startedAt));
	}

	private void existing(String name, String content) throws IOException {
		Files.writeString(directory.resolve(name), content);
	}

	private String read(String name) throws IOException {
		return Files.readString(directory.resolve(name));
	}

	private List<String> fileNames() throws IOException {
		try (Stream<Path> files = Files.list(directory)) {
			return files.map(file -> file.getFileName().toString()).sorted().toList();
		}
	}

	@Test
	void movesTheFileToAnArchiveNamedAfterTheDayItStarted() throws IOException {
		strategy.rollOver(activeFile("app.log", "yesterday\n", "2026-12-21T10:00:00Z"));

		assertEquals(List.of("app.2026-12-21.0.log"), fileNames(), "app.log itself must be gone");
		assertEquals("yesterday\n", read("app.2026-12-21.0.log"));
	}

	/** 20:00 UTC on the 21st is already 01:30 on the 22nd in India. */
	@Test
	void theDateFollowsTheConfiguredZone() throws IOException {
		new DatedArchiveStrategy(ZoneId.of("Asia/Kolkata"))
				.rollOver(activeFile("app.log", "x\n", "2026-12-21T20:00:00Z"));

		assertEquals(List.of("app.2026-12-22.0.log"), fileNames());
	}

	/** With a size trigger a busy day produces several files; each gets the next number. */
	@Test
	void severalArchivesOnTheSameDayGetTheNextNumber() throws IOException {
		for (String content : List.of("first\n", "second\n", "third\n")) {
			strategy.rollOver(activeFile("app.log", content, "2026-12-21T10:00:00Z"));
		}

		assertEquals(List.of("app.2026-12-21.0.log", "app.2026-12-21.1.log", "app.2026-12-21.2.log"), fileNames());
		assertEquals("first\n", read("app.2026-12-21.0.log"));
		assertEquals("third\n", read("app.2026-12-21.2.log"));
	}

	/** The numbers come from the disk, not from memory, so a restarted app continues after the last one. */
	@Test
	void neverOverwritesArchivesLeftByAnEarlierRun() throws IOException {
		existing("app.2026-12-21.0.log", "run 1\n");
		existing("app.2026-12-21.4.log", "run 2\n");

		strategy.rollOver(activeFile("app.log", "run 3\n", "2026-12-21T10:00:00Z"));

		assertEquals("run 1\n", read("app.2026-12-21.0.log"));
		assertEquals("run 2\n", read("app.2026-12-21.4.log"));
		assertEquals("run 3\n", read("app.2026-12-21.5.log"));
	}

	/** As text "9" sorts after "10"; picking 10 again would collide with the existing archive. */
	@Test
	void comparesArchiveNumbersAsNumbersNotAsText() throws IOException {
		existing("app.2026-12-21.9.log", "");
		existing("app.2026-12-21.10.log", "");

		strategy.rollOver(activeFile("app.log", "next\n", "2026-12-21T10:00:00Z"));

		assertEquals("next\n", read("app.2026-12-21.11.log"));
	}

	@Test
	void ignoresFilesThatOnlyLookLikeArchives() throws IOException {
		for (String name : List.of(
				"app.2026-12-21.x.log", // not a number
				"app.2026-12-21.log", // no number at all
				"other.2026-12-21.7.log", // another log's archive
				"app.2026-12-21.7.txt", // another extension
				"app.2026-13-45.0.log", // not a real date
				"app.2026-12-20.3.log")) { // another day
			existing(name, "");
		}

		strategy.rollOver(activeFile("app.log", "x\n", "2026-12-21T10:00:00Z"));

		assertEquals("x\n", read("app.2026-12-21.0.log"));
	}

	@Test
	void aFileWithoutAnExtensionGetsNone() throws IOException {
		strategy.rollOver(activeFile("app", "x\n", "2026-12-21T10:00:00Z"));

		assertEquals(List.of("app.2026-12-21.0"), fileNames());
	}

	/** Old archives are removed right after each rollover. The clock is fixed on 22 December. */
	@Nested
	class Retention {
		private static final InstantSource DECEMBER_22 = InstantSource.fixed(Instant.parse("2026-12-22T10:00:00Z"));

		private RolloverStrategy keeping(RetentionPolicy retention) {
			return new DatedArchiveStrategy(ZoneOffset.UTC, retention, DECEMBER_22);
		}

		@Test
		void deletesArchivesOlderThanTheRetentionAfterRollingOver() throws IOException {
			existing("app.2026-12-10.0.log", "old");
			existing("app.2026-12-14.3.log", "old");
			existing("app.2026-12-15.0.log", "kept");

			keeping(RetentionPolicy.maxAge(7)).rollOver(activeFile("app.log", "new\n", "2026-12-21T10:00:00Z"));

			assertEquals(List.of("app.2026-12-15.0.log", "app.2026-12-21.0.log"), fileNames());
		}

		/** Newest first means: later day first, and within a day the higher number first, compared as numbers. */
		@Test
		void thePolicySeesTheArchivesNewestFirst() throws IOException {
			existing("app.2026-12-20.0.log", "");
			existing("app.2026-12-21.9.log", "");
			existing("app.2026-12-21.10.log", "");

			keeping(RetentionPolicy.maxFiles(2)).rollOver(activeFile("app.log", "new\n", "2026-12-21T10:00:00Z"));

			assertEquals(List.of("app.2026-12-21.10.log", "app.2026-12-21.11.log"), fileNames());
		}

		/** The folder may hold anything: only names that match this log's archives exactly are ever deleted. */
		@Test
		void neverDeletesFilesThatAreNotItsArchives() throws IOException {
			List<String> strangers = List.of("app.log.bak", "notes.txt", "other.2026-12-01.0.log", "myapp.2026-12-01.0.log",
					"app.2026-12-01.0.txt", "app.2026-12-01.log", "app.2026-13-45.0.log");
			for (String name : strangers) {
				existing(name, "");
			}
			RetentionPolicy deleteEveryArchive = (archives, today) -> archives;

			keeping(deleteEveryArchive).rollOver(activeFile("app.log", "x\n", "2026-12-21T10:00:00Z"));

			assertEquals(strangers.stream().sorted().toList(), fileNames(), "only the new archive was deleted");
		}

		/**
		 * One stuck file must not protect every archive behind it, or the disk fills up. A non-empty
		 * directory with an archive's name is the simplest portable way to make one delete fail.
		 */
		@Test
		void anArchiveThatCannotBeDeletedDoesNotStopTheOthers() throws IOException {
			existing("app.2026-12-01.0.log", "old");
			Files.createDirectories(directory.resolve("app.2026-12-02.0.log").resolve("stuck"));
			existing("app.2026-12-03.0.log", "old");

			IOException failure = assertThrows(IOException.class, () -> keeping(RetentionPolicy.maxAge(7))
					.rollOver(activeFile("app.log", "new\n", "2026-12-21T10:00:00Z")));

			assertEquals(1, failure.getSuppressed().length, "one cause per archive that could not be deleted");
			assertEquals(List.of("app.2026-12-02.0.log", "app.2026-12-21.0.log"), fileNames());
		}
	}
}
