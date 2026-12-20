package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** The decorator that puts a filter chain in front of any sink. */
class FilteringSinkTests {

	private static Logger logger(String name, LogSink sink) {
		return LoggerFactory.create(name, LoggingMode.SYNCHRONOUS, LogLevel.DEBUG, List.of(sink));
	}

	@Test
	void writesOnlyWhatTheChainAccepts() {
		var recorded = new RecordingSink();
		var sink = new FilteringSink(recorded, List.of(
				new LoggerNameFilter("org.hibernate", FilterDecision.DENY),
				new MessageRegexFilter(Pattern.compile("/actuator/health"), FilterDecision.DENY)));

		try (Logger hibernate = logger("org.hibernate.SQL", sink);
				Logger web = logger("com.app.web", sink)) {
			hibernate.debug("select * from orders");
			web.info("GET /actuator/health 200");
			web.info("GET /orders 200");
		}

		assertEquals(List.of("GET /orders 200"), recorded.messages());
	}

	@Test
	void withoutFiltersEverythingPassesThrough() {
		var recorded = new RecordingSink();

		try (Logger logger = logger("app", new FilteringSink(recorded, List.of()))) {
			logger.debug("kept");
		}

		assertEquals(List.of("kept"), recorded.messages());
	}

	@Test
	void closingTheDecoratorClosesTheWrappedSink() {
		var closed = new AtomicBoolean();
		LogSink wrapped = new LogSink() {
			@Override
			public void write(LogEvent event) {
			}

			@Override
			public void close() {
				closed.set(true);
			}
		};

		new FilteringSink(wrapped, List.of()).close();

		assertTrue(closed.get(), "wrapped sink was not closed");
	}
}
