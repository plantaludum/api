package org.plantaludum.base.web.integration.speciesdescription

import assertk.assertThat
import assertk.assertions.isTrue
import io.restassured.RestAssured
import io.restassured.response.Response
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.speciesdescription.application.port.`in`.ImportDescriptionDataCommand
import org.plantaludum.base.speciesdescription.application.port.`in`.LoadDescriptionSchemaCommand
import org.plantaludum.base.speciesdescription.application.port.`in`.SpeciesDescriptionImportApi
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.nio.file.Files
import java.nio.file.Path

/**
 * Common ground of the description endpoint tests: an empty description store before each test,
 * three taxa, and the small schema file and export of `src/test/resources/botascopia`, loaded
 * through the import API as the ingestion command does.
 */
abstract class DescriptionWebTest : BaseWebTest() {

    @Autowired protected lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var importApi: SpeciesDescriptionImportApi

    @TempDir
    lateinit var files: Path

    protected val commit = "580e655ddcb1a9e04f72f5ff9d860448e25a4803"
    protected val newerCommit = "b".repeat(40)

    protected val species = "940001"
    protected val family = "940002"
    protected val undescribed = "940003"

    @BeforeEach
    fun emptyDescriptions() {
        jdbc.execute(
            "truncate table description_schema, description_node, description_option, description_label, " +
                "taxon_description_value, description_source, taxon_description_value_source restart identity cascade",
        )
        jdbc.update(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) values " +
                "('$species', 'Tdesc alba L.', 'Tdesc alba', 'species', 'accepted'), " +
                "('$family', 'Tdescaceae Juss.', 'Tdescaceae', 'family', 'accepted'), " +
                "('$undescribed', 'Tdesc nigra L.', 'Tdesc nigra', 'species', 'accepted') on conflict do nothing",
        )
    }

    protected fun loadSchema(transform: (String) -> String = { it }) {
        val file = files.resolve("schema.json")
        Files.writeString(file, transform(javaClass.getResource("/botascopia/schema.json")!!.readText()))
        assertThat(runBlocking { importApi.loadSchema(LoadDescriptionSchemaCommand(file.toString())) }.isRight()).isTrue()
    }

    /** The same schema at another commit, without the section `properties`. */
    protected fun loadSchemaWithoutProperties() = loadSchema { json ->
        val start = json.indexOf("    {\n      \"key\": \"properties\"")
        val end = json.indexOf("    {\n      \"key\": \"not-confuse\"")
        check(start in 0 until end) { "The test schema file no longer has the expected layout" }
        (json.substring(0, start) + json.substring(end)).replace(commit, newerCommit)
    }

    /** [moreLines] are export lines added after the eight common ones, each for one more value. */
    protected fun importDescriptions(moreLines: List<String> = emptyList()) {
        val file = files.resolve("export.csv")
        Files.writeString(
            file,
            (listOf(
                "Latin,Path,Value,Source,Verified",
                "Tdesc alba L.,morphology.life-mode.milieu,[terrestrial:1],isbn:9782410013184,true",
                "Tdesc alba L.,morphology.life-mode.dev-type,[perennial:0.5 annual:0.5],isbn:9782410013184;url:https://flora.test/alba,false",
                "Tdesc alba L.,morphology.life-mode.dev-type.perennial,[long:1],,true",
                "Tdesc alba L.,morphology.outlook.maximal-height,(10 - 60),,false",
                "Tdesc alba L.,morphology.vegetative.buds.type1.bud-length,(2 - 5),,true",
                "Tdesc alba L.,morphology.vegetative.buds.type0.bud-length,(1 - 3),,false",
                "Tdesc alba L.,properties.anecdote,\"\"\"Une anecdote\"\"\",obs:Obs. pers.,true",
                "Tdescaceae ,morphology.life-mode.milieu,[aquatic:1],,true",
            ) + moreLines).joinToString("\n", postfix = "\n"),
        )
        val imported = runBlocking { importApi.importData(ImportDescriptionDataCommand(file.toString())) }
        assertThat(imported.getOrNull()?.counters?.valuesInserted == 8L + moreLines.size).isTrue()
    }

    protected fun addText(path: String, language: String, text: String, optionKey: String = "") {
        jdbc.update(
            "insert into description_label (path, option_key, kind, language, text, origin) values (?, ?, 'LABEL', ?, ?, 'PLANTALUDUM')",
            path, optionKey, language, text,
        )
    }

    protected fun get(path: String, token: String?, headers: Map<String, String>): Response =
        RestAssured.given().baseUri("http://localhost:$port").apply {
            token?.let { header("Authorization", "Bearer $it") }
            headers.forEach { (name, value) -> header(name, value) }
        }.get(path)

    /** Every node of a `sections` tree, parents before children. */
    @Suppress("UNCHECKED_CAST")
    protected fun Response.nodes(): List<Map<String, Any?>> {
        fun flatten(node: Map<String, Any?>): List<Map<String, Any?>> =
            listOf(node) + (node["children"] as List<Map<String, Any?>>).flatMap(::flatten)
        return jsonPath().getList<Map<String, Any?>>("sections").flatMap(::flatten)
    }

    protected fun Response.node(path: String): Map<String, Any?> = nodes().single { it["path"] == path }
}
