# Observability

How to see what the API does: its logs and its metrics. This page describes the signals and the
stack of a developer machine, where the API exports nothing unless a switch is turned on. The
production stack receives the same signals, with authentication, retention and alerts:
[Observability in production](deployment/observability.md) lists the differences.

## What runs where

```
API ──OTLP/HTTP──▶ OpenTelemetry Collector ──▶ Prometheus (metrics)
                                           └──▶ Loki (logs)
                                    Grafana reads both
```

- The API pushes its metrics and a structured copy of every log record to the collector. It
  keeps writing the same lines to the console.
- The collector batches and forwards. The API knows only its address.
- Traces are not exported. A trace identifier exists only to tie together the log records of one
  request or one job pass.

| Service | Address | Image |
|---|---|---|
| Grafana | http://localhost:3000 | `grafana/grafana:13.4.1` |
| Prometheus | http://localhost:9090 | `prom/prometheus:v3.17.0` |
| Loki | http://localhost:3100 | `grafana/loki:3.6.24` |
| Collector (OTLP over HTTP) | http://localhost:4318 | `otel/opentelemetry-collector:0.167.0` |

Every port is published on `127.0.0.1` only. Grafana needs no login and gives administrator
rights to whoever reaches it, which is acceptable only because of that.

The configuration files are in `dev/observability/`. Grafana gets its two data sources and the
dashboard from files at start-up, so removing the containers and their volumes loses nothing but
the stored data.

## Start it

From the `api` folder:

```bash
docker compose -f dev/docker-compose.yaml --profile observability up -d
```

Without `--profile observability`, the same command starts only Postgres and Keycloak, as
before.

Then turn the export on in `.env` (see `.env.example`) and start the API:

```
OBSERVABILITY_EXPORT_ENABLED=true
OTEL_COLLECTOR_URL=http://localhost:4318
```

Open http://localhost:3000: the home page is the **API overview** dashboard. Metrics arrive
every 15 seconds, logs within a few seconds.

To stop the four services and keep their data:

```bash
docker compose -f dev/docker-compose.yaml --profile observability stop otel-collector prometheus loki grafana
```

## The export switch

| Variable | Default | Effect |
|---|---|---|
| `OBSERVABILITY_EXPORT_ENABLED` | `false` | `true` sends metrics and logs to the collector. |
| `OTEL_COLLECTOR_URL` | `http://localhost:4318` | Address of the collector. |

- Off, nothing leaves the process and no exporter exists. Requests and job passes still get a
  trace identifier, shown on console lines, and the timers are kept in memory.
- The command line tools (`./seed`, `./ingest`, `./enrich`) never export, whatever the variable
  says: the `cli` profile forces the switch off.
- The tests never export either: the test configuration keeps the switch off.
- If the collector is down, the API keeps working. Each exporter writes one failure line every
  five minutes to the console, and the records that could not be sent are dropped.

`application.yml` maps the two variables to the Spring Boot properties of the OTLP metrics
registry and of the OTLP log exporter. Change the export there.

## Read the metrics

The dashboard has one row per kind of measurement:

| Row | Metric | Labels |
|---|---|---|
| Requests | `http_server_requests_milliseconds_*` | `method`, `uri` (the route template), `status`, `outcome` |
| Use cases | `plantaludum_usecase_milliseconds_*` | `module`, `api`, `use_case`, `outcome`, `failure` |
| Background jobs | `plantaludum_job_milliseconds_*` | `job_name`, `outcome`, `worked` |
| Outbound calls | `http_client_requests_milliseconds_*` | `client_name`, `method`, `status`, `outcome` (and `uri`, a template, for Keycloak) |
| Runtime | `jvm_*`, `hikaricp_*`, `process_*` | |

- A **use case** is one call of a method of a module API (`QuizApi.searchQuizzes`, …), whoever
  calls it. `outcome` is `success`, `failure` or `cancelled`. `failure` is the class name of the
  business error or of the exception, `none` otherwise. A refused request (not found, forbidden)
  is a `failure`: it is an `Either.Left`.
- A **job pass** is one turn of a background loop. `worked="false"` marks a pass that found
  nothing to do. The job names are `taxon-observations-enrichment.<lane>`,
  `quiz-enrichment-delivery`, `feedback-forwarding`, `media-fill`, `gbif-dataset-metadata`,
  `profile-sync.catch-up` and `profile-sync.reconciliation`.
- For **outbound calls**, `client_name="gbif"` is the GBIF API. Keycloak appears under its host
  name.

Every series also has `service_name="plantaludum-api"` and `deployment_environment_name`.

Example queries (Grafana > Explore > Prometheus):

```promql
# Requests per second by route
sum by (method, uri) (rate(http_server_requests_milliseconds_count{service_name="plantaludum-api"}[5m]))

# 95th percentile of the duration of each use case, in milliseconds
histogram_quantile(0.95, sum by (le, module, use_case) (rate(plantaludum_usecase_milliseconds_bucket[5m])))

# Failed use case calls by error class
sum by (module, use_case, failure) (rate(plantaludum_usecase_milliseconds_count{outcome!="success"}[5m]))

# Passes per minute of each job that did some work
60 * sum by (job_name) (rate(plantaludum_job_milliseconds_count{worked="true"}[5m]))

# GBIF calls by status
sum by (status) (rate(http_client_requests_milliseconds_count{client_name="gbif"}[5m]))
```

## Read the logs

In Grafana > Explore > Loki. A record has three index labels, `service_name`,
`deployment_environment_name` and `severity_text`, and any number of fields. A field is
filtered after the stream selector, with `|`. In Loki a dot in a field name becomes an
underscore: `user.id` is `user_id`.

```logql
# Everything one request or one job pass logged
{service_name="plantaludum-api"} | trace_id="5e82c75f05579d0625d50f9c58f58b9d"

# Everything logged while serving one caller
{service_name="plantaludum-api"} | user_id="1518b366-e2f6-4bb3-a2c5-c27bc63e7fb0"

# One use case
{service_name="plantaludum-api"} | module="quiz" | use_case="searchQuizzes"

# One background job, one enrichment batch
{service_name="plantaludum-api"} | job="profile-sync.reconciliation"
{service_name="plantaludum-api"} | batch_id="<id of the batch>"

# Warnings and errors
{service_name="plantaludum-api", severity_text=~"WARN|ERROR"}
```

The trace identifier of a request is also on its console lines, between the thread and the
logger: `[<trace>-<span>]`. Copy the first part into the first query.

Fields that are set for you:

| Field (in code) | In Loki | Set by | Present on |
|---|---|---|---|
| trace | `trace_id` | the server | every record of a request or of a job pass |
| `user.id` | `user_id` | `CallerIdentityFilter` | records of an authenticated request |
| `module`, `use_case` | same | the module API proxy | records logged inside a use case |
| `job` | same | `observedJob` | records logged inside a job pass |

## Logging convention

For new code and for the files already migrated:

```kotlin
private val log = structuredLogger(MyAdapter::class)

log.atWarn {
  message = "GBIF enrichment batch import failed after retries"
  fields(LogFields.BATCH_ID to lease.id, LogFields.ERROR_TYPE to error)
}
```

1. **The message is constant text.** No `$value`, no `{}` placeholder. Two records of the same
   event have the same message, so they can be counted and searched.
2. **Every value is a field.** A field that someone filters by has one name for the whole API,
   declared in `LogFields`. A value that is only read (a count, a duration) may use a literal
   name next to the statement.
3. **A value shared by a whole processing is declared once**, around it:

   ```kotlin
   withLogContext(LogFields.BATCH_ID to lease.id) {
     // every record logged here, on any thread, carries batch.id
   }
   ```

   Never use `MDC.put` in a coroutine: the value is lost at the next suspension.
4. **A person is named by `user.id` only.** No name, no user name, no e-mail address, no search
   term, in a message or in a field. Two traps met during the migration: the text of a
   validation error quotes the rejected value, and the text of a database error can quote a
   column value. Log the error class (`LogFields.ERROR_TYPE`) in those cases.
5. **Never log a token, a secret or an `Authorization` header.**
6. `domain` code does not log.

`withContextIO` and the other dispatcher helpers of `common` carry the fields and the trace to
the new thread. Code that starts a coroutine on another dispatcher itself must add
`observabilityContext()` to its context.

## How to

**Add a field.** Add a constant to `LogFields` with a comment saying what it identifies, then
use it in `fields(...)` or `withLogContext(...)`. Nothing to change in the stack: every field
is searchable in Loki as soon as it is logged. Do not turn a field into a Loki index label: a
label with many values creates one stream per value.

**Measure a background job.** Wrap one pass, not the loop:

```kotlin
observedJob("my-job") {
  val worked = work.processNext()
  if (!worked) idle()
  worked
}
```

Each pass is counted and timed under `job_name="my-job"`, gets its own trace, and its records
carry `job`. Keep the loop, its delay and its error handling outside.

**Measure a use case.** Nothing to do: a module API registered with
`ModuleApiRegistry.register` is measured method by method.

**Measure an outbound HTTP client.**

- A Spring `RestClient`: build it from the `RestClient.Builder` bean, not from
  `RestClient.builder()`. Pass every changing part of the URL as a template variable
  (`.uri("/users/{id}", id)`): the template becomes the `uri` label, so a value written into it
  would create one series per value.
- A Ktor client: install a plugin like `GbifCallObservation` (`observation`,
  `adapter.out.gbif`), which records `http.client.requests` with a client name and no URL.

**Add a business metric** (quizzes created, games played, …). None exists yet. The rule for the
first one: the workflow calls an outgoing port of its module (for example
`QuizActivityMetricsPort.quizCreated()`), and an adapter in `adapter.out` implements it with
Micrometer. `domain` and `application` never import Micrometer or OpenTelemetry, and no label
may hold an identifier or a free text value.

## Where the code is

| What | Where |
|---|---|
| `structuredLogger`, `fields`, `withLogContext`, `LogFields` | `common`, `org.plantaludum.common.logging` |
| `observedJob`, the module API proxy, `observabilityContext`, label names | `common`, `org.plantaludum.common.observability` |
| Export wiring, caller identity, throttle of export errors | `server`, `org.plantaludum.base.server.observability` |
| Export properties | `server/src/main/resources/application.yml`, `application-cli.yml`, `logback-spring.xml` |
| Placement rules (ArchUnit) | `common` test sources, `ObservabilityRules` |

The placement rules, checked by the `DependencyRuleTests` of `common`, `server` and the six
implementation modules (not of the `*-api` contract modules):

- OpenTelemetry classes are used only in `server`.
- `domain` and `application` use neither Micrometer nor OpenTelemetry.
- `domain` uses no logger.

## Known limits

- **The local stack is for a developer machine only.** No authentication, no retention policy, no
  alert. Do not expose these ports. The production stack has all three
  ([Observability in production](deployment/observability.md)).
- **Not every statement is migrated.** The GBIF enrichment flows and the profile
  synchronisation log constant messages with fields. The other statements of `observation`,
  `quiz`, `taxon`, `feed`, `user` and `server` still write values into their message, and some
  of them may write personal data. Migrate a file when you touch it.
- **Start-up records** have no trace, and only the first 1,000 logged before the exporter is
  ready are kept.
- **The trace identifier appears twice** on a record in Loki, as `trace_id` and as `traceId`.
  Filter by `trace_id`.
- **A job label is `job_name`, not `job`.** Prometheus gives every series a `job` label of its
  own, which holds the service name.
- **Idle job passes are counted.** Use `worked="true"` to leave them out.
- The Logback appender of OpenTelemetry is an `-alpha` artifact; its version is pinned in the
  root `pom.xml`.
