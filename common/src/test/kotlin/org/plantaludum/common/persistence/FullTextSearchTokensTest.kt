package org.plantaludum.common.persistence

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager

/**
 * [FullTextSearch.tokensSql] against PostgreSQL: its tokens must be the lexemes that the stored
 * search vectors hold for the same text, or a word search would miss rows.
 */
class FullTextSearchTokensTest {

    companion object {
        private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine")
        private lateinit var connection: Connection

        @JvmStatic
        @BeforeAll
        fun start() {
            postgres.start()
            connection = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)
            connection.createStatement().use {
                it.execute("CREATE EXTENSION unaccent")
                it.execute(
                    "CREATE FUNCTION plantaludum_unaccent(value text) RETURNS text LANGUAGE sql IMMUTABLE STRICT " +
                        "AS $$ SELECT public.unaccent('public.unaccent'::regdictionary, value) $$",
                )
            }
        }

        @JvmStatic
        @AfterAll
        fun stop() {
            connection.close()
            postgres.stop()
        }
    }

    private fun strings(sql: String, term: String): List<String> = connection.prepareStatement(sql).use { statement ->
        statement.setString(1, term)
        statement.executeQuery().use { rows ->
            check(rows.next())
            (rows.getArray(1).array as Array<*>).map { it as String }
        }
    }

    private fun tokens(term: String) = strings(FullTextSearch.tokensSql().replace(":term", "?"), term)

    // The expression of the generated search_vector columns.
    private fun lexemes(name: String) = strings(
        "SELECT tsvector_to_array(to_tsvector('${FullTextSearch.CONFIG}', " +
            "regexp_replace(plantaludum_unaccent(lower(?)), '${FullTextSearch.VECTOR_TOKEN_SEPARATOR}', ' ', 'g')))",
        name,
    )

    @Test
    fun `tokens are folded, split on punctuation and kept in the order of the term`() {
        assertThat(tokens("Fleur des Prés")).containsExactly("fleur", "des", "pres")
        assertThat(tokens("o'neil jack-in")).containsExactly("o", "neil", "jack", "in")
        assertThat(tokens("Straße łąka")).containsExactly("strasse", "laka")
        assertThat(tokens("虞美人 Мак-самосейка")).containsExactly("虞美人", "мак", "самосейка")
    }

    @Test
    fun `tokens are the lexemes stored for the same text`() {
        listOf("Pâquerette", "Straße", "łąka", "l'herbe à Robert", "Jack-in-the-pulpit", "虞美人", "Кот-кот", "Ärger 2").forEach {
            assertThat(tokens(it).toSortedSet(), name = it).isEqualTo(lexemes(it).toSortedSet())
        }
    }

    @Test
    fun `punctuation and operators give no token`() {
        listOf("", "  ", "!!", "%_", "' & | :*", "\\").forEach { assertThat(tokens(it), name = it).isEmpty() }
    }

    @Test
    fun `a parameter name that could inject sql is refused`() {
        assertFailure { FullTextSearch.tokensSql("term); DROP TABLE quiz; --") }
    }
}
