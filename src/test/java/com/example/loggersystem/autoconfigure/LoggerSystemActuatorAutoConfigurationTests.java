package com.example.loggersystem.autoconfigure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.autoconfigure.logging.LoggersEndpointAutoConfiguration;
import org.springframework.boot.actuate.logging.LoggersEndpoint;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.example.loggersystem.LoggerManager;

/**
 * The real /actuator/loggers endpoint class, wired to our LoggerManager. Calling its methods is
 * what an HTTP GET or POST to the endpoint does. Spring Boot's own endpoint configuration is
 * included too, to prove ours replaces it instead of adding a second endpoint.
 */
class LoggerSystemActuatorAutoConfigurationTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(LoggerSystemAutoConfiguration.class,
					LoggerSystemActuatorAutoConfiguration.class, LoggersEndpointAutoConfiguration.class))
			.withPropertyValues("management.endpoints.web.exposure.include=loggers");

	@Test
	void theLoggersEndpointChangesOurLevels() {
		runner.run(context -> {
			LoggersEndpoint endpoint = context.getBean(LoggersEndpoint.class);

			endpoint.configureLogLevel("com.example.payments", LogLevel.DEBUG); // POST /actuator/loggers/com.example.payments

			assertSame(com.example.loggersystem.LogLevel.DEBUG,
					context.getBean(LoggerManager.class).effectiveLevel("com.example.payments.CardService"));
			assertEquals("DEBUG", endpoint.loggers().getLoggers().get("com.example.payments").getConfiguredLevel());
		});
	}

	@Test
	void theEndpointListsOurLoggers() {
		runner.run(context -> {
			context.getBean(LoggerManager.class).getLogger("com.example.Orders");

			assertTrue(context.getBean(LoggersEndpoint.class).loggers().getLoggers().containsKey("com.example.Orders"));
		});
	}

	/** Spring Boot's own logs (Logback) stay controllable: one endpoint, both systems behind it. */
	@Test
	void springBootsOwnLoggersStayReachable() {
		var springs = new FakeLoggingSystem(EnumSet.allOf(LogLevel.class), "org.springframework.web");

		runner.withBean(LoggingSystem.class, () -> springs).run(context -> {
			assertEquals(1, context.getBeansOfType(LoggersEndpoint.class).size(), "ours replaces Boot's, not added next to it");
			LoggersEndpoint endpoint = context.getBean(LoggersEndpoint.class);

			endpoint.configureLogLevel("org.springframework.web", LogLevel.DEBUG);

			assertSame(LogLevel.DEBUG, springs.levels.get("org.springframework.web"));
			assertTrue(endpoint.loggers().getLoggers().containsKey("org.springframework.web"));
		});
	}

	/** With logging.system=none, Spring's system supports no levels; it must not block ours. */
	@Test
	void aSpringLoggingSystemThatSupportsNoLevelsIsLeftOut() {
		var none = new FakeLoggingSystem(EnumSet.noneOf(LogLevel.class));

		runner.withBean(LoggingSystem.class, () -> none).run(context -> {
			LoggersEndpoint endpoint = context.getBean(LoggersEndpoint.class);

			assertEquals(EnumSet.allOf(LogLevel.class), endpoint.loggers().getLevels());
			endpoint.configureLogLevel("com.example", LogLevel.WARN);
			assertSame(com.example.loggersystem.LogLevel.WARN, context.getBean(LoggerManager.class).effectiveLevel("com.example"));
		});
	}

	/**
	 * Boot's own endpoint configuration backs off only if ours has already run. Spring sorts
	 * auto-configurations by name first, and "com.example" happens to come before "org.springframework",
	 * so a missing ordering would go unnoticed by every test above. Only the declaration can be checked.
	 */
	@Test
	void isDeclaredToRunBeforeBootsOwnEndpointConfiguration() {
		AutoConfiguration ordering = LoggerSystemActuatorAutoConfiguration.class.getAnnotation(AutoConfiguration.class);

		assertTrue(List.of(ordering.before()).contains(LoggersEndpointAutoConfiguration.class));
	}

	/** Changing production levels over HTTP is powerful: nothing is created unless the endpoint is exposed on purpose. */
	@Test
	void noEndpointUnlessItIsExposed() {
		runner.withPropertyValues("management.endpoints.web.exposure.include=health")
				.run(context -> assertEquals(Map.of(), context.getBeansOfType(LoggersEndpoint.class)));
	}
}
