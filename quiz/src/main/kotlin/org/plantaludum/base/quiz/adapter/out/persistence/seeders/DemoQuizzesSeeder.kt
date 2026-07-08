package org.plantaludum.base.quiz.adapter.out.persistence.seeders

import io.github.serpro69.kfaker.Faker
import org.plantaludum.base.quiz.adapter.out.persistence.QuizEntity
import org.plantaludum.base.quiz.adapter.out.persistence.QuizRepository
import org.plantaludum.base.quiz.adapter.out.persistence.QuizSpeciesRecord
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.common.persistence.UuidGenerator
import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.ObjectProvider
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.util.UUID
import kotlin.random.Random

/**
 * DEV seeder: a handful of public user-registered quizzes with faked names and random GBIF-style
 * taxon ids. Quiz ids are deterministic (derived from the seeder id + index) so [down] removes
 * exactly what [up] inserted without a lookup. `author` / `taxonId` are plain identifier columns
 * with no FK here, so the fixture is self-contained and needs no other module seeded first.
 *
 * [Faker] is taken via [ObjectProvider] so its dictionaries load only when [up] actually runs —
 * `SeederRunner` collecting every `Seeder` at boot must not drag faker into a normal app start.
 */
@Component
internal class DemoQuizzesSeeder(
    private val fakerProvider: ObjectProvider<Faker>,
    private val jdbc: JdbcAggregateOperations,
    private val quizRepository: QuizRepository,
) : Seeder {

    override val module = "quiz"
    override val name = "demo-quizzes"
    override val type = SeederType.DEV
    override val order = 30

    // ponytail: plain instance properties, not a companion object — a `private companion object`
    // compiles to a nested `DemoQuizzesSeeder$Companion` class in this package, which the
    // seederClassesFollowConvention ArchUnit rule (correctly) flags as not implementing Seeder.
    private val count = 10
    private val speciesPerQuiz = 5

    private fun demoQuizIds(): List<String> =
        (1..count).map { UUID.nameUUIDFromBytes("quiz:demo-quizzes:$it".toByteArray()).toString() }

    override fun up() {
        val faker = fakerProvider.getObject()
        val now = LocalDateTime.now()
        demoQuizIds().forEach { id ->
            // ponytail: dev fixture built straight as a QuizEntity. A seeder needing domain
            // invariants enforced can instead build via UserRegisteredQuiz.of(...) first.
            val species = (1..speciesPerQuiz)
                .map { QuizSpeciesRecord(taxonId = Random.nextLong(1_000_000, 9_999_999)) }
                .toSet()
            jdbc.insert(
                QuizEntity(
                    id = id,
                    name = "Quiz ${faker.name.name()}",
                    type = QuizType.USER_REGISTERED.name,
                    visibility = QuizVisibility.GLOBAL.name,
                    author = UuidGenerator.nextId(),
                    assignedTo = null,
                    createdAt = now,
                    updatedAt = now,
                    species = species,
                ),
            )
        }
    }

    override fun down() {
        quizRepository.deleteAllById(demoQuizIds())
    }
}
