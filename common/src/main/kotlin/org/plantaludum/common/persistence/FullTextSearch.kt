package org.plantaludum.common.persistence

/**
 * Single source of the word-based full-text tokenization shared by every module that searches by
 * words (quiz titles in `quiz`, usernames of the profile mirror in `user`).
 *
 * A search term is split in SQL into alphanumeric tokens (`[[:alnum:]]+` over the lower-cased,
 * accent-stripped term) and each token becomes a prefix lexeme ANDed with the others
 * (`tok1:* & tok2:*`). Only plain alphanumeric tokens can ever reach `to_tsquery`, so punctuation,
 * LIKE wildcards (`%`, `_`) and tsquery operators (`!`, `|`, `&`) are inert by construction. A term
 * without any usable word yields the empty string: callers return an empty page without querying.
 *
 * The indexed side must tokenize the same way: a stored vector built with [VECTOR_TOKEN_SEPARATOR]
 * (non-alphanumeric runs replaced by a space) keeps `jane.doe` as the two lexemes `jane` and `doe`
 * instead of the single host-like lexeme PostgreSQL's parser would produce.
 *
 * Requires the `plantaludum_unaccent(text)` immutable wrapper (changesets `quiz-4` and
 * `user-profile-1`, kept identical by a drift test).
 */
object FullTextSearch {

    /** Text search configuration used on both sides (no stemming, no stop words). */
    const val CONFIG = "simple"

    /** Regex of the runs replaced by a space before vectorizing an indexed column. */
    const val VECTOR_TOKEN_SEPARATOR = "[^[:alnum:]]+"

    /** Regex of the tokens extracted from a search term. */
    const val QUERY_TOKEN = "[[:alnum:]]+"

    private val PARAMETER_NAME = Regex("[A-Za-z][A-Za-z0-9_]*")

    /**
     * A one-row, one-column `SELECT` returning the prefix tsquery text for the named parameter
     * [termParam] (without the colon), or `''` when the term has no usable word.
     */
    fun tsQuerySql(termParam: String = "term"): String {
        require(termParam.matches(PARAMETER_NAME)) { "invalid parameter name: $termParam" }
        return "SELECT COALESCE(string_agg(m[1] || ':*', ' & '), '') " +
            "FROM regexp_matches(lower(plantaludum_unaccent(:$termParam)), '$QUERY_TOKEN', 'g') AS m"
    }

    /**
     * A one-row `SELECT` returning, as a `text[]`, the tokens of the named parameter [termParam]
     * in the order of the term, or an empty array when the term has no usable word. It splits and
     * folds like [tsQuerySql], for callers that need each token on its own, for example to build one
     * `LIKE` pattern per token.
     */
    fun tokensSql(termParam: String = "term"): String {
        require(termParam.matches(PARAMETER_NAME)) { "invalid parameter name: $termParam" }
        return "SELECT COALESCE(array_agg(m[1] ORDER BY ord), '{}') " +
            "FROM regexp_matches(lower(plantaludum_unaccent(:$termParam)), '$QUERY_TOKEN', 'g') WITH ORDINALITY AS r(m, ord)"
    }
}

