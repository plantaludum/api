# Tech Stack

- **Language:** Kotlin 2.3.21, JVM target Java 21 (`maven.compiler.release=21`).
- **Build:** Maven multi-module (`pom.xml` at root, `spring-boot-starter-parent`). Not Gradle
  (except the standalone `sdk/` project, which is Gradle/Kotlin DSL).
- **Framework:** Spring Boot — `starter-webmvc` (blocking MVC, not WebFlux), `starter-data-jdbc`
  (Spring Data **JDBC**, not JPA/Hibernate), `starter-security`, `starter-oauth2-resource-server`
  (JWT via Keycloak), `starter-validation`.
- **Functional core:** Arrow 2.2.2 — `arrow-core` (`Either`, `Raise`) + `arrow-fx-coroutines`.
- **DB:** PostgreSQL. Schema via **Liquibase** (`liquibase-core` + `liquibase-postgresql` ext,
  `liquibase-maven-plugin`; config in `liquibase.properties`). Changelogs in `server`.
- **Auth:** Keycloak (realm/OAuth2 resource server); `jjwt-jackson` for JWT.
- **API docs:** springdoc-openapi (webmvc-ui) 3.0.2 → feeds the `sdk/` client generation.
- **JSON:** `jackson-module-kotlin`.
- **Test:** JUnit 5 (`spring-boot-starter-test`), **Kotest** assertions 6.1.4 (`kotest-assertions-core`),
  **ArchUnit** (architecture rules), **Testcontainers** 2.0.3 (`testcontainers-postgresql`),
  `kotlin-faker` 1.16.0 (seed/test fake data).

Dev infra (`dev/docker-compose.yaml`, name `plantaludum`): postgres:17 on host port **5455**,
keycloak 26.0.1 on host port **8095** (see `mem:suggested_commands`).
