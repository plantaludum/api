package org.plantaludum.base.quiz.adapter.out.persistence

import java.util.UUID

/**
 * Stable synthetic author of the official editorial quizzes.
 *
 * The literal is what `EditorialQuizzesSeeder` writes and what the `quiz-6-editorial-quiz-type`
 * changeSet filters on; [org.plantaludum.base.quiz.adapter.out.persistence.seeders.EditorialAuthorDriftTest]
 * pins the three definitions together. It lives outside the `seeders` package because the ArchUnit
 * `seederClassesFollowConvention` rule only allows `Seeder` types there.
 */
internal val EDITORIAL_AUTHOR_ID: String =
    UUID.nameUUIDFromBytes("plantaludum:editorial-author".toByteArray()).toString()
