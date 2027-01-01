# Project Guidelines

## Purpose
This repository is a Kotlin/Spring Boot modular monolith built around hexagonal architecture, CQRS, DDD, and functional programming practices.

The primary architectural rule is strict isolation:

- Each Maven module is an isolation boundary.
- A module may support one or more bounded contexts, but those boundaries must remain explicit.
- Boundaries are enforced at compile time through Maven artifacts and at runtime through separate Spring application contexts.
- Preserve that separation. Do not introduce shortcuts that couple one module's implementation to another module's implementation.

## Specs and Changes

Specs and changes live in the `plantaludum` OpenSpec store, the `specs` repository cloned next to this one. `openspec/config.yaml` points to it, so `openspec` commands run from here use it.

- Start a feature from its Linear issue with the `openspec-propose` skill. It creates the feature branch in the store and in each affected repository.
- Finished work lands on `staging`, the integration branch: a feature branch starts from `origin/staging` and is pushed there. Never push to `main`: it is the production branch, it moves only by promotion of a commit of `staging`, and a push to it deploys. See [docs/deployment/branching.md](docs/deployment/branching.md).
- Specs describe the current behavior. When the code and a spec disagree, reconcile them explicitly.
- Read the section of `docs/implementation-notes.md` for each capability you change. Keep it up to date.
- Load the `writing-code-comments` skill before you add or edit a code comment.

## Current Module Layout

The root build is Maven-based. Current modules, as declared in `pom.xml`, are:

- `common`
- `server`
- `user`, `user-api`
- `taxon`, `taxon-api`
- `observation`, `observation-api`
- `quiz`, `quiz-api`
- `feed`, `feed-api`
- `feedback`
- `species-description`, `species-description-api`

In the current structure, the `*-api` modules define contracts that other modules can depend on. The concrete bounded-context modules (`user`, `taxon`, `observation`, `quiz`, `feed`, `species-description`) depend on `common` plus their own API module. `feedback` has no API module: no other module calls it. The `server` module composes the application.

## Architecture Rules

### Module Boundaries
- Treat every Maven module as a hard boundary.
- Do not add direct implementation dependencies from one bounded-context module to another.
- Cross-module communication should happen through published contracts, not through importing another module's internal implementation classes.
- If a new bounded context is needed, prefer a new Maven module rather than folding unrelated behavior into an existing one.

### Package Layout
Within a bounded context, follow this package structure:

- `domain`
- `application.workflows`
- `application.port.in`
- `application.port.out`
- `application.service` when orchestration or reusable application logic is needed
- `adapter.in.web`
- `adapter.out.persistence`
- `adapter.out.module` for calls to another context through its `*-api` module
- `config`

Keep names aligned with the actual package structure already used in this repository. Do not collapse everything into generic `application` or `adapter` packages when a more specific subpackage already exists.

### Dependency Direction
- `domain` is the core and must not depend on `application`, `adapter`, or framework details.
- `application` coordinates use cases and depends on the domain plus ports.
- `application.workflows` must not depend directly on adapter implementations.
- `adapter.in` drives the application through `application.port.in`.
- `adapter.out` implements `application.port.out`.
- `config` wires the module together without leaking framework concerns into the domain.

These constraints are not aspirational only; the repository already enforces key parts of them with ArchUnit tests. Changes should preserve or strengthen those tests.

## Coding Style

### Kotlin Style
- Write idiomatic Kotlin, not Java written in Kotlin syntax.
- Prefer properties over trivial `get...()` accessors unless a framework interface requires a getter-style method name.
- Use descriptive names based on domain language.
- Prefer immutable data and narrow, specific types over primitive strings and numbers where business meaning exists.
- Prefer sealed interfaces/classes, exhaustive `when` expressions, and explicit variant types over open-ended hierarchies and flag-based modeling.

### Domain Modeling
- Model domain concepts with ADTs, sealed hierarchies, and value objects where appropriate.
- Keep domain objects immutable.
- Push invariants into types and constructors/factories so failures happen as early as possible.
- Prefer compile-time and validation guarantees over scattered runtime checks.
- Make illegal states unrepresentable whenever practical.
- Prefer refined domain primitives built with `@JvmInline value class` when they encode meaningful invariants without adding object overhead.
- Use private constructors plus companion factory methods or extension-based factories to ensure invalid instances cannot be created directly.
- Prefer non-nullability by design. Represent optionality, lifecycle, and state variants with types rather than nullable fields when the distinction is domain-significant.
- Encode valid state transitions in function signatures when possible so the compiler prevents invalid flows.
- Keep construction-time validation centralized near the type being created rather than scattered across workflows, controllers, and adapters.

### Functional Error Handling
- Use Arrow-based error handling patterns already present in the codebase.
- Prefer `Either`, `Raise`, `either {}`, and related helpers for business logic.
- Prefer typesafe error handling to exceptions in domain and workflow code.
- Avoid throwing exceptions in workflows and domain logic except at clear framework boundaries.
- Model failure modes explicitly as sealed error types or other closed algebraic hierarchies.
- Treat `context(_: Raise<...>)` requirements as part of a function's effective signature.
- Use `either {}` at the same architectural points where exception handling would otherwise be introduced, so error handling remains explicit and compile-time enforced.
- Translate low-level errors into higher-level domain or workflow errors at layer and module boundaries rather than leaking infrastructure-shaped errors upward.
- Do not ignore `Either` results or discard the outcome of `either {}` blocks when the error path matters.
- Prefer accumulated validation errors where the caller benefits from seeing all invalid inputs at once, using Arrow combinators such as `zipOrAccumulate`.
- Use context parameters with `Raise` where they improve clarity and match existing repository patterns.
- When handling sealed error types or enums, prefer exhaustive `when` expressions and avoid `else` branches that disable compile-time exhaustiveness checks.

### Coroutines
- Use `suspend` functions for asynchronous work.
- Keep blocking calls out of request and workflow paths.
- Use the repository's coroutine helpers such as `withContextIO` for IO-bound operations where appropriate.

### Logging and Observability
- Read `docs/observability.md` before adding a log statement, a background job, an outbound HTTP client or a metric.
- Log with `structuredLogger` from `common`: the message is constant text and every value is a field (`fields(...)`). Field names that are filtered by are constants of `LogFields`.
- Declare a value shared by a whole processing once with `withLogContext`. Never use `MDC.put` in a coroutine.
- Name a person by `user.id` only. Never log a name, a user name, an e-mail address, a search term, a token or a secret, in a message or in a field. The text of a validation error or of a database error can quote such a value: log the error class instead.
- `domain` code does not log. `domain` and `application` code import neither Micrometer nor OpenTelemetry. OpenTelemetry classes are used only in `server`. The `DependencyRuleTests` of `common`, `server` and each implementation module check these three rules.
- Wrap each pass of a background job in `observedJob`. Build a Spring `RestClient` from the injected `RestClient.Builder` and pass the changing parts of a URL as template variables.
- A metric label holds a value from a small fixed set, never an identifier, a URL or free text. Do not name a label `job`: Prometheus owns it.
- A business metric goes through an outgoing port of the module, implemented in `adapter.out`.

### Comments and Documentation
- Follow the `writing-code-comments` skill. Use KDoc for public APIs and internal components when it adds what the signature does not say.
- Add comments for design decisions and non-obvious behavior, not to narrate simple code.
- Keep documentation aligned with the current architecture and package structure.

## Workflow and Use Cases
- Workflows are the main application use-case units.
- Keep workflows focused on orchestration, validation flow, and coordination.
- Put business rules in the domain model or narrow application services, not in controllers or persistence adapters.
- Maintain the repository's command/query/event style for inter-module and application interactions.
- Do not accept broad, weakly-typed domain objects when a narrower state-specific type would express the valid input more precisely.

## Persistence and Data
- The database is PostgreSQL, accessed with Spring Data JDBC (not JPA).
- Liquibase owns the schema, seeders own the data. Read `docs/liquibase-notes.md` before touching a migration: Spring Boot 4 does not run Liquibase at startup.
- Every schema migration documents its rollback and its compatibility with the deployed version.
- Seeders run only through `./seed`, never at startup. See `docs/seeders.md`.

## API Contract and SDK
- `sdk/` is a separate Gradle project that generates the Kotlin client from the OpenAPI document.
- When an endpoint or DTO changes, regenerate `sdk/specs/api-docs.json` and the SDK sources together with `sdk/scripts/generate.sh`. Never edit them by hand.
- The SDK has the version of the API and is published by a release only, when the release commit is promoted to `main`: see [docs/deployment/releases.md](docs/deployment/releases.md). Before that, a client is built against the SDK sources or a local publication ([sdk/README.md](sdk/README.md)).
- A breaking change needs an explicit versioning decision. Mark its commit with `!` or a `BREAKING CHANGE:` footer: it raises the major version, or the minor version while the version is `0.x`.
- State the pagination, default order, permissions and errors of every endpoint you change, and update `docs/roles-and-permissions.md`.

## Testing Expectations
- Preserve and extend ArchUnit coverage for architectural rules.
- Add or update unit tests for domain and workflow changes.
- Add integration tests when adapter behavior, web behavior, security behavior, or persistence behavior changes.
- Prefer targeted Maven test runs while iterating, then broaden as confidence increases.

Tests use JUnit 5, Kotest assertions, AssertK, ArchUnit and Testcontainers. Run `mvn test` before merging a change that spans several modules.

Run `scripts/check-commits.sh` before pushing: it checks the messages of the commits that `origin/staging` does not hold. The rule and the checks that run on each push are described in [docs/deployment/continuous-integration.md](docs/deployment/continuous-integration.md).

The subject of a `feat`, `fix`, `perf` or `revert` commit, and of any breaking change, becomes an entry of the changelog: write it for a user of the API. Never edit `CHANGELOG.md` or `VERSION`: `scripts/release.sh` generates them, and a maintainer runs it ([docs/deployment/releases.md](docs/deployment/releases.md)).

Useful commands:

- `mvn test`
- `mvn -pl user -am test`
- `mvn -pl taxon -am test`
- `mvn -pl observation -am test`
- `mvn -pl quiz -am test`
- `mvn -pl feed -am test`
- `mvn -pl feedback -am test`
- `mvn -pl species-description -am test`
- `uv run --project scripts/botascopia-schema pytest` (the script that writes the description schema file)
- `mvn -pl server test`
- `docker compose -f dev/docker-compose.yaml up -d`: Postgres on port 5455 and Keycloak on port 8095
- `mvn -N liquibase:update`: apply the migrations (development, reads `liquibase.properties`)
- `./migrate`, `./migrate status`, `./migrate rollback --count <n>`: apply, list or roll back the migrations with the server jar, as a deployment does (reads the Spring datasource)
- `deploy/check.sh`: validate the files of the production stack in `deploy/` (needs Docker only). The stack is described in [docs/deployment/](docs/deployment/README.md), and `deploy/local/` runs it on a developer machine
- `./seed status`, `./seed up`: demo data
- `./ingest`, `./enrich`: see `docs/ingestion.md` and `docs/enrichment.md`

## Change Guidance For Agents and Humans
- Start by understanding the bounded context and module being changed.
- Make the smallest change that preserves the architecture.
- Do not bypass ports just because another class is easy to import.
- Do not move domain logic into controllers, configs, or persistence adapters.
- Do not weaken package or module boundaries to make a change easier.
- If a change requires a new dependency across a boundary, treat that as an architectural decision and justify it explicitly.

## When Adding New Functionality
- Decide which bounded context owns the behavior first.
- If the behavior belongs to a new bounded context, create a new Maven module and expose only the contract other modules need.
- If the behavior belongs to an existing bounded context, keep the implementation inside that module and expose it through the established ports/workflows/API patterns.
- Update or add ArchUnit tests when introducing new package areas or new module-level rules.

## Source of Truth
The `docs/modulith.md` describes the intended architecture of this project and should remain consistent with this file. When the `docs/modulith.md` and code diverge, prefer the actual enforced architecture in the code and update the documentation.
A modulith project example is present in the `.context` folder, you must refer to it.
