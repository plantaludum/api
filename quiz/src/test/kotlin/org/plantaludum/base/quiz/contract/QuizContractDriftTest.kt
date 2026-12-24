package org.plantaludum.base.quiz.contract

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability
import org.plantaludum.base.quiz.application.port.`in`.MAX_SPECIES_PER_QUIZ
import org.plantaludum.base.quiz.application.port.`in`.MIN_SPECIES_PER_QUIZ
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.domain.MAX_SPECIES
import org.plantaludum.base.quiz.domain.MIN_SPECIES
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Anti-drift guard between the Kotlin enums and the committed OpenAPI snapshot.
 *
 * It fails if an enum evolves without regenerating the contract, and also pins the `sort`
 * parameter's absence of a default value.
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

    @Suppress("UNCHECKED_CAST")
    private fun includeAuthorSchema(path: String): Map<String, Any?> {
        val paths = apiDocs()["paths"] as Map<String, Any?>
        val get = (paths.getValue(path) as Map<String, Any?>)["get"] as Map<String, Any?>
        val parameter = (get["parameters"] as List<Map<String, Any?>>).single { it["name"] == "includeAuthor" }
        assertThat(parameter["required"]).isEqualTo(false)
        return parameter["schema"] as Map<String, Any?>
    }

    @Test
    fun `includeAuthor is an optional boolean defaulting to false on search and feed`() {
        listOf("/api/v1/quizzes/search", "/api/v1/feed").forEach { path ->
            val schema = includeAuthorSchema(path)
            assertThat(schema["type"]).isEqualTo("boolean")
            assertThat(schema["default"]).isEqualTo(false)
        }
    }

    @Test
    fun `QuizDtoOut exposes an optional authorName string`() {
        @Suppress("UNCHECKED_CAST")
        val dto = ((apiDocs()["components"] as Map<String, Any?>)["schemas"] as Map<String, Any?>)["QuizDtoOut"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val authorName = (dto["properties"] as Map<String, Any?>)["authorName"] as Map<String, Any?>
        assertThat(authorName["type"]).isEqualTo("string")
        // Additive contract: never required, so a 0.3.0 client (and any payload without it) stays valid.
        val required = (dto["required"] as List<*>?).orEmpty()
        assertThat(required.contains("authorName")).isFalse()
    }

    @Test
    fun `liked is an optional boolean defaulting to false on search`() {
        val liked = searchParameters(apiDocs()).getValue("liked")
        assertThat(liked["required"]).isEqualTo(false)
        @Suppress("UNCHECKED_CAST")
        val schema = liked["schema"] as Map<String, Any?>
        assertThat(schema["type"]).isEqualTo("boolean")
        assertThat(schema["default"]).isEqualTo(false)
    }

    @Suppress("UNCHECKED_CAST")
    private fun schema(name: String): Map<String, Any?> =
        ((apiDocs()["components"] as Map<String, Any?>)["schemas"] as Map<String, Any?>)[name] as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun properties(name: String): Map<String, Any?> = schema(name)["properties"] as Map<String, Any?>

    @Test
    fun `getQuizDetail takes the quiz id and the optional reader languages`() {
        @Suppress("UNCHECKED_CAST")
        val paths = apiDocs()["paths"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val get = (paths.getValue("/api/v1/quizzes/{id}/detail") as Map<String, Any?>)["get"] as Map<String, Any?>
        assertThat(get["operationId"]).isEqualTo("getQuizDetail")
        @Suppress("UNCHECKED_CAST")
        val parameters = get["parameters"] as List<Map<String, Any?>>
        assertThat(parameters.map { it["name"] to it["in"] }).isEqualTo(listOf("id" to "path", "Accept-Language" to "header"))
        // Optional, so that a client that does not send it stays valid.
        assertThat(parameters.last()["required"]).isEqualTo(false)
    }

    @Test
    fun `observationsStatus matches ObservationsAvailability`() {
        @Suppress("UNCHECKED_CAST")
        val status = properties("QuizDetailSpeciesDtoOut")["observationsStatus"] as Map<String, Any?>
        assertThat(status["enum"] as List<*>).isEqualTo(ObservationsAvailability.entries.map { it.name })
    }

    @Test
    fun `the detail exposes no source url and no recipient id`() {
        assertThat(properties("SpeciesObservationDtoOut").containsKey("sourceUrl")).isFalse()
        assertThat(properties("SpeciesImageDtoOut").containsKey("sourceUrl")).isFalse()
        assertThat(properties("QuizDetailDtoOut").containsKey("assignedTo")).isFalse()
        assertThat(properties("SpeciesObservationDtoOut").containsKey("countryCode")).isEqualTo(true)
    }

    @Test
    fun `QuizDetailDtoOut exposes an optional authorId string`() {
        @Suppress("UNCHECKED_CAST")
        val authorId = properties("QuizDetailDtoOut")["authorId"] as Map<String, Any?>
        assertThat(authorId["type"]).isEqualTo("string")
        // Additive contract: never required, so a payload without it stays valid.
        val required = (schema("QuizDetailDtoOut")["required"] as List<*>?).orEmpty()
        assertThat(required.contains("authorId")).isFalse()
    }

    @Test
    fun `the published species bounds mirror the domain`() {
        assertThat(MIN_SPECIES_PER_QUIZ).isEqualTo(MIN_SPECIES)
        assertThat(MAX_SPECIES_PER_QUIZ).isEqualTo(MAX_SPECIES)
    }

    @Test
    fun `the snapshot announces the species bounds of the creation payload`() {
        @Suppress("UNCHECKED_CAST")
        val schemas = (apiDocs()["components"] as Map<String, Any?>)["schemas"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val species = ((schemas["CreateQuizDtoIn"] as Map<String, Any?>)["properties"] as Map<String, Any?>)["species"] as Map<String, Any?>
        assertThat(species["minItems"]).isEqualTo(MIN_SPECIES)
        assertThat(species["maxItems"]).isEqualTo(MAX_SPECIES)
    }
}
