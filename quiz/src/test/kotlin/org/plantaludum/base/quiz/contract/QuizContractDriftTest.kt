package org.plantaludum.base.quiz.contract

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Anti-drift guard between the Kotlin enums and the committed OpenAPI snapshot.
 *
 * Created in T177, **in the same commit as the regenerated snapshot**: before that point the
 * committed `api-docs.json` still described two `type` values and two `sort` values, so the test
 * would have been red by construction (analyze A1). It fails if an enum evolves without
 * regenerating the contract, and also pins the `sort` parameter's absence of a default value.
 */
class QuizContractDriftTest {

    private fun apiDocs(): Map<*, *> {
        // Surefire runs with the module directory as CWD (`api/quiz`); IDEs may run from the repo
        // root. Walk up until the committed snapshot is found instead of hard-coding `..`.
        val snapshot = generateSequence(Paths.get("").toAbsolutePath()) { it.parent }
            .map { it.resolve("sdk/specs/api-docs.json") }
            .firstOrNull(Files::exists)
            ?: error("sdk/specs/api-docs.json not found above ${Paths.get("").toAbsolutePath()}")

        @Suppress("UNCHECKED_CAST")
        return ObjectMapper().readValue(snapshot.toFile(), Map::class.java) as Map<*, *>
    }

    private fun searchParameters(doc: Map<*, *>): Map<String, Map<*, *>> {
        @Suppress("UNCHECKED_CAST")
        val paths = doc["paths"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val get = (paths["/api/v1/quizzes/search"] as Map<String, Any?>)["get"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val parameters = get["parameters"] as List<Map<String, Any?>>
        return parameters.associateBy { it["name"] as String }
    }

    private fun schemaEnum(parameters: Map<String, Map<*, *>>, name: String): List<*> {
        @Suppress("UNCHECKED_CAST")
        val schema = parameters.getValue(name)["schema"] as Map<String, Any?>
        return schema["enum"] as List<*>
    }

    @Test
    fun `the type parameter enum matches QuizType`() {
        val parameters = searchParameters(apiDocs())
        assertThat(schemaEnum(parameters, "type")).isEqualTo(QuizType.entries.map { it.name })
    }

    @Test
    fun `the sort parameter enum matches QuizSortField and has no default`() {
        val parameters = searchParameters(apiDocs())
        assertThat(schemaEnum(parameters, "sort")).isEqualTo(QuizSortField.entries.map { it.name })

        @Suppress("UNCHECKED_CAST")
        val sortSchema = parameters.getValue("sort")["schema"] as Map<String, Any?>
        assertThat(sortSchema.containsKey("default")).isFalse()
    }

    @Test
    fun `the QuizDtoOut type property enum matches QuizType`() {
        @Suppress("UNCHECKED_CAST")
        val components = apiDocs()["components"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val schemas = components["schemas"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val dto = schemas["QuizDtoOut"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val properties = dto["properties"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val typeProperty = properties["type"] as Map<String, Any?>

        assertThat(typeProperty["enum"] as List<*>).isEqualTo(QuizType.entries.map { it.name })
    }
}
