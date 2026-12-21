package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

class MaskingSinkTests {
	private final RecordingSink recording = new RecordingSink();
	private final IllegalStateException failure = new IllegalStateException("card declined");

	private LogEvent event(String message, Map<String, String> context) {
		return new LogEvent.Builder()
				.timestamp(Instant.parse("2026-12-21T10:15:30Z"))
				.threadName("http-1")
				.loggerName("payments")
				.level(LogLevel.WARN)
				.message(message)
				.throwable(failure)
				.context(context)
				.build();
	}

	@Test
	void masksTheMessageBeforeTheWrappedSinkSeesIt() {
		var sink = new MaskingSink(recording, MaskingRules.defaults());

		sink.write(event("user ram@example.com paid with 4111 1111 1111 1111", Map.of()));

		assertEquals("user r***@example.com paid with **** **** **** 1111", recording.single().message());
	}

	@Test
	void masksContextValuesToo() {
		var sink = new MaskingSink(recording, MaskingRules.defaults());

		sink.write(event("login", Map.of("user", "ram@example.com", "requestId", "abc-123")));

		assertEquals(Map.of("user", "r***@example.com", "requestId", "abc-123"), recording.single().context());
	}

	@Test
	void keepsEveryOtherField() {
		var sink = new MaskingSink(recording, MaskingRules.defaults());
		LogEvent original = event("user ram@example.com", Map.of());

		sink.write(original);

		LogEvent masked = recording.single();
		assertEquals(original.timestamp(), masked.timestamp());
		assertEquals(original.level(), masked.level());
		assertEquals(original.loggerName(), masked.loggerName());
		assertEquals(original.threadName(), masked.threadName());
		assertSame(original.throwable(), masked.throwable());
	}

	/** Most events contain nothing sensitive: pass them on as they are, without building a copy. */
	@Test
	void passesTheSameEventOnWhenNothingNeedsMasking() {
		var sink = new MaskingSink(recording, MaskingRules.defaults());
		LogEvent clean = event("order 42 shipped", Map.of("requestId", "abc-123"));

		sink.write(clean);

		assertSame(clean, recording.single());
	}

	/** FR-10 "per sink": the application file is masked, the locked-down audit sink keeps everything. */
	@Test
	void maskingIsChosenPerSink() {
		var file = new RecordingSink();
		var audit = new RecordingSink();

		try (Logger logger = LoggerFactory.create("payments", LogLevel.INFO,
				List.of(new MaskingSink(file, MaskingRules.defaults()), audit))) {
			logger.info("refund to {}", "ram@example.com");
		}

		assertEquals("refund to r***@example.com", file.single().message());
		assertEquals("refund to ram@example.com", audit.single().message());
	}

	/**
	 * Q2: decorator order decides which thread pays. AsyncSink OUTSIDE MaskingSink means the regexes
	 * run on the worker, so the request thread only enqueues.
	 */
	@Test
	void insideAnAsyncSinkTheMaskingRunsOnTheWorkerThread() {
		List<String> maskingThreads = Collections.synchronizedList(new ArrayList<>());
		MaskingRule recordingThread = text -> {
			maskingThreads.add(Thread.currentThread().getName());
			return text;
		};

		try (var async = new AsyncSink(new MaskingSink(recording, recordingThread), 8, OverflowPolicy.BLOCK)) {
			async.write(event("payment received", Map.of()));
		}

		assertEquals(1, maskingThreads.size());
		assertTrue(maskingThreads.get(0).startsWith("log-writer-"), maskingThreads::toString);
	}

	/** Fail closed: if masking breaks, write nothing rather than the unmasked text. */
	@Test
	void aBrokenRuleWritesNothingAndReportsTheFailure() {
		MaskingRule broken = text -> {
			throw new IllegalStateException("bad pattern");
		};
		var sink = new MaskingSink(recording, broken);

		assertThrows(IllegalStateException.class, () -> sink.write(event("ram@example.com", Map.of())));
		assertTrue(recording.events().isEmpty());
	}

	/** Decorators own what they wrap. */
	@Test
	void closeClosesTheWrappedSink() {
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

		new MaskingSink(wrapped, MaskingRules.defaults()).close();

		assertTrue(closed.get());
	}
}
