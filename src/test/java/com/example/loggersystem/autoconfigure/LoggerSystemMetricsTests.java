package com.example.loggersystem.autoconfigure;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.example.loggersystem.LogLevel;
import com.example.loggersystem.Logger;
import com.example.loggersystem.LoggerManager;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * What Micrometer sees, so what /actuator/metrics and Prometheus see (FR-15). Spring Boot's own
 * metrics auto-configuration is included, so our binder is found and bound as in a real app.
 */
class LoggerSystemMetricsTests {

	@TempDir
	Path directory;

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(LoggerSystemAutoConfiguration.class, MetricsAutoConfiguration.class,
					SimpleMetricsExportAutoConfiguration.class))
			.withPropertyValues("logger-system.console.enabled=false");

	private String logFile() {
		return "logger-system.file.path=" + directory.resolve("app.log");
	}

	private static double events(MeterRegistry registry, String level) {
		return registry.get("logger.system.events").tag("level", level).functionCounter().count();
	}

	@Test
	void countsEventsPerLevel() {
		runner.withPropertyValues(logFile()).run(context -> {
			Logger logger = context.getBean(LoggerManager.class).getLogger("com.example.Orders");
			logger.info("one");
			logger.info("two");
			logger.warn("three");
			logger.debug("not logged: the level is INFO");

			MeterRegistry registry = context.getBean(MeterRegistry.class);
			assertEquals(2, events(registry, "info"));
			assertEquals(1, events(registry, "warn"));
			assertEquals(0, events(registry, "debug"));
		});
	}

	/** Dashboards plot size / capacity: the capacity proves the gauge reads the configured queue. */
	@Test
	void showsHowFullTheAsyncQueueIs() {
		runner.withPropertyValues(logFile(), "logger-system.async.capacity=100").run(context -> {
			MeterRegistry registry = context.getBean(MeterRegistry.class);

			assertEquals(100, registry.get("logger.system.async.queue.capacity").tag("sink", "file").gauge().value());
			assertNotNull(registry.get("logger.system.async.queue.size").tag("sink", "file").gauge());
			assertEquals(0, registry.get("logger.system.async.dropped").tag("sink", "file").functionCounter().count());
		});
	}

	@Test
	void eachSinkHasItsOwnQueueMetrics() {
		runner.withPropertyValues(logFile(), "logger-system.console.enabled=true").run(context -> {
			Set<String> sinks = context.getBean(MeterRegistry.class).find("logger.system.async.queue.capacity").gauges()
					.stream().map(gauge -> gauge.getId().getTag("sink")).collect(Collectors.toSet());

			assertEquals(Set.of("console", "file"), sinks);
		});
	}

	@Test
	void noQueueMetricsWhenAsyncIsOff() {
		runner.withPropertyValues(logFile(), "logger-system.async.enabled=false")
				.run(context -> assertNull(context.getBean(MeterRegistry.class).find("logger.system.async.queue.size").gauge()));
	}

	/** The app built its own manager: its events are counted, but its sinks are not ours to see. */
	@Test
	void anAppsOwnManagerIsCountedToo() {
		try (LoggerManager own = new LoggerManager(LogLevel.INFO, List.of(event -> {
		}))) {
			runner.withBean(LoggerManager.class, () -> own).run(context -> {
				own.getLogger("com.example.Orders").error("boom");

				MeterRegistry registry = context.getBean(MeterRegistry.class);
				assertEquals(1, events(registry, "error"));
				assertNull(registry.find("logger.system.failures").functionCounter());
			});
		}
	}

	/**
	 * A real disk problem: the folder becomes read-only, so rolling the file over fails on every
	 * write once it is full. Every failure is counted, also the ones the throttle no longer prints
	 * (it prints 3). The async worker reports them, so the test waits for the count.
	 */
	@Test
	void countsSinkFailuresIncludingTheOnesNotPrinted() {
		runner.withPropertyValues(logFile(), "logger-system.file.max-size=1KB").run(context -> {
			Logger logger = context.getBean(LoggerManager.class).getLogger("com.example.Orders");
			FunctionCounter failures = context.getBean(MeterRegistry.class).get("logger.system.failures").functionCounter();
			setWritable(directory, false);
			try {
				assumeFalse(Files.isWritable(directory), "this user can write anywhere (root), so nothing would fail");

				for (int i = 0; i < 30; i++) {
					logger.info("x".repeat(100));
				}

				await().atMost(Duration.ofSeconds(5)).until(() -> failures.count() >= 10);
			} finally {
				setWritable(directory, true);
			}
		});
	}

	private static void setWritable(Path folder, boolean writable) throws IOException {
		Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString(writable ? "rwx------" : "r-x------"));
	}
}
