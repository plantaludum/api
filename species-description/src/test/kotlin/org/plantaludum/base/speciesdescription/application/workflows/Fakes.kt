package org.plantaludum.base.speciesdescription.application.workflows

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionBulkLoadPort
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionExportPort
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionLoadSession
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionMergeCounts
import org.plantaludum.base.speciesdescription.application.port.out.ExportRecord
import org.plantaludum.base.speciesdescription.application.port.out.NameMappingPort
import org.plantaludum.base.speciesdescription.application.port.out.StagedValue
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionSchemaStorePort
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionValueStorePort
import org.plantaludum.base.speciesdescription.application.port.out.SchemaFile
import org.plantaludum.base.speciesdescription.application.port.out.SchemaFilePort
import org.plantaludum.base.speciesdescription.application.port.out.SchemaRevision
import org.plantaludum.base.speciesdescription.application.port.out.StoredSchema
import org.plantaludum.base.speciesdescription.application.port.out.StoredValue
import org.plantaludum.base.speciesdescription.application.port.out.StoredValueGroup
import org.plantaludum.base.speciesdescription.application.port.out.TaxonLookupPort
import org.plantaludum.base.speciesdescription.domain.DescriptionSchema
import org.plantaludum.base.speciesdescription.domain.SchemaLabel
import org.plantaludum.base.speciesdescription.domain.SchemaLabels

/** Schema files by path; a path without a file is a missing file. */
internal class FakeSchemaFiles(private val files: Map<String, SchemaFile>) : SchemaFilePort {
    override fun read(path: String): Either<DescriptionFailure, SchemaFile> =
        files[path]?.right() ?: DescriptionFailure.InvalidInput("Schema file not found: $path").left()
}

internal class FakeSchemaStore(schema: DescriptionSchema? = null, labels: List<SchemaLabel> = emptyList()) : DescriptionSchemaStorePort {
    private var nextId = 1L
    var stored: StoredSchema? = schema?.let { stored(it, labels) }
        private set
    var replacements = 0
        private set
    var contentReads = 0
        private set
    var failure: DescriptionFailure? = null

    override suspend fun revision(): Either<DescriptionFailure, SchemaRevision> =
        failure?.left() ?: (stored?.revision ?: SchemaRevision(null, 0, null)).right()

    override suspend fun current(): Either<DescriptionFailure, StoredSchema?> {
        contentReads++
        return failure?.left() ?: stored.right()
    }

    override suspend fun replaceCurrent(schema: DescriptionSchema, labels: List<SchemaLabel>): Either<DescriptionFailure, Unit> {
        failure?.let { return it.left() }
        replacements++
        stored = stored(schema, labels)
        return Unit.right()
    }

    private fun stored(schema: DescriptionSchema, labels: List<SchemaLabel>) =
        StoredSchema(SchemaRevision(nextId++, labels.size.toLong(), null), schema, SchemaLabels(labels))
}

internal class FakeValueStore(
    private val values: Map<String, List<StoredValue>> = emptyMap(),
    private val groups: List<StoredValueGroup> = emptyList(),
) : DescriptionValueStorePort {
    var failure: DescriptionFailure? = null

    override suspend fun valuesOf(taxonId: String): Either<DescriptionFailure, List<StoredValue>> =
        failure?.left() ?: values[taxonId].orEmpty().right()

    override suspend fun valueGroups(): Either<DescriptionFailure, List<StoredValueGroup>> =
        failure?.left() ?: groups.right()
}

internal class FakeTaxonLookup(
    private val acceptedByName: Map<String, List<String>> = emptyMap(),
    private val taxonIds: Set<String> = emptySet(),
) : TaxonLookupPort {
    var failure: DescriptionFailure? = null

    /** Fails the lookup by name only, where [failure] fails every lookup. */
    var nameFailure: DescriptionFailure? = null
    val nameCalls = mutableListOf<Set<String>>()

    override suspend fun acceptedTaxaByCanonicalName(names: Collection<String>): Either<DescriptionFailure, Map<String, List<String>>> {
        nameCalls += names.toSet()
        return (failure ?: nameFailure)?.left() ?: acceptedByName.filterKeys { it in names }.right()
    }

    override suspend fun existing(taxonIds: Collection<String>): Either<DescriptionFailure, Set<String>> =
        failure?.left() ?: taxonIds.filter { it in this.taxonIds }.toSet().right()
}

/** An export already split into records; [failure] is what a missing file or column gives. */
internal class FakeExport(private val records: List<ExportRecord>) : DescriptionExportPort {
    var failure: DescriptionFailure? = null
    var reads = 0
        private set

    override fun read(path: String, onRecord: (ExportRecord) -> Boolean): Either<DescriptionFailure, Unit> {
        reads++
        failure?.let { return it.left() }
        for (record in records) if (!onRecord(record)) break
        return Unit.right()
    }
}

internal class FakeNameMapping(private val files: Map<String, Map<String, String>> = emptyMap()) : NameMappingPort {
    override fun read(path: String): Either<DescriptionFailure, Map<String, String>> =
        files[path]?.right() ?: DescriptionFailure.InvalidInput("Name mapping file not found: $path").left()
}

/** Keeps what a load staged and merged, as a store that held nothing before would. */
internal class FakeBulkLoad : DescriptionBulkLoadPort {
    var loads = 0
        private set
    var written: List<StagedValue> = emptyList()
        private set
    var mergeFailure: DescriptionFailure? = null

    override suspend fun <T> load(block: (DescriptionLoadSession) -> Either<DescriptionFailure, T>): Either<DescriptionFailure, T> {
        loads++
        val staged = mutableListOf<StagedValue>()
        var merged: List<StagedValue> = emptyList()
        val session = object : DescriptionLoadSession {
            override fun stage(value: StagedValue) {
                staged += value
            }

            override fun merge(): Either<DescriptionFailure, DescriptionMergeCounts> {
                mergeFailure?.let { return it.left() }
                merged = staged.groupBy { it.taxonId to it.path }.map { (_, sameKey) -> sameKey.maxBy { it.line } }
                return DescriptionMergeCounts(
                    duplicates = (staged.size - merged.size).toLong(),
                    inserted = merged.size.toLong(),
                    updated = 0,
                    unchanged = 0,
                    keptOutsideFile = 0,
                ).right()
            }
        }
        return block(session).onRight { written = merged }
    }
}
