package org.plantaludum.base.web.integration.status

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.restassured.RestAssured
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.test.FakeSecurityConfig
import org.plantaludum.base.test.TestPostgres
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer

/**
 * `GET /api/v1/status` while the database is down. The class has its own container, and not the
 * one of `BaseWebTest`, because it pauses and stops it: the other web tests share theirs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(
    classes = [PlantaludumApplication::class, FakeSecurityConfig::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
)
// The context holds a pool on a stopped database, so no later test class may reuse it.
@DirtiesContext
class StatusWithoutDatabaseTest {

    companion object {
        /** Just past the 2 seconds during which the route reuses a result. */
        const val RESULT_LIFETIME_MILLIS = 2_100L

        @JvmStatic
        val postgres: PostgreSQLContainer<*> = TestPostgres.start()

        @DynamicPropertySource
        @JvmStatic
        fun registerProperties(registry: DynamicPropertyRegistry) {
            TestPostgres.registerDatasource(registry, postgres)
            // Fail fast instead of waiting for the default connection timeout of the pool.
            registry.add("spring.datasource.hikari.connection-timeout") { "1000" }
        }

        @JvmStatic
        @BeforeAll
        fun runMigrations() {
            TestPostgres.migrate(postgres)
        }
    }

    @LocalServerPort
    var port: Int = 0

    private fun status() = RestAssured.given().baseUri("http://localhost:$port").get("/api/v1/status")

    private fun docker(command: (String) -> Unit) = command(postgres.containerId)

    @Test
    fun `the status answers 503 while the database does not answer, and 204 again once it is back`() {
        status().then().statusCode(204)

        // A paused container keeps its connections open and silent, which is the slow case.
        docker { postgres.dockerClient.pauseContainerCmd(it).exec() }
        Thread.sleep(RESULT_LIFETIME_MILLIS)
        val error = status().then().statusCode(503).extract().jsonPath()
        assertThat(error.getString("code")).isEqualTo("SERVICE_UNAVAILABLE")

        docker { postgres.dockerClient.unpauseContainerCmd(it).exec() }
        Thread.sleep(RESULT_LIFETIME_MILLIS)
        status().then().statusCode(204)

        postgres.stop()
        Thread.sleep(RESULT_LIFETIME_MILLIS)
        status().then().statusCode(503)
        RestAssured.given().baseUri("http://localhost:$port").get("/api/v1/feed").then().statusCode(500)
    }
}
