# Task Completion Checklist

When a coding task is considered done:

1. **Tests** — run targeted first, then broaden:
   - `mvn -pl <module> test` for the module(s) touched (add `-am` if upstream changed).
   - `mvn -pl server test` when adapter/web/security/persistence/integration behavior changed
     (server holds the full Testcontainers-backed integration tests).
   - `mvn test` for a full-suite sanity pass before finishing.
2. **ArchUnit** — architecture/boundary tests run as part of the above. If you added new
   packages, new modules, or cross-module rules, **update/add ArchUnit tests** so boundaries
   stay enforced (see `mem:conventions`).
3. **Tests to add/update** — unit tests for domain/workflow changes; integration tests when
   adapter/web/security/persistence behavior changes.
4. **Schema changes** — add a Liquibase changeset (schema is Liquibase's job, not seeders);
   apply with `mvn -pl server liquibase:update`. Seeders (data only) tracked in `seeder_history`.
5. **API/contract changes** — if HTTP endpoints/DTOs changed, the springdoc OpenAPI feeds the
   `sdk/` client; regenerate the SDK if the contract moved (recent commits do this explicitly).

No separate lint/format step is configured beyond the Kotlin/Maven compile; a clean
`mvn test` (compile + ArchUnit + unit + integration) is the effective gate.
