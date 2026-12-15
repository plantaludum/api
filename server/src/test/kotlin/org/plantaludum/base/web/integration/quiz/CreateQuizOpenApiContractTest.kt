package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path

class CreateQuizOpenApiContractTest : BaseWebTest() {
    @Test
    fun `runtime createQuiz operation and referenced schemas match the published SDK`() {
        val snapshot = generateSequence(Path.of("").toAbsolutePath()) { it.parent }
            .map { it.resolve("sdk/specs/api-docs.json") }
            .first(Files::exists)
        val runtime = get("/v3/api-docs").then().statusCode(200).extract().asString()
        val mapper = JsonMapper.builder().build()
        assertThat(project(mapper.readTree(runtime))).isEqualTo(project(mapper.readTree(Files.readString(snapshot))))
        System.getenv("OPENAPI_WITNESS")?.let { Files.writeString(Path.of(it), runtime) }
    }

    private fun project(document: JsonNode): Map<String, JsonNode> {
        val operation = document.path("paths").path("/api/v1/quizzes").path("post")
        assertThat(operation.path("operationId").asString()).isEqualTo("createQuiz")
        return buildMap {
            put("createQuiz", operation)
            val security = if (operation.has("security")) operation.path("security") else document.path("security")
            put("security", security)
            fun follow(node: JsonNode) {
                val ref = node.path("\$ref").asString("")
                if (ref.startsWith("#/components/") && !containsKey(ref)) {
                    val target = document.at(ref.drop(1))
                    check(!target.isMissingNode) { "Dangling OpenAPI reference: $ref" }
                    put(ref, target)
                    follow(target)
                }
                node.forEach(::follow)
            }
            follow(operation)
            for (requirement in security) {
                for (scheme in requirement.propertyNames()) {
                    val target = document.path("components").path("securitySchemes").path(scheme)
                    check(!target.isMissingNode) { "Dangling OpenAPI security scheme: $scheme" }
                    put("security:$scheme", target)
                    follow(target)
                }
            }
        }
    }
}
