package org.plantaludum.base.server.ratelimit

import io.restassured.RestAssured
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * The `prod` profile behind a reverse proxy: every request arrives from the same address, here
 * 127.0.0.1, and names its client in `X-Forwarded-For`.
 */
@ActiveProfiles("prod")
class ProdProfileForwardedAddressTest : BaseWebTest() {

    companion object {
        private const val PATH = "/api/v1/observations/random-images?limit=1"

        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("plantaludum.rate-limit.random-images.requests") { "2" }
        }
    }

    private fun getAs(clientAddress: String) =
        RestAssured.given().baseUri("http://localhost:$port").header("X-Forwarded-For", clientAddress).get(PATH)

    @Test
    fun `each forwarded address has its own allowance`() {
        repeat(2) { getAs("203.0.113.10").then().statusCode(200) }

        getAs("203.0.113.10").then().statusCode(429)
        getAs("203.0.113.20").then().statusCode(200)
    }
}
