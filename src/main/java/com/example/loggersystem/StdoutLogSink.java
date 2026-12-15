package com.example.loggersystem;

import java.io.PrintStream;
import java.util.Objects;

public final class StdoutLogSink implements LogSink {
	private final PrintStream output;

	public StdoutLogSink() {
		this(System.out);
	}

	public StdoutLogSink(PrintStream output) {
		this.output = Objects.requireNonNull(output, "output");
	}

	@Override
	public synchronized void write(LogEvent event) {
		output.printf("%s [%s] [%s] [%s] %s%n",
				event.timestamp(),
				event.level(),
				event.loggerName(),
				event.threadName(),
				event.message());
	}
}
