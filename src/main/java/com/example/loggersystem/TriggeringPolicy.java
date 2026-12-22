package com.example.loggersystem;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

/**
 * Strategy that decides WHEN a {@link RollingFileSink} starts a new file. What happens to the
 * finished file is a separate strategy, {@link RolloverStrategy}, so any trigger can be combined with
 * any way of archiving, without a subclass per combination. (Logback names the same pair
 * TriggeringPolicy and RollingPolicy; Log4j2 TriggeringPolicy and RolloverStrategy.)
 *
 * <p>A policy is a pure function of its arguments: no clock, no file system, no state of its own.
 * That keeps it thread-safe and testable without files. The sink never asks about an empty file,
 * so a policy does not have to check for one.
 */
@FunctionalInterface
public interface TriggeringPolicy {

	/**
	 * @param file      the file being written, never empty
	 * @param next      the event about to be written
	 * @param nextBytes the size of that event once rendered, in bytes
	 * @return true to start a new file BEFORE {@code next} is written
	 */
	boolean isTriggered(ActiveFile file, LogEvent next, long nextBytes);

	/**
	 * Starts a new file when the next event would make this one larger than {@code maxBytes}. Checking
	 * before writing keeps every file within the limit, unless one event alone is bigger than it.
	 */
	static TriggeringPolicy size(long maxBytes) {
		if (maxBytes <= 0) {
			throw new IllegalArgumentException("maxBytes must be positive: " + maxBytes);
		}
		return (file, next, nextBytes) -> file.size() + nextBytes > maxBytes;
	}

	/**
	 * Starts a new file with the first event of a new calendar day in {@code zone}. It uses the event's
	 * own timestamp, not the clock: an event logged at 23:59:59 that reaches the file after midnight
	 * (it waited in an AsyncSink queue) still belongs to yesterday. An older event arriving after
	 * today's file started stays in today's file rather than starting another one.
	 */
	static TriggeringPolicy daily(ZoneId zone) {
		Objects.requireNonNull(zone, "zone");
		return (file, next, nextBytes) -> LocalDate.ofInstant(next.timestamp(), zone)
				.isAfter(LocalDate.ofInstant(file.startedAt(), zone));
	}

	/** Composite: starts a new file when any of the policies would, e.g. every day, or sooner at 10 MB. */
	static TriggeringPolicy anyOf(TriggeringPolicy... policies) {
		List<TriggeringPolicy> all = List.of(policies);
		if (all.isEmpty()) {
			throw new IllegalArgumentException("anyOf needs at least one policy");
		}
		return (file, next, nextBytes) -> all.stream().anyMatch(policy -> policy.isTriggered(file, next, nextBytes));
	}
}
