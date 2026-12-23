package com.example.loggersystem.autoconfigure;

import java.time.Duration;
import java.time.InstantSource;
import java.util.Optional;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;

import com.example.loggersystem.CountingErrorHandler;
import com.example.loggersystem.CountingErrorHandler.LastFailure;

/**
 * The logging system's part of /actuator/health, shown as "loggerSystem".
 *
 * <ul>
 * <li><b>Recent failures only:</b> DEGRADED while the last sink failure is newer than the window, UP
 * again once nothing failed for a whole window. "Ever failed" would stay bad until a restart, and
 * people would learn to ignore it. The details keep the history.</li>
 * <li><b>DEGRADED, not DOWN:</b> Spring Boot leaves a status out of the overall result unless it is
 * listed in {@code management.endpoint.health.status.order}, so by default the app stays UP and in
 * service; only this component shows the problem. A team that must not lose logs can list it.</li>
 * <li><b>Passive:</b> it only reads what the error handler already recorded (two volatile reads). It
 * never writes a test line, takes a lock or touches the disk: health is called every few seconds, and a
 * check that blocks on a stuck disk would turn a logging problem into a failed probe.</li>
 * </ul>
 */
final class LoggerSystemHealthIndicator implements HealthIndicator {
	static final Status DEGRADED = new Status("DEGRADED", "Log sinks are failing; the app itself may be fine");

	private final CountingErrorHandler failures;
	private final Duration window;
	private final InstantSource clock;

	LoggerSystemHealthIndicator(CountingErrorHandler failures, Duration window, InstantSource clock) {
		this.failures = failures;
		this.window = window;
		this.clock = clock;
	}

	@Override
	public Health health() {
		Optional<LastFailure> last = failures.lastFailure();
		boolean recent = last.map(failure -> failure.at().isAfter(clock.instant().minus(window))).orElse(false);

		Health.Builder health = recent ? Health.status(DEGRADED) : Health.up();
		health.withDetail("failures", failures.failures());
		last.ifPresent(failure -> health
				.withDetail("lastFailure", failure.at().toString())
				.withDetail("lastFailureReason", failure.description()));
		return health.build();
	}
}
