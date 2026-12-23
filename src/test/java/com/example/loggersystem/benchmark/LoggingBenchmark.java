package com.example.loggersystem.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

import com.example.loggersystem.AsyncSink;
import com.example.loggersystem.FileLogSink;
import com.example.loggersystem.JsonLayout;
import com.example.loggersystem.LogEvent;
import com.example.loggersystem.LogLevel;
import com.example.loggersystem.LogSink;
import com.example.loggersystem.Logger;
import com.example.loggersystem.LoggerManager;
import com.example.loggersystem.MaskingRules;
import com.example.loggersystem.MaskingSink;
import com.example.loggersystem.OverflowPolicy;
import com.example.loggersystem.TextLayout;

/**
 * What logging costs, for NFR-1 (latency) and NFR-2 (throughput). Uses only the public API, like an app.
 *
 * <p>Run all of them (about 3 minutes), or some, with JMH's own options:
 * <pre>
 * ./mvnw -q -Pbenchmark test-compile exec:exec
 * ./mvnw -q -Pbenchmark test-compile exec:exec -Djmh.args="disabledLevel -prof gc"
 * </pre>
 *
 * <p>Why JMH and not a loop around {@code System.nanoTime()}: the JIT compiles code while it runs, so
 * the first iterations measure the interpreter (JMH warms up first); it deletes work whose result is
 * never used (so every benchmark returns its result, or its sink keeps the event); it folds
 * constants (so inputs are fields, not literals); and one benchmark's JIT decisions leak into the
 * next one (so each runs in fresh JVMs, twice, and JMH reports the error margin).
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class LoggingBenchmark {

	/** Keeps the last event: an event nobody uses could be skipped by the JIT, and the result would lie. */
	static final class LastEvent implements LogSink {
		LogEvent last;

		@Override
		public void write(LogEvent event) {
			last = event;
		}
	}

	/** The caller's own work, with a sink that costs nothing. Level INFO. */
	@State(Scope.Benchmark)
	public static class SyncLogger {
		final LastEvent sink = new LastEvent();
		LoggerManager manager;
		Logger logger;
		// Fields, not literals, so the JIT cannot treat them as constants. Not a small number either:
		// Long caches -128..127, and a real order id has to be boxed.
		long orderId = 1_000_042;
		String customer = "customer-1001";

		@Setup
		public void open() {
			manager = new LoggerManager(LogLevel.INFO, List.of(sink));
			logger = manager.getLogger("com.example.Orders");
		}

		@TearDown
		public void close() {
			manager.close();
		}
	}

	/** NFR-1: a disabled level must cost almost nothing, arguments included. */
	@Benchmark
	public void disabledLevel(SyncLogger state) {
		state.logger.debug("order {} paid by {}", state.orderId, state.customer);
	}

	/** What an enabled call costs the caller before any I/O: format, context, event, counters. */
	@Benchmark
	public LogEvent enabledLevel(SyncLogger state) {
		state.logger.info("order {} paid by {}", state.orderId, state.customer);
		return state.sink.last;
	}

	/**
	 * The production setup: async queue (8192) -> masking -> text file. A new file for every iteration,
	 * so a long run never fills the disk.
	 */
	@State(Scope.Benchmark)
	public static class AsyncFileLogger {
		/** BLOCK: the caller waits for the disk, nothing is lost. DISCARD_BELOW_WARN: the default, never waits. */
		@Param({ "BLOCK", "DISCARD_BELOW_WARN" })
		public OverflowPolicy overflow;

		Path directory;
		LoggerManager manager;
		Logger logger;
		long orderId = 1_000_042;
		String customer = "customer-1001";

		@Setup(Level.Trial)
		public void createFolder() throws IOException {
			directory = Files.createTempDirectory("logger-benchmark");
		}

		@Setup(Level.Iteration)
		public void open() {
			LogSink file = new FileLogSink(directory.resolve("app.log"), new TextLayout());
			LogSink queue = new AsyncSink(new MaskingSink(file, MaskingRules.defaults()), 8192, overflow);
			manager = new LoggerManager(LogLevel.INFO, List.of(queue));
			logger = manager.getLogger("com.example.Orders");
		}

		/** Closing drains the queue, so with BLOCK every event of the iteration is on disk. */
		@TearDown(Level.Iteration)
		public void close() throws IOException {
			manager.close();
			Files.deleteIfExists(directory.resolve("app.log"));
		}

		@TearDown(Level.Trial)
		public void deleteFolder() throws IOException {
			Files.deleteIfExists(directory);
		}
	}

	/**
	 * What the caller feels with async logging to a file, logging as fast as it can. SampleTime times
	 * single calls, so JMH reports percentiles, not only the average. With BLOCK, 1 / average is also
	 * how many events per second reach the disk (NFR-2); with the default policy, p99 is the enqueue
	 * time of NFR-1.
	 */
	@Benchmark
	@BenchmarkMode(Mode.SampleTime)
	public void asyncFile(AsyncFileLogger state) {
		state.logger.info("order {} paid by {}", state.orderId, state.customer);
	}

	/** The same with 4 threads logging at once: they share one queue, and so its lock. */
	@Benchmark
	@BenchmarkMode(Mode.SampleTime)
	@Threads(4)
	public void asyncFileFourThreads(AsyncFileLogger state) {
		state.logger.info("order {} paid by {}", state.orderId, state.customer);
	}

	/** The work the async worker does per event before the write itself. */
	@State(Scope.Benchmark)
	public static class WorkerSide {
		LogEvent event = new LogEvent.Builder()
				.level(LogLevel.INFO)
				.loggerName("com.example.Orders")
				.message("order 1000042 paid by customer-1001")
				.context(Map.of("requestId", "r-7f3a", "userId", "u-1001"))
				.build();
		TextLayout text = new TextLayout();
		JsonLayout json = new JsonLayout();
		LastEvent sink = new LastEvent();
		MaskingSink masking = new MaskingSink(sink, MaskingRules.defaults());
	}

	@Benchmark
	public String textLayout(WorkerSide state) {
		return state.text.render(state.event);
	}

	@Benchmark
	public String jsonLayout(WorkerSide state) {
		return state.json.render(state.event);
	}

	/** The default rules on a message with nothing to hide: the usual case, a pure scan. */
	@Benchmark
	public LogEvent masking(WorkerSide state) {
		state.masking.write(state.event);
		return state.sink.last;
	}
}
