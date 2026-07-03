# Taxon module: fix and complete the existing contract

Date: 2026-07-03

## Context

`taxon` and `taxon-api` are untracked, pre-alpha scaffolding: `TaxonId`, the
`TaxonApi` contract (`RegisterTaxonCommand`, `GetTaxonWithIdQuery`), and DTOs
exist in `taxon-api`; the domain (`ScientificName`, `GbifReference`,
`Lineage`, `Taxon`) is partially modeled in `taxon`. None of it compiles:
`LocalTaxonApi` doesn't implement `TaxonApi`, `TaxonPersistenceAdapter` has
dead code and a type error, `TaxonWebConfig` scans a package that doesn't
exist (`io.liquidsoftware...` instead of `org.plantaludum...`), and no
`application.workflows` classes exist at all. Two incompatible
`WorkflowError` types are used across the module's two outbound ports. The
module is also not wired into `server` (no `pom.xml` dependency, not
imported in `ServerConfig`), so it's unreachable at runtime even once it
compiles.

The target architecture is documented in `AGENTS.md` and `docs/modulith.md`,
and demonstrated in the reference project at `.context/modulith` (the
`booking`/`booking-api` bounded context is the closest analog: a domain
module with real business entities, ports, workflows, and a web/persistence
adapter pair). `docs/domains/taxon/plantaludum-taxon-context-2.puml`
describes a larger target domain model (`TaxonomicStatus`, `VernacularName`,
`SynonymLink`, `isAccepted()`/`commonName()`/`matches()`) intended for the
future Quiz/Learning bounded context — that expansion is explicitly out of
scope for this round.

## Scope

Fix `taxon`/`taxon-api` until they compile and the two use cases already
declared on `TaxonApi` — `registerTaxon` and `getTaxonWithId` — work
end-to-end: domain → ports → workflows → persistence → web → wired into
`server`. Out of scope for this round:

- Expanding the domain model to match the full target
  (`TaxonomicStatus`/`VernacularName`/`SynonymLink`/lifecycle behavior).
- GBIF SDK integration (fetching taxon data live from GBIF). Registration in
  this round accepts an already-populated `TaxonDtoIn`; nothing calls the
  GBIF API.
- Per-resource ACL (`SecuredResource`/`AclChecker`). Taxon is shared
  reference data, not user-owned — see Security below.
- The GBIF SDK `pom.xml` version mismatch (`0.1.1` direct dependency vs
  `0.1.2` in `dependencyManagement`, currently a no-op) — irrelevant here
  since neither `taxon` nor `taxon-api` depends on the GBIF SDK yet.
- Building genuine parent/child Spring context isolation. `docs/modulith.md`
  describes bounded contexts running in separate child contexts, but the
  actual running code (`PlantaludumApplication.main()` +
  `ServerConfig`'s `@Import(UserModuleConfig::class)`) is a single flat
  context. Per AGENTS.md, code is the source of truth when it diverges from
  docs — `taxon` follows the same single-context `@Import` pattern already
  established by `user`, not a new isolation mechanism.

## Domain (`taxon/domain`)

Align `Taxon` with the sealed-ADT + delegation convention already used by
`user/domain/User.kt` (`UserFields`/`UserData`/`sealed class User`/
`ActiveUser`), rather than the current plain `interface Taxon` with no
validated construction entry point:

```kotlin
internal interface TaxonFields {
  val id: TaxonId
  val scientificName: ScientificName
  val lineage: Lineage
  val gbifReference: GbifReference
}

internal data class TaxonData(
  override val id: TaxonId,
  override val scientificName: ScientificName,
  override val lineage: Lineage,
  override val gbifReference: GbifReference,
) : TaxonFields

internal sealed class Taxon : TaxonFields {
  companion object {
    context(_: Raise<ValidationErrors>)
    fun newTaxonData(id: Long, scientificName: ScientificName, lineage: Lineage, gbifReference: GbifReference) =
      TaxonData(TaxonId.of(id), scientificName, lineage, gbifReference)
  }
}

internal data class RegisteredTaxon(private val data: TaxonData) : Taxon(), TaxonFields by data {
  companion object {
    context(_: Raise<ValidationErrors>)
    fun of(id: Long, scientificName: ScientificName, lineage: Lineage, gbifReference: GbifReference) =
      RegisteredTaxon(newTaxonData(id, scientificName, lineage, gbifReference))
  }
}
```

One concrete variant today (`RegisteredTaxon`, mirroring `User`'s single
`ActiveUser` variant) — a real sealed hierarchy with centralized validated
construction, able to grow a second variant later without reshaping call
sites, without inventing states (`TaxonomicStatus` etc.) that aren't in
scope yet.

`GbifReference.of()` currently validates nothing. Add
`validate(GbifReference::usageKey).isPositive()` — GBIF's mandatory taxon
identifier. `nubKey`/`parentKey`/`acceptedKey` stay optional/unvalidated
since they are legitimately absent for some GBIF records.

`ScientificName`, `Lineage`, `TaxonRef`, `TaxonRank` are unchanged.

## `taxon-api` contract changes

- `ClassificationDtoOut` gains a `clazz: String?` field (`TaxonRank.CLASS`).
  `Lineage.clazz` already exists on the domain side but was never surfaced
  in the output DTO — every `GetTaxonWithId` response was silently dropping
  it.
- `TaxonRegisteredEvent` gains a top-level `taxonId: Long` field:
  `TaxonRegisteredEvent(taxonId: Long, taxonDto: TaxonDtoIn)` (named
  `taxonId` rather than `id` — `AppEvent`/`BaseEvent` already declares an
  `id: UUID` for the event's own identity, so `id` would collide). Today it
  echoes back the caller's own input DTO, which has no id field at all, so a
  client registering a taxon can never learn what id was assigned.
  `taxonDto` stays typed as `TaxonDtoIn` — switching it to `TaxonDtoOut` was
  considered and rejected: `TaxonDtoOut.classification` is a flattened
  `ClassificationDtoOut` (bare `kingdom`/`phylum`/.../`genus` strings) with
  no per-ancestor `key: Long`, so it cannot losslessly represent the
  `List<TaxonRefDtoIn>` needed to reconstruct `TaxonAncestorRecord` rows.
  Keeping `TaxonDtoIn` avoids a lossy round-trip.

Everything else in `taxon-api` (`TaxonId`, `GetTaxonWithIdQuery`,
`RegisterTaxonCommand`, `TaxonNotFoundError`, `TaxonAlreadyExistError`, the
`TaxonApi` interface) is unchanged.

## Outbound ports (`taxon/application/port/out`)

Both ports migrate to `org.plantaludum.common.workflow.WorkflowError` (the
newer local error class) instead of the legacy
`org.plantaludum.common.usecase.WorkflowError` typealias — `taxon-api`'s and
`user-api`'s ArchUnit rules already steer away from the legacy workflow
package, and `TaxonEventPort` already uses the new type; `FindTaxonPort`
currently doesn't.

```kotlin
internal interface FindTaxonPort {
  suspend fun findById(id: Long): Either<WorkflowError, Taxon?>
  suspend fun findByGbifUsageKey(usageKey: Long): Either<WorkflowError, Taxon?>
}

interface TaxonEventPort {
  suspend fun <T : TaxonEvent> handle(event: T): Either<WorkflowError, T>
}
```

`findByGbifUsageKey` is new — needed for the duplicate-registration check.
`TaxonEventPort.handle` keeps its original generic
`<T : TaxonEvent> handle(event: T)` signature (matching
`AppointmentEventPort` in the reference `booking` module) rather than
narrowing to a concrete method. This does mean the persistence adapter must
handle an id-timing mismatch that booking doesn't have to deal with — see
Persistence adapter below.

## Workflows (`taxon/application/workflows`)

Named `RegisterTaxonUseCase`/`GetTaxonUseCase`, matching the naming already
implied by the existing `TaxonUseCaseErrorMappings.kt` stub. Each is a
single `suspend fun execute()` built directly on Arrow's `either {}`, not
the OSS `io.liquidsoftware:workflow` step-chain DSL
(`useCase<Request> { startWith {}; then() }`) that `booking`'s multi-step,
stateful use cases (e.g. `ScheduleAppointmentUseCase`) use. That DSL exists
to manage branching, multi-step, stateful workflows — `Appointment` has a
five-state lifecycle. Taxon's two operations are each a single linear
"validate → check → persist" or "validate → find → return" with no
branching; wrapping that in `WorkflowChainBuilderFactory` step classes would
be pure ceremony. `docs/modulith.md` itself frames the DSL as incidental:
"the important architectural point is not the library itself, but that the
use case is explicit, typed, and easy to find."

```kotlin
internal class GetTaxonUseCase(
  private val findTaxonPort: FindTaxonPort,
) {
  suspend fun execute(query: GetTaxonWithIdQuery): Either<ApplicationError, TaxonRetrievedEvent> =
    either {
      val taxon = findTaxonPort.findById(query.taxonId).mapLeft { it.toApplicationError() }.bind()
        ?: raise(TaxonNotFoundError("No taxon found for id ${query.taxonId}"))
      TaxonRetrievedEvent(taxonDto = taxon.toDtoOut())
    }
}

internal class RegisterTaxonUseCase(
  private val findTaxonPort: FindTaxonPort,
  private val taxonEventPort: TaxonEventPort,
) {
  suspend fun execute(command: RegisterTaxonCommand): Either<ApplicationError, TaxonRegisteredEvent> =
    either {
      val dto = command.taxonDto

      // Fail fast: validate the DTO into domain value objects before touching persistence.
      either<ValidationErrors, Unit> {
        ScientificName.of(dto.scientificName.full, dto.scientificName.canonical, dto.scientificName.authorship)
        Lineage.of(dto.lineage.map { TaxonRef.of(it.key, it.name, TaxonRank.valueOf(it.rank)) })
        GbifReference.of(dto.gbifReference.usageKey, dto.gbifReference.nubKey, dto.gbifReference.parentKey, dto.gbifReference.acceptedKey)
      }.mapLeft { ApplicationError.Validation(message = it.toErrString()) }.bind()

      val existing = findTaxonPort.findByGbifUsageKey(dto.gbifReference.usageKey)
        .mapLeft { it.toApplicationError() }.bind()
      if (existing != null) {
        raise(TaxonAlreadyExistError("Taxon with GBIF usageKey ${dto.gbifReference.usageKey} already exists"))
      }

      val placeholder = TaxonRegisteredEvent(taxonId = 0L, taxonDto = dto)
      taxonEventPort.handle(placeholder).mapLeft { it.toApplicationError() }.bind()
    }
}
```

`id = 0L` on the pre-persistence event is a documented placeholder — see
Persistence adapter for how the real id is substituted in. `taxon.toDtoOut()`
(domain `Taxon` → `TaxonDtoOut`) is a small private extension in
`GetTaxonUseCase.kt`; it's a single mapping direction used in one place, so
it doesn't warrant a separate `application/mapper` package the way
booking's two-directional `BookingMapper` does.

`TaxonUseCaseErrorMappings.kt` (currently an empty stub written for the
`useCase{}` DSL's `UseCaseError.DomainError` shape, which this design
doesn't use) is repurposed into:

```kotlin
internal fun WorkflowError.toApplicationError(): ApplicationError = when (this) {
  is WorkflowValidationError -> ApplicationError.Validation(message = message)
  is UnauthorizedWorkflowError -> ApplicationError.Unauthorized(message = message)
  is ServerError -> ApplicationError.Unexpected(message = message)
  is MissingHandler -> ApplicationError.Unexpected(message = message)
  else -> ApplicationError.Unexpected(message = message)
}
```

`WorkflowError` is an open (`abstract`) hierarchy owned by `common`, not a
taxon-local sealed type, so the trailing `else` branch is appropriate here —
the same shape `common.usecase.WorkflowErrorBridge` already uses for an
analogous bridge.

## Persistence adapter (`taxon/adapter/out/persistence`)

`TaxonEntity`/`TaxonRepository` are already correct and unchanged.
`TaxonPersistenceAdapter` is rewritten (it currently doesn't compile: `toTaxon()`
is dead code referencing the `Taxon` type as a bare expression, and
`findById` assigns a Java `Optional<TaxonEntity>` where a nullable was
expected):

```kotlin
internal class TaxonPersistenceAdapter(
  private val taxonRepository: TaxonRepository,
) : FindTaxonPort, TaxonEventPort {

  override suspend fun findById(id: Long): Either<WorkflowError, Taxon?> = withContextIO {
    either {
      val entity = workflowBoundary { taxonRepository.findById(id).orElse(null) } ?: return@either null
      entity.toRegisteredTaxon().bind()
    }
  }

  override suspend fun findByGbifUsageKey(usageKey: Long): Either<WorkflowError, Taxon?> = withContextIO {
    either {
      val entity = workflowBoundary { taxonRepository.findByGbifUsageKey(usageKey) } ?: return@either null
      entity.toRegisteredTaxon().bind()
    }
  }

  override suspend fun <T : TaxonEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
    either {
      when (event) {
        is TaxonRegisteredEvent -> {
          val saved = workflowBoundary { taxonRepository.save(event.taxonDto.toEntity()) }
          @Suppress("UNCHECKED_CAST")
          (TaxonRegisteredEvent(taxonId = saved.id!!, taxonDto = event.taxonDto) as T)
        }
        is TaxonRetrievedEvent -> raise(ServerError("TaxonRetrievedEvent is not a persistable event"))
      }
    }
  }

  private fun TaxonEntity.toRegisteredTaxon(): Either<WorkflowError, Taxon> =
    either<ValidationErrors, Taxon> {
      val scientificName = ScientificName.of(scientificNameFull, scientificNameCanonical, scientificNameAuthorship)
      val lineage = Lineage.of(ancestors.map { TaxonRef.of(it.key, it.name, TaxonRank.valueOf(it.rank)) })
      val gbifReference = GbifReference.of(gbifUsageKey, gbifNubKey, gbifParentKey, gbifAcceptedKey)
      RegisteredTaxon.of(id!!, scientificName, lineage, gbifReference)
    }.mapLeft { WorkflowValidationError(it) }

  private fun TaxonDtoIn.toEntity(): TaxonEntity = TaxonEntity(
    scientificNameFull = scientificName.full,
    scientificNameCanonical = scientificName.canonical,
    scientificNameAuthorship = scientificName.authorship,
    gbifUsageKey = gbifReference.usageKey,
    gbifNubKey = gbifReference.nubKey,
    gbifParentKey = gbifReference.parentKey,
    gbifAcceptedKey = gbifReference.acceptedKey,
    ancestors = lineage.map { TaxonAncestorRecord(it.key, it.name, it.rank) }.toSet(),
  )
}
```

**Why the unchecked cast.** Booking's `AppointmentId` is client-generated
(`NamespaceIdGenerator.nextId()`) before the event is built, so
`BookingPersistenceAdapter.handle()` can echo back the exact `event`
instance it received — it already carries the real, final id. Taxon's id is
DB auto-increment (`@Id val id: Long? = null`), so the workflow cannot know
the real id before saving. The adapter constructs a **new**
`TaxonRegisteredEvent` with the real id once the save completes, and casts
it `as T`. This is safe in practice, not just in theory: within the
`is TaxonRegisteredEvent ->` branch, `event` is smart-cast to
`TaxonRegisteredEvent`, and `T` was fixed by the caller to exactly
`TaxonRegisteredEvent` before this function was entered — the constructed
value's runtime type always matches `T` at that call site. An alternative
without any cast (adapter echoes the same event back unchanged; the
workflow does a second `findByGbifUsageKey` read after a successful write
to obtain the real id) was considered and rejected: it adds a redundant DB
round trip solely to avoid a cast that cannot actually fail.

`handle()` is exhaustive over `TaxonEvent`'s two variants even though only
one is a real write, per AGENTS.md's exhaustive-`when` preference — and it
documents that `TaxonRetrievedEvent` (a query result, never a write) is not
a valid input to this port.

`TaxonPersistenceConfig` (new file, mirrors `BookingPersistenceConfig`) adds:

```kotlin
@Configuration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.taxon.adapter.out.persistence"])
internal class TaxonPersistenceConfig {
  @Bean
  fun taxonPersistenceAdapter(taxonRepository: TaxonRepository): TaxonPersistenceAdapter =
    TaxonPersistenceAdapter(taxonRepository)
}
```

There is no existing `@EnableJdbcRepositories` usage anywhere in this repo
to follow (no module has a working persistence layer yet — `user`'s
changelog is empty and it has no entity/repository at all), so this is new
ground rather than a deviation from an established pattern. It's added
explicitly rather than relying on Spring Boot's default
autoconfiguration-package repository scan, because `TaxonModuleConfig`
(which carries `@EnableAutoConfiguration`) lives in
`org.plantaludum.base.taxon.config`, not in
`org.plantaludum.base.taxon.adapter.out.persistence` where `TaxonRepository`
actually lives.

## Web adapter (`taxon/adapter/in/web`)

```kotlin
internal object V1TaxonPaths {
  private const val API = "/api"
  private const val V1 = "$API/v1"
  const val REGISTER_TAXON = "$V1/taxons"
  const val GET_TAXON = "$V1/taxons/{id}"
}

@RestController
class TaxonController(
  private val taxonApi: TaxonApi,
) {
  @PostMapping(V1TaxonPaths.REGISTER_TAXON)
  @PreAuthorize("hasRole('ADMIN')")
  suspend fun register(@RequestBody dto: TaxonDtoIn): ResponseEntity<*> =
    taxonApi.registerTaxon(RegisterTaxonCommand(dto))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.taxonDto) })

  @GetMapping(V1TaxonPaths.GET_TAXON)
  suspend fun getById(@PathVariable id: Long): ResponseEntity<*> =
    taxonApi.getTaxonWithId(GetTaxonWithIdQuery(id))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.taxonDto) })
}

private fun ApplicationError.toErrorResponse(): ResponseEntity<ApplicationError> =
  ResponseEntity.status(when (this) {
    is NotFoundApplicationError -> HttpStatus.NOT_FOUND
    is ConflictApplicationError -> HttpStatus.CONFLICT
    is ValidationApplicationError -> HttpStatus.BAD_REQUEST
    is AuthorizationApplicationError -> HttpStatus.FORBIDDEN
    else -> HttpStatus.INTERNAL_SERVER_ERROR
  }).body(this)
```

The existing file `adapter/in/web/api/v1/TaxonController.kt` currently
declares a class named `TaxonMethodController` — renamed to `TaxonController`
to match its own filename. The `ApplicationError → HttpStatus` mapping is a
private extension local to this file, the same shape booking used per
controller rather than a shared `common` helper — `taxon` is the only
module that needs it right now; move it to `common` when a second
controller needs the same mapping, not before.

`TaxonWebConfig`'s `@ComponentScan` package name is fixed:
`io.liquidsoftware.base.taxon.adapter.in.web` →
`org.plantaludum.base.taxon.adapter.in.web`.

## Security

Taxon data is shared reference data, not user-owned, so no per-resource ACL
(`SecuredResource`/`AclChecker`) is used — unlike `Appointment`, which ties
each resource to an owning `userId`. `GET /api/v1/taxons/{id}` needs no
method-level annotation: `SecurityConfig` already gates all of `/api/**` to
`.authenticated()` by default. `POST /api/v1/taxons` additionally requires
`@PreAuthorize("hasRole('ADMIN')")` (method security is already enabled via
`@EnableMethodSecurity`). The `@AdminOnly` annotation in
`user/adapter/in/keycloak/Annotations.kt` is not used here — it lives in
`user`'s internal adapter package, not `user-api`, and `taxon` has no
dependency on `user` or `user-api`; using it would require adding a
cross-module implementation dependency the architecture rules disallow.
Plain `@PreAuthorize` needs no new dependency.

`ExecutionContext` (`common/security/ExecutionContext.kt`) is currently an
empty stub with no usable methods — the unused import in the current
`TaxonController` stub is dropped rather than wired to anything.

## Module wiring and server composition

- `LocalTaxonApi` implements both `TaxonApi` methods by delegating to
  `ModuleApiRegistry.require(TaxonApi::class)`, matching `LocalAppointmentApi`.
- `TaxonApiConfig` wires `RegisterTaxonUseCase`/`GetTaxonUseCase`
  (constructor-injected with `FindTaxonPort`/`TaxonEventPort`, both
  satisfied by the single `TaxonPersistenceAdapter` bean) and registers a
  `TaxonApi` implementation into `ModuleApiRegistry` as a
  `ModuleApiRegistration<TaxonApi>` bean. Drops the currently-unused
  `PasswordEncoder` import.
- `TaxonModuleAdapterConfig` exposes `@Bean fun taxonApi(): TaxonApi = LocalTaxonApi()`.
- `server/pom.xml` gets a new `<dependency>` on `taxon` (matching how `user`
  is already declared) — `taxon` is not currently wired into the runnable
  application at all.
- `ServerConfig` adds `TaxonModuleConfig::class` to its `@Import(...)` list,
  matching `UserModuleConfig::class`.

## Testing plan

Per AGENTS.md's testing expectations, using the existing test scaffolding
already present in the module:

- **ArchUnit** (`taxon/arch/DependencyRuleTests.kt`,
  `taxon-api/api/arch/DependencyRuleTests.kt`) — already written and already
  enforces the right package boundaries; no changes needed, must keep
  passing once real code fills in `application.workflows` etc.
- **Domain unit tests** (new): `GbifReference` (usageKey must be positive),
  `RegisteredTaxon.of()` (valid construction, propagated validation errors
  from nested value objects).
- **Workflow unit tests**: fill in the empty `taxonUseCaseFixtures.kt` stub
  with fixture builders (fake `FindTaxonPort`/`TaxonEventPort`
  implementations), matching `BookingUseCaseFixtures.kt`'s style. Cover
  `RegisterTaxonUseCase` (success; duplicate `gbifUsageKey` →
  `TaxonAlreadyExistError`; invalid DTO → `ApplicationError.Validation`) and
  `GetTaxonUseCase` (success; unknown id → `TaxonNotFoundError`).
- **Persistence integration test**: fill in the empty
  `TaxonPersistenceAdapterArrowContractTest.kt` skeleton as a real
  `@Testcontainers`-backed test against Postgres (the project's actual DB,
  confirmed via `liquibase.properties`/`application.yml` — `server`'s
  Mongo Testcontainers usage documented in `docs/modulith.md` is for a
  different concern and doesn't apply here). Run the `taxon` Liquibase
  changelog, exercise `save` → `findById` → `findByGbifUsageKey` round-trips
  against the real adapter.
- **Web/security test**: unauthenticated request → 401; authenticated
  non-admin `POST /api/v1/taxons` → 403; admin `POST` → 200 with the
  registered id in the response; `GET /api/v1/taxons/{id}` on a missing id
  → 404.

Verification commands: `mvn -pl taxon-api test`, `mvn -pl taxon -am test`,
then `mvn -pl server -am test` once the module is wired into `server`, and
`mvn test` as the final full-suite check before considering the work done.
