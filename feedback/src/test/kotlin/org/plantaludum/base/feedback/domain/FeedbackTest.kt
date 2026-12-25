package org.plantaludum.base.feedback.domain

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import org.junit.jupiter.api.Test
import org.plantaludum.common.types.toErrStrings

class FeedbackTest {

    private fun errors(result: Either<*, *>): List<String> =
        @Suppress("UNCHECKED_CAST")
        ((result as Either.Left).value as arrow.core.NonEmptyList<org.plantaludum.common.types.ValidationError>).toErrStrings()

    @Test
    fun `a valid feedback keeps its fields, trimmed`() {
        val feedback = (validFeedback(message = "  A message of enough length.\n\n", appVersion = " 1.3.0 ", contactAllowed = true) as Either.Right).value

        assertThat(feedback.contactAllowed).isEqualTo(true)
        assertThat(feedback.content.type).isEqualTo(FeedbackType.BUG)
        assertThat(feedback.content.message.value).isEqualTo("A message of enough length.")
        assertThat(feedback.content.appVersion.value).isEqualTo("1.3.0")
        assertThat(feedback.content.platform).isEqualTo(Platform.IOS)
        assertThat(feedback.content.environment).isEqualTo(Environment.PROD)
    }

    @Test
    fun `a message of 10 and of 2000 characters is accepted, of 9 and of 2001 is refused`() {
        assertThat(validFeedback(message = "a".repeat(10))).isInstanceOf(Either.Right::class)
        assertThat(validFeedback(message = "a".repeat(2000))).isInstanceOf(Either.Right::class)
        assertThat(errors(validFeedback(message = "a".repeat(9)))).hasSize(1)
        assertThat(errors(validFeedback(message = "a".repeat(2001)))).hasSize(1)
    }

    @Test
    fun `8 characters followed by spaces are too short, and spaces alone are not a message`() {
        assertThat(validFeedback(message = "abcdefgh" + " ".repeat(10))).isInstanceOf(Either.Left::class)
        assertThat(validFeedback(message = " ".repeat(12))).isInstanceOf(Either.Left::class)
    }

    @Test
    fun `an unknown type, platform or environment is refused`() {
        assertThat(errors(validFeedback(type = "praise")).single()).contains("`type`")
        assertThat(errors(validFeedback(platform = "windows")).single()).contains("`platform`")
        assertThat(errors(validFeedback(environment = "staging")).single()).contains("`environment`")
        assertThat(validFeedback(type = "BUG")).isInstanceOf(Either.Left::class)
    }

    @Test
    fun `a device text is 1 to 100 characters once trimmed`() {
        assertThat(validFeedback(deviceModel = "m".repeat(100))).isInstanceOf(Either.Right::class)
        assertThat(errors(validFeedback(deviceModel = "m".repeat(101))).single()).contains("`deviceModel`")
        assertThat(errors(validFeedback(osVersion = "   ")).single()).contains("`osVersion`")
        assertThat(errors(validFeedback(language = null)).single()).contains("`language`")
    }

    @Test
    fun `invalid fields are reported together, by name, without their value`() {
        val reported = errors(validFeedback(type = "praise-secret", message = "secret", contactAllowed = null))

        assertThat(reported).hasSize(3)
        assertThat(reported.map { it.substringBefore(' ') }).containsExactly("`type`", "`message`", "`contactAllowed`")
        reported.forEach { assertThat(it).doesNotContain("secret") }
    }

    @Test
    fun `every missing field is reported`() {
        val reported = errors(Feedback.of(null, null, null, null, null, null, null, null, null))

        assertThat(reported).hasSize(9)
    }
}
