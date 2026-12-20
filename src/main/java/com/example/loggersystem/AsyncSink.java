package com.example.loggersystem;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

/**
 * Decorator that makes any sink asynchronous: callers only put the event on a bounded queue, and
 * ONE background worker thread writes the events to the wrapped sink, in order.
 *
 * <pre>
 * new AsyncSink(new FileLogSink(path), 8192, OverflowPolicy.DISCARD_BELOW_WARN)
 * </pre>
 *
 * <ul>
 * <li><b>Producer-Consumer:</b> every logging thread produces, the single worker consumes. However
 * many loggers share this sink, there is one thread (not one per logger).</li>
 * <li><b>Bounded:</b> the queue has a fixed capacity, so logging can never exhaust memory (NFR-5).
 * What happens when it is full is the {@link OverflowPolicy}'s decision.</li>
 * <li><b>Counted loss:</b> {@link #droppedEvents()} says how many events a policy dropped (NFR-7).</li>
 * <li><b>Fault isolation:</b> if the wrapped sink throws, the error goes to the error handler and the
 * worker carries on with the next event (NFR-6).</li>
 * </ul>
 *
 * {@link #close()} lets the worker deliver everything still queued, then closes the wrapped sink.
 */
public final class AsyncSink implements LogSink {
	private static final AtomicInteger WORKER_NUMBER = new AtomicInteger();
	private static final Consumer<RuntimeException> PRINT_TO_STDERR =
			exception -> exception.printStackTrace(System.err);

	private final LogSink delegate;
	private final int capacity;
	private final BlockingQueue<LogEvent> queue;
	private final OverflowPolicy overflowPolicy;
	private final Consumer<RuntimeException> errorHandler;
	/** LongAdder instead of AtomicLong: many threads add, someone occasionally reads. */
	private final LongAdder droppedEvents = new LongAdder();
	/** Writers share the read lock; close() takes the write lock, so no write can slip in after close. */
	private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
	private final Thread worker;
	private volatile boolean closed;

	public AsyncSink(LogSink delegate, int capacity, OverflowPolicy overflowPolicy) {
		this(delegate, capacity, overflowPolicy, PRINT_TO_STDERR);
	}

	public AsyncSink(
			LogSink delegate,
			int capacity,
			OverflowPolicy overflowPolicy,
			Consumer<RuntimeException> errorHandler) {
		if (capacity < 1) {
			throw new IllegalArgumentException("capacity must be positive");
		}
		this.delegate = Objects.requireNonNull(delegate, "delegate");
		this.capacity = capacity;
		this.queue = new ArrayBlockingQueue<>(capacity);
		this.overflowPolicy = Objects.requireNonNull(overflowPolicy, "overflowPolicy");
		this.errorHandler = Objects.requireNonNull(errorHandler, "errorHandler");
		this.worker = Thread.ofPlatform()
				.name("log-writer-" + WORKER_NUMBER.incrementAndGet())
				.daemon(true)
				.start(this::deliverUntilClosed);
	}

	@Override
	public void write(LogEvent event) {
		Objects.requireNonNull(event, "event");
		lifecycleLock.readLock().lock();
		try {
			if (closed) {
				throw new IllegalStateException("AsyncSink is closed");
			}
			droppedEvents.add(overflowPolicy.enqueue(queue, capacity, event));
		} catch (InterruptedException exception) {
			// Interrupted while waiting for room: give up on this event, count it, and keep the
			// interrupt flag so the caller's own code can still see that it was interrupted.
			Thread.currentThread().interrupt();
			droppedEvents.increment();
		} finally {
			lifecycleLock.readLock().unlock();
		}
	}

	/** How many events the overflow policy has dropped so far. */
	public long droppedEvents() {
		return droppedEvents.sum();
	}

	private void deliverUntilClosed() {
		while (!closed || !queue.isEmpty()) {
			try {
				LogEvent event = queue.poll(100, TimeUnit.MILLISECONDS);
				if (event != null) {
					deliver(event);
				}
			} catch (InterruptedException exception) {
				// Nobody should interrupt this thread; if someone does, keep draining anyway:
				// stopping here would silently lose every event still in the queue.
			}
		}
	}

	private void deliver(LogEvent event) {
		try {
			delegate.write(event);
		} catch (RuntimeException exception) {
			try {
				errorHandler.accept(exception);
			} catch (RuntimeException handlerFailure) {
				exception.addSuppressed(handlerFailure);
				exception.printStackTrace(System.err);
			}
		}
	}

	@Override
	public void close() {
		lifecycleLock.writeLock().lock();
		try {
			if (closed) {
				return;
			}
			closed = true;
		} finally {
			lifecycleLock.writeLock().unlock();
		}

		try {
			worker.join();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while waiting for queued log events to be written", exception);
		}
		delegate.close();
	}
}
