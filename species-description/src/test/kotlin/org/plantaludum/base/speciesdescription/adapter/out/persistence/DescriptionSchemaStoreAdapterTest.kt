package org.plantaludum.base.speciesdescription.adapter.out.persistence

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.speciesdescription.adapter.out.botascopia.SchemaFileReader
import org.plantaludum.base.speciesdescription.adapter.out.persistence.DescriptionTestDatabase.count
import org.plantaludum.base.speciesdescription.adapter.out.persistence.DescriptionTestDatabase.jdbc
import org.plantaludum.base.speciesdescription.adapter.out.persistence.DescriptionTestDatabase.storeValue
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaLoadReport
import org.plantaludum.base.speciesdescription.application.port.`in`.LoadDescriptionSchemaCommand
import org.plantaludum.base.speciesdescription.application.port.out.SchemaFile
import org.plantaludum.base.speciesdescription.application.port.out.SchemaFilePort
import org.plantaludum.base.speciesdescription.application.port.out.SchemaRevision
import org.plantaludum.base.speciesdescription.application.port.out.StoredSchema
import org.plantaludum.base.speciesdescription.application.workflows.LoadDescriptionSchemaUseCase
import org.plantaludum.base.speciesdescription.domain.FieldDefinition
import org.plantaludum.base.speciesdescription.domain.LabelKind
import org.plantaludum.base.speciesdescription.domain.LabelPosition
import org.plantaludum.base.speciesdescription.domain.SchemaLabel
import org.plantaludum.base.speciesdescription.domain.SchemaPath
import org.plantaludum.base.speciesdescription.domain.TEST_COMMIT
import org.plantaludum.base.speciesdescription.domain.TEST_VERSION
import org.plantaludum.base.speciesdescription.domain.field
import org.plantaludum.base.speciesdescription.domain.group
import org.plantaludum.base.speciesdescription.domain.label
import org.plantaludum.base.speciesdescription.domain.range
import org.plantaludum.base.speciesdescription.domain.testLabels
import org.plantaludum.base.speciesdescription.domain.testSchema
import org.plantaludum.base.speciesdescription.domain.testSections
import org.plantaludum.base.speciesdescription.domain.weighted
import java.nio.file.Files
import java.nio.file.Path

/** The schema store, and the schema load on it: what a load writes, keeps and reports. */
class DescriptionSchemaStoreAdapterTest {

    @TempDir
    lateinit var directory: Path

    private val store = DescriptionTestDatabase.schemaStore()
    private val none = emptyMap<String, Any>()

    private val newerVersion = TEST_VERSION.copy(commit = "b".repeat(40))

    // Without `properties.anecdote`, with `ecology.eive.light` as a text, without the option `no`
    // of `properties.human-toxicity`, and with three fields more.
    private val newer = testSchema(
        version = newerVersion,
        sections = testSections().map { section ->
            when (section.key) {
                "ecology" -> group(
                    "ecology",
                    group("ecology.eive", field("ecology.eive.light", FieldDefinition.Text(null, false))),
                    field("ecology.soil", range()),
                    field("ecology.wind", range()),
                    field("ecology.rain", range()),
                )
                "properties" -> group("properties", field("properties.human-toxicity", weighted("yes")))
                else -> section
            }
        },
    )
    private val newerLabels: List<SchemaLabel> = testLabels()
        .filterNot { it.position.path.value == "properties.anecdote" }
        .filterNot { it.position == LabelPosition(SchemaPath("properties.human-toxicity"), "no") }
        .map { if (it == label("morphology.life-mode.milieu", "Milieu de vie")) label("morphology.life-mode.milieu", "Milieu") else it } +
        listOf(label("ecology.soil", "Sol"), label("ecology.wind", "Vent"), label("ecology.rain", "Pluie"))

    private val files = mapOf(
        "first" to SchemaFile(testSchema(), testLabels()),
        "newer" to SchemaFile(newer, newerLabels),
    )

    // The files written for a test are read by the real reader, the others are given as read.
    private val schemaFiles = object : SchemaFilePort {
        private val reader = SchemaFileReader()
        override fun read(path: String) = files[path]?.let { arrow.core.Either.Right(it) } ?: reader.read(path)
    }

    private fun load(file: String, dryRun: Boolean = false) = runBlocking {
        LoadDescriptionSchemaUseCase(schemaFiles, store, DescriptionTestDatabase.valueStore()).execute(LoadDescriptionSchemaCommand(file, dryRun))
    }

    private fun report(file: String, dryRun: Boolean = false): DescriptionSchemaLoadReport = load(file, dryRun).getOrNull()!!.report

    private fun current(): StoredSchema? = runBlocking { store.current().getOrNull() }

    private fun revision(): SchemaRevision = runBlocking { store.revision().getOrNull()!! }

    private fun text(path: String, language: String = "fra", option: String? = null, kind: LabelKind = LabelKind.LABEL): String? =
        current()!!.labels.text(LabelPosition(SchemaPath(path), option), kind, listOf(language)).takeIf {
            count(
                "description_label",
                "path = '$path' AND option_key = '${option.orEmpty()}' AND kind = '$kind' AND language = '$language'",
            ) == 1L
        }

    private fun addPlantaludumText(path: String, language: String, text: String) {
        jdbc.update(
            "INSERT INTO description_label (path, kind, language, text, origin) VALUES (:path, 'LABEL', :language, :text, 'PLANTALUDUM') " +
                "ON CONFLICT (path, option_key, kind, language) DO UPDATE SET text = excluded.text, origin = excluded.origin",
            mapOf("path" to path, "language" to language, "text" to text),
        )
    }

    @BeforeEach
    fun clean() = DescriptionTestDatabase.clean()

    @Test
    fun `no schema is loaded at first`() {
        assertThat(current()).isNull()
        assertThat(revision()).isEqualTo(SchemaRevision(schemaId = null, labelCount = 0, labelsUpdatedAt = null))
    }

    @Test
    fun `a first load stores the tree, the options and the French texts, and reports every field as added`() {
        val file = directory.resolve("schema.json").also { Files.writeString(it, javaClass.getResource("/botascopia/schema.json")!!.readText()) }

        val report = report(file.toString())

        assertThat(report.fieldsAdded).isEqualTo(13)
        assertThat(report.optionsAdded).isEqualTo(14)
        val stored = current()!!
        assertThat(stored.schema.version).isEqualTo(TEST_VERSION)
        assertThat(stored.schema.sections).isEqualTo(testSections())
        assertThat(count("description_node")).isEqualTo(24L)
        assertThat(count("description_option")).isEqualTo(14L)
        assertThat(count("description_label", "origin = 'BOTASCOPIA' AND language = 'fra'")).isEqualTo(testLabels().size.toLong())
        assertThat(text("morphology.life-mode.milieu", kind = LabelKind.HELP)).isEqualTo("Où vit la plante")
        assertThat(text("properties.human-toxicity", option = "yes")).isEqualTo("oui")
        assertThat(text("not-confuse.confusion-threat", option = "yes")).isEqualTo("confusion possible avec une (ou plusieurs) autre(s) espèce(s)")
        assertThat(text("not-confuse.confusion-threat.yes[]")).isEqualTo("Confusion possible avec")
    }

    @Test
    fun `a newer schema becomes the current one and the earlier version stays stored`() {
        report("first")

        val report = report("newer")

        assertThat(report.fieldsAdded).isEqualTo(3)
        assertThat(report.fieldsRemoved).isEqualTo(1)
        assertThat(report.fieldsKindChanged).isEqualTo(1)
        assertThat(report.optionsRemoved).isEqualTo(1)
        assertThat(current()!!.schema.version).isEqualTo(newerVersion)
        assertThat(current()!!.schema.sections).isEqualTo(newer.sections)
        assertThat(count("description_schema")).isEqualTo(2L)
        assertThat(count("description_schema", "current")).isEqualTo(1L)
        assertThat(count("description_schema", "current AND source_commit = '${newerVersion.commit}'")).isEqualTo(1L)
    }

    @Test
    fun `the texts of Botascopia follow the file - changed, added and removed with it`() {
        report("first")

        report("newer")

        assertThat(text("morphology.life-mode.milieu")).isEqualTo("Milieu")
        assertThat(text("ecology.soil")).isEqualTo("Sol")
        assertThat(text("properties.anecdote")).isNull()
        assertThat(text("properties.human-toxicity", option = "no")).isNull()
        assertThat(count("description_label")).isEqualTo(newerLabels.size.toLong())
    }

    @Test
    fun `a text added outside Botascopia is kept, even where the new schema has no node`() {
        report("first")
        addPlantaludumText("morphology.life-mode.milieu", "eng", "Habitat")
        addPlantaludumText("properties.anecdote", "eng", "Anecdote in English")

        report("newer")

        assertThat(text("morphology.life-mode.milieu", "eng")).isEqualTo("Habitat")
        assertThat(text("properties.anecdote", "eng")).isEqualTo("Anecdote in English")
        assertThat(count("description_label", "origin = 'PLANTALUDUM'")).isEqualTo(2L)
    }

    @Test
    fun `a French text replaced outside Botascopia is still the one served after a newer schema`() {
        report("first")
        addPlantaludumText("morphology.life-mode.milieu", "fra", "Milieu de vie de la plante")

        report("newer")

        assertThat(text("morphology.life-mode.milieu")).isEqualTo("Milieu de vie de la plante")
        assertThat(count("description_label", "path = 'morphology.life-mode.milieu' AND kind = 'LABEL' AND option_key = ''")).isEqualTo(1L)
    }

    @Test
    fun `loading a schema changes no stored value, and reports those it no longer defines`() {
        report("first")
        repeat(40) { storeValue("T$it", "properties.anecdote", "properties.anecdote", """{"text": "Anecdote $it"}""") }
        repeat(2) { storeValue("T$it", "ecology.eive.light", "ecology.eive.light", """{"min": 6.7, "max": 6.7}""") }
        repeat(3) { storeValue("T$it", "properties.human-toxicity", "properties.human-toxicity", """[{"key": "no", "weight": 1}]""") }
        storeValue("T9", "properties.human-toxicity", "properties.human-toxicity", """[{"key": "yes", "weight": 1}]""")
        storeValue("T9", "morphology.life-mode.milieu", "morphology.life-mode.milieu", """{"unknown": true}""")
        val before = jdbc.queryForList("SELECT id, taxon_id, path, value::text AS value, verified, updated_at FROM taxon_description_value ORDER BY id", none)

        val report = report("newer")

        assertThat(report.valuesNotDefined).isEqualTo(mapOf("field removed" to 40L, "kind changed" to 3L, "option removed" to 3L))
        assertThat(jdbc.queryForList("SELECT id, taxon_id, path, value::text AS value, verified, updated_at FROM taxon_description_value ORDER BY id", none))
            .isEqualTo(before)
        assertThat(count("taxon_description_value", "field_path = 'properties.anecdote'")).isEqualTo(40L)
    }

    @Test
    fun `a dry run reports the differences and the values no longer defined, and writes nothing`() {
        report("first")
        repeat(40) { storeValue("T$it", "properties.anecdote", "properties.anecdote", """{"text": "Anecdote $it"}""") }
        val before = revision()

        val report = report("newer", dryRun = true)

        assertThat(report.dryRun).isEqualTo(true)
        assertThat(report.fieldsAdded).isEqualTo(3)
        assertThat(report.optionsRemoved).isEqualTo(1)
        assertThat(report.valuesNotDefined).isEqualTo(mapOf("field removed" to 40L))
        assertThat(revision()).isEqualTo(before)
        assertThat(current()!!.schema.version).isEqualTo(TEST_VERSION)
        assertThat(count("description_schema")).isEqualTo(1L)
        assertThat(text("morphology.life-mode.milieu")).isEqualTo("Milieu de vie")
    }

    @Test
    fun `the version that is current is reported unchanged and nothing is written`() {
        report("first")
        val before = revision()

        val report = report("first")

        assertThat(report.unchanged).isEqualTo(true)
        assertThat(report.sourceCommit).isEqualTo(TEST_COMMIT)
        assertThat(revision()).isEqualTo(before)
        assertThat(count("description_schema")).isEqualTo(1L)
    }

    @Test
    fun `an earlier version is loaded again from its file`() {
        report("first")
        report("newer")

        val report = report("first")

        assertThat(report.unchanged).isEqualTo(false)
        assertThat(report.fieldsRemoved).isEqualTo(3)
        assertThat(current()!!.schema.sections).isEqualTo(testSections())
        assertThat(text("properties.anecdote")).isEqualTo("Anecdote")
        assertThat(count("description_schema")).isEqualTo(2L)
        assertThat(count("description_node")).isEqualTo(24L + newer.nodes.size)
    }

    @Test
    fun `a file in which a field has no kind is refused, names the field, and the schema stays`() {
        report("first")
        val before = revision()
        val broken = directory.resolve("broken.json").also {
            Files.writeString(it, javaClass.getResource("/botascopia/schema.json")!!.readText().replace("\"kind\": \"TAXON_NAME\",", ""))
        }

        val error = load(broken.toString()).leftOrNull()

        assertThat(error!!.message).contains("field not-confuse.confusion-threat.yes[].name has no kind")
        assertThat(revision()).isEqualTo(before)
        assertThat(current()!!.schema.version).isEqualTo(TEST_VERSION)
    }

    @Test
    fun `the revision changes with the current version and with any change of a text`() {
        report("first")
        val loaded = revision()

        jdbc.update("UPDATE description_label SET text = 'Milieu' WHERE path = 'morphology.life-mode.milieu' AND kind = 'LABEL' AND option_key = ''", none)
        val changed = revision()
        assertThat(changed).isNotEqualTo(loaded)

        addPlantaludumText("morphology.life-mode.milieu", "eng", "Habitat")
        val added = revision()
        assertThat(added).isNotEqualTo(changed)

        jdbc.update("DELETE FROM description_label WHERE path = 'ecology' AND language = 'fra'", none)
        val removed = revision()
        assertThat(removed.labelCount).isEqualTo(added.labelCount - 1)

        report("newer")
        assertThat(revision().schemaId).isNotEqualTo(removed.schemaId)
    }

    @Test
    fun `the texts of every language are read`() {
        report("first")
        addPlantaludumText("morphology.life-mode.milieu", "eng", "Habitat")

        val labels = current()!!.labels
        val position = LabelPosition(SchemaPath("morphology.life-mode.milieu"))

        assertThat(listOf(labels.text(position, LabelKind.LABEL, listOf("eng")), labels.text(position, LabelKind.LABEL, listOf("deu"))))
            .containsExactlyInAnyOrder("Habitat", "Milieu de vie")
    }
}
