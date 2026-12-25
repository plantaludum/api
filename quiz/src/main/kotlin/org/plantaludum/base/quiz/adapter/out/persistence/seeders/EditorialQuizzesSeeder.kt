package org.plantaludum.base.quiz.adapter.out.persistence.seeders

import kotlinx.coroutines.runBlocking
import org.plantaludum.base.quiz.adapter.out.persistence.EDITORIAL_AUTHOR_ID
import org.plantaludum.base.quiz.adapter.out.persistence.QuizEntity
import org.plantaludum.base.quiz.adapter.out.persistence.QuizRepository
import org.plantaludum.base.quiz.adapter.out.persistence.QuizSpeciesRecord
import org.plantaludum.base.quiz.adapter.out.persistence.resolveSpeciesIdsByCanonicalName
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.domain.MIN_SPECIES
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.util.UUID

/**
 * PROD seeder: the editorial catalogue a brand-new, anonymous visitor sees on day one.
 *
 * Three `EDITORIAL`, `GLOBAL` quizzes in French of four species of the referential each, so
 * `GET /api/v1/quizzes/search` is never empty for a caller without an account and
 * `type=EDITORIAL` returns them. Everything is fixed and deterministic: the quiz ids derive from
 * [NAME], the author is [EDITORIAL_AUTHOR_ID] (the `quiz.author` column has no foreign key, so no
 * user row is created), and
 * `createdAt` is a fixed past date plus one minute per quiz — so ordering by `createdAt DESC` is
 * reproducible on any environment and editorial quizzes stay older than real ones.
 *
 * The species are resolved by canonical name in the ingested Catalogue of Life referential;
 * [up] fails when a name is absent or ambiguous (run `./ingest coldp` first) and never calls GBIF.
 *
 * Idempotent through the runner's `seeder_history` ledger; [down] deletes exactly the three quiz
 * ids and leaves the taxa in place: they belong to the referential.
 */
@Component
internal class EditorialQuizzesSeeder(
    private val jdbc: JdbcAggregateOperations,
    private val quizRepository: QuizRepository,
    private val taxonApi: TaxonApi,
) : Seeder {

    override val module = "quiz"
    override val name = "editorial-quizzes"
    override val type = SeederType.PROD
    override val order = 40

    // ponytail: plain instance members, not a companion object / helper type — a nested or
    // top-level class in this package trips the seederClassesFollowConvention ArchUnit rule.
    private val count = 3
    private val speciesPerQuiz = 4

    /** Seeder identity reused to derive the deterministic quiz ids. */
    private val seedName = "quiz:editorial-quizzes"

    /** First editorial `createdAt`; each later quiz is one minute after the previous one. */
    private val baseCreatedAt: LocalDateTime = LocalDateTime.of(2026, 1, 1, 12, 0)

    /**
     * Fixed pool of eight French wildflowers, by canonical name. None of them is in the DEV demo
     * pool. Their vernacular names come from the referential (a species without a French name is
     * shown with its scientific name).
     */
    private val speciesNames: List<String> = listOf(
        "Hepatica nobilis",
        "Primula veris",
        "Centaurea cyanus",
        "Campanula rotundifolia",
        "Myosotis sylvatica",
        "Fritillaria meleagris",
        "Hyacinthoides non-scripta",
        "Ajuga reptans",
    )

    /** ISO 639-3 code of the language of [titles]. */
    private val titleLanguage = "fra"

    /** Editorial titles, one per quiz (index-aligned with [compositions]). */
    private val titles: List<String> = listOf(
        "Les fleurs des prés",
        "Les fleurs du jardin",
        "Les plantes sauvages",
    )

    /** Species indices per quiz: four distinct species each, overlapping so the sets differ. */
    private val compositions: List<List<Int>> = listOf(
        listOf(0, 1, 2, 3),
        listOf(2, 3, 4, 5),
        listOf(4, 5, 6, 7),
    )

    init {
        // A quiz below MIN_SPECIES cannot be reconstructed by the domain, so it would silently
        // disappear from the catalogue: fail at construction instead.
        require(speciesPerQuiz >= MIN_SPECIES) {
            "editorial speciesPerQuiz ($speciesPerQuiz) is below MIN_SPECIES ($MIN_SPECIES)"
        }
        require(speciesNames.size >= 2 * speciesPerQuiz) {
            "editorial species pool (${speciesNames.size}) smaller than 2 * speciesPerQuiz ($speciesPerQuiz)"
        }
        require(compositions.size == count && compositions.all { it.size == speciesPerQuiz }) {
            "editorial compositions must define $count quizzes of $speciesPerQuiz species each"
        }
        require(titles.size == count) { "editorial titles must define $count titles" }
    }

    private fun quizIds(): List<String> = (0 until count).map { index ->
        UUID.nameUUIDFromBytes("$seedName:$index".toByteArray()).toString()
    }

    override fun up() {
        val taxonIds = runBlocking { taxonApi.resolveSpeciesIdsByCanonicalName(speciesNames) }

        quizIds().forEachIndexed { index, id ->
            val createdAt = baseCreatedAt.plusMinutes(index.toLong())
            val species = compositions[index]
                .map { QuizSpeciesRecord(taxonId = taxonIds[it]) }
                .toSet()
            jdbc.insert(
                QuizEntity(
                    id = id,
                    name = titles[index],
                    type = QuizType.EDITORIAL.name,
                    visibility = QuizVisibility.GLOBAL.name,
                    // Synthetic editorial author: the column carries no FK, so this needs no user.
                    author = EDITORIAL_AUTHOR_ID,
                    assignedTo = null,
                    createdAt = createdAt,
                    updatedAt = createdAt,
                    language = titleLanguage,
                    species = species,
                ),
            )
        }
    }

    override fun down() {
        quizRepository.deleteAllById(quizIds())
    }
}
