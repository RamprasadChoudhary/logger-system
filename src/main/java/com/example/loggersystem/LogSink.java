package com.example.loggersystem;

@FunctionalInterface
public interface LogSink {
	void write(LogEvent event);
}
