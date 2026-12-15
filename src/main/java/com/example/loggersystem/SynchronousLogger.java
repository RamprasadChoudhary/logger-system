package com.example.loggersystem;

import java.util.List;

final class SynchronousLogger extends AbstractLogger {
	SynchronousLogger(String name, LogLevel minimumLevel, List<LogSink> sinks) {
		super(name, minimumLevel, sinks);
	}

	@Override
	protected void publish(LogEvent event) {
		for (LogSink sink : sinks) {
			sink.write(event);
		}
	}

	@Override
	public void close() {
		closed.set(true);
	}
}
