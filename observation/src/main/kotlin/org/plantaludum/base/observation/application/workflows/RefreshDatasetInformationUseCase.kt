package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.right
import org.plantaludum.base.observation.application.port.`in`.DatasetInformationPass
import org.plantaludum.base.observation.application.port.`in`.RunDatasetInformationPass
import org.plantaludum.base.observation.application.port.out.DatasetInformationStorePort
import org.plantaludum.base.observation.application.port.out.GbifDatasetReadError
import org.plantaludum.base.observation.application.port.out.GbifDatasetRecord
import org.plantaludum.base.observation.application.port.out.ReadGbifDatasetPort
import org.plantaludum.base.observation.domain.DatasetInformation
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock
import java.time.Duration

/**
 * A dataset read completely is read again after [refreshPeriod]. A dataset that could not be
 * read, or that was read without the name of its publisher, is read again after [retryDelay] and
 * keeps what is already known about it in the meantime.
 */
internal class RefreshDatasetInformationUseCase(
    private val store: DatasetInformationStorePort,
    private val gbif: ReadGbifDatasetPort,
    private val clock: Clock,
    private val batchSize: Int,
    private val refreshPeriod: Duration,
    private val retryDelay: Duration,
) : RunDatasetInformationPass {

    override suspend fun runPass(): Either<WorkflowError, DatasetInformationPass> = either {
        val marksChanged = store.refreshDisplayablePhotoFlags().bind()
        var complete = 0
        var withoutPublisher = 0
        var failed = 0
        // Datasets share publishers, and a publisher that GBIF fails to give once is not asked
        // again for every other dataset of the same pass.
        val publisherNames = mutableMapOf<String, Either<GbifDatasetReadError, String?>>()

        for (datasetKey in store.findDueForReading(clock.instant(), batchSize).bind()) {
            val record = gbif.readDataset(datasetKey).getOrNull()
            val now = clock.instant()
            if (record == null) {
                store.postponeReading(datasetKey, now + retryDelay).bind()
                failed++
                continue
            }
            val publisherName = record.publishingOrganizationKey
                ?.let { key -> publisherNames.getOrPut(key) { gbif.readPublisherName(key) } }
                ?: null.right()
            publisherName.fold(
                {
                    store.storeReadingWithoutPublisher(record.toInformation(datasetKey, publisherName = null), now + retryDelay).bind()
                    withoutPublisher++
                },
                { name ->
                    store.storeCompleteReading(record.toInformation(datasetKey, name), readAt = now, nextReadAt = now + refreshPeriod).bind()
                    complete++
                },
            )
        }
        DatasetInformationPass(marksChanged, complete, withoutPublisher, failed)
    }

    private fun GbifDatasetRecord.toInformation(datasetKey: String, publisherName: String?): DatasetInformation =
        DatasetInformation.of(
            datasetKey = datasetKey,
            title = title,
            doi = doi,
            publisherName = publisherName,
            license = license,
            citation = citation,
        )
}
