package org.plantaludum.base.quiz.adapter.out.persistence

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.QuizCreatedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizSpeciesDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.domain.EditorialQuiz
import org.plantaludum.base.quiz.domain.SystemGeneratedQuiz
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.DriverManager
import java.time.LocalDateTime
import java.util.UUID

@Testcontainers
@SpringBootTest(classes = [TestPersistenceConfig::class])
class QuizLanguagePersistenceTest {

  companion object {
    @Container
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine")

    @DynamicPropertySource
    @JvmStatic
    fun registerProperties(registry: DynamicPropertyRegistry) {
      registry.add("spring.datasource.url", postgres::getJdbcUrl)
      registry.add("spring.datasource.username", postgres::getUsername)
      registry.add("spring.datasource.password", postgres::getPassword)
    }

    @JvmStatic
    @BeforeAll
    fun runMigrations() {
      DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
        val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
        Liquibase("db/changelog/quiz/db.changelog-quiz.yaml", ClassLoaderResourceAccessor(), database)
          .update(Contexts())
      }
    }
  }

  @Autowired
  private lateinit var quizPersistenceAdapter: QuizPersistenceAdapter

  @Autowired
  private lateinit var namedParameterJdbcTemplate: NamedParameterJdbcTemplate

  private val base: LocalDateTime = LocalDateTime.of(2026, 6, 1, 12, 0)

  @BeforeEach
  fun cleanQuizTable() {
    namedParameterJdbcTemplate.jdbcTemplate.execute("DELETE FROM quiz_taxons_observations_enrichment_outbox")
    namedParameterJdbcTemplate.jdbcTemplate.execute("DELETE FROM quiz")
  }

  private fun persist(
    name: String,
    language: String?,
    createdAt: LocalDateTime = base,
    visibility: String = "GLOBAL",
    author: String? = "author-1",
    id: String = UUID.randomUUID().toString(),
    type: QuizType = QuizType.USER_REGISTERED,
    assignedTo: String? = null,
  ): String {
    runBlocking {
      quizPersistenceAdapter.handle(
        QuizCreatedEvent(
          QuizDtoOut(
            id = id, name = name, type = type,
            visibility = visibility, author = author, assignedTo = assignedTo,
            species = (1..4).map { QuizSpeciesDtoOut(taxonId = "$it", observationIds = emptyList()) },
            createdAt = createdAt, updatedAt = createdAt, language = language,
          ),
        ),
      )
    }
    return id
  }

  /**
   * The search as the feed runs it: ranked by the [requested] codes, then newest first. The codes
   * are those a header is read into, because only a web adapter may read the header itself.
   */
  private fun feedCriteria(
    vararg requested: String,
    callerId: String? = null,
    friendIds: Set<String> = emptySet(),
    page: PageQuery = PageQuery(page = 0, size = 20),
  ) = searchCriteria(
    languageRanking = requested.toList(),
    callerId = callerId, friendIds = friendIds, page = page,
  )

  private fun searchCriteria(
    languageRanking: List<String>?,
    callerId: String? = null,
    friendIds: Set<String> = emptySet(),
    page: PageQuery = PageQuery(page = 0, size = 20),
    sort: QuizSortField? = QuizSortField.CREATED_AT,
  ) = QuizSearchCriteria(
    callerId = callerId, friendIds = friendIds, name = null, visibility = null, type = null,
    authorId = null, taxonId = null, createdAfter = null, createdBefore = null,
    sort = sort, direction = SortDirection.DESC, page = page,
    languageRanking = languageRanking,
  )

  private fun page(criteria: QuizSearchCriteria) =
    runBlocking { (quizPersistenceAdapter.search(criteria) as Either.Right).value }

  private fun names(criteria: QuizSearchCriteria) = page(criteria).items.map { it.name.value }

  private fun find(id: String) =
    runBlocking { requireNotNull((quizPersistenceAdapter.findById(id) as Either.Right).value) }

  // Storage of the language

  @Test
  fun `a quiz is read back with its language and a quiz without a language with none`() {
    val french = persist("Fleurs", language = "fra")
    val unknown = persist("Sans langue", language = null)

    assertThat(find(french).language?.value).isEqualTo("fra")
    assertThat(find(unknown).language).isNull()
  }

  @Test
  fun `every quiz type is read back with its language`() {
    val community = persist("Community", language = "deu")
    val editorial = persist("Official", language = "fra", type = QuizType.EDITORIAL, author = "editorial-author")
    val generated = persist(
      "Generated", language = "eng", type = QuizType.SYSTEM_GENERATED,
      visibility = "PRIVATE", author = null, assignedTo = "recipient-1",
    )

    val readCommunity = find(community)
    assertThat(readCommunity as Any).isInstanceOf(UserRegisteredQuiz::class)
    assertThat(readCommunity.language?.value).isEqualTo("deu")
    val readEditorial = find(editorial)
    assertThat(readEditorial as Any).isInstanceOf(EditorialQuiz::class)
    assertThat(readEditorial.language?.value).isEqualTo("fra")
    val readGenerated = find(generated)
    assertThat(readGenerated as Any).isInstanceOf(SystemGeneratedQuiz::class)
    assertThat(readGenerated.language?.value).isEqualTo("eng")
  }

  @Test
  fun `a search returns each quiz with its language on both search paths`() {
    persist("Fleurs", language = "fra", createdAt = base)
    persist("Sans langue", language = null, createdAt = base.minusDays(1))

    listOf(searchCriteria(languageRanking = null), feedCriteria("fra")).forEach { criteria ->
      assertThat(page(criteria).items.map { it.name.value to it.language?.value })
        .containsExactly("Fleurs" to "fra", "Sans langue" to null)
    }
  }

  @Test
  fun `a stored value that is not a language code is rejected when the quiz is read`() {
    val id = persist("Corrupted", language = "FR")

    val read = runBlocking { quizPersistenceAdapter.findById(id) }

    val error: Any = requireNotNull(read.leftOrNull())
    assertThat(error).isInstanceOf(WorkflowValidationError::class)
  }

  // Default order

  @Test
  fun `the newest quiz comes first inside a language rank`() {
    persist("Old French", language = "fra", createdAt = base.minusDays(2))
    persist("Recent French", language = "fra", createdAt = base)

    assertThat(names(feedCriteria("fra"))).containsExactly("Recent French", "Old French")
  }

  @Test
  fun `quizzes of the same rank and creation date are ordered by ascending id`() {
    persist("B", language = "fra", id = "00000000-0000-0000-0000-00000000000b")
    persist("A", language = "fra", id = "00000000-0000-0000-0000-00000000000a")
    persist("C", language = "fra", id = "00000000-0000-0000-0000-00000000000c")

    repeat(3) { assertThat(names(feedCriteria("fra"))).containsExactly("A", "B", "C") }
  }

  @Test
  fun `the language rank comes before the creation date`() {
    persist("Old French", language = "fra", createdAt = base.minusDays(30))
    persist("Recent Finnish", language = "fin", createdAt = base)

    assertThat(names(feedCriteria("fra"))).containsExactly("Old French", "Recent Finnish")
  }

  // Language ranks

  @Test
  fun `quizzes in any requested language share the first rank and are mixed by date`() {
    persist("French", language = "fra", createdAt = base.minusDays(1))
    persist("Recent German", language = "deu", createdAt = base)

    assertThat(names(feedCriteria("fra", "deu"))).containsExactly("Recent German", "French")
  }

  @Test
  fun `English quizzes come before the other languages`() {
    persist("French", language = "fra", createdAt = base.minusDays(2))
    persist("English", language = "eng", createdAt = base.minusDays(1))
    persist("Recent Finnish", language = "fin", createdAt = base)

    assertThat(names(feedCriteria("fra"))).containsExactly("French", "English", "Recent Finnish")
  }

  @Test
  fun `a quiz without a language is in the last rank`() {
    persist("English", language = "eng", createdAt = base.minusDays(1))
    persist("Recent without language", language = null, createdAt = base)

    assertThat(names(feedCriteria("fra"))).containsExactly("English", "Recent without language")
  }

  @Test
  fun `the last rank is ordered by date, not by language`() {
    persist("Finnish", language = "fin", createdAt = base.minusDays(2))
    persist("Without language", language = null, createdAt = base.minusDays(1))
    persist("Recent Italian", language = "ita", createdAt = base)

    assertThat(names(feedCriteria("fra"))).containsExactly("Recent Italian", "Without language", "Finnish")
  }

  @Test
  fun `the pages hold every listed quiz exactly once, whatever its language`() {
    val languages = listOf("fra", "eng", "fin", null, "deu")
    val expected = (0 until 23).map { index ->
      persist("quiz $index", language = languages[index % languages.size], createdAt = base.minusHours(index.toLong()))
      "quiz $index"
    }

    val pages = (0..4).map { index -> page(feedCriteria("fra", page = PageQuery(page = index, size = 5))) }

    assertThat(pages.map { it.totalElements }.distinct()).containsExactly(23L)
    assertThat(pages.map { it.items.size }).containsExactly(5, 5, 5, 5, 3)
    val served = pages.flatMap { served -> served.items.map { it.name.value } }
    assertThat(served).containsExactlyInAnyOrder(*expected.toTypedArray())
    // The pages put end to end are the order of one page that holds everything.
    assertThat(served).isEqualTo(names(feedCriteria("fra", page = PageQuery(page = 0, size = 100))))
    val ranks = pages.flatMap { served -> served.items.map { it.language?.value } }
      .map { if (it == "fra") 0 else if (it == "eng") 1 else 2 }
    assertThat(ranks).isEqualTo(ranks.sorted())
  }

  // Languages asked for

  @Test
  fun `English is in the first rank when the header names it`() {
    persist("French", language = "fra", createdAt = base.minusDays(1))
    persist("Recent English", language = "eng", createdAt = base)

    assertThat(names(feedCriteria("eng", "fra"))).containsExactly("Recent English", "French")
  }

  @Test
  fun `without a requested language English quizzes come first, then every other quiz, each newest first`() {
    persist("Recent French", language = "fra", createdAt = base)
    persist("Old English", language = "eng", createdAt = base.minusDays(3))
    persist("English", language = "eng", createdAt = base.minusDays(2))
    persist("Without language", language = null, createdAt = base.minusDays(1))

    assertThat(names(feedCriteria()))
      .containsExactly("English", "Old English", "Recent French", "Without language")
  }

  @Test
  fun `a quiz in an equivalent code is in the first rank`() {
    persist("Norwegian", language = "nor", createdAt = base.minusDays(1))
    persist("Recent Finnish", language = "fin", createdAt = base)

    // `nb` is read into `nob` and its equivalent `nor`.
    assertThat(names(feedCriteria("nob", "nor"))).containsExactly("Norwegian", "Recent Finnish")
  }

  // Visibility

  @Test
  fun `the ranked search keeps the visibility rule`() {
    val caller = "caller-1"
    val friend = "friend-1"
    persist("Public French", language = "fra", createdAt = base.minusDays(5))
    persist("Own private", language = "fin", visibility = "PRIVATE", author = caller, createdAt = base.minusDays(4))
    persist("Friend visible", language = "fra", visibility = "FRIEND", author = friend, createdAt = base.minusDays(3))
    persist("Friend private", language = "fra", visibility = "PRIVATE", author = friend, createdAt = base.minusDays(2))
    persist("Stranger friend", language = "fra", visibility = "FRIEND", author = "stranger", createdAt = base.minusDays(1))
    persist("Unlisted", language = "fra", visibility = "UNLISTED", author = "stranger", createdAt = base)

    val anonymous = page(feedCriteria("fra"))
    assertThat(anonymous.items.map { it.name.value }).containsExactly("Public French")
    assertThat(anonymous.totalElements).isEqualTo(1L)

    val author = page(feedCriteria("fra", callerId = caller))
    assertThat(author.items.map { it.name.value }).containsExactly("Public French", "Own private")
    assertThat(author.totalElements).isEqualTo(2L)

    val withFriend = page(feedCriteria("fra", callerId = caller, friendIds = setOf(friend)))
    assertThat(withFriend.items.map { it.name.value }).containsExactly("Friend visible", "Public French", "Own private")
    assertThat(withFriend.totalElements).isEqualTo(3L)
  }

  // Search without the ranking

  @Test
  fun `a search without the ranking input ignores the language`() {
    persist("Old French", language = "fra", createdAt = base.minusDays(30))
    persist("Recent Finnish", language = "fin", createdAt = base)

    listOf(null, QuizSortField.CREATED_AT).forEach { sort ->
      assertThat(names(searchCriteria(languageRanking = null, sort = sort)))
        .containsExactly("Recent Finnish", "Old French")
    }
  }

  @Test
  fun `a ranked search without a sort orders each rank newest first`() {
    persist("Old French", language = "fra", createdAt = base.minusDays(30))
    persist("French", language = "fra", createdAt = base.minusDays(1))
    persist("Recent Finnish", language = "fin", createdAt = base)

    assertThat(names(searchCriteria(languageRanking = listOf("fra"), sort = null)))
      .containsExactly("French", "Old French", "Recent Finnish")
  }
}
