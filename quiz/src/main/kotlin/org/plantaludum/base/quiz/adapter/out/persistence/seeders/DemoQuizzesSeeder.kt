package org.plantaludum.base.quiz.adapter.out.persistence.seeders

import io.github.serpro69.kfaker.Faker
import io.github.serpro69.kfaker.faker
import kotlinx.coroutines.runBlocking
import org.plantaludum.base.quiz.adapter.out.persistence.QuizEntity
import org.plantaludum.base.quiz.adapter.out.persistence.QuizRepository
import org.plantaludum.base.quiz.adapter.out.persistence.QuizSpeciesRecord
import org.plantaludum.base.quiz.adapter.out.persistence.resolveSpeciesIdsByCanonicalName
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.common.seeder.DemoIdentities
import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.ObjectProvider
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * DEV seeder: 30 public user-registered quizzes with faked names, each linking to 4..10 species
 * drawn from [speciesNames], with distinct creation dates — so pagination (> 20) and both
 * aggregate sorts are demonstrable. The quizzes are in French, English and German, and some have
 * no language, in turn along the creation dates, so that the language ranks of the feed are
 * demonstrable too. [up] resolves the species ids by canonical name in
 * the ingested Catalogue of Life referential, and fails when a name is absent or ambiguous: run
 * `./ingest coldp` first. Quiz ids are deterministic (derived from the seeder id + index) so
 * [down] removes exactly the quizzes [up] inserted without a lookup. Authors come from the shared
 * demo pool ([DemoIdentities]), round-robin by index.
 *
 * [down] leaves the taxa in place: they belong to the referential, not to this seeder.
 *
 * [Faker] is taken via [ObjectProvider] so its dictionaries load only when [up] actually runs —
 * `SeederRunner` collecting every `Seeder` at boot must not drag faker into a normal app start.
 * The English and German fakers are built in [up] for the same reason.
 */
@Component
internal class DemoQuizzesSeeder(
    private val fakerProvider: ObjectProvider<Faker>,
    private val jdbc: JdbcAggregateOperations,
    private val quizRepository: QuizRepository,
    private val taxonApi: TaxonApi,
) : Seeder {

    override val module = "quiz"
    override val name = "demo-quizzes"
    override val type = SeederType.DEV
    override val order = 30

    // ponytail: plain instance members, not a companion object / helper class — a nested or
    // top-level type in this package trips the seederClassesFollowConvention ArchUnit rule, which
    // requires classes here to implement Seeder.
    private val count = 30

    /** 4..10 species per quiz; the deterministic formula below covers all of it. */
    private val minSpeciesPerQuiz = 4
    private val maxSpeciesPerQuiz = 10

    /**
     * `4 + (i * 5) % 7` with gcd(5, 7) = 1 cycles through 4..10 for i = 1..7 and repeats; the
     * original `(i * 7) % 7` was always 0, so every quiz had exactly 4 species.
     */
    private fun speciesPerQuiz(index: Int): Int = minSpeciesPerQuiz + ((index + 1) * 5) % 7

    /**
     * ISO 639-3 language of each quiz, by index modulo the size of the list; null is a quiz
     * without a language. Consecutive quizzes differ, so any page ordered by date mixes languages.
     */
    private val languages: List<String?> = listOf("fra", "eng", "deu", "fra", "eng", "deu", null)

    private fun language(index: Int): String? = languages[index % languages.size]

    /** Canonical names of the accepted species the demo quizzes link to, resolved in the referential. */
    private val speciesNames: List<String> = listOf(
        "Bellis perennis",
        "Papaver rhoeas",
        "Taraxacum officinale",
        "Trifolium repens",
        "Bellis sylvestris",
        "Ranunculus acris",
        "Achillea millefolium",
        "Plantago lanceolata",
        "Urtica dioica",
        "Cirsium arvense",
        "Centaurea jacea",
        "Leucanthemum vulgare",
        "Malva sylvestris",
        "Geranium robertianum",
        "Lamium purpureum",
        "Veronica persica",
        "Prunella vulgaris",
        "Hypericum perforatum",
        "Symphytum officinale",
        "Cichorium intybus",
        "Daucus carota",
        "Silene dioica",
        "Stellaria media",
        "Galium aparine",
        "Rumex acetosa",
        "Convolvulus arvensis",
        "Vicia sepium",
        "Lotus corniculatus",
        "Echium vulgare",
        "Salvia pratensis",
        "Digitalis purpurea",
        "Anemone nemorosa",
    )

    init {
        require(speciesNames.size >= maxSpeciesPerQuiz) {
            "demo species pool (${speciesNames.size}) smaller than maxSpeciesPerQuiz ($maxSpeciesPerQuiz)"
        }
        require((1..count).all { speciesPerQuiz(it - 1) in minSpeciesPerQuiz..maxSpeciesPerQuiz }) {
            "demo species formula must stay within $minSpeciesPerQuiz..$maxSpeciesPerQuiz"
        }
    }

    private fun demoQuizIds(): List<String> =
        (1..count).map { UUID.nameUUIDFromBytes("quiz:demo-quizzes:$it".toByteArray()).toString() }

    override fun up() {
        val french = fakerProvider.getObject()
        val english = faker { fakerConfig { locale = "en" } }
        val german = faker { fakerConfig { locale = "de" } }
        // Distinct created_at values (one per hour) keep ordering deterministic on any environment.
        val base = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS)

        val taxonIds = runBlocking { taxonApi.resolveSpeciesIdsByCanonicalName(speciesNames) }

        demoQuizIds().forEachIndexed { index, id ->
            // ponytail: dev fixture built straight as a QuizEntity. A seeder needing domain
            // invariants enforced can instead build via UserRegisteredQuiz.of(...) first.
            val species = taxonIds.shuffled().take(speciesPerQuiz(index))
                .map { QuizSpeciesRecord(taxonId = it) }
                .toSet()
            val createdAt = base.minusHours((index + 1).toLong())
            val language = language(index)
            val name = when (language) {
                "fra" -> "Flore choisie par ${french.name.firstName()}"
                "eng" -> "Plants picked by ${english.name.firstName()}"
                "deu" -> "Pflanzen, ausgewählt von ${german.name.firstName()}"
                else -> "Quiz ${french.funnyName.name()}"
            }
            jdbc.insert(
                QuizEntity(
                    id = id,
                    name = name,
                    type = QuizType.USER_REGISTERED.name,
                    visibility = QuizVisibility.GLOBAL.name,
                    // Profile-mirror rows of these authors are written by user:demo-user-profiles.
                    author = DemoIdentities.authorId(index % DemoIdentities.AUTHOR_COUNT),
                    assignedTo = null,
                    createdAt = createdAt,
                    updatedAt = createdAt,
                    language = language,
                    species = species,
                ),
            )
        }
    }

    override fun down() {
        quizRepository.deleteAllById(demoQuizIds())
    }
}
