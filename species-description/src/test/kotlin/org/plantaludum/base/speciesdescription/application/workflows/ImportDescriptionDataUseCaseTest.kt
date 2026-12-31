package org.plantaludum.base.speciesdescription.application.workflows

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionDataImportCounters
import org.plantaludum.base.speciesdescription.application.port.`in`.ImportDescriptionDataCommand
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.ExportLine
import org.plantaludum.base.speciesdescription.application.port.out.ExportRecord
import org.plantaludum.base.speciesdescription.application.port.out.ExportedValue
import org.plantaludum.base.speciesdescription.application.service.CurrentDescriptionSchema
import org.plantaludum.base.speciesdescription.domain.ChosenOption
import org.plantaludum.base.speciesdescription.domain.DescriptionSource
import org.plantaludum.base.speciesdescription.domain.FieldValue
import org.plantaludum.base.speciesdescription.domain.SourceKind
import org.plantaludum.base.speciesdescription.domain.chosen
import org.plantaludum.base.speciesdescription.domain.rangeValue
import org.plantaludum.base.speciesdescription.domain.testLabels
import org.plantaludum.base.speciesdescription.domain.testSchema
import org.plantaludum.common.application.error.ApplicationError
import java.math.BigDecimal

class ImportDescriptionDataUseCaseTest {

    private val milieu = "morphology.life-mode.milieu"
    private val terrestrial = choice("terrestrial" to "1")

    private val taxa = FakeTaxonLookup(
        acceptedByName = mapOf(
            "Trifolium pratense" to listOf("TRIFOLIUM"),
            "Geraniaceae" to listOf("GERANIACEAE"),
            "Bryonia cretica subsp. dioica" to listOf("BRYONIA"),
            "Ficus" to listOf("FICUS-PLANT", "FICUS-MOLLUSC"),
        ),
        taxonIds = setOf("TRIFOLIUM", "GERANIACEAE", "BRYONIA", "FICUS-PLANT", "FICUS-MOLLUSC", "SINAPIS"),
    )
    private val mappings = FakeNameMapping(
        mapOf(
            "names.csv" to mapOf(
                "Mutarda arvensis" to "SINAPIS",
                "Ficus" to "FICUS-PLANT",
                "Trifolium pratense" to "SINAPIS",
                "Nomen ignotum" to "NOT-A-TAXON",
            ),
        ),
    )
    private val bulkLoad = FakeBulkLoad()
    private var clock = 1_000L

    private fun choice(vararg options: Pair<String, String>) =
        ExportedValue.Choice(options.map { (key, weight) -> ChosenOption(key, BigDecimal(weight)) })

    private fun line(
        number: Long,
        name: String,
        path: String = milieu,
        value: ExportedValue = terrestrial,
        sources: List<DescriptionSource> = emptyList(),
        sourcesLeftOut: Int = 0,
        verified: Boolean = false,
    ): ExportRecord = ExportRecord.Line(ExportLine(number, name, path, value, sources, sourcesLeftOut, verified))

    private fun import(
        records: List<ExportRecord>,
        command: ImportDescriptionDataCommand = ImportDescriptionDataCommand("export.csv"),
        schemaStore: FakeSchemaStore = FakeSchemaStore(testSchema(), testLabels()),
        export: FakeExport = FakeExport(records),
    ) = runBlocking {
        ImportDescriptionDataUseCase(export, mappings, taxa, CurrentDescriptionSchema(schemaStore), bulkLoad) { clock.also { clock += 250 } }
            .execute(command)
    }

    private fun counters(vararg records: ExportRecord, command: ImportDescriptionDataCommand = ImportDescriptionDataCommand("export.csv")): DescriptionDataImportCounters =
        import(records.toList(), command).getOrNull()!!.counters

    private fun written() = bulkLoad.written.associate { (it.taxonId to it.path.value) to it }

    @Test
    fun `a name with its author goes to the only accepted taxon with that name, at any rank`() {
        val counters = counters(
            line(2, "Trifolium pratense L."),
            line(3, "Geraniaceae"),
            line(4, "Bryonia cretica subsp. dioica Tutin"),
        )

        assertThat(bulkLoad.written.map { it.taxonId }).containsExactly("TRIFOLIUM", "GERANIACEAE", "BRYONIA")
        assertThat(counters.taxaMatched).isEqualTo(3)
        assertThat(counters.valuesAccepted).isEqualTo(3L)
        assertThat(counters.unresolvedNames).isEmpty()
    }

    @Test
    fun `the names are resolved in one call`() {
        counters(line(2, "Trifolium pratense L."), line(3, "Geraniaceae"), line(4, "Trifolium pratense L.", path = "ecology.eive.light", value = ExportedValue.Range(BigDecimal.ONE, BigDecimal.ONE)))

        assertThat(taxa.nameCalls).containsExactly(setOf("Trifolium pratense", "Geraniaceae"))
    }

    @Test
    fun `a name without accepted taxon goes to the taxon the mapping file gives`() {
        val counters = counters(line(2, "Mutarda arvensis D.A.German"), command = ImportDescriptionDataCommand("export.csv", namesPath = "names.csv"))

        assertThat(bulkLoad.written.single().taxonId).isEqualTo("SINAPIS")
        assertThat(counters.taxaMatched).isEqualTo(1)
    }

    @Test
    fun `a name of several accepted taxa is unresolved without the mapping file and resolved with it`() {
        val without = counters(line(2, "Ficus L."))
        assertThat(without.unresolvedNames).isEqualTo(mapOf("Ficus" to 1L))
        assertThat(bulkLoad.written).isEmpty()

        counters(line(2, "Ficus L."), command = ImportDescriptionDataCommand("export.csv", namesPath = "names.csv"))
        assertThat(bulkLoad.written.single().taxonId).isEqualTo("FICUS-PLANT")
    }

    @Test
    fun `the mapping file does not replace the only accepted taxon of a name`() {
        counters(line(2, "Trifolium pratense L."), command = ImportDescriptionDataCommand("export.csv", namesPath = "names.csv"))

        assertThat(bulkLoad.written.single().taxonId).isEqualTo("TRIFOLIUM")
    }

    @Test
    fun `a name mapped to an id that is no taxon stays unresolved`() {
        val counters = counters(line(2, "Nomen ignotum Auct."), command = ImportDescriptionDataCommand("export.csv", namesPath = "names.csv"))

        assertThat(counters.unresolvedNames).isEqualTo(mapOf("Nomen ignotum" to 1L))
        assertThat(bulkLoad.written).isEmpty()
    }

    @Test
    fun `the lines of an unresolved name are skipped and counted, the name is listed, and the import goes on`() {
        val counters = counters(
            line(2, "Mutarda arvensis D.A.German"),
            line(3, "Trifolium pratense L."),
            line(4, "Mutarda arvensis D.A.German", path = "ecology.eive.light"),
            line(5, "Absens nullus"),
        )

        assertThat(counters.unresolvedNames).isEqualTo(mapOf("Absens nullus" to 1L, "Mutarda arvensis" to 2L))
        assertThat(counters.linesSkipped).isEqualTo(mapOf("unresolved name" to 3L))
        assertThat(counters.valuesAccepted).isEqualTo(1L)
        assertThat(counters.linesRead).isEqualTo(4L)
        assertThat(counters.taxaMatched).isEqualTo(1)
    }

    @Test
    fun `a missing mapping file fails the import before anything is read`() {
        val export = FakeExport(listOf(line(2, "Trifolium pratense L.")))

        val error = import(emptyList(), ImportDescriptionDataCommand("export.csv", namesPath = "absent.csv"), export = export).leftOrNull()

        assertThat(error!!).isInstanceOf(ApplicationError.Validation::class)
        assertThat(export.reads).isEqualTo(0)
        assertThat(bulkLoad.loads).isEqualTo(0)
    }

    @Test
    fun `an accepted line is staged with its paths, its value, its sources and its state`() {
        val sources = listOf(DescriptionSource.of(SourceKind.ISBN, "9782889149513")!!, DescriptionSource.of(SourceKind.URL, "https://example.org/")!!)

        counters(
            line(2, "Trifolium pratense L.", "morphology.vegetative.buds.type1.bud-length", ExportedValue.Range(BigDecimal("2"), BigDecimal("5")), sources, verified = true),
            line(3, "Trifolium pratense L.", "not-confuse.confusion-threat.yes.type0.name", ExportedValue.Quoted("Trifolium repens")),
            line(4, "Trifolium pratense L.", "properties.anecdote", ExportedValue.Quoted("x".repeat(400))),
            line(5, "Trifolium pratense L.", "ecology.eive.light", ExportedValue.Range(BigDecimal("6.7"), BigDecimal("6.7"))),
            line(6, "Trifolium pratense L.", "morphology.life-mode.dev-type", choice("annual" to "0.5", "biennial" to "0.5")),
        )

        val bud = written().getValue("TRIFOLIUM" to "morphology.vegetative.buds.type1.bud-length")
        assertThat(bud.fieldPath.value).isEqualTo("morphology.vegetative.buds[].bud-length")
        assertThat(bud.value).isEqualTo(rangeValue("2", "5"))
        assertThat(bud.sources).isEqualTo(sources)
        assertThat(bud.verified).isTrue()
        assertThat(bud.line).isEqualTo(2L)
        assertThat(written().getValue("TRIFOLIUM" to "not-confuse.confusion-threat.yes.type0.name").value).isEqualTo(FieldValue.TaxonName("Trifolium repens"))
        assertThat(written().getValue("TRIFOLIUM" to "properties.anecdote").value).isEqualTo(FieldValue.Text("x".repeat(400)))
        assertThat(written().getValue("TRIFOLIUM" to "ecology.eive.light").value).isEqualTo(rangeValue("6.7"))
        assertThat(written().getValue("TRIFOLIUM" to "morphology.life-mode.dev-type").value).isEqualTo(chosen("annual" to "0.5", "biennial" to "0.5"))
    }

    @Test
    fun `a line the schema refuses is skipped and counted by reason`() {
        val counters = counters(
            line(2, "Trifolium pratense L.", "morphology.unknown.field"),
            line(3, "Trifolium pratense L.", "morphology.life-mode"),
            line(4, "Trifolium pratense L.", "a..b"),
            line(5, "Trifolium pratense L.", milieu, ExportedValue.Unreadable),
            line(6, "Trifolium pratense L.", milieu, ExportedValue.Quoted("terrestrial")),
            line(7, "Trifolium pratense L.", "morphology.life-mode.dev-type.perennial", choice("short" to "0.5", "long" to "0.5")),
            line(8, "Trifolium pratense L.", "properties.anecdote", ExportedValue.Quoted("")),
            line(9, "Trifolium pratense L.", milieu, choice("terrestrial" to "0.5", "lunar" to "0.5")),
            line(10, "Trifolium pratense L.", milieu, choice("terrestrial" to "-0.33", "aquatic" to "0.33", "epiphyte" to "0.33")),
            line(11, "Trifolium pratense L.", milieu, choice("terrestrial" to "1.5")),
            ExportRecord.Malformed(12),
            line(13, "   "),
            line(14, "Geraniaceae"),
        )

        assertThat(counters.linesSkipped).isEqualTo(
            mapOf(
                "unknown path" to 3L,
                "wrong shape" to 4L,
                "unknown option" to 1L,
                "invalid weight" to 2L,
                "malformed line" to 1L,
                "blank name" to 1L,
            ),
        )
        assertThat(counters.linesRead).isEqualTo(13L)
        assertThat(counters.valuesAccepted).isEqualTo(1L)
        assertThat(bulkLoad.written.single().taxonId).isEqualTo("GERANIACEAE")
    }

    @Test
    fun `a photo line is counted apart and stores nothing`() {
        val counters = counters(
            line(2, "Trifolium pratense L.", "morphology.outlook.illustration.photo", ExportedValue.Quoted("Fabaceae_photo.jpeg")),
            line(3, "Trifolium pratense L."),
        )

        assertThat(counters.photosSkipped).isEqualTo(1L)
        assertThat(counters.linesSkipped).isEmpty()
        assertThat(bulkLoad.written.map { it.path.value }).containsExactly(milieu)
    }

    @Test
    fun `sources left out are counted and their value is imported`() {
        val counters = counters(line(2, "Trifolium pratense L.", sourcesLeftOut = 2), line(3, "Geraniaceae", sourcesLeftOut = 1))

        assertThat(counters.sourcesLeftOut).isEqualTo(3L)
        assertThat(counters.valuesAccepted).isEqualTo(2L)
    }

    @Test
    fun `two lines of one taxon and path give one value, the last, and one duplicate`() {
        val counters = counters(
            line(2, "Trifolium pratense L.", value = choice("terrestrial" to "1")),
            line(3, "Trifolium pratense", value = choice("aquatic" to "1")),
        )

        assertThat(bulkLoad.written.single().value).isEqualTo(chosen("aquatic" to "1"))
        assertThat(counters.valuesAccepted).isEqualTo(1L)
        assertThat(counters.linesSkipped).isEqualTo(mapOf("duplicate value" to 1L))
        assertThat(counters.valuesInserted).isEqualTo(1L)
    }

    @Test
    fun `the report holds what the merge wrote and the duration`() {
        val counters = counters(line(2, "Trifolium pratense L."), line(3, "Geraniaceae"))

        assertThat(counters).isEqualTo(
            DescriptionDataImportCounters(
                linesRead = 2,
                valuesAccepted = 2,
                linesSkipped = emptyMap(),
                photosSkipped = 0,
                sourcesLeftOut = 0,
                taxaMatched = 2,
                unresolvedNames = emptyMap(),
                valuesInserted = 2,
                valuesUpdated = 0,
                valuesUnchanged = 0,
                valuesKeptOutsideFile = 0,
                durationMillis = 250,
                dryRun = false,
            ),
        )
    }

    @Test
    fun `a dry run reads, checks and counts without writing`() {
        val counters = counters(
            line(2, "Trifolium pratense L."),
            line(3, "Trifolium pratense L."),
            line(4, "Absens nullus"),
            line(5, "Geraniaceae", milieu, choice("lunar" to "1")),
            command = ImportDescriptionDataCommand("export.csv", dryRun = true),
        )

        assertThat(bulkLoad.loads).isEqualTo(0)
        assertThat(counters.dryRun).isTrue()
        assertThat(counters.linesRead).isEqualTo(4L)
        assertThat(counters.valuesAccepted).isEqualTo(1L)
        assertThat(counters.linesSkipped).isEqualTo(mapOf("unresolved name" to 1L, "unknown option" to 1L, "duplicate value" to 1L))
        assertThat(counters.valuesInserted).isEqualTo(0L)
    }

    @Test
    fun `a limit stops after that many lines read`() {
        val records = (2L..11L).map { line(it, if (it <= 4) "Trifolium pratense L." else "Geraniaceae", path = if (it % 2 == 0L) milieu else "ecology.eive.light") }

        val counters = import(records, ImportDescriptionDataCommand("export.csv", limit = 3)).getOrNull()!!.counters

        assertThat(counters.linesRead).isEqualTo(3L)
        assertThat(counters.taxaMatched).isEqualTo(1)
        assertThat(taxa.nameCalls).containsExactly(setOf("Trifolium pratense"))
    }

    @Test
    fun `a limit that is zero or negative is refused`() {
        listOf(0, -5).forEach { limit ->
            val error = import(listOf(line(2, "Geraniaceae")), ImportDescriptionDataCommand("export.csv", limit = limit)).leftOrNull()

            assertThat(error!!).isInstanceOf(ApplicationError.Validation::class)
        }
        assertThat(bulkLoad.loads).isEqualTo(0)
    }

    @Test
    fun `without a loaded schema the import fails, asks for a schema, and writes nothing`() {
        val error = import(listOf(line(2, "Geraniaceae")), schemaStore = FakeSchemaStore()).leftOrNull()

        assertThat(error!!).isInstanceOf(ApplicationError.Validation::class)
        assertThat(error.message).contains("load a schema first")
        assertThat(bulkLoad.loads).isEqualTo(0)
    }

    @Test
    fun `an export that cannot be read fails the import and writes nothing`() {
        val export = FakeExport(emptyList()).apply { failure = DescriptionFailure.InvalidInput("The export has no column Value") }

        val error = import(emptyList(), export = export).leftOrNull()

        assertThat(error!!).isInstanceOf(ApplicationError.Validation::class)
        assertThat(error.message).contains("no column Value")
        assertThat(bulkLoad.loads).isEqualTo(0)
    }

    @Test
    fun `a merge that fails fails the import and writes nothing`() {
        bulkLoad.mergeFailure = DescriptionFailure.Unavailable("Description load failed, nothing written")

        val error = import(listOf(line(2, "Geraniaceae"))).leftOrNull()

        assertThat(error!!).isInstanceOf(ApplicationError.Unexpected::class)
        assertThat(bulkLoad.written).isEmpty()
    }

    @Test
    fun `an empty export imports nothing and asks the referential nothing`() {
        val counters = counters()

        assertThat(counters.linesRead).isEqualTo(0L)
        assertThat(taxa.nameCalls).hasSize(0)
    }
}
