package com.example.loggersystem.autoconfigure;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import io.micrometer.core.instrument.distribution.pause.PauseDetector;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * Remembers how each timer was configured, after Spring Boot's property filters. Needed because a
 * SimpleMeterRegistry never publishes percentile-histogram buckets: only registries whose buckets can
 * be added up across instances (Prometheus, for one) do. So the tests check what such a registry would
 * be asked to publish.
 */
final class TimerConfigRecordingRegistry extends SimpleMeterRegistry {
	private final Map<Meter.Id, DistributionStatisticConfig> configs = new ConcurrentHashMap<>();

	@Override
	protected Timer newTimer(Meter.Id id, DistributionStatisticConfig config, PauseDetector pauseDetector) {
		configs.put(id, config);
		return super.newTimer(id, config, pauseDetector);
	}

	DistributionStatisticConfig configOf(Timer timer) {
		return configs.get(timer.getId());
	}
}
