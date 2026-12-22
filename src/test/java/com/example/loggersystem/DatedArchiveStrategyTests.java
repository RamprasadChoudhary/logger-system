package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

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

	private void existingGzip(String name, String content) throws IOException {
		try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(directory.resolve(name)))) {
			out.write(content.getBytes(UTF_8));
		}
	}

	private String gunzip(String name) throws IOException {
		try (var in = new GZIPInputStream(Files.newInputStream(directory.resolve(name)))) {
			return new String(in.readAllBytes(), UTF_8);
		}
	}

	/** For housekeeping that must be held up: waits, and gives up quietly if the test is already over. */
	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await(10, SECONDS);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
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

	/** A compressed archive, or one being compressed, still holds its number. */
	@Test
	void compressedArchivesKeepTheirNumbers() throws IOException {
		existing("app.2026-12-21.0.log.gz", "");
		existing("app.2026-12-21.1.log.gz.tmp", "");

		strategy.rollOver(activeFile("app.log", "next\n", "2026-12-21T10:00:00Z"));

		assertEquals("next\n", read("app.2026-12-21.2.log"));
	}

	/**
	 * A folder listing that runs while the housekeeping thread renames .gz.tmp to .gz and deletes the
	 * .log can see neither. The strategy also remembers the last number it handed out, so it never
	 * hands one out twice.
	 */
	@Test
	void neverHandsOutTheSameNumberTwice() throws IOException {
		strategy.rollOver(activeFile("app.log", "first\n", "2026-12-21T10:00:00Z"));
		Files.delete(directory.resolve("app.2026-12-21.0.log")); // what such a listing would miss

		strategy.rollOver(activeFile("app.log", "second\n", "2026-12-21T10:00:00Z"));

		assertEquals(List.of("app.2026-12-21.1.log"), fileNames());
	}

	@Test
	void aFileWithoutAnExtensionGetsNone() throws IOException {
		strategy.rollOver(activeFile("app", "x\n", "2026-12-21T10:00:00Z"));

		assertEquals(List.of("app.2026-12-21.0"), fileNames());
	}

	/**
	 * Retention runs on the housekeeping thread, after the rename. Closing the strategy waits for it,
	 * so every test rolls over inside try-with-resources and looks at the folder afterwards.
	 * The clock is fixed on 22 December.
	 */
	@Nested
	class Retention {
		private static final InstantSource DECEMBER_22 = InstantSource.fixed(Instant.parse("2026-12-22T10:00:00Z"));

		private final List<RuntimeException> failures = new CopyOnWriteArrayList<>();

		private DatedArchiveStrategy keeping(RetentionPolicy retention) {
			return DatedArchiveStrategy.builder(ZoneOffset.UTC)
					.retention(retention)
					.clock(DECEMBER_22)
					.errorHandler(failures::add)
					.build();
		}

		private void rollOverAndWait(RetentionPolicy retention, String content) throws IOException {
			try (var strategy = keeping(retention)) {
				strategy.rollOver(activeFile("app.log", content, "2026-12-21T10:00:00Z"));
			}
		}

		@Test
		void deletesArchivesOlderThanTheRetentionAfterRollingOver() throws IOException {
			existing("app.2026-12-10.0.log", "old");
			existing("app.2026-12-14.3.log", "old");
			existing("app.2026-12-15.0.log", "kept");

			rollOverAndWait(RetentionPolicy.maxAge(7), "new\n");

			assertEquals(List.of("app.2026-12-15.0.log", "app.2026-12-21.0.log"), fileNames());
			assertEquals(List.of(), failures);
		}

		/** Newest first means: later day first, and within a day the higher number first, compared as numbers. */
		@Test
		void thePolicySeesTheArchivesNewestFirst() throws IOException {
			existing("app.2026-12-20.0.log", "");
			existing("app.2026-12-21.9.log", "");
			existing("app.2026-12-21.10.log", "");

			rollOverAndWait(RetentionPolicy.maxFiles(2), "new\n");

			assertEquals(List.of("app.2026-12-21.10.log", "app.2026-12-21.11.log"), fileNames());
		}

		/** The folder may hold anything: only names that match this log's archives exactly are ever deleted. */
		@Test
		void neverDeletesFilesThatAreNotItsArchives() throws IOException {
			List<String> strangers = List.of("app.log.bak", "notes.txt", "other.2026-12-01.0.log", "myapp.2026-12-01.0.log",
					"app.2026-12-01.0.txt", "app.2026-12-01.log", "app.2026-13-45.0.log", "app.2026-12-01.0.log.gz.bak");
			for (String name : strangers) {
				existing(name, "");
			}
			RetentionPolicy deleteEveryArchive = (archives, today) -> archives;

			rollOverAndWait(deleteEveryArchive, "x\n");

			assertEquals(strangers.stream().sorted().toList(), fileNames(), "only the new archive was deleted");
		}

		/** An expired archive goes completely: its .log, its .gz, and a .gz.tmp left by a crash. */
		@Test
		void deletesEveryFormOfAnExpiredArchive() throws IOException {
			existing("app.2026-12-01.0.log.gz", "old");
			existing("app.2026-12-01.1.log", "old");
			existing("app.2026-12-01.1.log.gz.tmp", "old");

			rollOverAndWait(RetentionPolicy.maxAge(7), "new\n");

			assertEquals(List.of("app.2026-12-21.0.log"), fileNames());
		}

		/**
		 * One stuck file must not protect every archive behind it, or the disk fills up. A non-empty
		 * directory with an archive's name is the simplest portable way to make one delete fail.
		 * The failure goes to the error handler: there is no caller on the housekeeping thread.
		 */
		@Test
		void anArchiveThatCannotBeDeletedDoesNotStopTheOthers() throws IOException {
			existing("app.2026-12-01.0.log", "old");
			Files.createDirectories(directory.resolve("app.2026-12-02.0.log").resolve("stuck"));
			existing("app.2026-12-03.0.log", "old");

			rollOverAndWait(RetentionPolicy.maxAge(7), "new\n");

			assertEquals(List.of("app.2026-12-02.0.log", "app.2026-12-21.0.log"), fileNames());
			assertEquals(1, failures.size(), () -> "one report per housekeeping run: " + failures);
			assertEquals(1, failures.get(0).getCause().getSuppressed().length, "one cause per file that could not be deleted");
		}
	}

	@Nested
	class Compression {
		private final List<RuntimeException> failures = new CopyOnWriteArrayList<>();

		private DatedArchiveStrategy.Builder compressing() {
			return DatedArchiveStrategy.builder(ZoneOffset.UTC).compress().errorHandler(failures::add);
		}

		@Test
		void compressesTheArchiveAndRemovesTheOriginal() throws IOException {
			String content = "a log line that repeats\n".repeat(1_000);

			try (var strategy = compressing().build()) {
				strategy.rollOver(activeFile("app.log", content, "2026-12-21T10:00:00Z"));
			}

			assertEquals(List.of("app.2026-12-21.0.log.gz"), fileNames());
			assertEquals(content, gunzip("app.2026-12-21.0.log.gz"));
			assertTrue(Files.size(directory.resolve("app.2026-12-21.0.log.gz")) < content.length() / 10,
					"repetitive log text should shrink a lot");
			assertEquals(List.of(), failures);
		}

		/** rollOver runs under the sink's lock: it only renames, and leaves the slow work to the housekeeping thread. */
		@Test
		void rollOverDoesNotWaitForHousekeeping() throws Exception {
			var started = new CountDownLatch(1);
			var release = new CountDownLatch(1);
			var housekeepingThread = new AtomicReference<String>();
			RetentionPolicy slow = (archives, today) -> {
				housekeepingThread.set(Thread.currentThread().getName());
				started.countDown();
				awaitQuietly(release);
				return List.of();
			};

			try (var strategy = compressing().retention(slow).build()) {
				assertTimeoutPreemptively(Duration.ofSeconds(5),
						() -> strategy.rollOver(activeFile("app.log", "x\n", "2026-12-21T10:00:00Z")));
				assertTrue(started.await(5, SECONDS), "housekeeping never started");
				assertEquals(List.of("app.2026-12-21.0.log"), fileNames(), "renamed at once, not compressed yet");
				release.countDown();
			}

			assertTrue(housekeepingThread.get().startsWith("log-housekeeper"), housekeepingThread.get());
			assertEquals(List.of("app.2026-12-21.0.log.gz"), fileNames(), "close() waited for the compression");
		}

		/** Shutdown must not hang: close() waits up to its timeout, reports, and returns. */
		@Test
		void closeWaitsForHousekeepingButNotForever() throws IOException {
			var release = new CountDownLatch(1);
			RetentionPolicy stuck = (archives, today) -> {
				awaitQuietly(release);
				return List.of();
			};
			// No compression here, so nothing touches the folder once the test lets the housekeeper go.
			var strategy = DatedArchiveStrategy.builder(ZoneOffset.UTC)
					.retention(stuck)
					.shutdownTimeout(Duration.ofMillis(100))
					.errorHandler(failures::add)
					.build();
			try {
				strategy.rollOver(activeFile("app.log", "x\n", "2026-12-21T10:00:00Z"));

				assertTimeoutPreemptively(Duration.ofSeconds(5), strategy::close);
				assertEquals(1, failures.size());
				assertTrue(failures.get(0).getMessage().contains("did not finish"), failures.get(0).getMessage());
			} finally {
				release.countDown();
				strategy.close();
			}
		}

		/** A crash can stop the compression at any point. The next run finishes the job, and nothing is lost. */
		@Test
		void finishesWhatACrashLeftBehind() throws IOException {
			// Crashed while compressing: the .log is intact, the .gz.tmp is incomplete.
			existing("app.2026-12-20.0.log", "first\n");
			existing("app.2026-12-20.0.log.gz.tmp", "half a gzip");
			// Crashed after the .gz got its final name, before the .log was deleted: the .gz is complete.
			existing("app.2026-12-20.1.log", "second\n");
			existingGzip("app.2026-12-20.1.log.gz", "second\n");

			try (var strategy = compressing().build()) {
				strategy.rollOver(activeFile("app.log", "third\n", "2026-12-21T10:00:00Z"));
			}

			assertEquals(List.of("app.2026-12-20.0.log.gz", "app.2026-12-20.1.log.gz", "app.2026-12-21.0.log.gz"), fileNames());
			assertEquals("first\n", gunzip("app.2026-12-20.0.log.gz"));
			assertEquals("second\n", gunzip("app.2026-12-20.1.log.gz"));
			assertEquals("third\n", gunzip("app.2026-12-21.0.log.gz"));
			assertEquals(List.of(), failures);
		}
	}
}
