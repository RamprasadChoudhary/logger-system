package com.example.loggersystem;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

/**
 * Renames the finished file to {@code <name>.<date>.<n>.<extension>}, e.g. {@code app.log} to
 * {@code app.2026-12-21.0.log}, then, on a background thread, deletes the archives its
 * {@link RetentionPolicy} no longer keeps and gzips the rest to {@code app.2026-12-21.0.log.gz}.
 *
 * <p><b>Two threads, separate jobs.</b> {@link #rollOver} runs on the writing thread, under the
 * sink's lock, so it only renames: that frees {@code app.log} in a moment. Everything slow runs on
 * one housekeeping thread per strategy. Retention and compression both run there, one after the
 * other, so they can never step on each other: no locks between them. The writing thread only
 * creates new names; the housekeeping thread only works on names that already exist.
 *
 * <p><b>The folder is the source of truth.</b> Every housekeeping run lists the folder and brings it
 * to the state it should be in, whatever happened before: a crash halfway through compressing, a
 * restart, a file that could not be deleted last time. Only names that match this log's archives
 * exactly are ever touched.
 *
 * <p><b>Crash-safe compression:</b> write {@code .gz.tmp}, force it to disk, rename it to
 * {@code .gz}, and only then delete the {@code .log}. Whenever the process dies, the original is
 * intact or the complete {@code .gz} exists, and the next run knows which.
 */
public final class DatedArchiveStrategy implements RolloverStrategy {
	private static final Comparator<Archive> NEWEST_FIRST = Comparator.comparing((Archive archive) -> archive.date)
			.thenComparingInt(archive -> archive.number)
			.reversed();
	private static final int BUFFER_SIZE = 64 * 1024;

	private final ZoneId zone;
	private final RetentionPolicy retention; // null: keep every archive
	private final boolean compress;
	private final InstantSource clock;
	private final Consumer<RuntimeException> errorHandler;
	private final Duration shutdownTimeout;
	private final ExecutorService housekeeper; // null when there is nothing to do in the background

	// Guarded by this.
	private LocalDate lastDate;
	private int lastNumber;

	/** Renames only: keeps every archive, uncompressed, and needs no background thread. */
	public DatedArchiveStrategy(ZoneId zone) {
		this(builder(zone));
	}

	public DatedArchiveStrategy(ZoneId zone, RetentionPolicy retention) {
		this(builder(zone).retention(retention));
	}

	public DatedArchiveStrategy(ZoneId zone, RetentionPolicy retention, InstantSource clock) {
		this(builder(zone).retention(retention).clock(clock));
	}

	private DatedArchiveStrategy(Builder builder) {
		this.zone = builder.zone;
		this.retention = builder.retention;
		this.compress = builder.compress;
		this.clock = builder.clock;
		this.errorHandler = builder.errorHandler != null ? builder.errorHandler : new ThrottledErrorHandler(System.err);
		this.shutdownTimeout = builder.shutdownTimeout;
		this.housekeeper = retention != null || compress ? newHousekeeper() : null;
	}

	public static Builder builder(ZoneId zone) {
		return new Builder(zone);
	}

	/**
	 * At most one thread, started when there is work and gone after a minute without any. A daemon,
	 * so it never keeps the JVM alive on its own: {@link #close()} is what waits for it.
	 */
	private static ExecutorService newHousekeeper() {
		return new ThreadPoolExecutor(0, 1, 1, TimeUnit.MINUTES, new LinkedBlockingQueue<>(), task -> {
			Thread thread = new Thread(task, "log-housekeeper");
			thread.setDaemon(true);
			return thread;
		});
	}

	@Override
	public synchronized void rollOver(ActiveFile finished) throws IOException {
		Path active = finished.path().toAbsolutePath();
		Path directory = active.getParent();
		ArchiveNames names = ArchiveNames.of(active.getFileName().toString());

		LocalDate date = LocalDate.ofInstant(finished.startedAt(), zone);
		int number = nextNumber(directory, names, date);
		Files.move(active, directory.resolve(names.log(date, number))); // no REPLACE_EXISTING: never overwrite
		lastDate = date;
		lastNumber = number;

		if (housekeeper != null) {
			housekeeper.execute(() -> tidyUp(directory, names));
		}
	}

	private int nextNumber(Path directory, ArchiveNames names, LocalDate date) throws IOException {
		int fromDisk = scan(directory, names).stream()
				.filter(archive -> archive.date.equals(date))
				.mapToInt(archive -> archive.number)
				.max()
				.orElse(-1) + 1;
		// A listing that runs while the housekeeper renames .gz.tmp to .gz and deletes the .log can
		// see neither. Remembering the last number handed out means no number is handed out twice.
		int fromMemory = date.equals(lastDate) ? lastNumber + 1 : 0;
		return Math.max(fromDisk, fromMemory);
	}

	/** One housekeeping run, on the housekeeping thread. Failures go to the error handler: there is no caller to throw to. */
	private void tidyUp(Path directory, ArchiveNames names) {
		IOException failures = new IOException(
				"Log housekeeping failed in " + directory + "; it will be tried again after the next rollover");
		try {
			List<Archive> kept = applyRetention(scan(directory, names), failures);
			if (compress) {
				kept.forEach(archive -> finishCompressing(archive, failures));
			}
		} catch (IOException | RuntimeException exception) {
			failures.addSuppressed(exception);
		}
		if (failures.getSuppressed().length > 0) {
			errorHandler.accept(new UncheckedIOException(failures));
		}
	}

	/** Deletes every form of each expired archive (first: no point compressing what is about to go) and returns the rest. */
	private List<Archive> applyRetention(List<Archive> archives, IOException failures) throws IOException {
		if (retention == null) {
			return archives;
		}
		Map<Archive, ArchivedFile> views = new LinkedHashMap<>();
		for (Archive archive : archives) {
			Path current = archive.current();
			if (current != null) {
				views.put(archive, new ArchivedFile(current, archive.date, archive.number, Files.size(current)));
			}
		}
		Set<ArchivedFile> expired = Set.copyOf(
				retention.toDelete(List.copyOf(views.values()), LocalDate.ofInstant(clock.instant(), zone)));

		List<Archive> kept = new ArrayList<>();
		for (Archive archive : archives) {
			if (!expired.contains(views.get(archive))) {
				kept.add(archive);
				continue;
			}
			for (Path file : archive.files()) {
				try {
					Files.deleteIfExists(file);
				} catch (IOException exception) {
					failures.addSuppressed(exception); // keep going: one stuck file must not protect the others
				}
			}
		}
		return kept;
	}

	/** Brings one archive to "only the .gz", whichever step a crash or an earlier failure stopped at. */
	private static void finishCompressing(Archive archive, IOException failures) {
		try {
			if (archive.tmp != null) {
				Files.deleteIfExists(archive.tmp); // left by a crash: incomplete by definition
			}
			if (archive.log == null) {
				return;
			}
			if (archive.gz != null) {
				Files.delete(archive.log); // the .gz is complete: it only gets its name once fully written
				return;
			}
			compress(archive.log);
		} catch (IOException exception) {
			failures.addSuppressed(exception);
		}
	}

	private static void compress(Path log) throws IOException {
		Path tmp = log.resolveSibling(log.getFileName() + ".gz.tmp");
		try (FileOutputStream file = new FileOutputStream(tmp.toFile());
				GZIPOutputStream gzip = new GZIPOutputStream(file, BUFFER_SIZE);
				InputStream in = Files.newInputStream(log)) {
			in.transferTo(gzip);
			gzip.finish();
			file.getFD().sync(); // on the disk itself before it gets its final name (survives a power cut)
		}
		Files.move(tmp, log.resolveSibling(log.getFileName() + ".gz")); // no REPLACE_EXISTING
		Files.delete(log); // only now: the complete copy exists
	}

	/**
	 * Waits up to the shutdown timeout for the housekeeping already queued. Shutdown must not hang
	 * because of logging: after the timeout it reports and returns, and the next run finishes the job.
	 */
	@Override
	public void close() {
		if (housekeeper == null) {
			return;
		}
		housekeeper.shutdown();
		try {
			if (!housekeeper.awaitTermination(shutdownTimeout.toMillis(), MILLISECONDS)) {
				errorHandler.accept(new IllegalStateException("Log housekeeping did not finish within " + shutdownTimeout
						+ "; what is left will be finished after the next rollover"));
			}
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	/** This log's archives in the folder, newest first. Names only, no sizes: a file that disappears mid-listing does no harm. */
	private static List<Archive> scan(Path directory, ArchiveNames names) throws IOException {
		Map<String, Archive> byDateAndNumber = new HashMap<>();
		try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
			for (Path file : files) {
				Matcher matcher = names.pattern().matcher(file.getFileName().toString());
				LocalDate date = matcher.matches() ? parseDate(matcher.group(1)) : null;
				if (date == null) {
					continue;
				}
				int number = Integer.parseInt(matcher.group(2));
				Archive archive = byDateAndNumber.computeIfAbsent(date + "." + number, key -> new Archive(date, number));
				String suffix = matcher.group(3);
				if (suffix == null) {
					archive.log = file;
				} else if (suffix.equals(".gz")) {
					archive.gz = file;
				} else {
					archive.tmp = file;
				}
			}
		}
		List<Archive> archives = new ArrayList<>(byDateAndNumber.values());
		archives.sort(NEWEST_FIRST);
		return archives;
	}

	private static LocalDate parseDate(String text) {
		try {
			return LocalDate.parse(text);
		} catch (DateTimeParseException notARealDate) {
			return null;
		}
	}

	/**
	 * One archive. On disk it is its .log, its .log.gz, or for a moment both; plus a .gz.tmp while
	 * it is being compressed, or after a crash during that.
	 */
	private static final class Archive {
		final LocalDate date;
		final int number;
		Path log;
		Path gz;
		Path tmp;

		Archive(LocalDate date, int number) {
			this.date = date;
			this.number = number;
		}

		/** The complete copy: the .gz once it exists, else the .log. Null if only a .gz.tmp is left. */
		Path current() {
			return gz != null ? gz : log;
		}

		List<Path> files() {
			return Stream.of(log, gz, tmp).filter(Objects::nonNull).toList();
		}
	}

	/** How the archives of one log file are named: {@code app.log} gives {@code app.<date>.<n>.log[.gz[.tmp]]}. */
	private record ArchiveNames(String baseName, String extension, Pattern pattern) {

		static ArchiveNames of(String activeFileName) {
			int dot = activeFileName.lastIndexOf('.');
			String baseName = dot > 0 ? activeFileName.substring(0, dot) : activeFileName;
			String extension = dot > 0 ? activeFileName.substring(dot) : "";
			// At most 9 digits, so the number always fits in an int.
			Pattern pattern = Pattern.compile(Pattern.quote(baseName + ".") + "(\\d{4}-\\d{2}-\\d{2})\\.(\\d{1,9})"
					+ Pattern.quote(extension) + "(\\.gz(?:\\.tmp)?)?");
			return new ArchiveNames(baseName, extension, pattern);
		}

		String log(LocalDate date, int number) {
			return baseName + "." + date + "." + number + extension;
		}
	}

	/** Builder: five optional settings are too many for constructors. */
	public static final class Builder {
		private final ZoneId zone;
		private RetentionPolicy retention;
		private boolean compress;
		private InstantSource clock = InstantSource.system();
		private Consumer<RuntimeException> errorHandler;
		private Duration shutdownTimeout = Duration.ofSeconds(30);

		private Builder(ZoneId zone) {
			this.zone = Objects.requireNonNull(zone, "zone");
		}

		/** Which old archives to delete. Without one, every archive is kept. */
		public Builder retention(RetentionPolicy retention) {
			this.retention = Objects.requireNonNull(retention, "retention");
			return this;
		}

		/** Gzip every archive in the background. */
		public Builder compress() {
			this.compress = true;
			return this;
		}

		/** Only tells retention what "today" is; tests pass a fixed one. */
		public Builder clock(InstantSource clock) {
			this.clock = Objects.requireNonNull(clock, "clock");
			return this;
		}

		/** Receives background failures. Default: a {@link ThrottledErrorHandler} on standard error. */
		public Builder errorHandler(Consumer<RuntimeException> errorHandler) {
			this.errorHandler = Objects.requireNonNull(errorHandler, "errorHandler");
			return this;
		}

		/**
		 * How long {@link #close()} waits for background work. Default 30 seconds, which is also how
		 * long Kubernetes waits after SIGTERM before it kills a container.
		 */
		public Builder shutdownTimeout(Duration shutdownTimeout) {
			this.shutdownTimeout = Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
			return this;
		}

		public DatedArchiveStrategy build() {
			return new DatedArchiveStrategy(this);
		}
	}
}
