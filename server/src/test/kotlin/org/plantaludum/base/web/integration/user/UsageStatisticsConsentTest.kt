package org.plantaludum.base.web.integration.user

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.startsWith
import io.restassured.response.Response
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import java.time.Instant

class UsageStatisticsConsentTest : BaseWebTest() {

    private val path = "/api/v1/usage-statistics-consent"

    private fun account(name: String, roles: List<String> = listOf("USER")): String =
        tokenFor("token-consent-$name", subject = "consent-$name-subject-1", roles = roles)

    private fun Response.status(): String = then().statusCode(200).extract().jsonPath().getString("status")

    private fun Response.answeredAt(): Instant? =
        then().statusCode(200).extract().jsonPath().getString("answeredAt")?.let(Instant::parse)

    @Test
    fun `an account that never answered gets 200 NOT_ANSWERED and no time`() {
        val token = account("never")

        val response = get(path, token)

        assertThat(response.status()).isEqualTo("NOT_ANSWERED")
        assertThat(response.answeredAt()).isNull()
    }

    @Test
    fun `a recorded answer is returned with its time, and a later GET answers the same`() {
        val token = account("accepts")

        val recorded = put(path, mapOf("accepted" to true), token)
        assertThat(recorded.status()).isEqualTo("ACCEPTED")
        assertThat(recorded.answeredAt()).isNotNull()

        val read = get(path, token)
        assertThat(read.status()).isEqualTo("ACCEPTED")
        assertThat(read.answeredAt()).isEqualTo(recorded.answeredAt())
    }

    @Test
    fun `a changed answer replaces the previous one with a later time, and the same answer again succeeds`() {
        val token = account("changes")
        val accepted = put(path, mapOf("accepted" to true), token).answeredAt()!!

        val refused = put(path, mapOf("accepted" to false), token)
        assertThat(refused.status()).isEqualTo("REFUSED")
        assertThat(refused.answeredAt()!!).isGreaterThan(accepted)

        assertThat(put(path, mapOf("accepted" to false), token).status()).isEqualTo("REFUSED")
        assertThat(get(path, token).status()).isEqualTo("REFUSED")
    }

    @Test
    fun `the answer of an account does not reach another account`() {
        put(path, mapOf("accepted" to true), account("first")).then().statusCode(200)

        assertThat(get(path, account("second")).status()).isEqualTo("NOT_ANSWERED")
    }

    @Test
    fun `GET and PUT without a token answer 401 with a Bearer challenge`() {
        listOf(get(path), put(path, mapOf("accepted" to true))).forEach { response ->
            response.then().statusCode(401)
            assertThat(response.header("WWW-Authenticate")).isNotNull().startsWith("Bearer")
        }
    }

    @Test
    fun `GET and PUT with an unknown token answer 401`() {
        get(path, "token-consent-unknown").then().statusCode(401)
        put(path, mapOf("accepted" to true), "token-consent-unknown").then().statusCode(401)
    }

    @Test
    fun `a missing body, invalid JSON and a non-boolean accepted answer 400 and leave the stored answer unchanged`() {
        val token = account("invalid")
        val stored = put(path, mapOf("accepted" to false), token).answeredAt()

        val invalidBodies = listOf(
            null,
            "{\"accepted\": ",
            "{\"accepted\": \"yes\"}",
            "{\"accepted\": \"true\"}",
            "{\"accepted\": 1}",
            "{\"accepted\": null}",
            "{}",
            "[true]",
            "true",
        )
        invalidBodies.forEach { body ->
            assertThat(put(path, body, token).statusCode, "body: $body").isEqualTo(400)
        }

        val read = get(path, token)
        assertThat(read.status()).isEqualTo("REFUSED")
        assertThat(read.answeredAt()).isEqualTo(stored)
    }

    @Test
    fun `a token without the USER role reads and records its answer`() {
        val token = account("no-role", roles = emptyList())

        assertThat(get(path, token).status()).isEqualTo("NOT_ANSWERED")
        assertThat(put(path, mapOf("accepted" to false), token).status()).isEqualTo("REFUSED")
        assertThat(get(path, token).status()).isEqualTo("REFUSED")
    }
}
