package com.example.loggersystem.autoconfigure;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.example.loggersystem.LogLevel;
import com.example.loggersystem.Logger;
import com.example.loggersystem.LoggerManager;
import com.example.loggersystem.Loggers;

/**
 * ApplicationContextRunner starts a small Spring context for each test, with only our
 * auto-configuration and the properties given. It closes the context when the test's lambda ends,
 * which closes the LoggerManager and drains the async queues, so the log file is complete when
 * the assertions after {@code run(...)} read it.
 */
class LoggerSystemAutoConfigurationTests {

	@TempDir
	Path directory;

	/** The console stays off so the test output stays readable; most tests write to a file in the temp folder. */
	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(LoggerSystemAutoConfiguration.class))
			.withPropertyValues("logger-system.console.enabled=false");

	private String logFile() {
		return "logger-system.file.path=" + directory.resolve("app.log");
	}

	private List<String> lines() throws IOException {
		return Files.readAllLines(directory.resolve("app.log"));
	}

	private List<String> fileNames() throws IOException {
		try (Stream<Path> files = Files.list(directory)) {
			return files.map(path -> path.getFileName().toString()).sorted().toList();
		}
	}

	@Test
	void anAppGetsAWorkingLoggerFromPropertiesAlone() throws IOException {
		runner.withPropertyValues(logFile())
				.run(context -> context.getBean(LoggerManager.class).getLogger("com.example.Orders").info("order placed"));

		List<String> lines = lines();
		assertEquals(1, lines.size(), () -> "unexpected file content: " + lines);
		assertTrue(lines.get(0).contains("[INFO] [com.example.Orders]"), lines.get(0));
		assertTrue(lines.get(0).endsWith("order placed"), lines.get(0));
	}

	@Test
	void levelsComeFromProperties() {
		runner.withPropertyValues(logFile(), "logger-system.level=warn", "logger-system.levels.com.example.payments=DEBUG")
				.run(context -> {
					LoggerManager manager = context.getBean(LoggerManager.class);
					assertSame(LogLevel.WARN, manager.effectiveLevel("com.example.orders.OrderService"));
					assertSame(LogLevel.DEBUG, manager.effectiveLevel("com.example.payments.CardService"));
				});
	}

	@Test
	void writesJsonWhenAsked() throws IOException {
		runner.withPropertyValues(logFile(), "logger-system.file.format=json")
				.run(context -> context.getBean(LoggerManager.class).getLogger("app").info("hello"));

		String line = lines().get(0);
		assertTrue(line.startsWith("{") && line.contains("\"message\":\"hello\""), line);
	}

	/** Secure by default: masking is on unless someone turns it off on purpose. */
	@Test
	void masksSensitiveDataByDefault() throws IOException {
		runner.withPropertyValues(logFile())
				.run(context -> context.getBean(LoggerManager.class).getLogger("app").info("paid with 4111 1111 1111 1111"));

		String line = lines().get(0);
		assertTrue(line.endsWith("paid with **** **** **** 1111"), line);
	}

	@Test
	void maskingCanBeTurnedOff() throws IOException {
		runner.withPropertyValues(logFile(), "logger-system.masking=false")
				.run(context -> context.getBean(LoggerManager.class).getLogger("app").info("paid with 4111 1111 1111 1111"));

		assertTrue(lines().get(0).endsWith("paid with 4111 1111 1111 1111"), lines().get(0));
	}

	/** The size limit and the retention reach the rolling file: many small archives, none beyond the cap. */
	@Test
	void rollsTheFileWithTheConfiguredLimits() throws IOException {
		runner.withPropertyValues(logFile(), "logger-system.file.max-size=1KB", "logger-system.file.total-size-cap=3KB",
				"logger-system.file.compress=false")
				.run(context -> {
					Logger logger = context.getBean(LoggerManager.class).getLogger("app");
					IntStream.range(0, 200).forEach(index -> logger.info("event number {}", index));
				});

		List<String> archives = fileNames().stream().filter(name -> !name.equals("app.log")).toList();
		long archivedBytes = 0;
		for (String archive : archives) {
			long size = Files.size(directory.resolve(archive));
			assertTrue(size <= 1024, archive + " is bigger than max-size: " + size);
			archivedBytes += size;
		}
		assertTrue(archives.size() >= 2, "expected several archives: " + archives);
		assertTrue(archivedBytes <= 3 * 1024, "archives exceed total-size-cap: " + archivedBytes);
	}

	@Test
	void compressesArchivesByDefault() throws IOException {
		runner.withPropertyValues(logFile(), "logger-system.file.max-size=1KB")
				.run(context -> {
					Logger logger = context.getBean(LoggerManager.class).getLogger("app");
					IntStream.range(0, 50).forEach(index -> logger.info("event number {}", index));
				});

		assertTrue(fileNames().stream().anyMatch(name -> name.endsWith(".log.gz")), fileNames().toString());
		assertFalse(fileNames().stream().anyMatch(name -> name.matches("app\\..*\\.\\d+\\.log")), fileNames().toString());
	}

	/** Fail fast: a typo stops the app at startup, not at 3 a.m. when the first WARN should have been written. */
	@Test
	void anUnknownLevelStopsTheAppAtStartup() {
		runner.withPropertyValues("logger-system.level=LOUD").run(context -> {
			assertNotNull(context.getStartupFailure(), "the context should not have started");
			assertTrue(causeMessages(context.getStartupFailure()).contains("Unknown log level 'LOUD'"),
					causeMessages(context.getStartupFailure()));
		});
	}

	@Test
	void anUnknownLevelForOneLoggerStopsTheAppAtStartup() {
		runner.withPropertyValues(logFile(), "logger-system.levels.com.example.payments=verbose").run(context -> {
			assertNotNull(context.getStartupFailure(), "the context should not have started");
			assertTrue(causeMessages(context.getStartupFailure()).contains("Unknown log level 'verbose'"),
					causeMessages(context.getStartupFailure()));
		});
	}

	@Test
	void anAsyncQueueWithoutRoomStopsTheAppAtStartup() {
		runner.withPropertyValues("logger-system.async.capacity=0").run(context -> {
			assertNotNull(context.getStartupFailure(), "the context should not have started");
			assertTrue(causeMessages(context.getStartupFailure()).contains("capacity"),
					causeMessages(context.getStartupFailure()));
		});
	}

	/** The core would only say "at least one sink is required"; the user needs to know which setting to change. */
	@Test
	void aConfigurationWithNowhereToWriteStopsTheAppAtStartup() {
		runner.run(context -> {
			assertNotNull(context.getStartupFailure(), "the context should not have started");
			assertTrue(causeMessages(context.getStartupFailure()).contains("logger-system.file.path"),
					causeMessages(context.getStartupFailure()));
		});
	}

	private static String causeMessages(Throwable failure) {
		StringBuilder messages = new StringBuilder();
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			messages.append(cause.getMessage()).append(" | ");
		}
		return messages.toString();
	}

	/** The app's own bean wins and ours backs off, instead of two managers fighting over the same file. */
	@Test
	void backsOffWhenTheAppDefinesItsOwnManager() {
		LoggerManager own = new LoggerManager(LogLevel.ERROR, List.of(event -> {
		}));

		runner.withBean(LoggerManager.class, () -> own)
				.run(context -> assertSame(own, context.getBean(LoggerManager.class)));
	}

	/** A class asks for a Logger in its constructor and gets one named after itself. */
	@Test
	void aClassGetsALoggerNamedAfterItself() throws IOException {
		runner.withPropertyValues(logFile())
				.withBean(PaymentService.class)
				.run(context -> context.getBean(PaymentService.class).pay());

		assertTrue(lines().get(0).contains("[" + PaymentService.class.getName() + "]"), lines().get(0));
		assertTrue(lines().get(0).endsWith("payment accepted"), lines().get(0));
	}

	/**
	 * Spring closes beans in the reverse order of their dependencies. PaymentService depends on its
	 * Logger, which depends on the LoggerManager, so the manager closes last and the goodbye line
	 * still reaches the file. If the manager closed first, logging it would fail.
	 */
	@Test
	void aBeanCanStillLogWhileItShutsDown() throws IOException {
		runner.withPropertyValues(logFile())
				.withBean(PaymentService.class)
				.run(context -> context.getBean(PaymentService.class).pay());

		List<String> lines = lines();
		assertEquals(2, lines.size(), () -> "unexpected file content: " + lines);
		assertTrue(lines.get(1).endsWith("payment service stopped"), lines.get(1));
	}

	/** Code that cannot be injected (a static helper, an entity) still logs through the running app's manager. */
	@Test
	void staticLoggersUseTheAppsManager() throws IOException {
		Logger helper = Loggers.getLogger("com.example.statics.Helper");

		runner.withPropertyValues(logFile(), "logger-system.levels.com.example.statics=TRACE")
				.run(context -> helper.trace("from a static field"));

		assertTrue(lines().get(0).endsWith("from a static field"), lines().get(0));
	}

	/** Every LoggerManager in the context is bound, also one the app defines itself. */
	@Test
	void staticLoggersUseAnAppsOwnManagerToo() {
		List<String> written = new CopyOnWriteArrayList<>();

		try (LoggerManager own = new LoggerManager(LogLevel.TRACE, List.of(event -> written.add(event.message())))) {
			runner.withBean(LoggerManager.class, () -> own)
					.run(context -> Loggers.getLogger("com.example.statics.Helper").trace("to the app's own manager"));
		}

		assertEquals(List.of("to the app's own manager"), written);
	}

	/** A static field outlives the app: after shutdown it must not fail, and must not write to the closed file. */
	@Test
	void staticLoggersKeepWorkingAfterTheAppStops() throws IOException {
		Logger helper = Loggers.getLogger("com.example.statics.Helper");

		runner.withPropertyValues(logFile()).run(context -> helper.info("running"));

		assertDoesNotThrow(() -> helper.info("after shutdown"));
		List<String> lines = lines();
		assertEquals(1, lines.size(), () -> "unexpected file content: " + lines);
	}

	public static class PaymentService implements AutoCloseable {
		private final Logger logger;

		public PaymentService(Logger logger) {
			this.logger = logger;
		}

		void pay() {
			logger.info("payment accepted");
		}

		@Override
		public void close() {
			logger.info("payment service stopped");
		}
	}
}
