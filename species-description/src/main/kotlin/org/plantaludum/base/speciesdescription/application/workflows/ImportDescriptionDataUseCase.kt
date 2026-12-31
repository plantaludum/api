package org.plantaludum.base.speciesdescription.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionDataImportCounters
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionDataImportedEvent
import org.plantaludum.base.speciesdescription.application.port.`in`.ImportDescriptionDataCommand
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionBulkLoadPort
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionExportPort
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionLoadSession
import org.plantaludum.base.speciesdescription.application.port.out.ExportLine
import org.plantaludum.base.speciesdescription.application.port.out.ExportRecord
import org.plantaludum.base.speciesdescription.application.port.out.ExportedValue
import org.plantaludum.base.speciesdescription.application.port.out.NameMappingPort
import org.plantaludum.base.speciesdescription.application.port.out.StagedValue
import org.plantaludum.base.speciesdescription.application.port.out.TaxonLookupPort
import org.plantaludum.base.speciesdescription.application.service.CurrentDescriptionSchema
import org.plantaludum.base.speciesdescription.domain.CanonicalName
import org.plantaludum.base.speciesdescription.domain.DataPath
import org.plantaludum.base.speciesdescription.domain.DescriptionSchema
import org.plantaludum.base.speciesdescription.domain.FieldDefinition
import org.plantaludum.base.speciesdescription.domain.FieldValue
import org.plantaludum.base.speciesdescription.domain.SchemaNode
import org.plantaludum.base.speciesdescription.domain.ValueRefusal
import org.plantaludum.base.speciesdescription.domain.check
import org.plantaludum.common.application.error.ApplicationError

/**
 * Imports a description data export.
 *
 * The file is read twice. The first pass collects the names, which are resolved to taxa in one
 * call. The second pass checks each line against the current schema and stages the accepted
 * ones; one merge then writes them. A line that cannot be imported is skipped and counted by
 * reason, never an error. Photo lines are counted apart and not imported.
 */
internal class ImportDescriptionDataUseCase(
    private val export: DescriptionExportPort,
    private val nameMapping: NameMappingPort,
    private val taxonLookup: TaxonLookupPort,
    private val currentSchema: CurrentDescriptionSchema,
    private val bulkLoad: DescriptionBulkLoadPort,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun execute(command: ImportDescriptionDataCommand): Either<ApplicationError, DescriptionDataImportedEvent> = either {
        val limit = command.limit
        if (limit != null && limit <= 0) raise(ApplicationError.Validation(message = "limit must be positive"))
        val startedAt = now()
        val schema = currentSchema.get().mapLeft { it.toApplicationError() }.bind()?.schema
            ?: raise(ApplicationError.Validation(message = "No description schema is loaded: load a schema first (ingest botascopia schema)"))
        val mapping = command.namesPath
            ?.let { nameMapping.read(it).mapLeft { failure -> failure.toApplicationError() }.bind() }
            .orEmpty()

        val names = readNames(command).mapLeft { it.toApplicationError() }.bind()
        val taxa = resolve(names, mapping).mapLeft { it.toApplicationError() }.bind()
        val tally = Tally(taxaMatched = taxa.values.distinct().size)

        val counters = if (command.dryRun) {
            val seen = HashSet<Pair<String, String>>()
            readValues(command, schema, taxa, tally) { staged ->
                if (!seen.add(staged.taxonId to staged.path.value)) tally.duplicate(1)
            }.mapLeft { it.toApplicationError() }.bind()
            tally.counters(dryRun = true)
        } else {
            bulkLoad.load { session: DescriptionLoadSession ->
                either {
                    readValues(command, schema, taxa, tally, session::stage).bind()
                    val merged = session.merge().bind()
                    tally.duplicate(merged.duplicates)
                    tally.counters(dryRun = false).copy(
                        valuesInserted = merged.inserted,
                        valuesUpdated = merged.updated,
                        valuesUnchanged = merged.unchanged,
                        valuesKeptOutsideFile = merged.keptOutsideFile,
                    )
                }
            }.mapLeft { it.toApplicationError() }.bind()
        }
        DescriptionDataImportedEvent(counters.copy(durationMillis = now() - startedAt))
    }

    /** The distinct canonical names of the lines the import will read. */
    private fun readNames(command: ImportDescriptionDataCommand): Either<DescriptionFailure, Set<String>> {
        val names = linkedSetOf<String>()
        val limit = command.limit
        var lines = 0L
        return export.read(command.path) { record ->
            lines++
            if (record is ExportRecord.Line) CanonicalName.of(record.line.name)?.let(names::add)
            limit == null || lines < limit
        }.map { names }
    }

    /**
     * The taxon of each name: the only accepted taxon with that name, else the taxon the mapping
     * file gives when the referential has it. A name without taxon is absent from the result.
     */
    private suspend fun resolve(names: Set<String>, mapping: Map<String, String>): Either<DescriptionFailure, Map<String, String>> = either {
        if (names.isEmpty()) return@either emptyMap()
        val accepted = taxonLookup.acceptedTaxaByCanonicalName(names).bind()
        val mapped = names.filter { accepted[it].orEmpty().size != 1 }.mapNotNull { name -> mapping[name]?.let { name to it } }
        val known = if (mapped.isEmpty()) emptySet() else taxonLookup.existing(mapped.map { it.second }.distinct()).bind()
        buildMap {
            names.forEach { name -> accepted[name]?.singleOrNull()?.let { put(name, it) } }
            mapped.forEach { (name, taxonId) -> if (taxonId in known) put(name, taxonId) }
        }
    }

    private fun readValues(
        command: ImportDescriptionDataCommand,
        schema: DescriptionSchema,
        taxa: Map<String, String>,
        tally: Tally,
        stage: (StagedValue) -> Unit,
    ): Either<DescriptionFailure, Unit> {
        val limit = command.limit
        return export.read(command.path) { record ->
            tally.line()
            when (record) {
                is ExportRecord.Malformed -> tally.skip(MALFORMED)
                is ExportRecord.Line -> accept(record.line, schema, taxa, tally)?.let(stage)
            }
            limit == null || tally.lines < limit
        }
    }

    /** The value to stage, or null when the line is skipped; the tally records why. */
    private fun accept(line: ExportLine, schema: DescriptionSchema, taxa: Map<String, String>, tally: Tally): StagedValue? {
        val name = CanonicalName.of(line.name) ?: return tally.skipped(BLANK_NAME)
        val taxonId = taxa[name] ?: run {
            tally.unresolved(name)
            return tally.skipped(UNRESOLVED_NAME)
        }
        val path = DataPath.of(line.path) ?: return tally.skipped(UNKNOWN_PATH)
        val fieldPath = path.toSchemaPath()
        val field = schema.field(fieldPath) ?: return tally.skipped(UNKNOWN_PATH)
        if (field.definition == FieldDefinition.Photo) {
            tally.photo()
            return null
        }
        val value = line.value.forField(field) ?: return tally.skipped(WRONG_SHAPE)
        return field.check(value).fold(
            { refusal -> tally.skipped(refusal.reason()) },
            { checked ->
                tally.accept(line.sourcesLeftOut)
                StagedValue(line.lineNumber, taxonId, path, fieldPath, checked, line.verified, line.sources)
            },
        )
    }

    private fun ExportedValue.forField(field: SchemaNode.Field): FieldValue? = when (this) {
        is ExportedValue.Choice -> FieldValue.Choice(options)
        is ExportedValue.Range -> FieldValue.Range(min, max)
        is ExportedValue.Quoted -> if (field.definition == FieldDefinition.TaxonName) FieldValue.TaxonName(text) else FieldValue.Text(text)
        ExportedValue.Unreadable -> null
    }

    private fun ValueRefusal.reason(): String = when (this) {
        ValueRefusal.WRONG_SHAPE -> WRONG_SHAPE
        ValueRefusal.UNKNOWN_OPTION -> UNKNOWN_OPTION
        ValueRefusal.INVALID_WEIGHT -> INVALID_WEIGHT
    }

    /** Counters of one import, filled while reading and completed by the merge. */
    private class Tally(private val taxaMatched: Int) {
        var lines = 0L
            private set
        private var accepted = 0L
        private var duplicates = 0L
        private var photos = 0L
        private var sourcesLeftOut = 0L
        private val skips = linkedMapOf<String, Long>()
        private val unresolved = sortedMapOf<String, Long>()

        fun line() { lines++ }
        fun skip(reason: String) { skips.merge(reason, 1, Long::plus) }

        /** Counts the skip and gives the null a skipped line stages. */
        fun skipped(reason: String): StagedValue? {
            skip(reason)
            return null
        }

        fun unresolved(name: String) { unresolved.merge(name, 1, Long::plus) }
        fun photo() { photos++ }

        fun accept(leftOutSources: Int) {
            accepted++
            sourcesLeftOut += leftOutSources
        }

        fun duplicate(count: Long) { duplicates += count }

        fun counters(dryRun: Boolean) = DescriptionDataImportCounters(
            linesRead = lines,
            valuesAccepted = accepted - duplicates,
            linesSkipped = if (duplicates > 0) skips + (DUPLICATE_VALUE to duplicates) else skips.toMap(),
            photosSkipped = photos,
            sourcesLeftOut = sourcesLeftOut,
            taxaMatched = taxaMatched,
            unresolvedNames = unresolved.toMap(),
            dryRun = dryRun,
        )
    }

    private companion object {
        const val MALFORMED = "malformed line"
        const val BLANK_NAME = "blank name"
        const val UNRESOLVED_NAME = "unresolved name"
        const val UNKNOWN_PATH = "unknown path"
        const val WRONG_SHAPE = "wrong shape"
        const val UNKNOWN_OPTION = "unknown option"
        const val INVALID_WEIGHT = "invalid weight"
        const val DUPLICATE_VALUE = "duplicate value"
    }
}
