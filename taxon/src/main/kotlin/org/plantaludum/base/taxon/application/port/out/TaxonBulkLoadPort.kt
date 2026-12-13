package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError

/** A usage kept for the load: accepted, or provisionally accepted (staged to resolve parents only). */
internal data class StagedUsage(
    val id: String,
    val parentId: String?,
    val accepted: Boolean,
    val rank: String,
    val scientificName: String,
    val authorship: String?,
    val kingdom: String?,
    val phylum: String?,
    val clazz: String?,
    val order: String?,
    val family: String?,
    val genus: String?,
)

internal data class StagedVernacularName(
    val taxonId: String,
    val sourceId: String?,
    val name: String,
    val language: String,
)

internal data class TaxonMergeCounts(
    val duplicateUsages: Long,
    val usagesOutsideRoot: Long,
    val inserted: Long,
    val updated: Long,
    val unchanged: Long,
    val keptOutsideArchive: Long,
    val vernacularUnknownTaxon: Long,
    val vernacularDuplicates: Long,
    val vernacularWritten: Long,
)

/**
 * One load of the referential, in one database transaction: rows are staged as they are read,
 * then [TaxonLoadSession.merge] writes them. Nothing is written when the block returns a Left or
 * throws.
 */
internal interface TaxonBulkLoadPort {
    suspend fun <T> load(block: (TaxonLoadSession) -> Either<WorkflowError, T>): Either<WorkflowError, T>
}

internal interface TaxonLoadSession {
    fun stageUsage(usage: StagedUsage)
    fun stageVernacularName(name: StagedVernacularName)

    /**
     * Writes the staged rows. [rootTaxonId], when given, keeps only that taxon and its descendants
     * and fails when the archive does not hold it.
     */
    fun merge(rootTaxonId: String?): Either<WorkflowError, TaxonMergeCounts>
}
