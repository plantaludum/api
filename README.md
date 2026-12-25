# Plantaludum

## Backend

Plantaludum API is build with Spring Boot and Kotlin.
The API follow the [modulith](docs/modulith.md) architecture.

### Dev environment

- postgres:5455
- keycloak:8095, which loads the realm `plantaludum` from `dev/keycloak/` when it has none
  (see [Keycloak realm configuration](docs/keycloak-realm.md))
- optional, with `--profile observability`: grafana:3000, prometheus:9090, loki:3100,
  otel-collector:4318 (see [Observability](docs/observability.md))

### Documentation

- [Modulith architecture](docs/modulith.md)
- [Enrichissement des observations de taxon](docs/taxon-observations-enrichment.md) : comment les
  espèces d'un quiz reçoivent des photos GBIF (déclencheur, parcours, tables, décisions)
- [Exploitation de l'enrichissement et `./enrich`](docs/enrichment.md)
- [Ingestion du référentiel et des occurrences](docs/ingestion.md)
- [Keycloak realm configuration](docs/keycloak-realm.md): the versioned realm, the settings the
  API relies on, secrets, production setup, how to export it again
- [Synchronisation des profils avec Keycloak](docs/keycloak-profile-sync.md)
- [Observability](docs/observability.md): local Grafana, Prometheus and Loki stack, export
  switch, example queries, logging convention
- [Avatar generator](docs/avatar-generator.md): the Rust program that draws the account avatars,
  how to build it, `AVATAR_GENERATOR_PATH`, what a deployment must provide
