package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentLease
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentOutboxPort
import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.fields
import org.plantaludum.common.application.error.ApplicationError

class DeliverQuizTaxonsObservationsEnrichmentUseCaseTest {

    private class Outbox(private var lease: QuizTaxonsObservationsEnrichmentLease?, val failures: Int) :
        QuizTaxonsObservationsEnrichmentOutboxPort {
        var acknowledged = false
        override suspend fun claim() = lease.also { lease = null }
        override suspend fun renew(lease: QuizTaxonsObservationsEnrichmentLease) = true
        override suspend fun acknowledge(lease: QuizTaxonsObservationsEnrichmentLease): Boolean { acknowledged = true; return true }
        override suspend fun retry(lease: QuizTaxonsObservationsEnrichmentLease): Int = failures
        override suspend fun release(lease: QuizTaxonsObservationsEnrichmentLease) = Unit
    }

    private val lease = QuizTaxonsObservationsEnrichmentLease("quiz-1", listOf("T1", "T2"), UUID.randomUUID())

    @Test
    fun `a delivery that keeps failing is logged with the quiz and the number of failures as fields`() {
        LogCapture(DeliverQuizTaxonsObservationsEnrichmentUseCase::class.java.name).use { capture ->
            val outbox = Outbox(lease, failures = 5)
            val useCase = DeliverQuizTaxonsObservationsEnrichmentUseCase(outbox) { _, _ -> Either.Left(ApplicationError.Unexpected(message = "down")) }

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
            val useCase = DeliverQuizTaxonsObservationsEnrichmentUseCase(outbox) { quizId, _ -> Either.Right(quizId) }

            runBlocking { useCase.deliverNext() }

            assertThat(outbox.acknowledged).isTrue()
            assertThat(capture.records).isEqualTo(emptyList())
        }
    }
}
