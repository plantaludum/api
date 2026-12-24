package org.plantaludum.base.web.integration.status

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest

class StatusTest : BaseWebTest() {

    @Test
    fun `an anonymous caller gets 204 without a body`() {
        val response = get("/api/v1/status").then().statusCode(204).extract()

        assertThat(response.asByteArray()).isEmpty()
        assertThat(response.header("Content-Type")).isNull()
    }

    @Test
    fun `a signed-in caller gets 204 without a body`() {
        val token = tokenFor("token-status", roles = listOf("USER"))

        val response = get("/api/v1/status", token).then().statusCode(204).extract()

        assertThat(response.asByteArray()).isEmpty()
    }

    @Test
    fun `an invalid token gets 401`() {
        get("/api/v1/status", "token-nobody-registered").then().statusCode(401)
    }

    @Test
    fun `only GET is public`() {
        post("/api/v1/status", emptyMap<String, String>()).then().statusCode(401)
    }

    @Test
    fun `the OpenAPI document describes the route`() {
        val operation = get("/v3/api-docs").then().statusCode(200).extract()
            .jsonPath().getMap<String, Any?>("paths.'/api/v1/status'.get")

        assertThat(operation).isNotNull()
        assertThat(operation["operationId"]).isEqualTo("getStatus")
        assertThat(operation["tags"]).isEqualTo(listOf("Status"))
        assertThat((operation["responses"] as Map<*, *>).keys.map { it.toString() }.sorted()).isEqualTo(listOf("204", "401", "503"))
    }
}
