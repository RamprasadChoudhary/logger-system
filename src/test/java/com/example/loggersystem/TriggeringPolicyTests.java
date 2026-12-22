package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A triggering policy is a pure function: give it the file and the next event, it answers yes or no.
 * No files, no clock, no threads are needed to test it.
 */
class TriggeringPolicyTests {

	private static final Path FILE = Path.of("logs/app.log");
	private static final LogEvent ANY_EVENT = eventAt("2026-12-21T10:00:00Z");

	private static ActiveFile file(long size, String startedAt) {
		return new ActiveFile(FILE, size, Instant.parse(startedAt));
	}

	private static LogEvent eventAt(String timestamp) {
		return new LogEvent.Builder()
				.timestamp(Instant.parse(timestamp))
				.level(LogLevel.INFO)
				.loggerName("test")
				.message("m")
				.build();
	}

	@Nested
	class BySize {
		private final TriggeringPolicy tenBytes = TriggeringPolicy.size(10);

		@Test
		void anEventThatStillFitsDoesNotStartANewFile() {
			assertFalse(tenBytes.isTriggered(file(6, "2026-12-21T09:00:00Z"), ANY_EVENT, 4), "6 + 4 = 10 still fits");
		}

		@Test
		void anEventThatWouldPassTheLimitStartsANewFileFirst() {
			assertTrue(tenBytes.isTriggered(file(6, "2026-12-21T09:00:00Z"), ANY_EVENT, 5), "6 + 5 = 11 does not fit");
		}

		@ParameterizedTest
		@ValueSource(longs = { 0, -1 })
		void rejectsALimitThatIsNotPositive(long maxBytes) {
			assertThrows(IllegalArgumentException.class, () -> TriggeringPolicy.size(maxBytes));
		}
	}

	@Nested
	class Daily {
		private final TriggeringPolicy daily = TriggeringPolicy.daily(ZoneOffset.UTC);

		@Test
		void anEventOnTheSameDayDoesNotStartANewFile() {
			assertFalse(daily.isTriggered(file(100, "2026-12-21T00:00:01Z"), eventAt("2026-12-21T23:59:59Z"), 1));
		}

		@Test
		void theFirstEventOfANewDayStartsANewFile() {
			assertTrue(daily.isTriggered(file(100, "2026-12-21T23:59:59Z"), eventAt("2026-12-22T00:00:01Z"), 1));
		}

		/** A slow thread (or a queue) can deliver an event from before midnight after today's file started. */
		@Test
		void anOlderEventArrivingLateDoesNotStartANewFile() {
			assertFalse(daily.isTriggered(file(100, "2026-12-22T00:00:01Z"), eventAt("2026-12-21T23:59:59Z"), 1));
		}

		/** 23:30 and 00:30 UTC are two different days in London, but 05:00 and 06:00 on the same day in India. */
		@Test
		void theDayBoundaryFollowsTheConfiguredZone() {
			ActiveFile startedLateEvening = file(100, "2026-12-21T23:30:00Z");
			LogEvent anHourLater = eventAt("2026-12-22T00:30:00Z");

			assertTrue(TriggeringPolicy.daily(ZoneOffset.UTC).isTriggered(startedLateEvening, anHourLater, 1));
			assertFalse(TriggeringPolicy.daily(ZoneId.of("Asia/Kolkata")).isTriggered(startedLateEvening, anHourLater, 1));
		}
	}

	/** Composite: several policies behave as one. */
	@Nested
	class AnyOf {
		private final TriggeringPolicy never = (file, next, nextBytes) -> false;
		private final TriggeringPolicy always = (file, next, nextBytes) -> true;
		private final ActiveFile file = file(100, "2026-12-21T09:00:00Z");

		@Test
		void startsANewFileWhenAnyPolicyWould() {
			assertTrue(TriggeringPolicy.anyOf(never, always).isTriggered(file, ANY_EVENT, 1));
		}

		@Test
		void keepsTheFileWhenNoPolicyWould() {
			assertFalse(TriggeringPolicy.anyOf(never, never).isTriggered(file, ANY_EVENT, 1));
		}

		/** The usual production setup: a new file every day, and sooner if one day's file gets too big. */
		@Test
		void dailyOrBySize() {
			TriggeringPolicy dailyOrTenBytes = TriggeringPolicy.anyOf(
					TriggeringPolicy.daily(ZoneOffset.UTC), TriggeringPolicy.size(10));

			assertFalse(dailyOrTenBytes.isTriggered(file(5, "2026-12-21T09:00:00Z"), eventAt("2026-12-21T10:00:00Z"), 5));
			assertTrue(dailyOrTenBytes.isTriggered(file(5, "2026-12-21T09:00:00Z"), eventAt("2026-12-21T10:00:00Z"), 6));
			assertTrue(dailyOrTenBytes.isTriggered(file(5, "2026-12-21T09:00:00Z"), eventAt("2026-12-22T10:00:00Z"), 1));
		}

		@Test
		void needsAtLeastOnePolicy() {
			assertThrows(IllegalArgumentException.class, TriggeringPolicy::anyOf);
		}
	}
}
