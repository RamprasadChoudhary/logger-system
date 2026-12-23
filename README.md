# Advanced Logger System — Java + Spring Boot

A learning project: build a production-style logging library from scratch, and use it to learn
**Low-Level Design (LLD)**, **design patterns**, **SOLID**, and **concurrency** in Java 21 / Spring Boot 4.

> Think of it as building a small version of Logback / Log4j2: the app calls `logger.info(...)`
> and the system decides whether to record it, how to format it, where to send it, and when.

**Status (2026-12-23):** every phase of the roadmap is done. §8 lists what was built and the gaps that
remain; §9 has the benchmark results.

---

## 1. Problem Statement

Applications need to record what happens at runtime (requests, errors, business events) so engineers
can debug, audit and monitor them. Writing `System.out.println` everywhere doesn't scale: no levels,
no files, no structure, it blocks the request thread, and it can leak sensitive data.

We need a reusable logger that is **fast on the caller's thread**, **configurable without code changes**,
**extensible to new destinations**, and **safe under concurrency and failure**.

---

## 2. Actors & Core Vocabulary

| Term | Meaning |
|------|---------|
| **Client code** | Application code that calls `logger.info(...)` |
| **Logger** | Named entry point (e.g. `com.app.payment.PaymentService`) |
| **LogLevel** | Severity: `TRACE < DEBUG < INFO < WARN < ERROR < FATAL`, plus `OFF` (a threshold that turns a logger off; no event has it) |
| **LogEvent** | Immutable record of one log call (time, level, message, thread, context, exception) |
| **Filter** | Decides whether an event continues (by level, logger name, content…) |
| **Formatter / Layout** | Turns a `LogEvent` into text or JSON |
| **Sink / Appender** | Destination: console, file, DB, HTTP, Kafka… |
| **LoggerManager / Registry** | Creates, caches and configures loggers |
| **MDC (context)** | Per-request key/values such as `traceId`, `userId` attached to every event |

---

## 3. Functional Requirements

### FR-1 Log levels
- Support levels `TRACE, DEBUG, INFO, WARN, ERROR, FATAL` with a strict ordering.
- Each logger has a **minimum level**; events below it are discarded.
- Convenience methods: `trace()`, `debug()`, `info()`, `warn()`, `error()`, `fatal()`.
- `isEnabled(level)` check so callers can skip expensive work.

### FR-2 Named & hierarchical loggers
- Get a logger by name or class: `LoggerManager.getLogger(PaymentService.class)`.
- Same name ⇒ **same instance** (cached).
- Names form a hierarchy by dots (`com.app` is the parent of `com.app.payment`).
  A logger without its own level **inherits** it from the nearest ancestor, ending at the **root logger**.

### FR-3 Message API
- Plain messages: `info("Server started")`.
- Parameterized messages: `info("User {} paid {}", userId, amount)` — formatting happens **only if** the level is enabled.
- Lazy messages: `debug(() -> expensiveDump())`.
- Exceptions: `error("Payment failed", ex)` records the full stack trace.

### FR-4 Log event model
Each `LogEvent` captures: timestamp, level, logger name, thread name, message, optional throwable,
context map (MDC) and optional structured key/values. Events are **immutable**.

### FR-5 Multiple sinks (destinations)
- One logger can write to **many sinks** at once.
- Built-in sinks: **Console**, **File**, **Rolling File**.
- Stretch sinks: **Database**, **HTTP/webhook**, **Kafka**, **in-memory ring buffer** (for tests / a "recent logs" API).
- Each sink has its **own minimum level** and **own formatter** (e.g. console = pretty text at DEBUG, file = JSON at INFO).
- New sinks can be added **without modifying existing code**.

### FR-6 Formatting
- **Pattern formatter**: e.g. `%d{ISO8601} [%thread] %level %logger - %msg%n`.
- **JSON formatter** for log aggregation tools (ELK, Loki, Cloud Logging).
- Formatter is pluggable per sink.

### FR-7 Filters
- Filters attached to a logger or a sink: by level, by logger name prefix, by message content/regex, by MDC value.
- Filters can be **chained**; each one can ACCEPT, DENY or pass to the next (NEUTRAL).

### FR-8 Sync & async modes
- **Synchronous**: the caller's thread writes to the sinks.
- **Asynchronous**: the caller only enqueues; background worker(s) write to sinks.
- Bounded queue with a configurable **overflow policy**: `BLOCK`, `DROP_NEWEST`, `DROP_OLDEST`,
  `DISCARD_BELOW_WARN` (never drop WARN/ERROR), or `FALLBACK_TO_SYNC`.

### FR-9 Contextual logging (MDC)
- `LogContext.put("traceId", ...)` attaches values to every event from that thread.
- Context must be **captured at log time** so it survives the hop to the async worker.
- Spring integration: a web filter generates/reads a `traceId` per HTTP request and clears it afterwards.

### FR-10 Sensitive-data masking
- Mask PII before it reaches any sink: emails, phone numbers, card numbers, passwords/tokens.
- Masking rules are configurable and can be turned on per sink.

### FR-11 File rotation & retention
- Rotate by **size** (e.g. 10 MB) and/or **time** (daily).
- Keep at most N files / N days; optionally gzip old files.

### FR-12 Configuration
- Configure via `application.yml` / `application.properties` (levels per logger, sinks, formatters, async settings).
- Also configurable programmatically (builder API).
- **Change log levels at runtime** without restart (REST/Actuator endpoint).

### FR-13 Lifecycle
- `flush()` and `close()`; on application shutdown, **drain the queue and flush all sinks**.
- Logging after close is rejected or ignored in a defined way.

### FR-14 Spring Boot integration
- Auto-configuration so a Spring app gets a working logger from properties alone.
- Loggers injectable as beans or obtained statically.
- Actuator endpoint(s): view/change levels, view logger health and metrics.

### FR-15 Self-monitoring
- Metrics: events logged per level, events dropped, queue size, sink failures, write latency.
- The logger must report its **own** errors (e.g. disk full) on a fallback channel (`System.err`).

---

## 4. Non-Functional Requirements

| # | Quality | Requirement (target) |
|---|---------|----------------------|
| NFR-1 | **Low latency** | Disabled-level call ≈ zero cost (no string building). Async enqueue p99 < 50 µs. |
| NFR-2 | **Throughput** | Async mode handles ≥ 100k events/sec on a laptop with a file sink. |
| NFR-3 | **Thread safety** | Safe for many threads logging at once; no interleaved/corrupted lines. |
| NFR-4 | **Ordering** | Events from the **same thread** appear in the order they were logged. |
| NFR-5 | **Bounded memory** | Queue and buffers are bounded; logging can never cause `OutOfMemoryError`. |
| NFR-6 | **Fault isolation** | A failing sink must not crash the app, block other sinks, or throw into client code. |
| NFR-7 | **Reliability** | No loss on graceful shutdown. Loss under overload is only what the chosen policy allows, and it is counted. |
| NFR-8 | **Extensibility** | New sink / formatter / filter = new class, no edits to core (Open/Closed Principle). |
| NFR-9 | **Configurability** | Behaviour changes by config, including at runtime. |
| NFR-10 | **Observability** | The logger exposes its own metrics and health. |
| NFR-11 | **Security** | PII masked; log files created with restrictive permissions; no log injection (escape newlines in user input). |
| NFR-12 | **Testability** | Every component testable in isolation (in-memory sink, fake clock). |
| NFR-13 | **Maintainability** | Small single-responsibility classes; public API separate from internals. |
| NFR-14 | **Portability** | Core library has no Spring dependency; Spring module is a thin adapter on top. |

---

## 5. Out of Scope (for now)

- Building a log storage/search cluster (that's ELK/Loki's job; we only *ship* logs to them).
- Distributed tracing (OpenTelemetry) beyond carrying a `traceId`.
- Full SLF4J compatibility (possible stretch goal via an Adapter).

---

## 6. Design Patterns & Principles Used

Where each pattern ended up in the code. Two patterns from the original plan were left out on purpose.

| Pattern / Principle | Where it is in the code |
|---------------------|-------------------------|
| **SOLID** | Small classes with one job each. A new sink, layout, filter or policy is a new class (Open/Closed) |
| **Facade** | `Logger` hides events, filters, sinks and queues; `Loggers` gives static access |
| **Factory / Factory Method** | `LoggerFactory`, `MaskingRules`, `TriggeringPolicy.size()/daily()`, `RetentionPolicy.maxAge()/maxFiles()/totalSizeCap()` |
| **Builder** | `LogEvent.Builder`, `DatedArchiveStrategy.builder()` |
| **Strategy** | `LogLayout` (text / JSON), `MessageFormatter`, `OverflowPolicy`, `TriggeringPolicy`, `RolloverStrategy`, `RetentionPolicy`, `MaskingRule` |
| **Chain of Responsibility** | `FilterChain` (ACCEPT / DENY / NEUTRAL) |
| **Decorator** | Sinks that wrap a sink: `AsyncSink`, `MaskingSink`, `FilteringSink`, `LevelFilteringSink`, `TimedSink`; also `CountingErrorHandler` |
| **Composite** | `TriggeringPolicy.anyOf()`, `RetentionPolicy.allOf()`, `CompositeLoggingSystem` |
| **Template Method** | `AbstractLogger`: a fixed flow (check level → build event → publish); subclasses implement `publish` |
| **Producer–Consumer** | `AsyncSink`: bounded queue + one worker thread per sink |
| **Observer** | `WriteTimeListeners`: each metrics registry subscribes to the write times of a sink |
| **Adapter** | `LoggerManagerLoggingSystem` (to Spring's `LoggingSystem`), `LoggerSystemMeterBinder` (to Micrometer) |
| **Proxy** | `StaticLogger`: looks up the current real logger on every call |
| **Immutability / Flyweight** | Immutable `LogEvent` and `ThrowableInfo`; shared `LogLevel` constants |
| **Bulkhead** | `SynchronousLogger`: one failing sink does not stop the others |
| **Thread confinement** | `DatedArchiveStrategy`: one housekeeping thread does retention and gzip, so they need no lock |
| **Fitness functions** | `CoreHasNoSpringDependencyTests`, `AutoConfigurationRegistrationTests`: tests that enforce design rules |
| ~~Singleton~~ (not used) | `LoggerManager` is a plain class, one per app (a Spring bean). A global Singleton would break tests and two Spring contexts in one JVM |
| ~~Null Object~~ (not used) | Nothing needed it: before a manager exists, `Loggers` falls back to `System.err` instead of doing nothing |

---

## 7. Learning Roadmap (phases)

All phases are done. The concepts column is the original plan; §6 shows what was actually used.

| Phase | Goal | Main concepts | Status |
|-------|------|---------------|--------|
| 0 | Review the existing v0 code against these requirements | Gap analysis, SOLID smells | ✅ |
| 1 | Clean core API: `Logger`, `LogLevel`, `LogEvent` | Facade, Immutability, Builder | ✅ |
| 2 | Sinks + formatters | Strategy, Observer, Open/Closed | ✅ |
| 3 | Filters | Chain of Responsibility | ✅ |
| 4 | Logger registry + hierarchy | Singleton, Factory, Composite | ✅ |
| 5 | Async engine + overflow policies | Producer–Consumer, concurrency, back-pressure | ✅ |
| 6 | MDC context, masking | ThreadLocal, Decorator | ✅ |
| 7 | Rolling files & retention | Strategy, file I/O | ✅ |
| 8 | Spring Boot auto-config, Actuator, runtime levels | Dependency Injection, Adapter | ✅ |
| 9 | Metrics, tests, benchmark | Observability, JMH | ✅ |

---

## 8. Current State

- **Core library:** `com.example.loggersystem`. Plain Java 21, no Spring.
- **Spring Boot adapter:** `com.example.loggersystem.autoconfigure`. It adds auto-configuration, runtime
  levels through Actuator, metrics and health.
- **Tests:** `./mvnw clean test` runs 407 tests. 4 of them are skipped on purpose.

### Use it in a Spring Boot app

Add settings under `logger-system` (every one is optional):

```yaml
logger-system:
  level: INFO                       # the root level
  levels:
    com.example.payments: DEBUG     # per logger name, inherited by dotted children
  masking: true                     # cards, emails, secrets (on by default)
  console:
    enabled: true
    format: text                    # or json
  file:
    path: logs/app.log              # no path, no file
    format: json
    max-size: 10MB                  # a new file every day, and sooner at this size
    max-age: 30d                    # days of archives to keep
    total-size-cap: 5GB             # never more archives than this
    compress: true                  # gzip archives in the background
  async:
    enabled: true
    capacity: 8192
    overflow: discard-below-warn    # or block, drop-newest, drop-oldest
  health:
    failure-window: 5m              # DEGRADED while a sink failed this recently
```

Then get a logger:
- **In a Spring bean**, take `Logger logger` as a constructor parameter (recommended). Spring then
  closes the logger system *after* the beans that still log while shutting down.
- **Where injection is not possible** (static helpers, entities), use
  `private static final Logger log = Loggers.getLogger(MyClass.class);`.

With Spring Boot Actuator on the classpath:

| Endpoint | What it shows |
|---|---|
| `/actuator/loggers` | View and change levels at runtime, ours and Spring Boot's own loggers |
| `/actuator/metrics` | `logger.system.events{level}`, `logger.system.failures`, `logger.system.async.dropped`, `logger.system.async.queue.size`, `logger.system.async.queue.capacity` (all per `sink`), `logger.system.write{sink}` (write time, as a histogram) |
| `/actuator/health` | `loggerSystem`: `DEGRADED` while a sink failed recently. The app stays `UP` unless you add `DEGRADED` to `management.endpoint.health.status.order` |

Only `health` is exposed over HTTP by default. Expose the others with
`management.endpoints.web.exposure.include=health,loggers,metrics`, and keep them off the public port:
changing levels is an admin action.

### Gaps against the requirements

Everything in §3 and §4 is built and tested, except:

| Requirement | Gap |
|---|---|
| FR-4 | No separate structured key/values on an event; only the MDC `context` map |
| FR-5 | The stretch sinks (database, HTTP, Kafka, in-memory ring buffer) are not built |
| FR-6 | No pattern formatter (`%d [%thread] %level …`). `TextLayout` has a fixed layout |
| FR-7 | Filters attach to sinks only (`FilteringSink`). A logger has only its level; `LoggerNameFilter` covers per-logger rules |
| FR-8 | No `FALLBACK_TO_SYNC` overflow policy. The other four are built |
| FR-9 | No Spring web filter that sets a `traceId` for each HTTP request. The app calls `LogContext.put` itself |
| FR-10 | No built-in phone-number rule. Add one for your country's format with `MaskingRules.regex(...)` |
| FR-13 | No separate `flush()`. File sinks flush after every write, and `close()` drains the queue first |
| NFR-1 | Met, but with 4 threads the async p99 is 47.9 µs, just under the 50 µs limit (see §9) |
| NFR-11 | Log files are created with default file permissions, not restrictive ones |
| NFR-14 | Met in a simpler form: core and Spring are two packages in one Maven module, not two modules. `CoreHasNoSpringDependencyTests` keeps the core free of Spring |

### Changes from the original plan

- `LogLevel.OFF` was added so Actuator can turn a logger off.
- `LoggingMode` and the factory methods that take it are deprecated: wrap a sink in `AsyncSink` instead.
  They will be removed in a later, breaking release.
- `LogEvent` stores an exception as data (`ThrowableInfo`), not as a live `Throwable`.

---

## 9. Benchmark Results

Measured with JMH 1.37 on 2026-12-23, on an Apple M1 Pro (10 cores) with OpenJDK 21.0.13. Each benchmark
ran in 2 fresh JVMs, with 3 × 1 s of warm-up and 5 × 1 s of measurement. These numbers come from one
laptop: use them to compare changes on the same machine, not as absolute values.

Run them with:

```bash
./mvnw -q -Pbenchmark test-compile exec:exec
./mvnw -q -Pbenchmark test-compile exec:exec -Djmh.args="disabledLevel -prof gc"
```

The second command runs one benchmark and also reports the bytes allocated per call. The benchmarks are in
`src/test/java/com/example/loggersystem/benchmark/LoggingBenchmark.java`, so they are not in the jar.
`LoggingBenchmarkTests` runs each of them once during `./mvnw test`, so they cannot silently break.

Each logging benchmark calls `"order {} paid by {}"` with a `long` and a `String`.

### On the caller's thread

| Benchmark | Setup | Result |
|---|---|---|
| `disabledLevel` | `debug(...)` while the level is INFO | **2.9 ns**, 24 B per call |
| `enabledLevel` | `info(...)` to a sink that only keeps the event | **183 ns**, 416 B per call |
| `asyncFile`, BLOCK | async queue (8,192) → masking → text file, 1 thread | p50 0.21 µs, p99 45.6 µs, mean 3.5 µs: **≈ 282,000 events/s** written |
| `asyncFile`, DISCARD_BELOW_WARN | same, but INFO is dropped when the queue is full | p50 0.21 µs, **p99 0.46 µs** |
| `asyncFileFourThreads`, BLOCK | same as BLOCK, 4 threads | p50 0.5 µs, p99 160 µs: **≈ 232,000 events/s** in total |
| `asyncFileFourThreads`, DISCARD_BELOW_WARN | same, 4 threads | p50 0.38 µs, **p99 47.9 µs** |

With BLOCK, the caller waits whenever the queue is full. So the caller's mean time equals the worker's time
per event, and 1 / 3.5 µs ≈ 282,000 events per second.

### On the worker thread (per event)

| Benchmark | Result |
|---|---|
| `textLayout` | 505 ns |
| `jsonLayout` | 678 ns |
| `masking` (default rules, nothing to mask) | 1,728 ns |

### Against the requirements

| Requirement | Result |
|---|---|
| NFR-1: disabled call ≈ zero cost | ✅ 2.9 ns, and no message is built. The 24 B is the `long` boxed into a `Long`: the JIT removes the varargs array, but not the box. In a one-off test, an `isEnabled(DEBUG)` guard cost 1.4 ns and 0 B |
| NFR-1: async enqueue p99 < 50 µs | ✅ 0.46 µs with 1 thread. ⚠️ 47.9 µs with 4 threads, just under the limit |
| NFR-2: ≥ 100k events/s to a file | ✅ ≈ 282,000/s with 1 thread, ≈ 232,000/s with 4 threads |

### What the numbers show

1. **Masking is the biggest cost on the worker:** about half of its 3.5 µs per event, even when there is
   nothing to mask.
2. **More threads write less in total.** All callers share the queue's single lock (`ArrayBlockingQueue`).
   Threads that wait for it are suspended, and waking them takes microseconds. Logback's `AsyncAppender`
   has the same design. Log4j2's async loggers avoid it with a lock-free ring buffer (the LMAX Disruptor).
3. **A disabled call still creates garbage when it gets a primitive** (the boxed `Long`). Guard hot
   `debug` calls with `isEnabled`. Log4j2's garbage-free mode offers `Unbox.box(...)` for the same problem.
4. **Fast drops look fast.** At full speed with DISCARD_BELOW_WARN, most INFO events are dropped, so the low
   p99 partly means "dropped quickly". `logger.system.async.dropped` counts them. Real apps log far below
   this rate.
