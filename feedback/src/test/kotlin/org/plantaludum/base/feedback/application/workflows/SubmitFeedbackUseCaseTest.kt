package org.plantaludum.base.feedback.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.feedback.application.port.`in`.SubmitFeedbackCommand
import org.plantaludum.base.feedback.domain.FeedbackType
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.workflow.ServerError
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class SubmitFeedbackUseCaseTest {

    private val now = Instant.parse("2026-12-24T10:00:00Z")
    private val store = FakeFeedbackStore()
    private val submit = SubmitFeedbackUseCase(store, Clock.fixed(now, ZoneOffset.UTC), newId = { "generated-id" })

    private fun command(
        contactAllowed: Boolean? = false,
        callerEmail: String? = null,
        type: String? = "idea",
        message: String? = "  Add a dark theme, please.  ",
    ) = SubmitFeedbackCommand(
        type = type, message = message, contactAllowed = contactAllowed, appVersion = "1.3.0", platform = "android",
        osVersion = "16", deviceModel = "Google Pixel 9", language = "fr", environment = "dev", callerEmail = callerEmail,
    )

    @Test
    fun `a valid feedback is stored as pending with a generated id and the time of the clock`() = runBlocking {
        assertThat(submit.execute(command())).isEqualTo(Either.Right(Unit))

        val stored = store.pending.single()
        assertThat(stored.id).isEqualTo("generated-id")
        assertThat(stored.createdAt).isEqualTo(now)
        assertThat(stored.content.type).isEqualTo(FeedbackType.IDEA)
        assertThat(stored.content.message.value).isEqualTo("Add a dark theme, please.")
        assertThat(stored.contactEmail).isNull()
    }

    @Test
    fun `contact allowed keeps the email of the caller`() = runBlocking {
        submit.execute(command(contactAllowed = true, callerEmail = "ada@example.org"))

        assertThat(store.pending.single().contactEmail).isEqualTo("ada@example.org")
    }

    @Test
    fun `contact refused keeps no email`() = runBlocking {
        submit.execute(command(contactAllowed = false, callerEmail = "ada@example.org"))

        assertThat(store.pending.single().contactEmail).isNull()
    }

    @Test
    fun `a true answer without an email, or with a blank one, is stored without identity`() = runBlocking {
        assertThat(submit.execute(command(contactAllowed = true, callerEmail = null))).isEqualTo(Either.Right(Unit))
        assertThat(submit.execute(command(contactAllowed = true, callerEmail = " "))).isEqualTo(Either.Right(Unit))

        assertThat(store.pending.map { it.contactEmail }).isEqualTo(listOf(null, null))
    }

    @Test
    fun `an invalid feedback is a validation error that names the fields, and stores nothing`() = runBlocking {
        val error = (submit.execute(command(type = "praise", message = "secret")) as Either.Left).value

        assertThat(error).isInstanceOf(ApplicationError.Validation::class)
        assertThat(error.message).contains("`type`")
        assertThat(error.message).contains("`message`")
        assertThat(error.message).doesNotContain("secret")
        assertThat(error.message).doesNotContain("praise")
        assertThat(store.pending).isEmpty()
    }

    @Test
    fun `a storage failure is an unexpected error that names the error class only`() = runBlocking {
        store.failWith = ServerError("value too long: ada@example.org")

        val error = (submit.execute(command(contactAllowed = true, callerEmail = "ada@example.org")) as Either.Left).value

        assertThat(error).isInstanceOf(ApplicationError.Unexpected::class)
        assertThat(error.message).doesNotContain("ada@example.org")
    }

    @Test
    fun `the text of a command holds neither the message nor the email`() {
        val text = command(contactAllowed = true, callerEmail = "ada@example.org").toString()

        assertThat(text).doesNotContain("ada@example.org")
        assertThat(text).doesNotContain("dark theme")
    }
}
