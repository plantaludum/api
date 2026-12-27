# Plantaludum API

[![Kotlin 2.3](https://img.shields.io/badge/Kotlin-2.3-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Spring Boot 4.0](https://img.shields.io/badge/Spring_Boot-4.0-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Java 21](https://img.shields.io/badge/Java-21-E76F00?logo=openjdk&logoColor=white)](#run-locally)
[![PostgreSQL 17](https://img.shields.io/badge/PostgreSQL-17-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Keycloak 26](https://img.shields.io/badge/Keycloak-26-4D4D4D?logo=keycloak&logoColor=white)](docs/keycloak-realm.md)
[![License: AGPL-3.0-only](https://img.shields.io/badge/license-AGPL--3.0--only-4B662C)](LICENSE)
[![Feedback welcome](https://img.shields.io/badge/feedback-welcome-FFCC00)](#feedback)

The backend for Plantaludum, a mobile app for learning to recognize plants.
It serves quizzes, records games and illustrates plants with observations from
datasets published on [GBIF](https://www.gbif.org/).

The API is a Kotlin and Spring Boot [modular monolith](docs/modulith.md).
PostgreSQL stores application data and Keycloak manages authentication.

## Run locally

Install JDK 21, Maven, Docker with Compose and Rust 1.88 or later. Configure
Maven access to GitHub Packages for the `github-plantaludum` repository in
[pom.xml](pom.xml). The build uses the
[GBIF Kotlin SDK](https://github.com/plantaludum/gbif-api-kotlin-sdk) from that registry.

From a fresh checkout, create your local configuration:

```sh
cp .env.example .env
cp dev/.env.example dev/.env
```

Fill in the two files using the [Keycloak realm guide](docs/keycloak-realm.md).
Create `liquibase.properties` at the repository root. Replace the placeholders
with the development database credentials and keep this file out of version control.

```properties
url=jdbc:postgresql://localhost:5455/plantaludum
username=<database user>
password=<database password>
driver=org.postgresql.Driver
changeLogFile=db/changelog/db.changelog-master.yaml
```

```sh
docker compose -f dev/docker-compose.yaml up -d
./avatar-generator/build.sh
export AVATAR_GENERATOR_PATH="$PWD/avatar-generator/target/release/plantaludum-avatar"
```

Once PostgreSQL (port 5455) and Keycloak (port 8095) are ready, apply the
schema and build the local modules. Spring Boot does not run migrations at startup.

```sh
mvn -N liquibase:update
mvn install -DskipTests
SERVER_PORT=8081 mvn -pl server spring-boot:run
```

Open the [OpenAPI document](http://localhost:8081/v3/api-docs) to inspect
the running server. Port 8081 matches the mobile development build.
For demo data, review `./seed status` and run `./seed up` against your local
database. See [seeders](docs/seeders.md) for available datasets.

## Tests

Keep Docker running for [Testcontainers](docs/testcontainers.md).

```sh
mvn test
mvn -pl quiz -am test
```

The second command limits the run to the quiz module and its dependencies.
When changing an endpoint, update the [Kotlin client](sdk/) and
[permissions reference](docs/roles-and-permissions.md) together.

## Operations

- [Delivery and deployment](docs/deployment/README.md): automated checks and commit rule,
  [branches and promotion](docs/deployment/branching.md),
  [releases and changelog](docs/deployment/releases.md),
  [deployment and rollback](docs/deployment/deploy-and-rollback.md), and the
  production stack: [architecture](docs/deployment/architecture.md),
  [configuration](docs/deployment/configuration.md),
  [first deployment](docs/deployment/first-deployment.md), [mail](docs/deployment/mail.md),
  [backups](docs/deployment/backups.md) and [observability](docs/deployment/observability.md)
- [Schema migrations and rollback](docs/liquibase-notes.md)
- [Keycloak profile synchronization](docs/keycloak-profile-sync.md) and [avatar generation](docs/avatar-generator.md)
- [Taxon and occurrence imports](docs/ingestion.md)
- [How quiz plants get photos](docs/taxon-observations-enrichment.md) and [how to run enrichment](docs/enrichment.md)
- [Monitoring and logs](docs/observability.md): the signals of the API, and the local stack of the optional `observability` Compose profile

## Feedback

Plantaludum is not open to code contributions for now, but any feedback is
welcome. Report a bug, suggest an idea or ask a question in the
[issues](https://github.com/plantaludum/api/issues).

## License

The server is licensed under the [GNU Affero General Public License, version 3 only](LICENSE)
(`AGPL-3.0-only`). The [Kotlin client SDK](sdk/LICENSE) is separately licensed
under Apache 2.0. Third-party datasets and photographs retain their own licenses.
