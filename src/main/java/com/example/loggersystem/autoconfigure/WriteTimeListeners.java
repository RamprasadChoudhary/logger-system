package com.example.loggersystem.autoconfigure;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongConsumer;

/**
 * Observer: the write times of one sink, passed on to whoever subscribed. Needed because of the order
 * things are built in: the sinks (and their {@link com.example.loggersystem.TimedSink}) are created
 * with the LoggerManager, before Spring binds any meter registry, so the timer they should record into
 * does not exist yet. Each registry subscribes when it is bound; until then the times go nowhere.
 *
 * <p>Copy-on-write list: the worker thread reads it on every write and never locks; a subscriber is
 * added once per registry, at startup.
 */
final class WriteTimeListeners implements LongConsumer {
	private final List<LongConsumer> listeners = new CopyOnWriteArrayList<>();

	void add(LongConsumer listener) {
		listeners.add(Objects.requireNonNull(listener, "listener"));
	}

	@Override
	public void accept(long nanos) {
		for (LongConsumer listener : listeners) {
			listener.accept(nanos);
		}
	}
}
