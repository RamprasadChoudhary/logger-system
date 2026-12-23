package com.example.loggersystem.autoconfigure;

import java.util.List;
import java.util.Map;

import com.example.loggersystem.AsyncSink;
import com.example.loggersystem.CountingErrorHandler;
import com.example.loggersystem.LogSink;

/**
 * The sinks the auto-configuration built from the properties, kept as a bean so metrics can watch
 * the async queues, the write times and the failure count.
 *
 * <p>Deliberately not closeable (no close() method), so Spring never closes these sinks itself. The
 * LoggerManager owns them and closes them after every bean that logs; if Spring closed them too, it
 * could close them while a bean is still logging during shutdown.
 *
 * @param sinks what the loggers write to, in order
 * @param queues the async sinks among them, by name ("console", "file"); empty when async is off
 * @param writeTimes how long each sink's writes take, by the same names, for the meter registries to subscribe to
 * @param errorHandler shared by the manager, the async workers and the archive housekeeping
 */
record LoggerSystemSinks(List<LogSink> sinks, Map<String, AsyncSink> queues, Map<String, WriteTimeListeners> writeTimes,
		CountingErrorHandler errorHandler) {

	LoggerSystemSinks {
		sinks = List.copyOf(sinks);
		queues = Map.copyOf(queues);
		writeTimes = Map.copyOf(writeTimes);
	}
}
