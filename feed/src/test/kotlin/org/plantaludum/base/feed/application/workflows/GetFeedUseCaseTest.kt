package org.plantaludum.base.feed.application.workflows

import arrow.core.Either
import arrow.core.right
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.feed.application.port.`in`.FeedItemType
import org.plantaludum.base.feed.application.port.`in`.GetFeedQuery
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.application.port.`in`.QuizzesSearchedEvent
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.common.types.LanguagePreference
import java.time.LocalDateTime

private class RecordingQuizApi(private val result: PagedResult<QuizDtoOut>) : QuizApi {
  var lastQuery: SearchQuizzesQuery? = null
  override suspend fun getQuizWithId(query: GetQuizWithIdQuery) = TODO()
  override suspend fun createQuiz(command: CreateQuizCommand) = TODO()
  override suspend fun updateQuiz(command: org.plantaludum.base.quiz.application.port.`in`.UpdateQuizCommand) = TODO()
  override suspend fun deleteQuiz(command: org.plantaludum.base.quiz.application.port.`in`.DeleteQuizCommand) = TODO()
  override suspend fun getQuizDetail(query: org.plantaludum.base.quiz.application.port.`in`.GetQuizDetailQuery) = TODO()
  override suspend fun getQuizGamePhotos(query: org.plantaludum.base.quiz.application.port.`in`.GetQuizGamePhotosQuery) = TODO()
  override suspend fun searchQuizzes(query: SearchQuizzesQuery): Either<ApplicationError, QuizzesSearchedEvent> {
    lastQuery = query
    return QuizzesSearchedEvent(result).right()
  }
}

private fun quizDto(id: String) = QuizDtoOut(
  id = id, name = "quiz-$id", type = QuizType.USER_REGISTERED, visibility = "GLOBAL",
  author = "author", assignedTo = null, species = emptyList(),
  createdAt = LocalDateTime.now(), updatedAt = LocalDateTime.now(),
)

class GetFeedUseCaseTest {

  @Test
  fun `wraps latest quizzes as feed items preserving order and paging`() = runBlocking {
    val quizzes = PagedResult(listOf(quizDto("a"), quizDto("b")), page = 0, size = 20, totalElements = 2)
    val quizApi = RecordingQuizApi(quizzes)

    val event = GetFeedUseCase(quizApi).execute(
      GetFeedQuery(callerId = "u1", page = PageQuery(page = 0, size = 20)),
    ).getOrNull()!!

    // items are wrapped as QUIZ feed items, in the same order, carrying the same quizzes
    assertThat(event.result.items.map { it.type }).containsExactly(FeedItemType.QUIZ, FeedItemType.QUIZ)
    assertThat(event.result.items.map { it.quiz?.id }).containsExactly("a", "b")
    assertThat(event.result.totalElements).isEqualTo(2)

    // v1 always asks quiz search for newest-first, forwarding the caller and page
    assertThat(quizApi.lastQuery?.sort).isEqualTo(QuizSortField.CREATED_AT)
    assertThat(quizApi.lastQuery?.direction).isEqualTo(SortDirection.DESC)
    assertThat(quizApi.lastQuery?.callerId).isEqualTo("u1")
    assertThat(quizApi.lastQuery?.page).isEqualTo(PageQuery(page = 0, size = 20))
  }

  @Test
  fun `forwards anonymous caller as null`() = runBlocking {
    val quizApi = RecordingQuizApi(PagedResult(emptyList(), 0, 20, 0))

    GetFeedUseCase(quizApi).execute(GetFeedQuery(callerId = null))

    assertThat(quizApi.lastQuery?.callerId).isNull()
  }

  @Test
  fun `propagates the taxon decoration flags`() = runBlocking {
    val quizApi = RecordingQuizApi(PagedResult(emptyList(), 0, 20, 0))

    GetFeedUseCase(quizApi).execute(
      GetFeedQuery(callerId = "u1", includeTaxon = true, includeTaxonPreview = true),
    )

    assertThat(quizApi.lastQuery?.includeTaxon).isEqualTo(true)
    assertThat(quizApi.lastQuery?.includeTaxonPreview).isEqualTo(true)
  }

  @Test
  fun `relays includeAuthor to quiz search and defaults to false`() = runBlocking {
    val quizApi = RecordingQuizApi(PagedResult(listOf(quizDto("a").copy(authorName = "instelce")), 0, 20, 1))

    GetFeedUseCase(quizApi).execute(GetFeedQuery(callerId = null))
    assertThat(quizApi.lastQuery?.includeAuthor).isEqualTo(false)

    val event = GetFeedUseCase(quizApi).execute(GetFeedQuery(callerId = null, includeAuthor = true)).getOrNull()!!
    assertThat(quizApi.lastQuery?.includeAuthor).isEqualTo(true)
    // The embedded QuizDtoOut is carried as is, authorName included.
    assertThat(event.result.items.single().quiz?.authorName).isEqualTo("instelce")
  }

  @Test
  fun `ranks the quizzes by the languages the request asks for`() = runBlocking {
    val quizApi = RecordingQuizApi(PagedResult(emptyList(), 0, 20, 0))

    GetFeedUseCase(quizApi).execute(GetFeedQuery(callerId = null, language = LanguagePreference.of("fra", "deu")))
    assertThat(quizApi.lastQuery?.languageRanking).isEqualTo(listOf("fra", "deu"))
    assertThat(quizApi.lastQuery?.language).isEqualTo(LanguagePreference.of("fra", "deu"))

    GetFeedUseCase(quizApi).execute(GetFeedQuery(callerId = null, language = LanguagePreference.of("eng", "fra")))
    assertThat(quizApi.lastQuery?.languageRanking).isEqualTo(listOf("eng", "fra"))
  }

  @Test
  fun `a request that asks for no language still ranks the quizzes, with English first`() = runBlocking {
    val quizApi = RecordingQuizApi(PagedResult(emptyList(), 0, 20, 0))

    GetFeedUseCase(quizApi).execute(GetFeedQuery(callerId = null))

    // An empty list, not null: null would leave the feed newest first whatever the language.
    assertThat(quizApi.lastQuery?.languageRanking).isEqualTo(emptyList())
  }

  @Test
  fun `carries the language of each quiz`() = runBlocking {
    val quizApi = RecordingQuizApi(PagedResult(listOf(quizDto("a").copy(language = "fra"), quizDto("b")), 0, 20, 2))

    val event = GetFeedUseCase(quizApi).execute(GetFeedQuery(callerId = null)).getOrNull()!!

    assertThat(event.result.items.map { it.quiz?.language }).containsExactly("fra", null)
  }
}
