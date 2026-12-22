package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Static access (FR-14), for code that cannot be injected: static helpers, main() before Spring
 * starts, entities. Most tests use their own LoggerBindings instead of the JVM-wide one behind
 * {@link Loggers}: one JVM-wide slot is shared by every test class (a Spring test context may still
 * be bound), and then the order the tests run in would decide the result. That is exactly the
 * problem with static state, and the reason injection stays the first choice.
 */
class LoggersTests {
	private final RecordingSink fallbackSink = new RecordingSink();
	private final LoggerManager fallback = new LoggerManager(LogLevel.INFO, List.of(fallbackSink));
	private final LoggerBindings bindings = new LoggerBindings(() -> fallback);

	private static LoggerManager manager(RecordingSink sink) {
		return new LoggerManager(LogLevel.INFO, List.of(sink));
	}

	/** Before Spring has built anything, events are not lost and the call does not throw. */
	@Test
	void beforeAnyManagerIsBoundEventsGoToTheFallback() {
		bindings.getLogger("com.app.Startup").info("starting");

		assertEquals(List.of("starting"), fallbackSink.messages());
	}

	/** The point of the proxy: a static field is set once, long before any manager exists. */
	@Test
	void aLoggerTakenBeforeBindingFollowsTheManagerBoundLater() {
		Logger early = bindings.getLogger("com.app.Orders");
		var sink = new RecordingSink();

		try (var manager = manager(sink)) {
			bindings.bind(manager);
			early.info("order placed");
		}

		assertEquals(List.of("order placed"), sink.messages());
		assertEquals(List.of(), fallbackSink.messages());
	}

	/** Levels are not copied into the proxy, so a change made at runtime (Actuator) applies at once. */
	@Test
	void followsTheLevelsOfTheBoundManagerAsTheyChange() {
		Logger logger = bindings.getLogger("com.app.Orders");

		try (var manager = manager(new RecordingSink())) {
			bindings.bind(manager);
			assertFalse(logger.isEnabled(LogLevel.DEBUG));

			manager.setLevel("com.app", LogLevel.DEBUG);

			assertTrue(logger.isEnabled(LogLevel.DEBUG));
		}
	}

	/** A closed manager is never used: a late event (a class shutting down after it) reaches the fallback. */
	@Test
	void afterTheManagerClosesEventsGoToTheFallback() {
		Logger logger = bindings.getLogger("com.app.Orders");
		var sink = new RecordingSink();
		var manager = manager(sink);
		bindings.bind(manager);
		logger.info("running");

		manager.close();

		assertDoesNotThrow(() -> logger.info("stopped"));
		assertEquals(List.of("running"), sink.messages());
		assertEquals(List.of("stopped"), fallbackSink.messages());
	}

	/** Two apps, or two test contexts, in one JVM: the newest one that is still open wins. */
	@Test
	void theMostRecentlyBoundOpenManagerWins() {
		var older = new RecordingSink();
		var newer = new RecordingSink();
		Logger logger = bindings.getLogger("com.app.Orders");
		var a = manager(older);
		var b = manager(newer);
		bindings.bind(a);
		bindings.bind(b);

		logger.info("1");
		b.close();
		logger.info("2");
		a.close();
		logger.info("3");

		assertEquals(List.of("1"), newer.messages());
		assertEquals(List.of("2"), older.messages());
		assertEquals(List.of("3"), fallbackSink.messages());
	}

	/** Contexts do not always close in the order they started. */
	@Test
	void anOlderManagerClosingDoesNotUnbindANewerOne() {
		var newer = new RecordingSink();
		Logger logger = bindings.getLogger("com.app.Orders");
		var a = manager(new RecordingSink());

		try (var b = manager(newer)) {
			bindings.bind(a);
			bindings.bind(b);
			a.close();
			logger.info("still here");
		}

		assertEquals(List.of("still here"), newer.messages());
	}

	@Test
	void bindingAManagerAgainMakesItTheCurrentOne() {
		var first = new RecordingSink();
		Logger logger = bindings.getLogger("com.app.Orders");

		try (var a = manager(first); var b = manager(new RecordingSink())) {
			bindings.bind(a);
			bindings.bind(b);
			bindings.bind(a);
			logger.info("back to a");
		}

		assertEquals(List.of("back to a"), first.messages());
	}

	/** Same rule as the manager: one logger per name. */
	@Test
	void oneLoggerPerName() {
		assertSame(bindings.getLogger("com.app.Orders"), bindings.getLogger("com.app.Orders"));
	}

	/** The facade owns nothing: closing a static logger must not close the logger other classes share. */
	@Test
	void closingAStaticLoggerClosesNothing() {
		var sink = new RecordingSink();

		try (var manager = manager(sink)) {
			bindings.bind(manager);
			Logger logger = bindings.getLogger("com.app.Orders");
			logger.close();

			logger.info("static logger still works");
			manager.getLogger("com.app.Orders").info("shared logger still open");
		}

		assertEquals(List.of("static logger still works", "shared logger still open"), sink.messages());
	}

	/** The JVM-wide facade itself: named after the class, routed to the manager bound last. */
	@Test
	void theStaticFacadeNamesLoggersAfterTheClassAndUsesTheBoundManager() {
		var sink = new RecordingSink();

		try (var manager = manager(sink)) {
			Loggers.bind(manager);
			Loggers.getLogger(LoggersTests.class).info("hello");
		}

		assertEquals(LoggersTests.class.getName(), sink.single().loggerName());
	}

	/** Secure by default: the fallback masks like the configured sinks do, and writes INFO and above. */
	@Test
	void theFallbackWritesMaskedTextFromInfoUp() {
		var output = new ByteArrayOutputStream();
		Logger logger = Loggers.fallback(new PrintStream(output, true, StandardCharsets.UTF_8)).getLogger("com.app.Payments");

		logger.debug("debug is not written");
		logger.info("card 4111 1111 1111 1111 declined");

		String written = output.toString(StandardCharsets.UTF_8);
		assertFalse(written.contains("debug is not written"), written);
		assertFalse(written.contains("4111 1111 1111 1111"), written);
		assertTrue(written.contains("declined"), written);
	}
}
