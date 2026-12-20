package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * JsonLayout writes JSON by hand (no runtime dependency). These tests parse every output with
 * Jackson, a real JSON parser, so any escaping mistake shows up as a parse failure.
 */
class JsonLayoutTests {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final LogLayout layout = new JsonLayout();

	private static LogEvent.Builder event() {
		return new LogEvent.Builder()
				.timestamp(Instant.parse("2026-12-20T10:15:30Z"))
				.threadName("http-1")
				.loggerName("payment")
				.level(LogLevel.INFO)
				.message("Payment received");
	}

	private JsonNode renderAndParse(LogEvent event) {
		String text = layout.render(event);
		assertFalse(text.contains("\n") || text.contains("\r"),
				() -> "A JSON event must stay on one line, but got: " + text);
		return JSON.readTree(text);
	}

	@Test
	void writesTheStandardFields() {
		JsonNode json = renderAndParse(event().build());

		assertEquals("2026-12-20T10:15:30Z", json.get("timestamp").asString());
		assertEquals("INFO", json.get("level").asString());
		assertEquals("payment", json.get("logger").asString());
		assertEquals("http-1", json.get("thread").asString());
		assertEquals("Payment received", json.get("message").asString());
	}

	@Test
	void leavesOutExceptionAndContextWhenThereAreNone() {
		JsonNode json = renderAndParse(event().build());

		assertFalse(json.has("exception"));
		assertFalse(json.has("context"));
	}

	@Test
	void escapesQuotesBackslashesAndLineBreaks() {
		String tricky = "User said \"hi\"\nbye\r\n\tpath C:\\temp";

		JsonNode json = renderAndParse(event().message(tricky).build());

		assertEquals(tricky, json.get("message").asString());
	}

	@Test
	void escapesOtherControlCharacters() {
		String control = "bell\u0007 nul\u0000 escape\u001b";

		JsonNode json = renderAndParse(event().message(control).build());

		assertEquals(control, json.get("message").asString());
	}

	@Test
	void keepsNonAsciiTextAsIs() {
		String text = "Payment of ₹500 received — धन्यवाद";

		JsonNode json = renderAndParse(event().message(text).build());

		assertEquals(text, json.get("message").asString());
	}

	@Test
	void writesTheExceptionAsAnObject() {
		var failure = new IllegalStateException("card \"declined\"", new IllegalArgumentException("expired"));

		JsonNode exception = renderAndParse(event().level(LogLevel.ERROR).throwable(failure).build())
				.get("exception");

		assertEquals("java.lang.IllegalStateException", exception.get("type").asString());
		assertEquals("card \"declined\"", exception.get("message").asString());
		String stackTrace = exception.get("stackTrace").asString();
		assertTrue(stackTrace.contains("\tat "), stackTrace);
		assertTrue(stackTrace.contains("Caused by: java.lang.IllegalArgumentException: expired"), stackTrace);
	}

	@Test
	void writesNullForAnExceptionWithoutMessage() {
		JsonNode exception = renderAndParse(event().throwable(new NullPointerException()).build())
				.get("exception");

		assertTrue(exception.get("message").isNull());
	}

	@Test
	void writesTheContextMapWithEscapedKeysAndValues() {
		JsonNode json = renderAndParse(event()
				.context(Map.of("traceId", "abc-123", "note \"x\"", "line1\nline2"))
				.build());

		assertEquals("abc-123", json.get("context").get("traceId").asString());
		assertEquals("line1\nline2", json.get("context").get("note \"x\"").asString());
	}

	/** Same input, same output: context keys are sorted, so log diffs and tests stay stable. */
	@Test
	void writesContextKeysInSortedOrder() {
		String text = layout.render(event().context(Map.of("b", "2", "c", "3", "a", "1")).build());

		assertTrue(text.contains("\"context\":{\"a\":\"1\",\"b\":\"2\",\"c\":\"3\"}"), text);
	}

	/** End to end: a file of JSON lines, one event per line. */
	@Test
	void worksAsTheLayoutOfAFileSink(@TempDir Path directory) throws IOException {
		Path file = directory.resolve("app.json");

		try (var sink = new FileLogSink(file, new JsonLayout());
				Logger logger = LoggerFactory.create("orders", LoggingMode.SYNCHRONOUS, LogLevel.INFO,
						List.of(sink))) {
			logger.info("Order {} placed", 42);
			logger.error("Order {} failed", 43, new IllegalStateException("out of stock"));
		}

		List<String> lines = Files.readAllLines(file);
		assertEquals(2, lines.size(), () -> "Expected one JSON object per line, got: " + lines);
		assertEquals("Order 42 placed", JSON.readTree(lines.get(0)).get("message").asString());
		assertEquals("out of stock", JSON.readTree(lines.get(1)).get("exception").get("message").asString());
	}
}
