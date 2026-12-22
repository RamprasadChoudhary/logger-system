package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Behaviour of the public Logger API (Phase 1, task C): one method family per level,
 * {} placeholders, lazy Supplier messages and Throwables.
 * Plain JUnit: these are unit tests and don't need a Spring context.
 */
class LoggerApiTests {

	private static final Throwable FAILURE = new IllegalStateException("boom");

	private final RecordingSink sink = new RecordingSink();

	private Logger logger(LogLevel minimumLevel) {
		return LoggerFactory.create("api-test", minimumLevel, List.of(sink));
	}

	/**
	 * Every overload of every level, 24 in total. Listed one by one on purpose:
	 * a copy-paste slip such as warn(...) delegating to INFO is exactly the bug this catches.
	 */
	static Stream<Arguments> everyLevelMethod() {
		return Stream.of(
				call("trace(String)", LogLevel.TRACE, logger -> logger.trace("message")),
				call("trace(String, Object...)", LogLevel.TRACE, logger -> logger.trace("message {}", 1)),
				call("trace(String, Throwable)", LogLevel.TRACE, logger -> logger.trace("message", FAILURE)),
				call("trace(Supplier)", LogLevel.TRACE, logger -> logger.trace(() -> "message")),

				call("debug(String)", LogLevel.DEBUG, logger -> logger.debug("message")),
				call("debug(String, Object...)", LogLevel.DEBUG, logger -> logger.debug("message {}", 1)),
				call("debug(String, Throwable)", LogLevel.DEBUG, logger -> logger.debug("message", FAILURE)),
				call("debug(Supplier)", LogLevel.DEBUG, logger -> logger.debug(() -> "message")),

				call("info(String)", LogLevel.INFO, logger -> logger.info("message")),
				call("info(String, Object...)", LogLevel.INFO, logger -> logger.info("message {}", 1)),
				call("info(String, Throwable)", LogLevel.INFO, logger -> logger.info("message", FAILURE)),
				call("info(Supplier)", LogLevel.INFO, logger -> logger.info(() -> "message")),

				call("warn(String)", LogLevel.WARN, logger -> logger.warn("message")),
				call("warn(String, Object...)", LogLevel.WARN, logger -> logger.warn("message {}", 1)),
				call("warn(String, Throwable)", LogLevel.WARN, logger -> logger.warn("message", FAILURE)),
				call("warn(Supplier)", LogLevel.WARN, logger -> logger.warn(() -> "message")),

				call("error(String)", LogLevel.ERROR, logger -> logger.error("message")),
				call("error(String, Object...)", LogLevel.ERROR, logger -> logger.error("message {}", 1)),
				call("error(String, Throwable)", LogLevel.ERROR, logger -> logger.error("message", FAILURE)),
				call("error(Supplier)", LogLevel.ERROR, logger -> logger.error(() -> "message")),

				call("fatal(String)", LogLevel.FATAL, logger -> logger.fatal("message")),
				call("fatal(String, Object...)", LogLevel.FATAL, logger -> logger.fatal("message {}", 1)),
				call("fatal(String, Throwable)", LogLevel.FATAL, logger -> logger.fatal("message", FAILURE)),
				call("fatal(Supplier)", LogLevel.FATAL, logger -> logger.fatal(() -> "message")));
	}

	private static Arguments call(String method, LogLevel level, Consumer<Logger> invocation) {
		return arguments(method, level, invocation);
	}

	@ParameterizedTest(name = "{0} logs at {1}")
	@MethodSource("everyLevelMethod")
	void everyMethodLogsAtItsOwnLevel(String method, LogLevel expectedLevel, Consumer<Logger> invocation) {
		try (Logger logger = logger(LogLevel.TRACE)) {
			invocation.accept(logger);
		}

		assertEquals(List.of(expectedLevel), sink.levels());
	}

	@ParameterizedTest(name = "{0} is dropped when the minimum level is FATAL")
	@MethodSource("everyLevelMethod")
	void everyMethodRespectsTheMinimumLevel(String method, LogLevel level, Consumer<Logger> invocation) {
		assumeTrue(level != LogLevel.FATAL, "nothing is below FATAL's own level");

		try (Logger logger = logger(LogLevel.FATAL)) {
			invocation.accept(logger);
		}

		assertEquals(List.of(), sink.messages());
	}

	@Nested
	class Placeholders {

		@Test
		void fillsPlaceholdersWhenLevelIsEnabled() {
			try (Logger logger = logger(LogLevel.INFO)) {
				logger.info("User {} paid {}", "u1", 500);
			}

			assertEquals(List.of("User u1 paid 500"), sink.messages());
		}

		@Test
		void keepsBracesInPlainMessage() {
			try (Logger logger = logger(LogLevel.INFO)) {
				logger.info("literal {} braces");
			}

			assertEquals(List.of("literal {} braces"), sink.messages());
		}

		@Test
		void disabledLevelDoesNotFormatArguments() {
			Object failingArgument = new Object() {
				@Override
				public String toString() {
					throw new AssertionError("Disabled log argument was formatted");
				}
			};

			try (Logger logger = logger(LogLevel.WARN)) {
				logger.info("ignored {}", failingArgument);
			}

			assertEquals(List.of(), sink.messages());
		}

		@Test
		void brokenArgumentNeverThrowsIntoCallerCode() {
			Object brokenArgument = new Object() {
				@Override
				public String toString() {
					throw new IllegalStateException("cannot format");
				}
			};

			try (Logger logger = logger(LogLevel.INFO)) {
				assertDoesNotThrow(() -> logger.info("value {}", brokenArgument));
			}

			assertEquals(List.of("value [toString failed]"), sink.messages());
		}
	}

	@Nested
	class LazyMessages {

		@Test
		void disabledLevelDoesNotEvaluateSupplier() {
			try (Logger logger = logger(LogLevel.WARN)) {
				logger.info(() -> {
					throw new AssertionError("Disabled log supplier was evaluated");
				});
			}

			assertEquals(List.of(), sink.messages());
		}

		@Test
		void enabledLevelEvaluatesSupplierExactlyOnce() {
			var calls = new AtomicInteger();

			try (Logger logger = logger(LogLevel.DEBUG)) {
				logger.debug(() -> {
					calls.incrementAndGet();
					return "lazy message";
				});
			}

			assertEquals(1, calls.get());
			assertEquals(List.of("lazy message"), sink.messages());
		}
	}

	@Nested
	class Throwables {

		@Test
		void errorKeepsMessageAndThrowable() {
			var failure = new IllegalStateException("failure");

			try (Logger logger = logger(LogLevel.TRACE)) {
				logger.error("operation failed", failure);
			}

			LogEvent event = sink.single();
			assertEquals("operation failed", event.message());
			assertEquals(ThrowableInfo.of(failure), event.exception());
		}

		@Test
		void messageWithoutThrowableHasNoThrowable() {
			try (Logger logger = logger(LogLevel.TRACE)) {
				logger.error("plain failure");
			}

			assertNull(sink.single().exception());
		}

		@Test
		void disabledLevelWithThrowableLogsNothing() {
			try (Logger logger = logger(LogLevel.ERROR)) {
				logger.warn("ignored", FAILURE);
			}

			assertTrue(sink.events().isEmpty());
		}

		@Test
		void trailingThrowableAfterArgumentsIsLoggedAsTheException() {
			var failure = new IllegalStateException("card declined");

			try (Logger logger = logger(LogLevel.TRACE)) {
				logger.error("Payment failed for user {}", "u1", failure);
			}

			LogEvent event = sink.single();
			assertEquals("Payment failed for user u1", event.message());
			assertEquals(ThrowableInfo.of(failure), event.exception());
		}

		@Test
		void explicitThrowableWinsOverTrailingOne() {
			var explicit = new IllegalStateException("explicit");
			var trailing = new IllegalArgumentException("trailing");

			try (Logger logger = logger(LogLevel.TRACE)) {
				logger.log(LogLevel.ERROR, "value {}", new Object[] { "a", trailing }, explicit);
			}

			assertEquals(ThrowableInfo.of(explicit), sink.single().exception());
		}

		/**
		 * Java overload resolution: with exactly one Throwable argument, error(String, Throwable)
		 * is more specific than error(String, Object...), so the {} is NOT filled.
		 * Documented here so nobody is surprised by it.
		 */
		@Test
		void singleThrowableArgumentPicksTheThrowableOverload() {
			try (Logger logger = logger(LogLevel.TRACE)) {
				logger.error("Failed: {}", FAILURE);
			}

			LogEvent event = sink.single();
			assertEquals("Failed: {}", event.message());
			assertEquals(ThrowableInfo.of(FAILURE), event.exception());
		}
	}
}
