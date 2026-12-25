package org.plantaludum.base.feedback.application.workflows

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import ch.qos.logback.classic.Level
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.feedback.application.port.out.IssueCreation
import org.plantaludum.base.feedback.domain.pendingFeedback
import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class ForwardFeedbackUseCaseTest {

    private val now = Instant.parse("2026-12-24T10:00:00Z")
    private val store = FakeFeedbackStore()
    private val capture = LogCapture(ForwardFeedbackUseCase::class.java.name)

    private fun useCase(tracker: FakeIssueTracker) = ForwardFeedbackUseCase(store, tracker, Clock.fixed(now, ZoneOffset.UTC))

    @AfterEach
    fun close() = capture.close()

    @Test
    fun `nothing due returns false and calls nothing`() = runBlocking {
        val tracker = FakeIssueTracker()

        assertThat(useCase(tracker).forwardNext()).isFalse()
        assertThat(tracker.issues).isEmpty()
    }

    @Test
    fun `a success records the issue identifier and the time`() = runBlocking {
        store.pending += pendingFeedback(id = "f-1", type = "bug")
        val tracker = FakeIssueTracker(IssueCreation.Created("PLANT-120"))

        assertThat(useCase(tracker).forwardNext()).isTrue()

        assertThat(store.forwarded).isEqualTo(mapOf("f-1" to ("PLANT-120" to now)))
        assertThat(tracker.issues.single().title).isEqualTo("Bug: The search field loses its text.")
        assertThat(store.pending).isEmpty()
    }

    @Test
    fun `a failure that can pass schedules a retry with the asked delay, and the next pass forwards it`() = runBlocking {
        store.pending += pendingFeedback(id = "f-1")
        val tracker = FakeIssueTracker(IssueCreation.Failed("RATELIMITED", Duration.ofMinutes(10)))
        val forward = useCase(tracker)

        assertThat(forward.forwardNext()).isTrue()
        assertThat(store.retries).containsExactly("f-1" to Duration.ofMinutes(10))
        assertThat(store.forwarded).isEmpty()

        assertThat(forward.forwardNext()).isTrue()
        assertThat(store.forwarded.keys.toList()).containsExactly("f-1")
    }

    @Test
    fun `a refusal sets the feedback aside with an error record, and the next one is still forwarded`() = runBlocking {
        store.pending += pendingFeedback(id = "f-1", message = "A refused message.", contactEmail = "ada@example.org")
        store.pending += pendingFeedback(id = "f-2")
        val forward = useCase(FakeIssueTracker(IssueCreation.Refused("INPUT_ERROR")))

        assertThat(forward.forwardNext()).isTrue()
        assertThat(forward.forwardNext()).isTrue()

        assertThat(store.rejected.map { it.id }).containsExactly("f-1")
        assertThat(store.rejected.single().content.message.value).isEqualTo("A refused message.")
        assertThat(store.forwarded.keys.toList()).containsExactly("f-2")
        val record = capture.records.single { it.level == Level.ERROR }
        assertThat(record.fields).isEqualTo(mapOf(LogFields.FEEDBACK_ID to "f-1", LogFields.ERROR_TYPE to "INPUT_ERROR"))
        assertThat(record.formattedMessage).doesNotContain("refused message")
    }

    @Test
    fun `a warning is logged once, at the fifth failure, without the message or the email`() = runBlocking {
        store.pending += pendingFeedback(id = "f-1", message = "A private message.", contactEmail = "ada@example.org")
        val forward = useCase(FakeIssueTracker(*Array(7) { IssueCreation.Failed("http_503") }))

        repeat(7) { forward.forwardNext() }

        val warnings = capture.records.filter { it.level == Level.WARN }
        assertThat(warnings).hasSize(1)
        assertThat(warnings.single().fields[LogFields.FEEDBACK_ID]).isEqualTo("f-1")
        assertThat(warnings.single().fields["failures"]).isEqualTo(5)
        capture.records.forEach { record ->
            val text = record.formattedMessage + record.fields.values.joinToString()
            assertThat(text).doesNotContain("private message")
            assertThat(text).doesNotContain("ada@example.org")
        }
    }
}
