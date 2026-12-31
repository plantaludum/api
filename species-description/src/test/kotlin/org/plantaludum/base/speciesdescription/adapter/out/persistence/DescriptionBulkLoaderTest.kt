package org.plantaludum.base.speciesdescription.adapter.out.persistence

import arrow.core.Either
import arrow.core.left
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThan
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.speciesdescription.adapter.out.persistence.DescriptionTestDatabase.count
import org.plantaludum.base.speciesdescription.adapter.out.persistence.DescriptionTestDatabase.jdbc
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionMergeCounts
import org.plantaludum.base.speciesdescription.application.port.out.StagedValue
import org.plantaludum.base.speciesdescription.application.port.out.StoredValue
import org.plantaludum.base.speciesdescription.application.port.out.StoredValueGroup
import org.plantaludum.base.speciesdescription.domain.DataPath
import org.plantaludum.base.speciesdescription.domain.DescriptionSource
import org.plantaludum.base.speciesdescription.domain.FieldValue
import org.plantaludum.base.speciesdescription.domain.SchemaPath
import org.plantaludum.base.speciesdescription.domain.SourceKind
import org.plantaludum.base.speciesdescription.domain.chosen
import org.plantaludum.base.speciesdescription.domain.rangeValue
import java.sql.Timestamp

/** The bulk load, read back through the value store. */
class DescriptionBulkLoaderTest {

    private val loader = DescriptionTestDatabase.bulkLoader()
    private val values = DescriptionTestDatabase.valueStore()
    private val none = emptyMap<String, Any>()

    private val milieu = "morphology.life-mode.milieu"
    private val book = source(SourceKind.ISBN, "9782410013184")
    private val site = source(SourceKind.URL, "https://example.org/flora?a=1;b=2")
    private val seen = source(SourceKind.OBSERVATION, "Obs. pers.")

    private fun source(kind: SourceKind, reference: String) = DescriptionSource.of(kind, reference)!!

    private fun staged(
        line: Long,
        taxonId: String,
        path: String = milieu,
        value: FieldValue = chosen("terrestrial" to "1"),
        verified: Boolean = false,
        sources: List<DescriptionSource> = emptyList(),
    ): StagedValue {
        val dataPath = DataPath.of(path)!!
        return StagedValue(line, taxonId, dataPath, dataPath.toSchemaPath(), value, verified, sources)
    }

    private fun load(vararg staged: StagedValue): DescriptionMergeCounts = runBlocking {
        loader.load { session ->
            staged.forEach(session::stage)
            session.merge()
        }
    }.getOrNull()!!

    private fun valuesOf(taxonId: String): Map<String, StoredValue> =
        runBlocking { values.valuesOf(taxonId) }.getOrNull()!!.associateBy { it.path.value }

    private fun updatedAt(taxonId: String, path: String = milieu): Timestamp = jdbc.queryForObject(
        "SELECT updated_at FROM taxon_description_value WHERE taxon_id = :taxonId AND path = :path",
        mapOf("taxonId" to taxonId, "path" to path),
        Timestamp::class.java,
    )!!

    @BeforeEach
    fun clean() = DescriptionTestDatabase.clean()

    @Test
    fun `values of every kind are stored and read back with their sources in order`() {
        val counts = load(
            staged(2, "T1", milieu, chosen("terrestrial" to "0.5", "aquatic" to "0.5"), verified = true, sources = listOf(book, site)),
            staged(3, "T1", "morphology.outlook.maximal-height", rangeValue("10", "60"), sources = listOf(site, book, seen)),
            staged(4, "T1", "ecology.eive.light", rangeValue("6.7")),
            staged(5, "T1", "properties.anecdote", FieldValue.Text("Une « anecdote »\tavec\\une\nligne")),
            staged(6, "T1", "not-confuse.confusion-threat.yes.type0.name", FieldValue.TaxonName("Bellis perennis")),
            staged(7, "T2"),
        )

        assertThat(counts).isEqualTo(DescriptionMergeCounts(duplicates = 0, inserted = 6, updated = 0, unchanged = 0, keptOutsideFile = 0))
        val stored = valuesOf("T1")
        assertThat(stored.keys).isEqualTo(
            setOf(milieu, "morphology.outlook.maximal-height", "ecology.eive.light", "properties.anecdote", "not-confuse.confusion-threat.yes.type0.name"),
        )
        assertThat(stored.getValue(milieu)).isEqualTo(
            StoredValue(DataPath.of(milieu)!!, chosen("terrestrial" to "0.5", "aquatic" to "0.5"), verified = true, sources = listOf(book, site)),
        )
        assertThat(stored.getValue("morphology.outlook.maximal-height").value).isEqualTo(rangeValue("10", "60"))
        assertThat(stored.getValue("morphology.outlook.maximal-height").sources).containsExactly(site, book, seen)
        assertThat(stored.getValue("ecology.eive.light").value).isEqualTo(rangeValue("6.7"))
        assertThat(stored.getValue("ecology.eive.light").sources).isEmpty()
        assertThat(stored.getValue("ecology.eive.light").verified).isFalse()
        assertThat(stored.getValue("properties.anecdote").value).isEqualTo(FieldValue.Text("Une « anecdote »\tavec\\une\nligne"))
        assertThat(stored.getValue("not-confuse.confusion-threat.yes.type0.name").value).isEqualTo(FieldValue.TaxonName("Bellis perennis"))
        assertThat(valuesOf("T2").keys).isEqualTo(setOf(milieu))
        assertThat(valuesOf("T3")).isEmpty()
    }

    @Test
    fun `the schema path of a value is stored beside its data path`() {
        load(staged(2, "T1", "morphology.vegetative.buds.type1.bud-length", rangeValue("2", "5")))

        assertThat(count("taxon_description_value", "path = 'morphology.vegetative.buds.type1.bud-length' AND field_path = 'morphology.vegetative.buds[].bud-length'"))
            .isEqualTo(1L)
    }

    @Test
    fun `a source is stored once whatever the number of values that carry it`() {
        load(
            staged(2, "T1", sources = listOf(book, site)),
            staged(3, "T2", sources = listOf(book)),
            staged(4, "T3", sources = listOf(source(SourceKind.URL, "9782410013184"), book)),
        )

        assertThat(count("description_source")).isEqualTo(3L)
        assertThat(count("taxon_description_value_source")).isEqualTo(5L)
    }

    @Test
    fun `a second run of the same values inserts nothing and changes nothing`() {
        val first = arrayOf(
            staged(2, "T1", sources = listOf(book, site), verified = true),
            staged(3, "T1", "ecology.eive.light", rangeValue("6.7")),
            staged(4, "T2", sources = listOf(seen)),
        )
        load(*first)
        val before = jdbc.queryForList("SELECT * FROM taxon_description_value ORDER BY id", none)
        val linksBefore = jdbc.queryForList("SELECT * FROM taxon_description_value_source ORDER BY value_id, position", none)

        val counts = load(*first)

        assertThat(counts).isEqualTo(DescriptionMergeCounts(duplicates = 0, inserted = 0, updated = 0, unchanged = 3, keptOutsideFile = 0))
        assertThat(jdbc.queryForList("SELECT * FROM taxon_description_value ORDER BY id", none)).isEqualTo(before)
        assertThat(jdbc.queryForList("SELECT * FROM taxon_description_value_source ORDER BY value_id, position", none)).isEqualTo(linksBefore)
        assertThat(count("description_source")).isEqualTo(3L)
    }

    @Test
    fun `a changed value and its verified state replace the stored ones, with their sources`() {
        load(staged(2, "T1", value = chosen("terrestrial" to "1"), verified = false, sources = listOf(book, site)), staged(3, "T2"))
        val before = updatedAt("T1")

        val counts = load(staged(2, "T1", value = chosen("aquatic" to "1"), verified = true, sources = listOf(seen)), staged(3, "T2"))

        assertThat(counts).isEqualTo(DescriptionMergeCounts(duplicates = 0, inserted = 0, updated = 1, unchanged = 1, keptOutsideFile = 0))
        assertThat(valuesOf("T1").getValue(milieu)).isEqualTo(
            StoredValue(DataPath.of(milieu)!!, chosen("aquatic" to "1"), verified = true, sources = listOf(seen)),
        )
        assertThat(count("taxon_description_value")).isEqualTo(2L)
        assertThat(updatedAt("T1")).isGreaterThan(before)
    }

    @Test
    fun `a value whose state alone or whose sources alone changed is an update`() {
        load(staged(2, "T1", sources = listOf(book, site)), staged(3, "T2", sources = listOf(book, site)), staged(4, "T3", sources = listOf(book)))

        val counts = load(
            staged(2, "T1", sources = listOf(book, site), verified = true),
            staged(3, "T2", sources = listOf(site, book)),
            staged(4, "T3"),
        )

        assertThat(counts.updated).isEqualTo(3L)
        assertThat(valuesOf("T1").getValue(milieu).verified).isTrue()
        assertThat(valuesOf("T2").getValue(milieu).sources).containsExactly(site, book)
        assertThat(valuesOf("T3").getValue(milieu).sources).isEmpty()
    }

    @Test
    fun `a stored value the load does not hold is kept and counted`() {
        load(staged(2, "T1"), staged(3, "T1", "ecology.eive.light", rangeValue("6.7")), staged(4, "T2"))

        val counts = load(staged(2, "T1"), staged(3, "T9"))

        assertThat(counts).isEqualTo(DescriptionMergeCounts(duplicates = 0, inserted = 1, updated = 0, unchanged = 1, keptOutsideFile = 2))
        assertThat(count("taxon_description_value")).isEqualTo(4L)
        assertThat(valuesOf("T1").keys).isEqualTo(setOf(milieu, "ecology.eive.light"))
    }

    @Test
    fun `the last line wins when two lines give a value to one taxon and path`() {
        val counts = load(
            staged(7, "T1", value = chosen("aquatic" to "1"), sources = listOf(site)),
            staged(2, "T1", value = chosen("terrestrial" to "1"), sources = listOf(book)),
            staged(5, "T1", value = chosen("epiphyte" to "1")),
        )

        assertThat(counts).isEqualTo(DescriptionMergeCounts(duplicates = 2, inserted = 1, updated = 0, unchanged = 0, keptOutsideFile = 0))
        assertThat(valuesOf("T1").getValue(milieu).value).isEqualTo(chosen("aquatic" to "1"))
        assertThat(valuesOf("T1").getValue(milieu).sources).containsExactly(site)
    }

    @Test
    fun `a load without any value writes nothing`() {
        load(staged(2, "T1"))

        assertThat(load()).isEqualTo(DescriptionMergeCounts(duplicates = 0, inserted = 0, updated = 0, unchanged = 0, keptOutsideFile = 1))
        assertThat(count("taxon_description_value")).isEqualTo(1L)
    }

    @Test
    fun `many values go through in one load`() {
        val many = (1..5_000).map { staged(it + 1L, "T${it % 250}", "morphology.vegetative.buds.type$it.bud-length", rangeValue("$it"), sources = listOf(book, source(SourceKind.URL, "https://example.org/$it"))) }

        val counts = load(*many.toTypedArray())

        assertThat(counts.inserted).isEqualTo(5_000L)
        assertThat(count("taxon_description_value")).isEqualTo(5_000L)
        assertThat(count("description_source")).isEqualTo(5_001L)
        assertThat(valuesOf("T7").size).isEqualTo(20)
    }

    @Test
    fun `a load whose block fails writes nothing, before or after the merge`() {
        load(staged(2, "T1", sources = listOf(book)))

        val beforeMerge: Either<DescriptionFailure, Unit> = runBlocking {
            loader.load { session ->
                session.stage(staged(2, "T1", value = chosen("aquatic" to "1")))
                session.stage(staged(3, "T2", sources = listOf(site)))
                DescriptionFailure.InvalidInput("The export ends in the middle of a line").left()
            }
        }
        val afterMerge: Either<DescriptionFailure, Unit> = runBlocking {
            loader.load { session ->
                session.stage(staged(2, "T1", value = chosen("aquatic" to "1")))
                session.stage(staged(3, "T2", sources = listOf(site)))
                session.merge()
                DescriptionFailure.Unavailable("Failed after the merge").left()
            }
        }

        assertThat(beforeMerge.leftOrNull()!!).isInstanceOf(DescriptionFailure.InvalidInput::class)
        assertThat(afterMerge.leftOrNull()!!).isInstanceOf(DescriptionFailure.Unavailable::class)
        assertThat(count("taxon_description_value")).isEqualTo(1L)
        assertThat(valuesOf("T1").getValue(milieu).value).isEqualTo(chosen("terrestrial" to "1"))
        assertThat(count("description_source")).isEqualTo(1L)
    }

    @Test
    fun `a load whose block throws writes nothing and gives a failure without the text of the error`() {
        val result: Either<DescriptionFailure, Unit> = runBlocking {
            loader.load { session ->
                repeat(3_000) { session.stage(staged(it + 2L, "T$it", sources = listOf(book))) }
                throw IllegalStateException("someone@example.org is in this message")
            }
        }

        assertThat(result.leftOrNull()!!).isEqualTo(DescriptionFailure.Unavailable("Description load failed, nothing written: IllegalStateException"))
        assertThat(count("taxon_description_value")).isEqualTo(0L)
        assertThat(load(staged(2, "T1")).inserted).isEqualTo(1L)
    }

    @Test
    fun `the values of every taxon are grouped by field and content`() {
        load(
            staged(2, "T1"),
            staged(3, "T2"),
            staged(4, "T3", value = chosen("aquatic" to "1")),
            staged(5, "T1", "morphology.vegetative.buds.type0.bud-length", rangeValue("2", "5")),
            staged(6, "T1", "morphology.vegetative.buds.type1.bud-length", rangeValue("2", "5")),
        )
        DescriptionTestDatabase.storeValue("T4", milieu, milieu, """{"unknown": true}""")

        val groups = runBlocking { values.valueGroups() }.getOrNull()!!

        assertThat(groups).containsExactlyInAnyOrder(
            StoredValueGroup(SchemaPath(milieu), chosen("terrestrial" to "1"), 2),
            StoredValueGroup(SchemaPath(milieu), chosen("aquatic" to "1"), 1),
            StoredValueGroup(SchemaPath(milieu), null, 1),
            StoredValueGroup(SchemaPath("morphology.vegetative.buds[].bud-length"), rangeValue("2", "5"), 2),
        )
        assertThat(valuesOf("T4")).isEmpty()
    }
}
