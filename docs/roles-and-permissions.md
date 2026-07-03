# Roles and permissions

How a Keycloak role ends up authorizing (or rejecting) a request in this
app, and how to add a new one. This project is a Keycloak-backed OAuth2
resource server — this is *not* the ACL/`SecuredResource` system described
in `docs/modulith.md`'s reference project (that project authenticates with
plain username/password, not Keycloak, and doesn't apply here).

## How a role flows end-to-end

1. A Keycloak realm role is assigned to a user (in the Keycloak admin
   console, out of band from this codebase).
2. Keycloak issues a JWT whose **`roles` claim is a flat list of role
   names** — e.g. `"roles": ["ADMIN"]`. This is *not* Keycloak's default
   nested `realm_access.roles` shape; this app's Keycloak client/mapper is
   configured to emit a flat `roles` claim instead, so `KeycloackJwtAuthenticationConverter`
   reads it directly.
3. Spring Security decodes the raw bearer token into a `Jwt` (via the
   configured `JwtDecoder` — in production, resolved against the configured
   Keycloak issuer; in tests, `FakeJwtDecoder` — see
   `server/src/test/kotlin/org/plantaludum/base/test/BaseWebTest.kt`).
4. `KeycloackJwtAuthenticationConverter`
   (`user/adapter/in/keycloak/KeycloackJwtAuthenticationConverter.kt`) maps
   each string in the `roles` claim to a
   [`Role`](../user-api/src/main/kotlin/org/plantaludum/base/user/application/port/in/Role.kt)
   via `Role.valueOf(...)`, silently dropping any claim value that isn't a
   known `Role` name. Each resolved `Role` becomes a
   `SimpleGrantedAuthority(role.authority)` (`"ROLE_<name>"`, the form
   Spring Security's `hasRole(...)` expects) on the request's
   `JwtAuthenticationToken`.
5. Spring Security evaluates those authorities against whatever
   authorization rule protects the endpoint — see below.

`Role` (`user-api`) is the single source of truth for valid role names —
they must match the Keycloak realm role names exactly, since step 4 does an
exact-name lookup.

## Protecting an endpoint

Two layers, from broad to specific:

- **Any authenticated user**: the default. `SecurityConfig`
  (`server/.../config/SecurityConfig.kt`) already gates all of `/api/**` to
  `.authenticated()` — no annotation needed on the endpoint itself.
- **A specific role**: add a method-level check. Two equivalent ways to
  write it, depending on where the code lives:
  - **Inside `user` itself**: use the convenience annotations in
    `user/adapter/in/web/security/Annotations.kt` —
    `@AdminOnly`, `@UserOnly`, `@CanModerate`. Example:
    ```kotlin
    @AdminOnly
    @DeleteMapping("/api/user/{id}")
    fun deleteUser(@PathVariable id: String) { ... }
    ```
  - **From any other module** (e.g. `taxon`): the annotations above can't be
    used directly — `user`'s implementation module can't be depended on
    across module boundaries, only `user-api`. Depend on `user-api` and use
    [`HasRole`](../user-api/src/main/kotlin/org/plantaludum/base/user/application/port/in/HasRole.kt)'s
    raw SpEL constants with `@PreAuthorize` directly:
    ```kotlin
    @PreAuthorize(HasRole.ADMIN)
    @PostMapping(V1TaxonPaths.REGISTER_TAXON)
    suspend fun register(@RequestBody dto: TaxonDtoIn): ResponseEntity<*> { ... }
    ```
    (see `taxon/adapter/in/web/api/v1/TaxonController.kt` for the real
    usage). `HasRole` has no Spring dependency itself — it's plain string
    constants — so it can live in `user-api` even though `user-api`'s
    ArchUnit rules ban Spring dependencies entirely; only the `@AdminOnly`-style
    annotations (which do need `@PreAuthorize`, a Spring type) had to stay
    in `user`.

## Getting the current user in a controller

```kotlin
fun getUserInfo(@CurrentUser user: AuthenticatedUser) = user
```

`@CurrentUser` (`common/security/auth/CurrentUser.kt`) is a thin wrapper
around Spring Security's `@AuthenticationPrincipal`; the principal is
already the `AuthenticatedUser` built in step 4 above.

## Adding a new role

1. Add the name to the `Role` enum in `user-api`.
2. Create/assign the matching realm role in Keycloak — the name must match
   exactly (case-sensitive).
3. Optionally add a `HasRole` constant and/or a convenience annotation in
   `user/adapter/in/web/security/Annotations.kt` if the role will be
   checked in more than one place.

## Why `user` has no workflows or persistence

Keycloak is the source of truth for identity — there's nothing for `user`
to persist or orchestrate locally. The module exists purely to translate an
already-verified JWT into the domain/DTO shapes the rest of the app needs,
and to gate endpoints by role. `user/config/UserModuleConfig.kt` documents
this in its own KDoc, and `user/arch/DependencyRuleTests.kt` only declares
the layers that actually exist (`domain`, `adapter.in.web`,
`adapter.in.keycloak`, `application.port.in`, `config`) — no
`application.workflows`, `application/port/out`, or `adapter/out/*`.
