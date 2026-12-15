# Advanced Logger System — Java + Spring Boot

A learning project: build a production-style logging library from scratch, and use it to learn
**Low-Level Design (LLD)**, **design patterns**, **SOLID**, and **concurrency** in Java 21 / Spring Boot 4.

> Think of it as building a small version of Logback / Log4j2: the app calls `logger.info(...)`
> and the system decides whether to record it, how to format it, where to send it, and when.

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
| **LogLevel** | Severity: `TRACE < DEBUG < INFO < WARN < ERROR < FATAL` |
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

## 6. Design Patterns & Principles We Will Learn Here

| Pattern / Principle | Where it fits in the logger |
|---------------------|-----------------------------|
| **SOLID** | Guides every class split below |
| **Facade** | `Logger` interface hides levels, filters, sinks, queues from client code |
| **Singleton** | `LoggerManager` / registry (one per app) — and why it's often a smell |
| **Factory / Factory Method** | Creating loggers and sinks from config |
| **Builder** | Building `LogEvent` and logger configuration |
| **Strategy** | Pluggable formatters, overflow policies, rotation policies |
| **Chain of Responsibility** | Filter chain (ACCEPT / DENY / NEUTRAL) |
| **Observer / Pub-Sub** | Logger publishes events; sinks subscribe |
| **Decorator** | Masking sink, async sink, buffered sink wrapping a real sink |
| **Composite** | Logger hierarchy; a sink that fans out to several sinks |
| **Template Method** | `AbstractLogger`: fixed flow (check → build event → publish), subclasses vary publish |
| **Producer–Consumer** | Async queue between app threads and the writer thread |
| **Null Object** | `NoOpLogger` / `NoOpSink` instead of null checks |
| **Adapter** | Bridge to SLF4J or to an external service API |
| **Flyweight / Immutability** | Shared level objects, immutable events safe across threads |

---

## 7. Learning Roadmap (phases)

| Phase | Goal | Main concepts |
|-------|------|---------------|
| 0 | Review the existing v0 code against these requirements | Gap analysis, SOLID smells |
| 1 | Clean core API: `Logger`, `LogLevel`, `LogEvent` | Facade, Immutability, Builder |
| 2 | Sinks + formatters | Strategy, Observer, Open/Closed |
| 3 | Filters | Chain of Responsibility |
| 4 | Logger registry + hierarchy | Singleton, Factory, Composite |
| 5 | Async engine + overflow policies | Producer–Consumer, concurrency, back-pressure |
| 6 | MDC context, masking | ThreadLocal, Decorator |
| 7 | Rolling files & retention | Strategy, file I/O |
| 8 | Spring Boot auto-config, Actuator, runtime levels | Dependency Injection, Adapter |
| 9 | Metrics, tests, benchmark | Observability, JMH |

---

## 8. Current State (v0)

The project already contains a first version in `src/main/java/com/example/loggersystem`:
`Logger`, `LogLevel` (4 levels), `LogEvent`, `AbstractLogger`, `SynchronousLogger`,
`AsynchronousLogger` (bounded `ArrayBlockingQueue` + one worker thread), `LogSink`, `StdoutLogSink`,
`LoggerFactory`, `LoggingMode`. Phase 0 reviews this code before we change anything.
