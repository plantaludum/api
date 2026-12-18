# Plantaludum

## Backend

Plantaludum API is build with Spring Boot and Kotlin.
The API follow the [modulith](docs/modulith.md) architecture.

### Dev environment

- postgres:5455
- keycloak:8095

### Documentation

- [Modulith architecture](docs/modulith.md)
- [Enrichissement des observations de taxon](docs/taxon-observations-enrichment.md) : comment les
  espèces d'un quiz reçoivent des photos GBIF (déclencheur, parcours, tables, décisions)
- [Exploitation de l'enrichissement et `./enrich`](docs/enrichment.md)
- [Ingestion du référentiel et des occurrences](docs/ingestion.md)
