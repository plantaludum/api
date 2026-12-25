package org.plantaludum.base.feedback.config

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * The Linear application that creates the issues, and where it creates them. Linear objects are
 * named by their identifiers, which a rename in Linear does not change.
 *
 * Every value is empty by default. While one of them is empty, feedbacks are stored and not
 * forwarded: see [missing]. The values come from the environment or from the git-ignored `.env`,
 * never from a committed file.
 */
@ConfigurationProperties("plantaludum.feedback.linear")
data class FeedbackLinearProperties(
    val baseUrl: String = "https://api.linear.app",
    val clientId: String = "",
    val clientSecret: String = "",
    val teamId: String = "",
    val projectId: String = "",
    val triageStateId: String = "",
    val labelIds: LabelIds = LabelIds(),
) {
    data class LabelIds(
        val improvement: String = "",
        val idea: String = "",
        val bug: String = "",
        val other: String = "",
    )

    /** Names of the properties without a value, as they are written in the configuration. */
    fun missing(): List<String> = listOf(
        "client-id" to clientId,
        "client-secret" to clientSecret,
        "team-id" to teamId,
        "project-id" to projectId,
        "triage-state-id" to triageStateId,
        "label-ids.improvement" to labelIds.improvement,
        "label-ids.idea" to labelIds.idea,
        "label-ids.bug" to labelIds.bug,
        "label-ids.other" to labelIds.other,
    ).filter { (_, value) -> value.isBlank() }.map { (name, _) -> "$PREFIX.$name" }

    override fun toString(): String =
        "FeedbackLinearProperties(baseUrl=$baseUrl, clientId=$clientId, " +
            "clientSecret=${if (clientSecret.isBlank()) "<empty>" else "<set>"}, teamId=$teamId, projectId=$projectId, " +
            "triageStateId=$triageStateId, labelIds=$labelIds)"

    companion object {
        const val PREFIX = "plantaludum.feedback.linear"
    }
}
