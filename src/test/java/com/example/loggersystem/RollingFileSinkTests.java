package com.example.loggersystem;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RollingFileSinkTests {

	/** Prints only the message, so the size of every line in bytes is easy to count. */
	private static final LogLayout MESSAGE_ONLY = LogEvent::message;
	private static final String NEWLINE = System.lineSeparator();
	/** Room for exactly two lines of four characters, whatever the platform's line separator. */
	private static final long TWO_LINES = 2 * ("aaaa" + NEWLINE).length();
	private static final String DAY = "2026-12-21";
	private static final String FIRST_ARCHIVE = "app." + DAY + ".0.log";

	@TempDir
	Path directory;

	private Path file;

	@BeforeEach
	void setUp() {
		file = directory.resolve("app.log");
	}

	private static LogEvent event(String message) {
		return event(message, DAY + "T10:00:00Z");
	}

	private static LogEvent event(String message, String timestamp) {
		return new LogEvent.Builder()
				.timestamp(Instant.parse(timestamp))
				.level(LogLevel.INFO)
				.loggerName("test")
				.message(message)
				.build();
	}

	private RollingFileSink sink(TriggeringPolicy trigger) {
		return new RollingFileSink(file, MESSAGE_ONLY, trigger, new DatedArchiveStrategy(ZoneOffset.UTC));
	}

	private List<String> lines(String name) throws IOException {
		return Files.readAllLines(directory.resolve(name));
	}

	private List<String> fileNames() throws IOException {
		try (Stream<Path> files = Files.list(directory)) {
			return files.map(path -> path.getFileName().toString()).sorted().toList();
		}
	}

	@Test
	void startsANewFileBeforeAnEventWouldPassTheSizeLimit() throws IOException {
		try (var sink = sink(TriggeringPolicy.size(TWO_LINES))) {
			sink.write(event("aaaa"));
			sink.write(event("bbbb"));
			sink.write(event("cccc"));
		}

		assertEquals(List.of(FIRST_ARCHIVE, "app.log"), fileNames());
		assertEquals(List.of("aaaa", "bbbb"), lines(FIRST_ARCHIVE));
		assertEquals(List.of("cccc"), lines("app.log"), "app.log is always the current file");
	}

	@Test
	void startsANewFileOnTheFirstEventOfANewDay() throws IOException {
		try (var sink = sink(TriggeringPolicy.daily(ZoneOffset.UTC))) {
			sink.write(event("morning", "2026-12-21T09:00:00Z"));
			sink.write(event("just before midnight", "2026-12-21T23:59:59Z"));
			sink.write(event("just after midnight", "2026-12-22T00:00:01Z"));
		}

		assertEquals(List.of("morning", "just before midnight"), lines(FIRST_ARCHIVE));
		assertEquals(List.of("just after midnight"), lines("app.log"));
	}

	/** After a restart the sink appends to app.log, and what is already in it counts toward the limit. */
	@Test
	void keepsCountingAFileLeftByAnEarlierRun() throws IOException {
		Files.writeString(file, "aaaa" + NEWLINE);
		Files.setLastModifiedTime(file, FileTime.from(Instant.parse(DAY + "T09:00:00Z")));

		try (var sink = sink(TriggeringPolicy.size(TWO_LINES))) {
			sink.write(event("bbbb"));
			sink.write(event("cccc"));
		}

		assertEquals(List.of("aaaa", "bbbb"), lines(FIRST_ARCHIVE));
		assertEquals(List.of("cccc"), lines("app.log"));
	}

	/** The app was stopped yesterday evening; the first event today must not land in yesterday's file. */
	@Test
	void aFileLeftFromYesterdayIsRolledOnTheFirstEventToday() throws IOException {
		Files.writeString(file, "from yesterday" + NEWLINE);
		Files.setLastModifiedTime(file, FileTime.from(Instant.parse("2026-12-21T18:00:00Z")));

		try (var sink = sink(TriggeringPolicy.daily(ZoneOffset.UTC))) {
			sink.write(event("today", "2026-12-22T08:00:00Z"));
		}

		assertEquals(List.of("from yesterday"), lines(FIRST_ARCHIVE));
		assertEquals(List.of("today"), lines("app.log"));
	}

	/** Rolling an empty file would only produce an empty archive. A huge event gets a file of its own. */
	@Test
	void neverRollsAnEmptyFileEvenForAnEventBiggerThanTheLimit() throws IOException {
		try (var sink = sink(TriggeringPolicy.size(10))) {
			sink.write(event("this line alone is longer than ten bytes"));
			sink.write(event("next"));
		}

		assertEquals(List.of(FIRST_ARCHIVE, "app.log"), fileNames());
		assertEquals(List.of("this line alone is longer than ten bytes"), lines(FIRST_ARCHIVE));
		assertEquals(List.of("next"), lines("app.log"));
	}

	/** Housekeeping must never cost an event: the line is written, THEN the failure is reported. */
	@Test
	void aFailedRolloverKeepsWritingToTheCurrentFileAndRetriesOnTheNextEvent() throws IOException {
		var archive = new DatedArchiveStrategy(ZoneOffset.UTC);
		var diskFull = new AtomicBoolean(true);
		RolloverStrategy flaky = finished -> {
			if (diskFull.get()) {
				throw new IOException("No space left on device");
			}
			archive.rollOver(finished);
		};

		try (var sink = new RollingFileSink(file, MESSAGE_ONLY, TriggeringPolicy.size(TWO_LINES), flaky)) {
			sink.write(event("aaaa"));
			sink.write(event("bbbb"));

			var failure = assertThrows(UncheckedIOException.class, () -> sink.write(event("cccc")));
			assertEquals("No space left on device", failure.getCause().getMessage());
			assertEquals(List.of("aaaa", "bbbb", "cccc"), lines("app.log"), "the event must not be lost");

			diskFull.set(false);
			sink.write(event("dddd"));
		}

		assertEquals(List.of("aaaa", "bbbb", "cccc"), lines(FIRST_ARCHIVE));
		assertEquals(List.of("dddd"), lines("app.log"));
	}

	/**
	 * Retention can fail AFTER the file was renamed. The sink must notice that app.log is gone and
	 * start counting a fresh file, instead of thinking it is still writing the old one.
	 */
	@Test
	void aFailureAfterTheRenameStillStartsAFreshFile() throws IOException {
		var archive = new DatedArchiveStrategy(ZoneOffset.UTC);
		RolloverStrategy renamesThenFails = finished -> {
			archive.rollOver(finished);
			throw new IOException("Cannot delete old log archives");
		};

		try (var sink = new RollingFileSink(file, MESSAGE_ONLY, TriggeringPolicy.size(TWO_LINES), renamesThenFails)) {
			sink.write(event("aaaa"));
			sink.write(event("bbbb"));
			assertThrows(UncheckedIOException.class, () -> sink.write(event("cccc")));
			assertDoesNotThrow(() -> sink.write(event("dddd")), "cccc + dddd fit into the fresh file");
		}

		assertEquals(List.of("aaaa", "bbbb"), lines(FIRST_ARCHIVE));
		assertEquals(List.of("cccc", "dddd"), lines("app.log"));
	}

	/**
	 * 8 threads write while the file rolls over again and again. Reading the files in the order they
	 * were written must give every line exactly once, whole, and in each thread's own order: no line
	 * lost during a rename, none written into a file that was already archived.
	 */
	@Test
	void manyThreadsWritingDuringRolloversLoseAndTearNoLines() throws Exception {
		int threads = 8;
		int eventsPerThread = 250;
		long limit = 1_000;
		var start = new CountDownLatch(1);

		try (var sink = sink(TriggeringPolicy.size(limit)); var pool = Executors.newFixedThreadPool(threads)) {
			List<Future<?>> writers = new ArrayList<>();
			for (int thread = 0; thread < threads; thread++) {
				String name = "t" + thread;
				writers.add(pool.submit(() -> {
					start.await();
					for (int index = 0; index < eventsPerThread; index++) {
						sink.write(event(name + "-" + index));
					}
					return null;
				}));
			}
			start.countDown();
			for (Future<?> writer : writers) {
				writer.get(30, SECONDS);
			}
		}

		List<String> allLines = new ArrayList<>();
		for (Path written : filesInTheOrderTheyWereWritten()) {
			assertTrue(Files.size(written) <= limit, () -> written + " is larger than the limit");
			allLines.addAll(Files.readAllLines(written));
		}
		assertEquals(threads * eventsPerThread, allLines.size());

		Pattern linePattern = Pattern.compile("(t\\d)-(\\d+)");
		Map<String, Integer> lastIndexPerThread = new HashMap<>();
		for (String line : allLines) {
			Matcher matcher = linePattern.matcher(line);
			assertTrue(matcher.matches(), () -> "torn line: " + line);
			int expected = lastIndexPerThread.getOrDefault(matcher.group(1), -1) + 1;
			assertEquals(expected, Integer.parseInt(matcher.group(2)), () -> "missing or out of order: " + line);
			lastIndexPerThread.put(matcher.group(1), expected);
		}
	}

	private List<Path> filesInTheOrderTheyWereWritten() throws IOException {
		Pattern archive = Pattern.compile("app\\." + DAY + "\\.(\\d+)\\.log");
		List<Path> archives;
		try (Stream<Path> files = Files.list(directory)) {
			archives = files.filter(path -> archive.matcher(path.getFileName().toString()).matches())
					.sorted(Comparator.comparingInt(path -> {
						Matcher matcher = archive.matcher(path.getFileName().toString());
						matcher.matches();
						return Integer.parseInt(matcher.group(1));
					}))
					.toList();
		}
		assertTrue(archives.size() > 5, () -> "expected many rollovers, got " + archives.size());
		assertEquals(archives.size() + 1, fileNames().size(), "only archives and app.log expected");

		List<Path> inOrder = new ArrayList<>(archives);
		inOrder.add(file);
		return inOrder;
	}

	/** The sink owns its strategy, like a decorator owns what it wraps, so closing the sink closes it. */
	@Test
	void closingTheSinkClosesItsStrategy() {
		var closed = new AtomicBoolean();
		RolloverStrategy strategy = new RolloverStrategy() {
			@Override
			public void rollOver(ActiveFile finished) {
			}

			@Override
			public void close() {
				closed.set(true);
			}
		};

		new RollingFileSink(file, MESSAGE_ONLY, TriggeringPolicy.size(TWO_LINES), strategy).close();

		assertTrue(closed.get());
	}

	@Test
	void rollsOverAndCompressesEndToEnd() throws IOException {
		var archives = DatedArchiveStrategy.builder(ZoneOffset.UTC).compress().build();

		try (var sink = new RollingFileSink(file, MESSAGE_ONLY, TriggeringPolicy.daily(ZoneOffset.UTC), archives)) {
			sink.write(event("monday", "2026-12-21T10:00:00Z"));
			sink.write(event("tuesday", "2026-12-22T10:00:00Z"));
		}

		assertEquals(List.of(FIRST_ARCHIVE + ".gz", "app.log"), fileNames(), "closing the sink waited for the compression");
		try (var in = new GZIPInputStream(Files.newInputStream(directory.resolve(FIRST_ARCHIVE + ".gz")))) {
			assertEquals("monday" + NEWLINE, new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
		assertEquals(List.of("tuesday"), lines("app.log"));
	}

	@Test
	void writingAfterCloseFails() {
		var sink = sink(TriggeringPolicy.size(TWO_LINES));
		sink.close();

		assertThrows(IllegalStateException.class, () -> sink.write(event("too late")));
	}

	@Test
	void closingTwiceIsHarmless() {
		var sink = sink(TriggeringPolicy.size(TWO_LINES));
		sink.close();

		assertDoesNotThrow(sink::close);
	}
}
