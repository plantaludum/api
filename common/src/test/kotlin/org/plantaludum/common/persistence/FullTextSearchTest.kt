package org.plantaludum.common.persistence

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test

/**
 * Shape of the shared tokenization SQL. The behaviour on a real corpus (accents, `jane.doe`,
 * `marc_dupont`, `lea-fleurs`, wildcards, blank term) is asserted against PostgreSQL by the
 * persistence contract tests of `user` (mirror) and `quiz` (titles), which both use this SQL.
 */
class FullTextSearchTest {

    @Test
    fun `the default sql reads the term parameter through the unaccent wrapper`() {
        assertThat(FullTextSearch.tsQuerySql()).isEqualTo(
            "SELECT COALESCE(string_agg(m[1] || ':*', ' & '), '') " +
                "FROM regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g') AS m",
        )
    }

    @Test
    fun `a custom parameter name is bound`() {
        assertThat(FullTextSearch.tsQuerySql("name")).contains("plantaludum_unaccent(:name)")
    }

    @Test
    fun `a parameter name that could inject sql is refused`() {
        assertFailure { FullTextSearch.tsQuerySql("term); DROP TABLE quiz; --") }
        assertFailure { FullTextSearch.tsQuerySql(":term") }
    }

    @Test
    fun `query and vector tokenization are complementary`() {
        assertThat(FullTextSearch.QUERY_TOKEN).isEqualTo("[[:alnum:]]+")
        assertThat(FullTextSearch.VECTOR_TOKEN_SEPARATOR).isEqualTo("[^[:alnum:]]+")
    }
}
