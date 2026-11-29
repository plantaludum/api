# User module cleanup: minimal architecture + role/permission documentation

Date: 2026-07-04

## Context

`user` currently only implements Keycloak JWT authentication:
`KeycloackJwtAuthenticationConverter` reads a decoded `Jwt` into `user-api`'s
`AuthenticatedUser`, and role-checking helpers (`HasRole`, `@AdminOnly`,
`@UserOnly`, `@CanModerate`) exist but are unused and undocumented. There is
no domain persistence, no workflows, and no `adapter.out.module` — Keycloak
itself is the identity source of truth, so none of that is missing by
accident. Two real problems exist:

1. `user`'s own `arch/DependencyRuleTests.kt` fails today, because it
   demands `application.workflows`, `application/port/out`,
   `adapter/out/persistence`, and `adapter/out/module` all be non-empty —
   packages that don't exist and, per this design, never will.
2. `UserController` (the module's only HTTP endpoint, `/api/user/info`)
   lives in `server/src/main/kotlin/org/plantaludum/base/server/`, not
   inside `user/adapter/in/web` — a boundary violation relative to
   `AGENTS.md`'s "each module owns its adapters" rule and inconsistent with
   how `taxon` is structured.

Separately, the `.context/modulith` reference project's ACL/security system
(`SecuredResource`, `AclChecker`, username/password auth) does not apply
here — Plantaludum is a Keycloak-backed OAuth2 resource server, and the
existing local pattern (JWT → `Role` enum → Spring Security authorities →
`@PreAuthorize`) already fits that model. This design cleans up and
documents that existing pattern rather than importing the reference
project's ACL system.

## Scope

Bring `user` to the same completeness/cleanliness bar as `taxon`, focused on
making role/permission management easy to find, use, and extend. Explicitly
**not** in scope: adding persistence, workflows, or a `UserApi`/
`ModuleApiRegistry` layer for `user` — `user` stays a pure
JWT-to-domain-translation module by deliberate choice (see Architecture
below), not because it's unfinished.

## Architecture: `user` stays workflow-less, and says so

`user` keeps no `application.workflows`, `application/port/out`,
`adapter/out/persistence`, or `adapter/out/module`. A comment block at the
top of `UserModuleConfig.kt` states this explicitly:

> This module deliberately has no workflows, persistence, or outbound ports.
> Keycloak is the source of truth for identity; `user` only translates an
> already-verified JWT into domain/DTO shapes and gates endpoints by role.

`user/arch/DependencyRuleTests.kt` changes to match:

- `validateUserContextArchitecture()` declares only what's real:
  ```kotlin
  HexagonalArchitecture.boundedContext("org.plantaludum.base.user")
    .withDomainLayer("domain")
    .withAdaptersLayer("adapter")
      .incoming("in.web")
      .incoming("in.keycloak")
      .and()
    .withApplicationLayer("application")
      .incomingPorts("port.in")
      .and()
    .withConfiguration("config")
    .check(...)
  ```
  (drops the `.outgoing(...)`/`.workflows(...)`/`.outgoingPorts(...)`
  declarations that referred to packages which don't exist)
- `testWorkflowPackageDependencies()` is deleted — it asserts a property of
  `application.workflows`, which won't exist; ArchUnit hard-fails a rule
  whose `that()` clause matches zero classes by default (this is the exact
  failure observed today), and `allowEmptyShould(true)` would just be
  masking a test that no longer means anything. `testDomainPackageDependencies()`
  and `confineModuleApiRegistryToBoundaryAdaptersAndConfig()` stay — both
  check real things.

`UserApiConfig` and `UserModuleAdapterConfig` are deleted. Both are
currently empty `@Configuration` classes with dead imports
(`ModuleApiRegistration`, `ModuleApiRegistry`, `PasswordEncoder` — nothing
in either file uses them), copied from a `TaxonApiConfig`-style template
that assumed a `UserApi`/workflow layer this design deliberately doesn't
add. `UserModuleConfig` drops `UserApiConfig::class` from its `@Import(...)`.

## `UserController` moves into the module

From `server/src/main/kotlin/org/plantaludum/base/server/UserController.kt`
to `user/src/main/kotlin/org/plantaludum/base/user/adapter/in/web/UserController.kt`.
No behavior change — it has no business logic today, just
`fun getUserInfo(@CurrentUser user: AuthenticatedUser) = user`. Three unused
imports (`PreAuthorize`, `AuthenticationPrincipal`, `Jwt` — none referenced
in the body) are dropped in the move. A `UserWebConfig`
(`@ComponentScan(basePackages = ["org.plantaludum.base.user.adapter.in.web"])`)
is added alongside it, mirroring `TaxonWebConfig`'s pattern for consistency,
even though `UserModuleConfig`'s module-wide scan already covers it.

`server`'s own ArchUnit test (`onlyCompositionRootMayDependOnBoundedContextImplementations`)
needs no change — it already only forbids `server` classes outside
`server.config` from depending on `user.adapter..`/`user.config..`;
`UserController` leaving `server` entirely removes the only class that was
ever close to that line (and it only ever touched `user-api` types, which
were always allowed).

## Role/permission cleanup and cross-module sharing

`HasRole` and the `@AdminOnly`/`@UserOnly`/`@CanModerate` annotations move
from `user/adapter/in/keycloak` to `user/adapter/in/web/security` — they're
generic Spring Security role-checking helpers (`Role` + `@PreAuthorize`),
not Keycloak-specific; any JWT issuer producing the same claims shape would
use them identically. This leaves `adapter/in/keycloak` holding only what's
genuinely Keycloak-specific: `KeycloackJwtAuthenticationConverter` and
`JwtAuthenticationToken`.

`HasRole` itself splits by dependency:

- The raw SpEL string constants (`ADMIN`, `USER`, `MODERATOR`,
  `ADMIN_OR_MODERATOR` — plain `const val`s, no Spring dependency) move to
  **`user-api`**. `user-api`'s ArchUnit rule only bans Spring dependencies,
  not the constants themselves, so this doesn't violate it. This lets other
  modules that already depend on `user-api` reference `HasRole.ADMIN`
  instead of a hardcoded literal.
- The `@AdminOnly`/`@UserOnly`/`@CanModerate` annotations (which need
  `@PreAuthorize`, a Spring type) stay in `user`'s `adapter/in/web/security`
  — `user-api` can never depend on Spring, so these can't move.

`taxon/adapter/in/web/api/v1/TaxonController.kt` currently hardcodes
`@PreAuthorize("hasRole('ADMIN')")` as a bare string literal on the register
endpoint. `taxon/pom.xml` gains a `user-api` dependency (matching how
`booking-api` depended on `user-api` in the reference project for the same
kind of shared-identifier reason), and the controller switches to
`@PreAuthorize(HasRole.ADMIN)`.

Every moved/introduced piece gets real KDoc: `Role` (what each value means;
`authority` already carries the `ROLE_` prefix Spring expects), `HasRole`
(the raw SpEL strings; when to reach for these vs. the annotations), each
annotation (what it checks, a one-line usage example).

## Bug fix: `UserId.of()` regex

```kotlin
validate(UserId::value).matches("/^[A-Za-z0-9\\-._|]{8,255}\$/".toRegex())
```

embeds JS-style `/.../ ` regex delimiters as literal characters inside the
Kotlin string, so the value must literally start with `/` and end with
`$/` — no real Keycloak `sub` claim (a plain UUID) would ever match. Fix:

```kotlin
validate(UserId::value).matches("^[A-Za-z0-9\\-._|]{8,255}$".toRegex())
```

## Documentation: `docs/roles-and-permissions.md`

1. How roles flow end-to-end: Keycloak realm role → JWT `roles` claim (a
   flat string list — **not** Keycloak's default nested
   `realm_access.roles`; this app's tokens carry a flat `roles` claim) →
   `KeycloackJwtAuthenticationConverter` maps each entry to `Role` via
   `Role.valueOf()` → `SimpleGrantedAuthority("ROLE_X")` → Spring Security
   authorities on the request's `JwtAuthenticationToken`.
2. `Role` (`user-api`) is the single source of truth for valid role names —
   must match Keycloak realm role names exactly.
3. Two ways to protect an endpoint: the default `/api/**` →
   `.authenticated()` baseline (`SecurityConfig`, any logged-in user) vs.
   method-level role gating — `@AdminOnly`/`@UserOnly`/`@CanModerate`
   (usable only inside `user` itself) or `@PreAuthorize(HasRole.ADMIN)`
   using the shared `user-api` constants (usable from any module that
   depends on `user-api`, e.g. `taxon`).
4. How to add a new role: add it to the `Role` enum, configure the matching
   realm role in Keycloak, optionally add a new `HasRole` constant and/or
   convenience annotation.
5. Getting the current user in a controller: `@CurrentUser user: AuthenticatedUser`.
6. Why `user` has no workflows/persistence (cross-referencing the
   Architecture section above).

## Testing

- Unit test for the fixed `UserId.of()` regex: a valid Keycloak-style
  subject (UUID-shaped string, 8–255 chars from the allowed class) succeeds;
  a too-short or invalid value raises `ValidationErrors`. It was silently
  broken before this change — worth locking down.
- Updated ArchUnit tests per the Architecture section, run as part of
  `mvn -pl user-api,user -am test`.
- `UserTest.kt` in `server/src/test/kotlin/org/plantaludum/base/web/integration/user/`
  (that directory already holds two fully-commented-out stub files —
  `AuthenticationTest.kt`, `ResourceServerSecurityTest.kt`, left alone here,
  out of scope), using the `BaseWebTest` infrastructure already built for
  `taxon`: unauthenticated `GET /api/user/info` → 401; authenticated → 200
  with the expected `AuthenticatedUser` fields populated from the fake JWT's
  claims. This exercises the moved controller and `@CurrentUser` resolution
  end-to-end, not just a compile check.

Verification commands: `mvn -pl user-api,user -am test`, then
`mvn -pl server -am test` (bearing in mind `ApplicationTests` and
`ModulithHierarchyBootTest` are pre-existing failures unrelated to this
change — documented in `docs/liquibase-notes.md`/prior session context, not
something this design fixes), and `mvn test` as the final full-suite check.
