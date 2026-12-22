package com.example.loggersystem.autoconfigure;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.springframework.beans.factory.InjectionPoint;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Scope;

import com.example.loggersystem.AsyncSink;
import com.example.loggersystem.DatedArchiveStrategy;
import com.example.loggersystem.LogSink;
import com.example.loggersystem.Logger;
import com.example.loggersystem.LoggerManager;
import com.example.loggersystem.Loggers;
import com.example.loggersystem.MaskingRules;
import com.example.loggersystem.MaskingSink;
import com.example.loggersystem.RetentionPolicy;
import com.example.loggersystem.RollingFileSink;
import com.example.loggersystem.StdoutLogSink;
import com.example.loggersystem.ThrottledErrorHandler;
import com.example.loggersystem.TriggeringPolicy;

/**
 * Gives a Spring Boot app a working {@link LoggerManager} from properties alone (FR-14).
 *
 * <p>This is a thin layer: it only reads {@link LoggerSystemProperties} and calls the core's public
 * API. The core does not know Spring exists (NFR-14), so the same classes work in a plain Java app.
 *
 * <p>Spring Boot finds this class through
 * {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}, not by
 * component scanning, so it works whatever package the app lives in.
 */
@AutoConfiguration
@EnableConfigurationProperties(LoggerSystemProperties.class)
public class LoggerSystemAutoConfiguration {

	/**
	 * Backs off if the app defines its own LoggerManager. Spring calls {@code close()} on shutdown
	 * (inferred for @Bean methods), and only after every bean that depends on the manager has been
	 * closed: the manager then closes its loggers and sinks, which drains the async queues.
	 */
	@Bean
	@ConditionalOnMissingBean
	public LoggerManager loggerManager(LoggerSystemProperties properties) {
		// One handler for the manager, the async sinks and the archive housekeeping, so the
		// throttle sees every failure of this logging system together.
		Consumer<RuntimeException> errorHandler = new ThrottledErrorHandler(System.err);

		// Open every sink first, and only then wrap them, because AsyncSink starts a thread: if the log
		// file cannot be opened, startup fails before any thread exists, so nothing is left running.
		List<LogSink> sinks = new ArrayList<>();
		if (properties.console().enabled()) {
			sinks.add(new StdoutLogSink(System.out, properties.console().format().newLayout()));
		}
		if (properties.file().path() != null) {
			sinks.add(rollingFile(properties.file(), errorHandler));
		}
		if (sinks.isEmpty()) {
			throw new IllegalStateException("logger-system has nowhere to write: set logger-system.console.enabled=true"
					+ " or logger-system.file.path");
		}

		List<LogSink> decorated = sinks.stream().map(sink -> decorate(sink, properties, errorHandler)).toList();
		LoggerManager manager = new LoggerManager(properties.level(), decorated, errorHandler);
		properties.levelsByLogger().forEach(manager::setLevel);
		return manager;
	}

	/**
	 * Lets a class ask for a {@link Logger} in its constructor and get one named after itself.
	 * Asking the container, instead of calling a static factory, shows Spring that the class depends
	 * on the logger manager, so Spring keeps the manager open until that class has shut down.
	 * A new bean per injection point (prototype); the manager still hands out one logger per name.
	 */
	@Bean
	@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
	@ConditionalOnMissingBean
	public Logger logger(LoggerManager manager, InjectionPoint injectionPoint) {
		return manager.getLogger(injectionPoint.getMember().getDeclaringClass());
	}

	/**
	 * Binds every LoggerManager in the context to the static facade ({@link Loggers}) as soon as it is
	 * created, ours or the app's own, so static loggers write where injected ones do. Nothing unbinds
	 * it: once the manager closes, static loggers skip it. Static, because a BeanPostProcessor must
	 * exist before the beans it processes.
	 */
	@Bean
	static BeanPostProcessor staticLoggersBinder() {
		return new BeanPostProcessor() {
			@Override
			public Object postProcessAfterInitialization(Object bean, String beanName) {
				if (bean instanceof LoggerManager manager) {
					Loggers.bind(manager);
				}
				return bean;
			}
		};
	}

	private static LogSink rollingFile(LoggerSystemProperties.File file, Consumer<RuntimeException> errorHandler) {
		RetentionPolicy retention = RetentionPolicy.maxAge(Math.toIntExact(file.maxAge().toDays()));
		if (file.totalSizeCap() != null) {
			retention = RetentionPolicy.allOf(retention, RetentionPolicy.totalSizeCap(file.totalSizeCap().toBytes()));
		}
		DatedArchiveStrategy.Builder archives = DatedArchiveStrategy.builder(file.zone())
				.retention(retention)
				.errorHandler(errorHandler);
		if (file.compress()) {
			archives.compress();
		}
		return new RollingFileSink(file.path(), file.format().newLayout(),
				TriggeringPolicy.anyOf(TriggeringPolicy.daily(file.zone()), TriggeringPolicy.size(file.maxSize().toBytes())),
				archives.build());
	}

	/** Masking inside the async queue, so the worker thread pays for the regexes, not the request thread. */
	private static LogSink decorate(LogSink sink, LoggerSystemProperties properties, Consumer<RuntimeException> errorHandler) {
		LogSink result = properties.masking() ? new MaskingSink(sink, MaskingRules.defaults()) : sink;
		LoggerSystemProperties.Async async = properties.async();
		return async.enabled() ? new AsyncSink(result, async.capacity(), async.overflow(), errorHandler) : result;
	}
}
