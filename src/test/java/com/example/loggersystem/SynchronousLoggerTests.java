package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class SynchronousLoggerTests {

	@Test
	void writesEnabledLevelsToEverySink() {
		var firstSink = new RecordingSink();
		var secondSink = new RecordingSink();

		try (Logger logger = LoggerFactory.create(
				"sync-test", LogLevel.INFO, List.of(firstSink, secondSink))) {
			logger.debug("filtered");
			logger.info("accepted");

			assertFalse(logger.isEnabled(LogLevel.DEBUG));
			assertTrue(logger.isEnabled(LogLevel.ERROR));
		}

		assertEquals(List.of("accepted"), firstSink.messages());
		assertEquals(List.of("accepted"), secondSink.messages());
	}

	/** NFR-6: a failing sink must not crash the app, block other sinks, or throw into client code. */
	@Nested
	class WhenASinkFails {
		private final List<RuntimeException> reported = new CopyOnWriteArrayList<>();
		private final RuntimeException diskFull = new UncheckedIOException(new IOException("disk full"));
		private final LogSink failing = event -> {
			throw diskFull;
		};

		private Logger logger(LogSink... sinks) {
			return LoggerFactory.create("payments", LogLevel.INFO, List.of(sinks), reported::add);
		}

		@Test
		void theCallerNeverSeesTheException() {
			try (Logger logger = logger(failing)) {
				assertDoesNotThrow(() -> logger.info("payment received"));
			}
		}

		/** Bulkhead: one broken sink doesn't take the others down with it. */
		@Test
		void theOtherSinksStillReceiveTheEvent() {
			var before = new RecordingSink();
			var after = new RecordingSink();

			try (Logger logger = logger(before, failing, after)) {
				logger.info("payment received");
			}

			assertEquals(List.of("payment received"), before.messages());
			assertEquals(List.of("payment received"), after.messages());
		}

		@Test
		void everyFailureIsReportedToTheErrorHandler() {
			try (Logger logger = logger(failing)) {
				logger.info("first");
				logger.warn("second");
			}

			assertEquals(List.of(diskFull, diskFull), reported);
		}

		/** The handler is the last line of defence, so it may not break the caller either. */
		@Test
		void aFailingErrorHandlerCannotBreakTheCallerEither() {
			var after = new RecordingSink();
			Consumer<RuntimeException> brokenHandler = failure -> {
				throw new IllegalStateException("handler broken");
			};

			String stderr = captureStderr(() -> {
				try (Logger logger = LoggerFactory.create(
						"payments", LogLevel.INFO, List.of(failing, after), brokenHandler)) {
					assertDoesNotThrow(() -> logger.info("payment received"));
				}
			});

			assertEquals(List.of("payment received"), after.messages());
			assertTrue(stderr.contains("disk full") && stderr.contains("handler broken"), stderr);
		}

		/** A handler that rethrows the SAME exception used to crash the fallback (self-suppression). */
		@Test
		void aHandlerThatRethrowsTheSameExceptionIsContained() {
			var after = new RecordingSink();
			Consumer<RuntimeException> rethrowing = failure -> {
				throw failure;
			};

			String stderr = captureStderr(() -> {
				try (Logger logger = LoggerFactory.create(
						"payments", LogLevel.INFO, List.of(failing, after), rethrowing)) {
					assertDoesNotThrow(() -> logger.info("payment received"));
				}
			});

			assertEquals(List.of("payment received"), after.messages());
			assertTrue(stderr.contains("disk full"), stderr);
		}

		/** Errors (OutOfMemoryError, StackOverflowError) mean the JVM is in trouble: don't hide them. */
		@Test
		void jvmErrorsAreNotSwallowed() {
			LogSink outOfMemory = event -> {
				throw new OutOfMemoryError("simulated");
			};

			try (Logger logger = logger(outOfMemory)) {
				assertThrows(OutOfMemoryError.class, () -> logger.info("payment received"));
			}
			assertTrue(reported.isEmpty());
		}
	}

	/** Runs the action with System.err redirected, and returns what was printed. */
	static String captureStderr(Runnable action) {
		var bytes = new ByteArrayOutputStream();
		PrintStream original = System.err;
		System.setErr(new PrintStream(bytes, true, StandardCharsets.UTF_8));
		try {
			action.run();
		} finally {
			System.setErr(original);
		}
		return bytes.toString(StandardCharsets.UTF_8);
	}
}
