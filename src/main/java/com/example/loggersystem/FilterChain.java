package com.example.loggersystem;

import java.util.List;

/**
 * Chain of Responsibility over a list of filters, asked in order:
 *
 * <ul>
 * <li>the first ACCEPT keeps the event and stops the chain;</li>
 * <li>the first DENY drops the event and stops the chain;</li>
 * <li>NEUTRAL passes the event on to the next filter;</li>
 * <li>if every filter is NEUTRAL (or there are none), the event is kept.</li>
 * </ul>
 *
 * The filters don't know about each other; only this class knows the order. Immutable.
 */
public final class FilterChain {
	private final List<LogFilter> filters;

	public FilterChain(List<LogFilter> filters) {
		this.filters = List.copyOf(filters);
	}

	public boolean accepts(LogEvent event) {
		for (LogFilter filter : filters) {
			switch (filter.decide(event)) {
				case ACCEPT -> {
					return true;
				}
				case DENY -> {
					return false;
				}
				case NEUTRAL -> {
					// no opinion: ask the next filter
				}
			}
		}
		return true;
	}
}
