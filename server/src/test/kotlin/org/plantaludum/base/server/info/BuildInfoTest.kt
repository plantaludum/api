package org.plantaludum.base.server.info

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

private const val INFO_PATH = "/actuator/info"

/** A build started from the sources: nothing sets the version or the commit. */
class UnidentifiedBuildInfoTest : BaseWebTest() {

    @Test
    fun `an anonymous caller reads that the version and the commit are unknown, and nothing else`() {
        val body = get(INFO_PATH).then().statusCode(200).extract().jsonPath().getMap<String, Any?>("")

        body shouldBe mapOf("build" to mapOf("version" to "unknown", "commit" to "unknown"))
    }

    @Test
    fun `the status route still answers 204 without a body`() {
        get("/api/v1/status").then().statusCode(204).extract().asByteArray().size shouldBe 0
    }
}

/** A build that carries its version and its commit, as the image does. */
class IdentifiedBuildInfoTest : BaseWebTest() {

    companion object {
        private const val VERSION = "3f9c2ab"
        private const val COMMIT = "3f9c2ab41d0e5c6f7a8b9c0d1e2f3a4b5c6d7e8f"

        @DynamicPropertySource
        @JvmStatic
        fun build(registry: DynamicPropertyRegistry) {
            registry.add("plantaludum.build.version") { VERSION }
            registry.add("plantaludum.build.commit") { COMMIT }
        }
    }

    @Test
    fun `an anonymous caller reads the version and the commit of the build, and nothing else`() {
        val body = get(INFO_PATH).then().statusCode(200).extract().jsonPath().getMap<String, Any?>("")

        body shouldBe mapOf("build" to mapOf("version" to VERSION, "commit" to COMMIT))
    }

    @Test
    fun `the route takes no token into account`() {
        get(INFO_PATH, "token-nobody-registered").then().statusCode(401)
        get(INFO_PATH, tokenFor("token-info", roles = listOf("USER"))).then().statusCode(200)
    }
}
