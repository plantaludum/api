package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class EditDeleteQuizOpenApiContractTest : BaseWebTest() {

    private val document: JsonNode by lazy {
        JsonMapper.builder().build().readTree(get("/v3/api-docs").then().statusCode(200).extract().asString())
    }

    private fun operation(method: String) = document.path("paths").path("/api/v1/quizzes/{id}").path(method)

    private fun JsonNode.answers() = path("responses").propertyNames().toSet()

    @Test
    fun `the edit documents its body, its answers and that the species are replaced`() {
        val update = operation("put")

        assertThat(update.path("operationId").asString()).isEqualTo("updateQuiz")
        assertThat(update.answers()).isEqualTo(setOf("200", "400", "401", "403", "404", "500"))
        assertThat(update.path("description").asString()).contains("replaces the whole list of species")
        assertThat(update.at("/requestBody/content/application~1json/schema/\$ref").asString())
            .isEqualTo("#/components/schemas/UpdateQuizDtoIn")
        val schema = document.at("/components/schemas/UpdateQuizDtoIn")
        assertThat(schema.path("required").map { it.asString() }.toSet()).isEqualTo(setOf("name", "visibility", "species"))
        assertThat(schema.at("/properties/species/minItems").asInt()).isEqualTo(4)
        assertThat(schema.at("/properties/species/maxItems").asInt()).isEqualTo(10)
    }

    @Test
    fun `the deletion documents its answers, and its success has no body`() {
        val deletion = operation("delete")

        assertThat(deletion.path("operationId").asString()).isEqualTo("deleteQuiz")
        assertThat(deletion.answers()).isEqualTo(setOf("204", "401", "403", "404", "500"))
        assertThat(deletion.at("/responses/204/content").all { it.isEmpty }).isTrue()
    }
}
