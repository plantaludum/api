package org.plantaludum.base.quiz.adapter.out.persistence.seeders

import io.github.serpro69.kfaker.Faker
import kotlinx.coroutines.runBlocking
import org.plantaludum.base.quiz.adapter.out.persistence.QuizEntity
import org.plantaludum.base.quiz.adapter.out.persistence.QuizRepository
import org.plantaludum.base.quiz.adapter.out.persistence.QuizSpeciesRecord
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.taxon.application.port.`in`.GbifReferenceDtoIn
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.ScientificNameDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonAlreadyExistError
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonRefDtoIn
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
 * DEV seeder: 30 public user-registered quizzes with faked names, each linking to 4..10 real GBIF
 * plant taxa drawn from [taxa], with distinct creation dates — so pagination (> 20) and both
 * aggregate sorts are demonstrable (SC-007). [up] first registers that pool through [TaxonApi] (so
 * the taxa the quizzes reference actually exist and their observations get pre-warmed), tolerating
 * any already-registered — then inserts the quizzes. Quiz ids are deterministic (derived from the
 * seeder id + index) so [down] removes exactly the quizzes [up] inserted without a lookup; ids
 * 1..10 are the historical ones and stay stable across the enrichment. Authors come from the
 * shared demo pool ([DemoIdentities], EXP-02C), round-robin by index.
 *
 * [down] leaves the taxa in place: they are shared reference data this seeder does not own and has no
 * API to delete, and re-running [up] simply re-registers over them.
 *
 * [Faker] is taken via [ObjectProvider] so its dictionaries load only when [up] actually runs —
 * `SeederRunner` collecting every `Seeder` at boot must not drag faker into a normal app start.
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
    // requires classes here to implement Seeder. `demoTaxon` is a member fn used only from `taxa`.
    private val count = 30

    /** SC-007 range: 4..10 species per quiz; the deterministic formula below covers all of it. */
    private val minSpeciesPerQuiz = 4
    private val maxSpeciesPerQuiz = 10

    /**
     * `4 + (i * 5) % 7` with gcd(5, 7) = 1 cycles through 4..10 for i = 1..7 and repeats; the
     * original `(i * 7) % 7` was always 0, so every quiz had exactly 4 species.
     */
    private fun speciesPerQuiz(index: Int): Int = minSpeciesPerQuiz + ((index + 1) * 5) % 7

    /** Real GBIF plant taxa (id = usage key) the demo quizzes link to. */
    private val taxa: List<TaxonDtoIn> = listOf(
        demoTaxon(3117424, "L.", "Bellis perennis", "Asteraceae", 3065, "Bellis", 3117399),
        demoTaxon(2888443, "L.", "Papaver rhoeas", "Papaveraceae", 2422, "Papaver", 2888431),
        demoTaxon(5394163, "Weber ex F.H.Wigg.", "Taraxacum officinale", "Asteraceae", 3065, "Taraxacum", 7787708),
        demoTaxon(5358748, "L.", "Trifolium repens", "Fabaceae", 5386, "Trifolium", 2973363),
        demoTaxon(3117401, "Cirillo", "Bellis sylvestris", "Asteraceae", 3065, "Bellis", 3117399),
        demoTaxon(3033363, "L.", "Ranunculus acris", "Ranunculaceae", 2410, "Ranunculus", 3033294),
        demoTaxon(3120060, "L.", "Achillea millefolium", "Asteraceae", 3065, "Achillea", 3119995),
        demoTaxon(8208358, "L.", "Plantago lanceolata", "Plantaginaceae", 2420, "Plantago", 3189695),
        demoTaxon(7960979, "L.", "Urtica dioica", "Urticaceae", 6639, "Urtica", 2984391),
        demoTaxon(3113414, "(L.) Scop.", "Cirsium arvense", "Asteraceae", 3065, "Cirsium", 3112554),
        demoTaxon(3128547, "L.", "Centaurea jacea", "Asteraceae", 3065, "Centaurea", 3127469),
        demoTaxon(8848598, "Lam.", "Leucanthemum vulgare", "Asteraceae", 3065, "Leucanthemum", 7684028),
        demoTaxon(3152374, "L.", "Malva sylvestris", "Malvaceae", 6685, "Malva", 3152364),
        demoTaxon(2890668, "L.", "Geranium robertianum", "Geraniaceae", 4676, "Geranium", 2889949),
        demoTaxon(2926682, "L.", "Lamium purpureum", "Lamiaceae", 2497, "Lamium", 2926678),
        demoTaxon(3172077, "Poir.", "Veronica persica", "Plantaginaceae", 2420, "Veronica", 3172047),
        demoTaxon(5341297, "L.", "Prunella vulgaris", "Lamiaceae", 2497, "Prunella", 2926553),
        demoTaxon(3189486, "L.", "Hypericum perforatum", "Hypericaceae", 4900406, "Hypericum", 3189452),
        demoTaxon(7558421, "L.", "Symphytum officinale", "Boraginaceae", 2498, "Symphytum", 2926061),
        demoTaxon(5392252, "L.", "Cichorium intybus", "Asteraceae", 3065, "Cichorium", 3106707),
        demoTaxon(3034742, "L.", "Daucus carota", "Apiaceae", 6720, "Daucus", 3034740),
        demoTaxon(5384795, "(L.) Clairv.", "Silene dioica", "Caryophyllaceae", 2518, "Silene", 3085897),
        demoTaxon(5384604, "(L.) Vill.", "Stellaria media", "Caryophyllaceae", 2518, "Stellaria", 3085667),
        demoTaxon(2913548, "L.", "Galium aparine", "Rubiaceae", 8798, "Galium", 2913027),
        demoTaxon(2888951, "L.", "Rumex acetosa", "Polygonaceae", 2416, "Rumex", 2888942),
        demoTaxon(2928390, "L.", "Convolvulus arvensis", "Convolvulaceae", 2389, "Convolvulus", 2928386),
        demoTaxon(2974786, "L.", "Vicia sepium", "Fabaceae", 5386, "Vicia", 2974751),
        demoTaxon(5357013, "L.", "Lotus corniculatus", "Fabaceae", 5386, "Lotus", 10220564),
        demoTaxon(2925892, "L.", "Echium vulgare", "Boraginaceae", 2498, "Echium", 2925888),
        demoTaxon(2927007, "L.", "Salvia pratensis", "Lamiaceae", 2497, "Salvia", 2926981),
        demoTaxon(5414995, "L.", "Digitalis purpurea", "Plantaginaceae", 2420, "Digitalis", 3172032),
        demoTaxon(3033263, "L.", "Anemone nemorosa", "Ranunculaceae", 2410, "Anemone", 3016227),
    )

    init {
        require(taxa.size >= maxSpeciesPerQuiz) {
            "demo taxa pool (${taxa.size}) smaller than maxSpeciesPerQuiz ($maxSpeciesPerQuiz)"
        }
        require((1..count).all { speciesPerQuiz(it - 1) in minSpeciesPerQuiz..maxSpeciesPerQuiz }) {
            "demo species formula must stay within $minSpeciesPerQuiz..$maxSpeciesPerQuiz"
        }
    }

    private fun demoTaxon(
        usageKey: Long,
        authorship: String,
        canonical: String,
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
    )

    private fun demoQuizIds(): List<String> =
        (1..count).map { UUID.nameUUIDFromBytes("quiz:demo-quizzes:$it".toByteArray()).toString() }

    override fun up() {
        val faker = fakerProvider.getObject()
        // Distinct created_at values (one per hour) keep ordering deterministic on any environment.
        val base = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS)

        // Register the taxa the quizzes reference so they actually exist; tolerate ones already
        // registered (a previous run, or another seeder), fail on anything else.
        runBlocking {
            taxa.forEach { dto ->
                taxonApi.registerTaxon(RegisterTaxonCommand(dto)).onLeft {
                    if (it !is TaxonAlreadyExistError) {
                        error("Failed to register demo taxon ${dto.scientificName.canonical}: ${it.message}")
                    }
                }
            }
        }

        demoQuizIds().forEachIndexed { index, id ->
            // ponytail: dev fixture built straight as a QuizEntity. A seeder needing domain
            // invariants enforced can instead build via UserRegisteredQuiz.of(...) first.
            val species = taxa.shuffled().take(speciesPerQuiz(index))
                .map { QuizSpeciesRecord(taxonId = it.gbifReference.usageKey) }
                .toSet()
            val createdAt = base.minusHours((index + 1).toLong())
            jdbc.insert(
                QuizEntity(
                    id = id,
                    name = "Quiz ${faker.funnyName.name()}",
                    type = QuizType.USER_REGISTERED.name,
                    visibility = QuizVisibility.GLOBAL.name,
                    // EXP-02C: deterministic demo authors (3-4 quizzes each) whose profile-mirror rows are
                    // written by user:demo-user-profiles, so author search and the author line are demonstrable.
                    author = DemoIdentities.authorId(index % DemoIdentities.AUTHOR_COUNT),
                    assignedTo = null,
                    createdAt = createdAt,
                    updatedAt = createdAt,
                    species = species,
                ),
            )
        }
    }

    override fun down() {
        quizRepository.deleteAllById(demoQuizIds())
    }
}
