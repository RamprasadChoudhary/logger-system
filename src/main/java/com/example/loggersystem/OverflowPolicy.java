package com.example.loggersystem;

import java.util.concurrent.BlockingQueue;

/**
 * Strategy for an {@link AsyncSink} whose queue is full: wait, or drop something.
 * Chosen per sink, because the right answer depends on what the sink stores:
 *
 * <ul>
 * <li>application logs: {@link #DISCARD_BELOW_WARN}, so logging can never slow requests down;</li>
 * <li>audit logs: {@link #BLOCK}, because a missing audit record is worse than a slow request.</li>
 * </ul>
 *
 * Each constant implements its own behaviour (an enum-based Strategy).
 */
public enum OverflowPolicy {

	/** The caller waits until there is room. Nothing is ever lost; a slow sink slows the app. */
	BLOCK {
		@Override
		int enqueue(BlockingQueue<LogEvent> queue, int capacity, LogEvent event) throws InterruptedException {
			queue.put(event);
			return 0;
		}
	},

	/** The incoming event is dropped. Never waits; during a burst, the newest events are lost. */
	DROP_NEWEST {
		@Override
		int enqueue(BlockingQueue<LogEvent> queue, int capacity, LogEvent event) {
			return queue.offer(event) ? 0 : 1;
		}
	},

	/** The oldest queued event is dropped to make room. Never waits; loses the start of a burst. */
	DROP_OLDEST {
		@Override
		int enqueue(BlockingQueue<LogEvent> queue, int capacity, LogEvent event) {
			int dropped = 0;
			while (!queue.offer(event)) {
				if (queue.poll() != null) {
					dropped++;
				}
			}
			return dropped;
		}
	},

	/**
	 * Once the queue is 80% full, events below WARN are dropped: the last 20% is reserved for WARN
	 * and above, which wait if even that is full. Plentiful, low-value events go first; rare,
	 * valuable ones are kept. (Logback's AsyncAppender does the same by default.)
	 */
	DISCARD_BELOW_WARN {
		@Override
		int enqueue(BlockingQueue<LogEvent> queue, int capacity, LogEvent event) throws InterruptedException {
			if (event.level().isAtLeast(LogLevel.WARN)) {
				queue.put(event);
				return 0;
			}
			int reservedForWarnings = Math.max(1, capacity / 5);
			if (queue.remainingCapacity() <= reservedForWarnings) {
				return 1;
			}
			return queue.offer(event) ? 0 : 1;
		}
	};

	/**
	 * Puts the event on the queue, or not, according to this policy.
	 *
	 * @return how many events were dropped (the new one, or older ones)
	 */
	abstract int enqueue(BlockingQueue<LogEvent> queue, int capacity, LogEvent event) throws InterruptedException;
}
