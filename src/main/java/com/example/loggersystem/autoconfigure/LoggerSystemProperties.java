package com.example.loggersystem.autoconfigure;

import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

import com.example.loggersystem.JsonLayout;
import com.example.loggersystem.LogLayout;
import com.example.loggersystem.LogLevel;
import com.example.loggersystem.OverflowPolicy;
import com.example.loggersystem.TextLayout;

/**
 * Everything under {@code logger-system.*} in application.yml / application.properties, bound into
 * one immutable, typed object. Spring converts the text ("10MB", "30d", "warn") and the compact
 * constructors check the values, so a bad setting stops the app at startup with a clear message.
 *
 * <pre>
 * logger-system:
 *   level: INFO                       # the root level
 *   levels:
 *     com.example.payments: DEBUG     # per logger name, inherited by dotted children
 *   masking: true                     # cards, emails, secrets (on by default)
 *   console:
 *     enabled: true
 *     format: text                    # or json
 *   file:
 *     path: logs/app.log              # no path, no file
 *     format: text
 *     max-size: 10MB                  # a new file every day, and sooner at this size
 *     max-age: 30d                    # whole days of archives to keep
 *     total-size-cap: 5GB             # optional: never more archives than this
 *     compress: true
 *     zone: Asia/Kolkata              # for the day boundary; default: the server's zone
 *   async:
 *     enabled: true
 *     capacity: 8192
 *     overflow: discard-below-warn
 *   health:
 *     failure-window: 5m              # DEGRADED while a sink failed this recently
 * </pre>
 */
@ConfigurationProperties("logger-system")
public record LoggerSystemProperties(
		@DefaultValue("INFO") LogLevel level,
		Map<String, String> levels,
		@DefaultValue("true") boolean masking,
		@DefaultValue Console console,
		@DefaultValue File file,
		@DefaultValue Async async,
		@DefaultValue HealthCheck health) {

	public LoggerSystemProperties {
		Objects.requireNonNull(level, "level");
		levels = levels == null ? Map.of() : Map.copyOf(levels);
		levels.values().forEach(LogLevel::valueOf); // a typo stops the app at startup
	}

	/**
	 * The level per logger name. {@code levels} is bound as text on purpose: Spring Boot keeps the dots
	 * of a map key such as {@code com.example.payments} together only when the value is a java.lang
	 * type or an enum, and LogLevel is a class (its levels are numbers, so others can be added).
	 */
	public Map<String, LogLevel> levelsByLogger() {
		Map<String, LogLevel> byLogger = new LinkedHashMap<>();
		levels.forEach((name, text) -> byLogger.put(name, LogLevel.valueOf(text)));
		return byLogger;
	}

	/** Strategy chosen by configuration: which {@link LogLayout} a sink uses. */
	public enum Format {
		TEXT, JSON;

		LogLayout newLayout() {
			return this == JSON ? new JsonLayout() : new TextLayout();
		}
	}

	public record Console(@DefaultValue("true") boolean enabled, @DefaultValue("text") Format format) {
	}

	public record File(
			Path path,
			@DefaultValue("text") Format format,
			@DefaultValue("10MB") DataSize maxSize,
			@DefaultValue("30d") Duration maxAge,
			DataSize totalSizeCap,
			@DefaultValue("true") boolean compress,
			ZoneId zone) {

		public File {
			if (maxSize.toBytes() <= 0) {
				throw new IllegalArgumentException("logger-system.file.max-size must be positive: " + maxSize);
			}
			if (maxAge.isNegative()) {
				throw new IllegalArgumentException("logger-system.file.max-age must not be negative: " + maxAge);
			}
			if (totalSizeCap != null && totalSizeCap.toBytes() <= 0) {
				throw new IllegalArgumentException("logger-system.file.total-size-cap must be positive: " + totalSizeCap);
			}
			zone = zone != null ? zone : ZoneId.systemDefault();
		}
	}

	/** For /actuator/health: how long one failure keeps the logging system DEGRADED. */
	public record HealthCheck(@DefaultValue("5m") Duration failureWindow) {

		public HealthCheck {
			if (failureWindow.isZero() || failureWindow.isNegative()) {
				throw new IllegalArgumentException("logger-system.health.failure-window must be positive: " + failureWindow);
			}
		}
	}

	public record Async(
			@DefaultValue("true") boolean enabled,
			@DefaultValue("8192") int capacity,
			@DefaultValue("discard-below-warn") OverflowPolicy overflow) {

		public Async {
			if (capacity < 1) {
				throw new IllegalArgumentException("logger-system.async.capacity must be at least 1: " + capacity);
			}
		}
	}
}
