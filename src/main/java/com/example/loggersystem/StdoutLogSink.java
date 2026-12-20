package com.example.loggersystem;

import java.io.PrintStream;
import java.util.Objects;

/**
 * Writes each event to a {@link PrintStream} (the console by default).
 * What the text looks like is the injected {@link LogLayout}'s job, not this class's.
 */
public final class StdoutLogSink implements LogSink {
	private final PrintStream output;
	private final LogLayout layout;

	public StdoutLogSink() {
		this(System.out);
	}

	public StdoutLogSink(PrintStream output) {
		this(output, new TextLayout());
	}

	public StdoutLogSink(PrintStream output, LogLayout layout) {
		this.output = Objects.requireNonNull(output, "output");
		this.layout = Objects.requireNonNull(layout, "layout");
	}

	@Override
	public void write(LogEvent event) {
		// Render first, outside any lock. Then a single println call: PrintStream makes each call
		// atomic, so an event (stack trace included) never interleaves with another thread's.
		String text = layout.render(event);
		output.println(text);
	}
}
