package org.plantaludum.base.observation.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("observation.quiz-enrichment")
internal class QuizEnrichmentProperties(
    val observationThreshold: Int = 100,
    val observationTarget: Int = 1000,
    val archiveDirectory: String = "var/quiz-enrichment",
) {
    init {
        require(observationThreshold > 0) { "observation-threshold must be strictly positive" }
        require(observationTarget > 0) { "observation-target must be strictly positive" }
        require(archiveDirectory.isNotBlank()) { "archive-directory must not be blank" }
    }
}
