# Changelog

Changes of the Plantaludum API and of its Kotlin SDK, which share one version, the latest
version first. This file is generated from the commit messages by `scripts/release.sh`: never
edit it by hand (docs/deployment/releases.md).

## [0.24.0] - 2027-01-01

### Breaking Changes

- **taxon:** remove the registration of a taxon

  stop calling POST /api/v1/taxons (registerTaxon), it answers 404. Taxa come from the import of a Catalogue of Life archive only.

### Features

- **species-description:** serve the description of a taxon
- **taxon:** read a taxon, its names and its photos without an account

## [0.23.0] - 2026-12-30

### Features

- **keycloak:** add the client of the web app to the realm
- **deploy:** run the web app in the production stack

## [0.22.0] - 2026-12-27

### Features

- **migrate:** roll back the last schema change sets

## Earlier versions

The versions of the SDK up to 0.21.0 are in [sdk/CHANGELOG.md](sdk/CHANGELOG.md).
