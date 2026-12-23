package com.example.loggersystem.autoconfigure;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.availability.ApplicationAvailabilityAutoConfiguration;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroups;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.AvailabilityProbesAutoConfiguration;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration;
import org.springframework.boot.health.autoconfigure.application.AvailabilityHealthContributorAutoConfiguration;
import org.springframework.boot.health.autoconfigure.contributor.HealthContributorAutoConfiguration;
import org.springframework.boot.health.autoconfigure.registry.HealthContributorRegistryAutoConfiguration;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.example.loggersystem.LogLevel;
import com.example.loggersystem.LoggerManager;

/**
 * The real /actuator/health endpoint class, with Spring Boot's own health auto-configuration. Calling
 * it is what a monitor or a load balancer does over HTTP.
 */
class LoggerSystemHealthTests {

	@TempDir
	Path directory;

	private ApplicationContextRunner runner() {
		return new ApplicationContextRunner()
				.withConfiguration(AutoConfigurations.of(LoggerSystemAutoConfiguration.class,
						LoggerSystemHealthAutoConfiguration.class, HealthContributorAutoConfiguration.class,
						HealthContributorRegistryAutoConfiguration.class, HealthEndpointAutoConfiguration.class))
				.withPropertyValues("logger-system.console.enabled=false",
						"logger-system.file.path=" + directory.resolve("app.log"));
	}

	private static void failOnce(org.springframework.context.ApplicationContext context) {
		context.getBean(LoggerSystemSinks.class).errorHandler().accept(new IllegalStateException("disk full"));
	}

	@Test
	void reportsUnderItsOwnName() {
		runner().run(context -> assertEquals(Status.UP,
				context.getBean(HealthEndpoint.class).healthForPath("loggerSystem").getStatus()));
	}

	/** The point of DEGRADED: our component shows the problem, but the app stays in service (HTTP 200). */
	@Test
	void aLoggingProblemDoesNotTakeTheAppOutOfService() {
		runner().run(context -> {
			failOnce(context);
			HealthEndpoint health = context.getBean(HealthEndpoint.class);

			assertEquals(LoggerSystemHealthIndicator.DEGRADED, health.healthForPath("loggerSystem").getStatus());
			assertEquals(Status.UP, health.health().getStatus());
		});
	}

	/** The window comes from logger-system.health.failure-window: with 10 ms, the status heals almost at once. */
	@Test
	void theFailureWindowComesFromTheProperties() {
		runner().withPropertyValues("logger-system.health.failure-window=10ms").run(context -> {
			failOnce(context);
			HealthEndpoint health = context.getBean(HealthEndpoint.class);

			await().atMost(Duration.ofSeconds(2))
					.until(() -> Status.UP.equals(health.healthForPath("loggerSystem").getStatus()));
		});
	}

	/** A team that must not lose logs (an audit trail) can choose to let it count for the whole app. */
	@Test
	void anAppCanChooseToLetItCount() {
		runner().withPropertyValues("management.endpoint.health.status.order=DOWN,OUT_OF_SERVICE,DEGRADED,UP,UNKNOWN")
				.run(context -> {
					failOnce(context);

					assertEquals(LoggerSystemHealthIndicator.DEGRADED, context.getBean(HealthEndpoint.class).health().getStatus());
				});
	}

	/**
	 * Kubernetes restarts a pod whose liveness probe fails and stops traffic to one whose readiness
	 * probe fails. Neither helps a full disk, and with every pod affected both cause an outage.
	 */
	@Test
	void isNeverPartOfTheKubernetesProbes() {
		runner().withConfiguration(AutoConfigurations.of(ApplicationAvailabilityAutoConfiguration.class,
				AvailabilityHealthContributorAutoConfiguration.class, AvailabilityProbesAutoConfiguration.class))
				.withPropertyValues("management.endpoint.health.probes.enabled=true")
				.run(context -> {
					HealthEndpointGroups groups = context.getBean(HealthEndpointGroups.class);

					assertTrue(groups.get("readiness").isMember("readinessState"), "control: the probe groups exist");
					assertFalse(groups.get("liveness").isMember("loggerSystem"));
					assertFalse(groups.get("readiness").isMember("loggerSystem"));
				});
	}

	/** The app built its own manager and sinks: we cannot see their failures, so we claim nothing. */
	@Test
	void notThereForAnAppsOwnManager() {
		try (LoggerManager own = new LoggerManager(LogLevel.INFO, List.of(event -> {
		}))) {
			runner().withBean(LoggerManager.class, () -> own)
					.run(context -> assertTrue(context.getBeansOfType(LoggerSystemHealthIndicator.class).isEmpty()));
		}
	}

	/** The standard Spring Boot switch, like management.health.diskspace.enabled. */
	@Test
	void canBeTurnedOff() {
		runner().withPropertyValues("management.health.loggersystem.enabled=false")
				.run(context -> assertTrue(context.getBeansOfType(LoggerSystemHealthIndicator.class).isEmpty()));
	}

	@Test
	void anEmptyFailureWindowStopsTheAppAtStartup() {
		runner().withPropertyValues("logger-system.health.failure-window=0s").run(context -> {
			assertNotNull(context.getStartupFailure(), "the context should not have started");
			StringBuilder messages = new StringBuilder();
			for (Throwable cause = context.getStartupFailure(); cause != null; cause = cause.getCause()) {
				messages.append(cause.getMessage()).append(" | ");
			}
			assertTrue(messages.toString().contains("logger-system.health.failure-window must be positive"), messages.toString());
		});
	}
}
