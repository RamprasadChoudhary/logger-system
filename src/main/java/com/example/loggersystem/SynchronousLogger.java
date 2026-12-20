package com.example.loggersystem;

import java.util.List;

final class SynchronousLogger extends AbstractLogger {

	SynchronousLogger(
			String name,
			LogLevel minimumLevel,
			List<LogSink> sinks,
			MessageFormatter messageFormatter) {
		super(name, minimumLevel, sinks, messageFormatter);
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
