# Conventions

Full guidance in `AGENTS.md` (read it before non-trivial changes). Highlights:

## Kotlin / domain modeling
- Idiomatic Kotlin, not Java-in-Kotlin. Properties over trivial getters.
- Immutable domain objects; make illegal states unrepresentable.
- Refined domain primitives with `@JvmInline value class` when they encode invariants.
- Private constructors + companion factory methods / extension factories so invalid
  instances can't be built; centralize construction-time validation near the type.
- Sealed interfaces/classes + **exhaustive `when` (no `else`)** for closed hierarchies/enums.
- Prefer non-nullability; model optionality/lifecycle/state as types, not nullable fields.

## Error handling (Arrow)
- Business/domain/workflow code uses `Either`, `Raise`, `either {}` — **not exceptions**.
  Exceptions only at framework boundaries.
- Treat `context(_: Raise<...>)` as part of a function's effective signature.
- Model failures as sealed error types; translate low-level → domain errors at boundaries.
- Accumulate validation errors with `zipOrAccumulate` when the caller benefits from all at once.
- Don't discard `Either` / `either {}` results when the error path matters.

## Coroutines
- `suspend` for async; no blocking calls on request/workflow paths.
- Use repo helpers like `withContextIO` for IO-bound work.

## Architecture discipline (hard rules)
- Every Maven module = hard boundary. No cross-context impl imports; go through `-api` contracts.
- domain must not depend on application/adapter/framework. `application.workflows` must not
  depend on adapter impls. `adapter.in` drives via `port.in`; `adapter.out` implements `port.out`.
- Business rules live in domain / narrow application services — never in controllers, configs,
  or persistence adapters. Workflows only orchestrate.
- New bounded context ⇒ new Maven module exposing only its contract.
- Keep the established subpackages (see `mem:core`); don't collapse into generic `application`/`adapter`.

## Docs/comments
- KDoc for public APIs + non-obvious internals. Comment design decisions, not obvious code.
