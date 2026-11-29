# User bounded context — Social slice (Friendship + Block)

Date: 2026-07-05

## Context

`user` currently only translates a Keycloak JWT into domain/DTO shapes and
gates endpoints by role — it deliberately has no persistence or workflows
(see `docs/specs/2026-07-04-user-module-cleanup-design.md`). This design adds
the **social** part of the User bounded context modelled in
`docs/domains/user/plantaludum-user-context.puml`: friendships and blocks.
The other slices in that model (favorites/likes, quiz history) are **out of
scope** here and get their own specs later.

This slice extends the existing `user` / `user-api` Maven modules — same
bounded context, not a new module (`AGENTS.md`: "if the behavior belongs to an
existing bounded context, keep the implementation inside that module"). All
new code mirrors the existing `quiz` slice one-for-one: sealed domain types
built with Arrow `Raise`, workflow use-cases, `port.out` + a JDBC persistence
adapter, a `ModuleApiRegistry`-backed API contract in `user-api`, and web
controllers. Because we are adding persistence + workflows, the "workflow-less
by design" KDoc block on `UserModuleConfig` is revised (it still describes the
JWT-translation responsibility, but no longer claims the module has no
persistence/workflows).

## Scope

- Friendship lifecycle: send request, respond (accept / decline), cancel a
  pending request, remove an existing friend.
- Friendship reads: list a user's accepted friends, list a user's pending
  requests, check whether two users are friends.
- Block: block a user, unblock, list blocked users.
- Cross-module contracts: `FriendshipApi` and `BlockApi` in `user-api`,
  registered via `ModuleApiRegistry` (so `quiz`'s future
  `QuizVisibility.FRIEND` can call `areFriends`).

Explicitly **not** in scope: favorites, quiz likes, quiz games/progression;
notifications; friend suggestions; enforcing `QuizVisibility.FRIEND` inside
`quiz` (only the query it will need is provided).

## Domain (`user.domain`)

Follows the `quiz` sealed + `Fields` interface + `Data` holder pattern.

- **`UserPair`** (VO): canonical identity of an unordered user couple.
  `of(a: UserId, b: UserId)` orders the two by `String.compareTo` into
  `lower`/`upper`, and raises a `ValidationErrors` if `a == b` — self-pairing
  (and therefore self-friendship) is unrepresentable.
- **`FriendshipId` / `BlockId`** (VO): minted UUID-string ids, mirroring
  `QuizId` (`generate()` + `of()` validating a UUID).
  - *ponytail:* duplicates the `QuizId` shape locally instead of extracting a
    shared `common` UUID-id type now — extraction would touch the `quiz`
    module and is out of this slice. `QuizId`'s KDoc already flags this as the
    trigger point; leave a note, don't do it here.
- **`FriendshipStatus`** enum: `PENDING`, `ACCEPTED`, `DECLINED` (matches the
  PUML; used as the persisted discriminator and in DTOs).
- **`Friendship`** sealed aggregate over `FriendshipFields`
  (`id`, `pair`, `requestedBy`, `createdAt`):
  - `PendingFriendship` — no `respondedAt`.
  - `RespondedFriendship` — carries a non-null `respondedAt` and a
    `status` constrained to `ACCEPTED` or `DECLINED` (the factory raises if
    handed `PENDING`). This makes the PUML's nullable `respondedAt` an
    unrepresentable-otherwise invariant rather than a runtime nullable field
    (`AGENTS.md`: represent lifecycle with types, not nullable fields).
  - Transitions live on the domain type: `PendingFriendship.accept(at)` and
    `.decline(at)` return a `RespondedFriendship`. *Authorization* (only the
    non-requester may respond) is a workflow concern, checked against
    `requestedBy` + `pair`, not encoded in the transition signature.
- **`Block`**: plain immutable aggregate (`id`, `blocker`, `blocked`,
  `createdAt`) — no lifecycle. Per the PUML note, a block is directional and
  independent of friendship: **no cross-aggregate checks** — blocking neither
  requires nor breaks a friendship, and a block does not prevent or cancel a
  friend request. Honors the model; recorded here as deliberate.

**Timestamps:** the PUML shows `Friendship.createdAt: Instant` but
`Block.createdAt: LocalDateTime`. The rest of the codebase (quiz, taxon,
observation) uses `LocalDateTime` uniformly; this slice uses `LocalDateTime`
throughout for consistency.

## Application (`user.application`)

### Ports out (`application.port.out`)

- `FindFriendshipPort`: `findById(id)`, `findByPair(lower, upper)`,
  `findAcceptedForUser(userId)`, `findPendingForUser(userId)`.
- `FriendshipEventPort`: `handle(event)` — persists create / respond, and
  deletes on cancel / remove.
- `FindBlockPort`: `findByBlockerAndBlocked(blocker, blocked)`,
  `findByBlocker(blockerId)`.
- `BlockEventPort`: `handle(event)` — persists block / unblock.

### Workflows (`application.workflows`), one use-case class each

Friendship:

1. **SendFriendRequestUseCase** — build `UserPair` (self → `Validation`),
   load any existing friendship for the pair, then branch:
   - none → insert a new `PendingFriendship`;
   - existing `DECLINED` → **re-open** it to `PENDING` (new `requestedBy`,
     cleared `respondedAt`) so a decline is not a permanent dead-end while
     still respecting the unique-pair constraint;
   - existing `PENDING` or `ACCEPTED` → `Conflict`.
2. **RespondToFriendRequestUseCase** — load by id (`NotFound`); reject if not
   `PENDING` (`Conflict`); reject if `responderId` is `requestedBy` or not a
   member of the pair (`Forbidden`); apply `accept`/`decline`; persist update.
3. **CancelFriendRequestUseCase** — load by id (`NotFound`); must be `PENDING`
   and owned by `requestedBy` (`Forbidden`/`Conflict`); delete the row.
4. **RemoveFriendUseCase** — load by id (`NotFound`); must be `ACCEPTED` and
   the caller a member of the pair (`Forbidden`); delete the row.
5. **GetFriendsUseCase** — accepted friendships for the user.
6. **GetPendingFriendRequestsUseCase** — pending friendships for the user
   (the DTO carries `requestedBy`, so a client can split incoming vs outgoing).
7. **AreFriendsUseCase** — boolean: an `ACCEPTED` friendship exists for the
   canonical pair of the two users.

Block:

8. **BlockUserUseCase** — self → `Validation`; existing block → `Conflict`;
   else insert.
9. **UnblockUserUseCase** — no block → `NotFound`; else delete.
10. **GetBlockedUsersUseCase** — blocks for the blocker.

Domain-error → `ApplicationError` mapping lives in a
`UserSocialUseCaseErrorMappings.kt` (mirrors `QuizUseCaseErrorMappings`),
mapping stable codes to `NotFound` / `Conflict` / `Forbidden`.

## Contracts (`user-api`)

Two registered interfaces mirroring `QuizApi`, plus their DTO / command /
query / event / error types (`FriendshipApiTypes.kt`, `BlockApiTypes.kt` or
per the quiz split `...Api.kt` + `...Dtos.kt`):

- **`FriendshipApi`**: `sendFriendRequest`, `respondToFriendRequest`,
  `cancelFriendRequest`, `removeFriend`, `getFriends`,
  `getPendingFriendRequests`, `areFriends`.
- **`BlockApi`**: `blockUser`, `unblockUser`, `getBlockedUsers`.

DTOs:

- `FriendshipDtoOut(id, userA, userB, requestedBy, status, createdAt, respondedAt?)`
  — `userA`/`userB` are the canonical `lower`/`upper`; the consumer derives
  "the other user" relative to whoever it queried for.
- `BlockDtoOut(id, blocker, blocked, createdAt)`.

Errors implement the matching `ApplicationError` marker
(`NotFoundApplicationError`, `ConflictApplicationError`,
`ValidationApplicationError`, `AuthorizationApplicationError`), each with a
stable `code` (e.g. `FRIENDSHIP_NOT_FOUND`, `FRIENDSHIP_ALREADY_EXISTS`,
`SELF_FRIENDSHIP`, `NOT_FRIEND_REQUEST_RECIPIENT`, `FRIEND_REQUEST_NOT_PENDING`,
`SELF_BLOCK`, `ALREADY_BLOCKED`, `BLOCK_NOT_FOUND`).

`LocalFriendshipApi` / `LocalBlockApi` in `adapter.out.module` delegate to
`ModuleApiRegistry.require(...)`, exactly like `LocalQuizApi`.

## Adapters

### Persistence (`adapter.out.persistence`)

- `FriendshipEntity` (`@Table("friendship")`): `id` (String pk, assigned UUID
  → explicit `insert()`), `lowerUserId`, `upperUserId`, `requestedBy`,
  `status`, `createdAt`, `respondedAt?`. `FriendshipRepository :
  CrudRepository<FriendshipEntity, String>` with a derived
  `findByLowerUserIdAndUpperUserId`, plus lookups by member for the list
  queries (a `@Query` matching `lower_user_id = :u OR upper_user_id = :u`,
  optionally filtered by status).
- `BlockEntity` (`@Table("block")`): `id`, `blocker`, `blocked`, `createdAt`;
  `BlockRepository` with `findByBlockerAndBlocked` and `findByBlocker`.
- `FriendshipPersistenceAdapter` implements `FindFriendshipPort` +
  `FriendshipEventPort`; `BlockPersistenceAdapter` implements `FindBlockPort`
  + `BlockEventPort`. Mirror `QuizPersistenceAdapter`: `withContextIO` +
  `either {}` + `workflowBoundary`, explicit `insert()` for assigned ids,
  `JdbcAggregateOperations` for update/delete.

### Web (`adapter.in.web`)

- `FriendshipController` + `BlockController` under `adapter.in.web.api.v1`,
  depending on `FriendshipApi` / `BlockApi`. The acting user comes from
  `@CurrentUser user: AuthenticatedUser`; `@PreAuthorize(HasRole.USER)`.
  Reuse the `ApplicationError.toErrorResponse()` status mapping from
  `QuizController`.
- `V1UserSocialPaths` (or `V1FriendshipPaths` + `V1BlockPaths`):
  - `POST   /api/v1/friend-requests`                 (send; body: target id)
  - `POST   /api/v1/friend-requests/{id}/response`   (accept/decline)
  - `DELETE /api/v1/friend-requests/{id}`            (cancel pending)
  - `GET    /api/v1/friends`                         (accepted)
  - `GET    /api/v1/friends/pending`                 (pending)
  - `DELETE /api/v1/friends/{id}`                    (remove accepted)
  - `GET    /api/v1/friends/{userId}/status`         (areFriends)
  - `POST   /api/v1/blocks`                          (block; body: blocked id)
  - `DELETE /api/v1/blocks/{blockedUserId}`          (unblock)
  - `GET    /api/v1/blocks`                          (list)
- `UserWebConfig` already exists (`@ComponentScan` over
  `user.adapter.in.web`); the new controllers are picked up automatically.

## Config

- `UserApiConfig` — `@Bean` registrations wiring the ports into the use-cases
  and registering `FriendshipApi` / `BlockApi` with `ModuleApiRegistry`
  (mirrors `QuizApiConfig`). Re-added to `UserModuleConfig`'s `@Import`.
- `UserModuleAdapterConfig` — `@Bean fun friendshipApi() = LocalFriendshipApi()`
  and `blockApi() = LocalBlockApi()`.
- `UserPersistenceConfig` in `adapter.out.config` —
  `@EnableJdbcRepositories` over `user.adapter.out.persistence`, `@Bean`s for
  the two persistence adapters (mirrors `QuizPersistenceConfig`).

## Database

New `user/src/main/resources/db/changelog/user/db.changelog-friendship.yaml`
and `user/src/main/resources/db/changelog/user/db.changelog-block.yaml`:

- `friendship`: `id VARCHAR(255) PK`, `lower_user_id`/`upper_user_id`/
  `requested_by VARCHAR(255) NOT NULL`, `status VARCHAR(20) NOT NULL`,
  `created_at TIMESTAMP NOT NULL`, `responded_at TIMESTAMP` (nullable),
  **unique (`lower_user_id`, `upper_user_id`)** — DB-level backing for the
  "no duplicate pair" rule.
- `block`: `id VARCHAR(255) PK`, `blocker`/`blocked VARCHAR(255) NOT NULL`,
  `created_at TIMESTAMP NOT NULL`, **unique (`blocker`, `blocked`)**.

Wire it into `server/.../db.changelog-master.yaml` (append a `user` include).

## Module wiring

`user/pom.xml` needs no new cross-module `-api` deps — the social slice
references only `UserId`, all internal to the User context (unlike `quiz`,
which pulls in `taxon-api`/`observation-api`). Persistence types
(`JdbcAggregateOperations`, `@Table`, Liquibase) come transitively via
`common`, as they do for `quiz`. `user-api/pom.xml` is unchanged (already
depends on `common`).

## Testing

Mirror the `quiz` test set:

- **Domain unit tests:** `UserPair` canonicalization + self-pair rejection;
  `Friendship` accept/decline transitions and the `RespondedFriendship`
  non-`PENDING` invariant.
- **Workflow unit tests** (fake ports, `runBlocking`): send happy path +
  self/duplicate/re-open-declined; respond accept/decline + not-recipient +
  not-pending; cancel/remove authorization; block self/duplicate; unblock
  missing; the read use-cases; `areFriends` true/false.
- **Persistence contract tests** (Testcontainers + Liquibase, per
  `QuizPersistenceAdapterArrowContractTest`): friendship insert → find by
  pair / by member, update on respond, delete on cancel/remove, unique-pair
  conflict; block insert → find, delete on unblock.
- **ArchUnit:** update `user/arch/DependencyRuleTests` back to the full
  hexagonal shape (add `.outgoing("out.persistence")`, `.outgoing("out.module")`,
  `.workflows("workflows")`, `.outgoingPorts("port.out")`) and re-add the
  `testWorkflowPackageDependencies()` test — the 2026-07-04 cleanup removed
  these on the premise the module would stay workflow-less; that premise no
  longer holds. `user-api/arch/DependencyRuleTests` stays green (new API types
  add no Spring dependency).
- **Web integration test** (`server/.../web/integration/user/`, per
  `TaxonTest`/`BaseWebTest`): send → respond → list happy path, and a 401
  unauthenticated check on one endpoint.

Verification: `mvn -pl user-api,user -am test`, then `mvn -pl server -am test`
(`ApplicationTests` / `ModulithHierarchyBootTest` are pre-existing failures
unrelated to this change), then `mvn test`.

## Notes / deliberate simplifications

- Block ⟂ Friendship: no cross-checks, per the PUML note.
- Declined friendships are re-openable via a fresh send (no separate
  re-request endpoint).
- `FriendshipId`/`BlockId` duplicate the `QuizId` UUID shape rather than
  sharing a `common` type (extraction deferred; touches `quiz`).
- No pagination on the list endpoints yet (friend/block counts are small);
  add when a real dataset needs it.