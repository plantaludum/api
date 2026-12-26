package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.QUIZ_CREATED_TRIGGER
import org.plantaludum.base.observation.application.port.`in`.QUIZ_EDITED_TRIGGER
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentLease
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentOutboxPort
import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.fields
import org.plantaludum.common.application.error.ApplicationError

class DeliverQuizTaxonsObservationsEnrichmentUseCaseTest {

    private class Outbox(
        private var lease: QuizTaxonsObservationsEnrichmentLease?,
        val failures: Int,
        private val stillOwned: Boolean = true,
    ) : QuizTaxonsObservationsEnrichmentOutboxPort {
        var acknowledged = false
        var retried = false
        override suspend fun claim() = lease.also { lease = null }
        override suspend fun renew(lease: QuizTaxonsObservationsEnrichmentLease) = true
        override suspend fun acknowledge(lease: QuizTaxonsObservationsEnrichmentLease): Boolean { acknowledged = stillOwned; return stillOwned }
        override suspend fun retry(lease: QuizTaxonsObservationsEnrichmentLease): Int { retried = true; return failures }
        override suspend fun release(lease: QuizTaxonsObservationsEnrichmentLease) = Unit
    }

    private val lease = QuizTaxonsObservationsEnrichmentLease(
        id = 1, quizId = "quiz-1", sourceId = "quiz-1", triggerType = QUIZ_CREATED_TRIGGER,
        taxonIds = listOf("T1", "T2"), token = UUID.randomUUID(),
    )

    @Test
    fun `a delivery that keeps failing is logged with the quiz and the number of failures as fields`() {
        LogCapture(DeliverQuizTaxonsObservationsEnrichmentUseCase::class.java.name).use { capture ->
            val outbox = Outbox(lease, failures = 5)
            val useCase = DeliverQuizTaxonsObservationsEnrichmentUseCase(outbox) { _, _, _ -> Either.Left(ApplicationError.Unexpected(message = "down")) }

            assertThat(runBlocking { useCase.deliverNext() }).isTrue()

            val record = capture.record("Quiz enrichment delivery still pending after failures")
            assertThat(record.fields).isEqualTo(mapOf<String, Any?>("quiz.id" to "quiz-1", "failures" to 5))
            assertThat(outbox.acknowledged).isEqualTo(false)
        }
    }

    @Test
    fun `an accepted delivery is acknowledged without a record`() {
        LogCapture(DeliverQuizTaxonsObservationsEnrichmentUseCase::class.java.name).use { capture ->
            val outbox = Outbox(lease, failures = 0)
            val useCase = DeliverQuizTaxonsObservationsEnrichmentUseCase(outbox) { sourceId, _, _ -> Either.Right(sourceId) }

            runBlocking { useCase.deliverNext() }

            assertThat(outbox.acknowledged).isTrue()
            assertThat(capture.records).isEqualTo(emptyList())
        }
    }

    @Test
    fun `a request is delivered with its own source id and trigger`() {
        val edit = lease.copy(id = 2, sourceId = "quiz-1:edit-1", triggerType = QUIZ_EDITED_TRIGGER, taxonIds = listOf("T3"))
        listOf(lease, edit).forEach { request ->
            val outbox = Outbox(request, failures = 0)
            var sent: Triple<String, String, List<String>>? = null
            val useCase = DeliverQuizTaxonsObservationsEnrichmentUseCase(outbox) { sourceId, trigger, taxonIds ->
                sent = Triple(sourceId, trigger, taxonIds)
                Either.Right(sourceId)
            }

            runBlocking { useCase.deliverNext() }

            assertThat(sent).isEqualTo(Triple(request.sourceId, request.triggerType, request.taxonIds))
            assertThat(outbox.acknowledged).isTrue()
        }
    }

    @Test
    fun `a request deleted with its quiz during the delivery ends the delivery without a failure`() {
        LogCapture(DeliverQuizTaxonsObservationsEnrichmentUseCase::class.java.name).use { capture ->
            val outbox = Outbox(lease, failures = 0, stillOwned = false)
            val useCase = DeliverQuizTaxonsObservationsEnrichmentUseCase(outbox) { sourceId, _, _ -> Either.Right(sourceId) }

            assertThat(runBlocking { useCase.deliverNext() }).isTrue()

            assertThat(outbox.retried).isEqualTo(false)
            assertThat(capture.records).isEqualTo(emptyList())
        }
    }
}
