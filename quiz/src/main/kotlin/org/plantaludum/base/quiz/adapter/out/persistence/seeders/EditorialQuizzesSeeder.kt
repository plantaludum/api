package org.plantaludum.base.quiz.adapter.out.persistence.seeders

import kotlinx.coroutines.runBlocking
import org.plantaludum.base.quiz.adapter.out.persistence.QuizEntity
import org.plantaludum.base.quiz.adapter.out.persistence.QuizRepository
import org.plantaludum.base.quiz.adapter.out.persistence.QuizSpeciesRecord
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.domain.MIN_SPECIES
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.taxon.application.port.`in`.GbifReferenceDtoIn
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.ScientificNameDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonAlreadyExistError
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonRefDtoIn
import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.util.UUID

/**
 * PROD seeder: the editorial catalogue a brand-new, anonymous visitor sees on day one.
 *
 * Three `USER_REGISTERED`, `GLOBAL` quizzes of four real GBIF plant taxa each, so
 * `GET /api/v1/quizzes/search` is never empty for a caller without an account. Everything is
 * fixed and deterministic: the quiz ids derive from [NAME], the author is a synthetic
 * [EDITORIAL_AUTHOR] (the `quiz.author` column has no foreign key, so no user row is created), and
 * `createdAt` is a fixed past date plus one minute per quiz — so ordering by `createdAt DESC` is
 * reproducible on any environment and editorial quizzes stay older than real ones.
 *
 * The taxa carry their French vernacular name ([TaxonDtoIn.vernacularName]), which is exactly why
 * [up] never calls GBIF: seeded cards are complete offline (FR-012/FR-018).
 *
 * Idempotent through the runner's `seeder_history` ledger; [down] deletes exactly the three quiz
 * ids and leaves the taxa in place — they are shared reference data this seeder does not own, and
 * re-running [up] tolerates `TaxonAlreadyExistError`.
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

    /** Stable synthetic editor id; the column carries no FK, so no user row is created. */
    private val editorialAuthor: String =
        UUID.nameUUIDFromBytes("plantaludum:editorial-author".toByteArray()).toString()

    /** First editorial `createdAt`; each later quiz is one minute after the previous one. */
    private val baseCreatedAt: LocalDateTime = LocalDateTime.of(2026, 1, 1, 12, 0)

    /**
     * Fixed pool of eight French wildflowers (id = GBIF usage key), each with the vernacular name
     * displayed on a quiz card. Keys and names come from GBIF; none of them is in the DEV demo
     * pool, so the PROD seeder always registers taxa it owns (and therefore names them).
     */
    private val taxa: List<TaxonDtoIn> = listOf(
        editorialTaxon(5371699, "Schreb.", "Hepatica nobilis", "Hépatique à trois lobes", "Ranunculaceae", 2410, "Hepatica", 3033655),
        editorialTaxon(8377689, "L.", "Primula veris", "Coucou", "Primulaceae", 6674, "Primula", 8026112),
        editorialTaxon(3089561, "L.", "Centaurea cyanus", "Bleuet", "Asteraceae", 3065, "Centaurea", 3127469),
        editorialTaxon(5410907, "L.", "Campanula rotundifolia", "Campanule à feuilles rondes", "Campanulaceae", 8801, "Campanula", 3161935),
        editorialTaxon(5341175, "Ehrh. ex Hoffm.", "Myosotis sylvatica", "Myosotis des forêts", "Boraginaceae", 2498, "Myosotis", 2925668),
        editorialTaxon(5300535, "L.", "Fritillaria meleagris", "Fritillaire pintade", "Liliaceae", 7699, "Fritillaria", 2752152),
        editorialTaxon(5304283, "(L.) Chouard ex Rothm.", "Hyacinthoides non-scripta", "Jacinthe des bois", "Asparagaceae", 7683, "Hyacinthoides", 5304256),
        editorialTaxon(2927078, "L.", "Ajuga reptans", "Bugle rampante", "Lamiaceae", 2497, "Ajuga", 2927077),
    )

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
        require(taxa.size >= 2 * speciesPerQuiz) {
            "editorial taxa pool (${taxa.size}) smaller than 2 * speciesPerQuiz ($speciesPerQuiz)"
        }
        require(compositions.size == count && compositions.all { it.size == speciesPerQuiz }) {
            "editorial compositions must define $count quizzes of $speciesPerQuiz species each"
        }
        require(titles.size == count) { "editorial titles must define $count titles" }
    }

    private fun editorialTaxon(
        usageKey: Long,
        authorship: String,
        canonical: String,
        vernacularName: String,
        family: String,
        familyKey: Long,
        genus: String,
        genusKey: Long,
    ): TaxonDtoIn = TaxonDtoIn(
        scientificName = ScientificNameDtoIn(full = "$canonical $authorship".trim(), canonical = canonical, authorship = authorship),
        lineage = listOf(
            TaxonRefDtoIn(key = 6, name = "Plantae", rank = "KINGDOM"),
            TaxonRefDtoIn(key = familyKey, name = family, rank = "FAMILY"),
            TaxonRefDtoIn(key = genusKey, name = genus, rank = "GENUS"),
            TaxonRefDtoIn(key = usageKey, name = canonical, rank = "SPECIES"),
        ),
        gbifReference = GbifReferenceDtoIn(usageKey = usageKey, nubKey = usageKey, parentKey = genusKey, acceptedKey = null),
        vernacularName = vernacularName,
    )

    private fun quizIds(): List<String> = (0 until count).map { index ->
        UUID.nameUUIDFromBytes("$seedName:$index".toByteArray()).toString()
    }

    override fun up() {
        // Register the species pool first so the quizzes reference existing taxa. A supplied
        // vernacular name means no GBIF call (FR-012); anything but "already exists" fails the seed.
        runBlocking {
            taxa.forEach { dto ->
                taxonApi.registerTaxon(RegisterTaxonCommand(dto)).onLeft {
                    if (it !is TaxonAlreadyExistError) {
                        error("Failed to register editorial taxon ${dto.scientificName.canonical}: ${it.message}")
                    }
                }
            }
        }

        quizIds().forEachIndexed { index, id ->
            val createdAt = baseCreatedAt.plusMinutes(index.toLong())
            val species = compositions[index]
                .map { taxa[it].gbifReference.usageKey }
                .map { QuizSpeciesRecord(taxonId = it) }
                .toSet()
            jdbc.insert(
                QuizEntity(
                    id = id,
                    name = titles[index],
                    type = QuizType.USER_REGISTERED.name,
                    visibility = QuizVisibility.GLOBAL.name,
                    // Synthetic editorial author: the column carries no FK, so this needs no user.
                    author = editorialAuthor,
                    assignedTo = null,
                    createdAt = createdAt,
                    updatedAt = createdAt,
                    species = species,
                ),
            )
        }
    }

    override fun down() {
        quizRepository.deleteAllById(quizIds())
    }
}
