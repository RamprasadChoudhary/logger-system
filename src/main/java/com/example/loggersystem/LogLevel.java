package com.example.loggersystem;

import java.util.List;
import java.util.Objects;

public final class LogLevel {
	public static final LogLevel TRACE = new LogLevel(100, "TRACE");
	public static final LogLevel DEBUG = new LogLevel(200, "DEBUG");
	public static final LogLevel INFO = new LogLevel(300, "INFO");
	public static final LogLevel WARN = new LogLevel(400, "WARN");
	public static final LogLevel ERROR = new LogLevel(500, "ERROR");
	public static final LogLevel FATAL = new LogLevel(600, "FATAL");
	/**
	 * Not a level to log at, only a threshold: a logger set to OFF writes nothing, FATAL included.
	 * Possible without touching the other levels because levels are numbers (as in Logback).
	 */
	public static final LogLevel OFF = new LogLevel(Integer.MAX_VALUE, "OFF");

	/** Declared after the constants, so they already exist when this list is built. */
	private static final List<LogLevel> ALL = List.of(TRACE, DEBUG, INFO, WARN, ERROR, FATAL, OFF);

	/** Every level from lowest to OFF, like an enum's values(). Immutable. */
	public static List<LogLevel> values() {
		return ALL;
	}

	/**
	 * Reads a level from text, ignoring case and surrounding spaces: "info" and " INFO " give INFO.
	 * The name {@code valueOf} is deliberate: Spring converts configuration text to any class with a
	 * static {@code valueOf(String)}, so {@code logger-system.level=warn} needs no extra converter.
	 */
	public static LogLevel valueOf(String name) {
		Objects.requireNonNull(name, "name");
		String wanted = name.trim();
		for (LogLevel level : ALL) {
			if (level.name.equalsIgnoreCase(wanted)) {
				return level;
			}
		}
		throw new IllegalArgumentException("Unknown log level '" + name + "'; use one of "
				+ String.join(", ", ALL.stream().map(LogLevel::getName).toList()));
	}

	private final int level;
	private final String name;

	private LogLevel(int level, String name) {
		this.level = level;
		this.name = name;
	}

	public boolean isAtLeast(LogLevel other) {
		Objects.requireNonNull(other, "other");
		return this.level >= other.getLevel();
	}

	public int getLevel() {
		return level;
	}

	public String getName() {
		return name;
	}

	@Override
	public String toString() {
		return name;
	}
}
