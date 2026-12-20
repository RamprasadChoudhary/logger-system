package com.example.loggersystem;

import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

final class AsynchronousLogger extends AbstractLogger {
	private final BlockingQueue<LogEvent> queue;
	private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
	private final Consumer<RuntimeException> errorHandler;
	private final Thread worker;

	AsynchronousLogger(
			String name,
			LogLevel minimumLevel,
			List<LogSink> sinks,
			int queueCapacity,
			Consumer<RuntimeException> errorHandler,
			MessageFormatter messageFormatter) {
		super(name, minimumLevel, sinks, messageFormatter);
		this.queue = new ArrayBlockingQueue<>(queueCapacity);
		this.errorHandler = errorHandler;
		this.worker = new Thread(this::drainQueue, "logger-" + name);
		this.worker.setDaemon(true);
		this.worker.start();
	}

	@Override
	protected void publish(LogEvent event) {
		lifecycleLock.readLock().lock();
		try {
			ensureOpen();
			try {
				queue.put(event);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("Interrupted while enqueueing log event", exception);
			}
		} finally {
			lifecycleLock.readLock().unlock();
		}
	}

	private void drainQueue() {
		while (!closed.get() || !queue.isEmpty()) {
			try {
				LogEvent event = queue.poll(100, TimeUnit.MILLISECONDS);
				if (event != null) {
					writeToSinks(event);
				}
			} catch (InterruptedException exception) {
				if (!closed.get()) {
					Thread.currentThread().interrupt();
					return;
				}
			}
		}
	}

	private void writeToSinks(LogEvent event) {
		for (LogSink sink : sinks) {
			try {
				sink.write(event);
			} catch (RuntimeException exception) {
				try {
					errorHandler.accept(exception);
				} catch (RuntimeException handlerException) {
					exception.addSuppressed(handlerException);
					exception.printStackTrace(System.err);
				}
			}
		}
	}

	@Override
	public void close() {
		lifecycleLock.writeLock().lock();
		try {
			closed.set(true);
		} finally {
			lifecycleLock.writeLock().unlock();
		}
		if (Thread.currentThread() == worker) {
			return;
		}
		try {
			worker.join();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while waiting for logger to flush", exception);
		}
	}
}
