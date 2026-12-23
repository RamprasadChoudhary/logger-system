package com.example.loggersystem.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.results.RunResult;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.RunnerException;
import org.openjdk.jmh.runner.options.Options;
import org.openjdk.jmh.runner.options.OptionsBuilder;
import org.openjdk.jmh.runner.options.TimeValue;
import org.openjdk.jmh.runner.options.VerboseMode;

/**
 * Benchmarks nobody runs stop working without anyone noticing. This runs each one once, very briefly,
 * inside the test JVM: it proves they still compile and run without errors, not how fast anything is.
 */
class LoggingBenchmarkTests {

	@Test
	void everyBenchmarkRuns() throws RunnerException {
		Options smokeRun = new OptionsBuilder()
				.include(LoggingBenchmark.class.getName() + "\\.")
				.forks(0)
				.warmupIterations(0)
				.measurementIterations(1)
				.measurementTime(TimeValue.milliseconds(50))
				.shouldFailOnError(true)
				.verbosity(VerboseMode.SILENT)
				.build();

		Collection<RunResult> results = new Runner(smokeRun).run();

		Set<String> ran = results.stream().map(result -> result.getParams().getBenchmark()).collect(Collectors.toSet());
		Set<String> declared = Arrays.stream(LoggingBenchmark.class.getMethods())
				.filter(method -> method.isAnnotationPresent(Benchmark.class))
				.map(method -> LoggingBenchmark.class.getName() + "." + method.getName())
				.collect(Collectors.toSet());
		assertEquals(declared, ran);
	}
}
