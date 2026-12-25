package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.seeder.DemoIdentities
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

class DemoQuizzesSeederTest : SeederTestSupport() {

    @Autowired lateinit var runner: SeederRunner
    @Autowired lateinit var jdbcTemplate: JdbcTemplate
    @Autowired lateinit var history: SeederHistoryRepository

    private fun quizCount(): Int = jdbcTemplate.queryForObject("select count(*) from quiz", Int::class.java)!!

    @BeforeEach
    fun clean() {
        runner.down(SeederType.DEV, only = "quiz:demo-quizzes")
        history.deleteAll()
    }

    @Test
    fun `up seeds quizzes, down removes them, replay restores them`() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(30)

        runner.down(SeederType.DEV, only = "quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(0)

        runner.replay("quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(30)
    }

    @Test
    fun `up seeds 30 GLOBAL quizzes with distinct dates and 4 to 10 species`() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")

        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from quiz where visibility = 'GLOBAL' and type = 'USER_REGISTERED'",
                Int::class.java,
            )!!,
        ).isEqualTo(30)

        assertThat(
            jdbcTemplate.queryForObject("select count(distinct created_at) from quiz", Int::class.java)!!,
        ).isEqualTo(30)

        val minSpecies = jdbcTemplate.queryForObject(
            "select min(species_per_quiz) from (select quiz_id, count(*) as species_per_quiz " +
                "from quiz_species group by quiz_id) per_quiz",
            Int::class.java,
        )!!
        val maxSpecies = jdbcTemplate.queryForObject(
            "select max(species_per_quiz) from (select quiz_id, count(*) as species_per_quiz " +
                "from quiz_species group by quiz_id) per_quiz",
            Int::class.java,
        )!!
        assertThat(minSpecies).isEqualTo(4)
        assertThat(maxSpecies).isEqualTo(10)
    }

    private fun languagesByDate(): List<String?> =
        jdbcTemplate.queryForList("select language from quiz order by created_at desc, id", String::class.java)

    @Test
    fun `the quizzes are spread over French, English, German and no language`() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")

        val perLanguage = languagesByDate().groupingBy { it }.eachCount()

        assertThat(perLanguage.keys).isEqualTo(setOf("fra", "eng", "deu", null))
        listOf("fra", "eng", "deu").forEach { language ->
            assertThat(perLanguage.getValue(language), name = language).isGreaterThanOrEqualTo(5)
        }
        assertThat(perLanguage.getValue(null), name = "no language").isGreaterThanOrEqualTo(2)
    }

    @Test
    fun `the languages alternate along the creation dates`() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")

        val languages = languagesByDate()

        // No two quizzes that follow each other by date share a language.
        assertThat(languages.zipWithNext().count { (newer, older) -> newer == older }).isEqualTo(0)
        // The first page of a search without parameter (20 quizzes, newest first) mixes them all.
        assertThat(languages.take(20).toSet()).isEqualTo(setOf("fra", "eng", "deu", null))
    }

    @Test
    fun `each quiz has a name written in its language`() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")

        val prefixes = mapOf("fra" to "Flore choisie par ", "eng" to "Plants picked by ", "deu" to "Pflanzen, ausgewählt von ")
        val misnamed = jdbcTemplate.queryForList("select name, language from quiz").filter { row ->
            val name = row["name"] as String
            val prefix = prefixes[row["language"]] ?: "Quiz "
            !name.startsWith(prefix) || name.length <= prefix.length
        }

        assertThat(misnamed).isEqualTo(emptyList())
    }

    @Test
    fun `a replay keeps the ids and the language of each quiz`() {
        val expectedIds = (1..30).map { UUID.nameUUIDFromBytes("quiz:demo-quizzes:$it".toByteArray()).toString() }.toSet()
        fun languageById() = jdbcTemplate.queryForList("select id, language from quiz")
            .associate { it["id"] as String to it["language"] as String? }

        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")
        val first = languageById()
        runner.replay("quiz:demo-quizzes")

        assertThat(first.keys).isEqualTo(expectedIds)
        assertThat(languageById()).isEqualTo(first)
    }

    @Test
    fun `quizzes are authored by the demo pool, 3 to 4 quizzes each`() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")

        val perAuthor = jdbcTemplate.queryForList(
            "select author, count(*) as n from quiz group by author",
        ).associate { it["author"] as String to (it["n"] as Number).toInt() }

        assertThat(perAuthor.keys).isEqualTo(DemoIdentities.authors.keys)
        assertThat(perAuthor.values.all { it in 3..4 }).isEqualTo(true)
    }

    @Test
    fun `after a full dev seed every demo quiz author has a mirror row with its username`() {
        runner.up(SeederType.DEV, only = "user:demo-user-profiles")
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")
        try {
            val orphans = jdbcTemplate.queryForObject(
                "select count(*) from quiz q where q.type = 'USER_REGISTERED' " +
                    "and not exists (select 1 from user_profile p where p.id = q.author)",
                Int::class.java,
            )!!
            assertThat(orphans).isEqualTo(0)
            val searchable = jdbcTemplate.queryForObject(
                "select count(*) from user_profile where username_search @@ to_tsquery('simple', 'jane:* & doe:*')",
                Int::class.java,
            )!!
            assertThat(searchable).isEqualTo(1)
        } finally {
            runner.down(SeederType.DEV, only = "user:demo-user-profiles")
        }
    }
}
