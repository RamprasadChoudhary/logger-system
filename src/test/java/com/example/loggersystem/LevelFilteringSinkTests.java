package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

/** The Decorator: adds a per-sink minimum level around any existing sink. */
class LevelFilteringSinkTests {

	private static LogEvent event(LogLevel level) {
		return new LogEvent.Builder().level(level).loggerName("app").message(level + " message").build();
	}

	@Test
	void passesEventsAtOrAboveTheMinimumLevelAndDropsTheRest() {
		var wrapped = new RecordingSink();
		var sink = new LevelFilteringSink(wrapped, LogLevel.WARN);

		sink.write(event(LogLevel.DEBUG));
		sink.write(event(LogLevel.INFO));
		sink.write(event(LogLevel.WARN));
		sink.write(event(LogLevel.ERROR));

		assertEquals(List.of(LogLevel.WARN, LogLevel.ERROR), wrapped.levels());
	}

	/** FR-5: the console shows everything from DEBUG, the file keeps only WARN and above. */
	@Test
	void eachSinkOfOneLoggerCanHaveItsOwnLevel() {
		var console = new RecordingSink();
		var file = new RecordingSink();

		try (Logger logger = LoggerFactory.create("app", LoggingMode.SYNCHRONOUS, LogLevel.DEBUG,
				List.of(console, new LevelFilteringSink(file, LogLevel.WARN)))) {
			logger.debug("cache miss");
			logger.info("order placed");
			logger.warn("stock low");
		}

		assertEquals(List.of("cache miss", "order placed", "stock low"), console.messages());
		assertEquals(List.of("stock low"), file.messages());
	}

	/** Decorators stack: the stricter wrapper wins. */
	@Test
	void decoratorsCanWrapEachOther() {
		var wrapped = new RecordingSink();
		var sink = new LevelFilteringSink(new LevelFilteringSink(wrapped, LogLevel.INFO), LogLevel.ERROR);

		sink.write(event(LogLevel.WARN));
		sink.write(event(LogLevel.ERROR));

		assertEquals(List.of(LogLevel.ERROR), wrapped.levels());
	}

	/** Like java.io: closing the wrapper closes what it wraps (the decorator took ownership). */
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

		new LevelFilteringSink(wrapped, LogLevel.INFO).close();

		assertTrue(closed.get(), "wrapped sink was not closed");
	}
}
