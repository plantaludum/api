package org.plantaludum.base.quiz.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import java.time.LocalDateTime

class QuizReadabilityTest {

    private val caller = "caller-0001"
    private val friend = "friend-0001"
    private val stranger = "stranger-0001"
    private val friends = setOf(friend)

    private fun species() = either<ValidationErrors, List<QuizSpecies>> {
        listOf(1L, 2L, 3L, 4L).map { QuizSpecies.of("$it", emptyList()) }
    }.getOrNull()!!

    private fun registered(visibility: QuizVisibility, author: String): Quiz =
        either<ValidationErrors, Quiz> {
            val now = LocalDateTime.now()
            UserRegisteredQuiz.of(
                QuizId.generate(), "Flore".toNonEmptyString(), visibility, UserId.of(author), species(), now, now,
            )
        }.getOrNull()!!

    private fun editorial(): Quiz = either<ValidationErrors, Quiz> {
        val now = LocalDateTime.now()
        EditorialQuiz.of(QuizId.generate(), "Officiel".toNonEmptyString(), UserId.of("editor-0001"), species(), now, now)
    }.getOrNull()!!

    private fun systemGenerated(recipient: String): Quiz = either<ValidationErrors, Quiz> {
        val now = LocalDateTime.now()
        SystemGeneratedQuiz.of(QuizId.generate(), "Perso".toNonEmptyString(), UserId.of(recipient), species(), now, now)
    }.getOrNull()!!

    @Test
    fun `an editorial quiz is readable by anyone, anonymous included`() {
        assertThat(editorial().isReadableBy(null, emptySet())).isTrue()
        assertThat(editorial().isReadableBy(stranger, emptySet())).isTrue()
    }

    @Test
    fun `an anonymous caller reads global quizzes only`() {
        assertThat(registered(QuizVisibility.GLOBAL, stranger).isReadableBy(null, emptySet())).isTrue()
        listOf(QuizVisibility.FRIEND, QuizVisibility.UNLISTED, QuizVisibility.PRIVATE).forEach { visibility ->
            assertThat(registered(visibility, stranger).isReadableBy(null, emptySet())).isFalse()
        }
        assertThat(systemGenerated(stranger).isReadableBy(null, emptySet())).isFalse()
    }

    @Test
    fun `the author reads every visibility of their own quizzes`() {
        QuizVisibility.entries.forEach { visibility ->
            assertThat(registered(visibility, caller).isReadableBy(caller, emptySet())).isTrue()
        }
    }

    @Test
    fun `unlisted and private quizzes of a stranger are not readable`() {
        assertThat(registered(QuizVisibility.UNLISTED, stranger).isReadableBy(caller, friends)).isFalse()
        assertThat(registered(QuizVisibility.PRIVATE, stranger).isReadableBy(caller, friends)).isFalse()
    }

    @Test
    fun `a friend quiz is readable by an accepted friend only`() {
        assertThat(registered(QuizVisibility.FRIEND, friend).isReadableBy(caller, friends)).isTrue()
        assertThat(registered(QuizVisibility.FRIEND, stranger).isReadableBy(caller, friends)).isFalse()
    }

    @Test
    fun `private and unlisted quizzes of a friend are not readable`() {
        assertThat(registered(QuizVisibility.PRIVATE, friend).isReadableBy(caller, friends)).isFalse()
        assertThat(registered(QuizVisibility.UNLISTED, friend).isReadableBy(caller, friends)).isFalse()
    }

    @Test
    fun `a system generated quiz is readable by its recipient only`() {
        assertThat(systemGenerated(caller).isReadableBy(caller, emptySet())).isTrue()
        assertThat(systemGenerated(stranger).isReadableBy(caller, friends)).isFalse()
    }

    @Test
    fun `reading a system generated quiz does not make it likeable`() {
        assertThat(systemGenerated(caller).isVisibleTo(caller, emptySet())).isFalse()
    }

    @Test
    fun `only the author of a user-registered quiz owns it, whatever its visibility`() {
        QuizVisibility.entries.forEach { visibility ->
            assertThat(registered(visibility, caller).isOwnedBy(caller)).isTrue()
            assertThat(registered(visibility, stranger).isOwnedBy(caller)).isFalse()
        }
    }

    @Test
    fun `an official quiz and a system generated quiz have no owner`() {
        assertThat(editorial().isOwnedBy("editor-0001")).isFalse()
        assertThat(systemGenerated(caller).isOwnedBy(caller)).isFalse()
    }
}
