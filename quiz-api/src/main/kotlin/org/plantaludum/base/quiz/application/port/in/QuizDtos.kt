package org.plantaludum.base.quiz.application.port.`in`

import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability
import org.plantaludum.base.observation.application.port.`in`.SpeciesObservationDtoOut
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoOut
import java.time.LocalDateTime

/** Which flavor of quiz a [QuizDtoOut] represents (mirrors the domain's sealed Quiz types). */
@Schema(
    description = "USER_REGISTERED: created by a player (community). EDITORIAL: official " +
        "Plantaludum quiz, always GLOBAL. SYSTEM_GENERATED: personal quiz generated for one " +
        "user, never listed.",
)
enum class QuizType {
    USER_REGISTERED,
    EDITORIAL,
    SYSTEM_GENERATED,
}

/**
 * Species bounds of a quiz as published in the contract. They mirror `MIN_SPECIES` and
 * `MAX_SPECIES` of the quiz domain, which enforces them; the domain cannot import this API
 * package, so both pairs must change together (`QuizContractDriftTest` compares them).
 */
const val MIN_SPECIES_PER_QUIZ = 4
const val MAX_SPECIES_PER_QUIZ = 10

// In
// A user always creates a USER_REGISTERED quiz; SYSTEM_GENERATED quizzes are produced by an
// internal generation workflow (future), never through this create contract.
@Schema(description = "Request body to create a user-registered quiz.")
data class CreateQuizDtoIn(
    @get:Schema(description = "Display name of the quiz.", example = "Wildflowers of the Alps")
    val name: String,
    // ponytail: kept as String; documented as a closed set via allowableValues rather than
    // introducing an enum DTO + use-case mapping. Promote to an enum if a third consumer needs it.
    @get:Schema(
        description = "Who can see the quiz.",
        allowableValues = ["GLOBAL", "UNLISTED", "FRIEND", "PRIVATE"],
        example = "GLOBAL",
    )
    val visibility: String,
    @get:ArraySchema(
        arraySchema = Schema(description = "Species that make up the quiz, in author-defined order."),
        minItems = MIN_SPECIES_PER_QUIZ,
        maxItems = MAX_SPECIES_PER_QUIZ,
    )
    val species: List<QuizSpeciesDtoIn>,
)

@Schema(description = "Request body to replace the name, the visibility and the species of a quiz.")
data class UpdateQuizDtoIn(
    @get:Schema(description = "New display name of the quiz.", example = "Wildflowers of the Alps")
    val name: String,
    @get:Schema(
        description = "Who can see the quiz from now on.",
        allowableValues = ["GLOBAL", "UNLISTED", "FRIEND", "PRIVATE"],
        example = "GLOBAL",
    )
    val visibility: String,
    @get:ArraySchema(
        arraySchema = Schema(
            description = "All the species of the quiz, in author-defined order. The list replaces the " +
                "stored one, pinned observations included.",
        ),
        minItems = MIN_SPECIES_PER_QUIZ,
        maxItems = MAX_SPECIES_PER_QUIZ,
    )
    val species: List<QuizSpeciesDtoIn>,
)

@Schema(description = "A species entry in a quiz being created.")
data class QuizSpeciesDtoIn(
    @get:Schema(description = "Catalogue of Life id of the species.", example = "3W7ZK")
    val taxonId: String,
    @get:Schema(
        description = "Observations the author pins to this species; empty means a random taxon " +
            "media is drawn at play time.",
    )
    val observationIds: List<Long> = emptyList(),
)

// Out
@Schema(description = "A quiz, either user-registered or system-generated.")
data class QuizDtoOut(
    @get:Schema(description = "Unique quiz id.", example = "8a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    val id: String,
    @get:Schema(description = "Display name of the quiz.", example = "Wildflowers of the Alps")
    val name: String,
    val type: QuizType,
    @get:Schema(
        description = "Who can see the quiz.",
        allowableValues = ["GLOBAL", "UNLISTED", "FRIEND", "PRIVATE"],
        example = "GLOBAL",
    )
    val visibility: String,
    @get:Schema(
        description = "Author id; set only for USER_REGISTERED quizzes (null for SYSTEM_GENERATED).",
        nullable = true,
    )
    val author: String?,
    @get:Schema(
        description = "Recipient user id; set only for SYSTEM_GENERATED quizzes (null for USER_REGISTERED).",
        nullable = true,
    )
    val assignedTo: String?,
    val species: List<QuizSpeciesDtoOut>,
    @get:Schema(description = "When the quiz was created.")
    val createdAt: LocalDateTime,
    @get:Schema(description = "When the quiz was last updated.")
    val updatedAt: LocalDateTime,
    // Last parameter with a null default so that no existing caller breaks (additive contract).
    @get:Schema(
        description = "Username of the quiz author; only when includeAuthor=true and the author is a " +
            "registered user known to the profile mirror. Null otherwise (official or system " +
            "quizzes, unknown author, or includeAuthor absent).",
        nullable = true,
        example = "instelce",
    )
    val authorName: String? = null,
    @get:Schema(
        description = "ISO 639-3 code of the language of `name`, or null when it is not known. " +
            "For a USER_REGISTERED quiz it is the first language of the `Accept-Language` header " +
            "of the request that created the quiz.",
        nullable = true,
        example = "fra",
    )
    val language: String? = null,
)

@Schema(description = "A species entry of a quiz.")
data class QuizSpeciesDtoOut(
    @get:Schema(description = "Catalogue of Life id of the species.", example = "3W7ZK")
    val taxonId: String,
    @get:Schema(description = "Observations pinned to this species; empty means media is drawn at play time.")
    val observationIds: List<Long>,
    @get:Schema(
        description = "One cached preview image for this taxon. Only populated on search when " +
            "`includeTaxonPreview=true`, and null when the taxon has no cached reusable media.",
        nullable = true,
    )
    val preview: MediaDtoOut? = null,
    @get:Schema(
        description = "Taxon details for this species. Only populated on search when " +
            "`includeTaxon=true`, and null when the taxon is not registered.",
        nullable = true,
    )
    val taxon: QuizTaxonDtoOut? = null,
)

/**
 * Concrete page envelope returned by `GET /api/v1/quizzes/search`. It mirrors the runtime's
 * `PagedResult` field for field so the published OpenAPI (and the generated SDK) describe the page
 * actually served, instead of announcing the bare element schema.
 */
@Schema(description = "A page of quizzes; `totalPages` derives from `totalElements` and `size`.")
data class QuizSearchPageDtoOut(
    @get:Schema(description = "Quizzes of this page, in the requested sort order.")
    val items: List<QuizDtoOut>,
    @get:Schema(description = "Zero-based page index actually served (clamped to >= 0).", example = "0")
    val page: Int,
    @get:Schema(description = "Page size actually served (clamped to 1..100).", example = "20")
    val size: Int,
    @get:Schema(description = "Number of quizzes matching the filters, across all pages.", example = "42")
    val totalElements: Long,
    @get:Schema(description = "Number of pages for this size; 0 when `size` is 0.", example = "3")
    val totalPages: Int,
)

@Schema(description = "Lightweight taxon details attached to a quiz species.")
data class QuizTaxonDtoOut(
    @get:Schema(description = "Catalogue of Life id of the taxon.", example = "3W7ZK")
    val id: String,
    @get:Schema(description = "Canonical scientific name.", example = "Bellis perennis")
    val scientificName: String,
    val classification: ClassificationDtoOut,
    @get:Schema(
        description = "Preferred French vernacular name; null when none is known (clients fall " +
            "back to the scientific name).",
        nullable = true,
        example = "Pâquerette",
    )
    val vernacularName: String? = null,
)
@Schema(
    description = "The detail of a quiz: its species with names and up to three " +
        "observations each. No recipient id is exposed.",
)
data class QuizDetailDtoOut(
    @get:Schema(description = "Unique quiz id.", example = "8a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    val id: String,
    @get:Schema(description = "Display name of the quiz.", example = "Wildflowers of the Alps")
    val name: String,
    val type: QuizType,
    @get:Schema(description = "Visibility of the quiz.", example = "GLOBAL")
    val visibility: String,
    @get:Schema(
        description = "Username of the author of a USER_REGISTERED quiz; null when unknown, and always " +
            "null for EDITORIAL and SYSTEM_GENERATED quizzes.",
        nullable = true,
    )
    val authorName: String?,
    @get:Schema(description = "Creation timestamp.")
    val createdAt: LocalDateTime,
    @get:Schema(description = "Species of the quiz, in the quiz order.")
    val species: List<QuizDetailSpeciesDtoOut>,
    @get:Schema(
        description = "Id of the author of a USER_REGISTERED quiz, set even when the username of the author " +
            "is unknown; always null for EDITORIAL and SYSTEM_GENERATED quizzes.",
        nullable = true,
        example = "3f8b1c2d-1e2a-4c3b-9d4e-5f6a7b8c9d0e",
    )
    val authorId: String? = null,
    @get:Schema(
        description = "ISO 639-3 code of the language of `name`, or null when it is not known. " +
            "For a USER_REGISTERED quiz it is the first language of the `Accept-Language` header " +
            "of the request that created the quiz.",
        nullable = true,
        example = "fra",
    )
    val language: String? = null,
)

@Schema(description = "One species of a quiz detail.")
data class QuizDetailSpeciesDtoOut(
    @get:Schema(description = "Catalogue of Life id of the species.", example = "3W7ZK")
    val taxonId: String,
    @get:Schema(description = "Scientific name; null when the taxon is not registered.", nullable = true, example = "Lotus corniculatus")
    val scientificName: String?,
    @get:Schema(
        description = "Preferred French vernacular name; null when none is known. Clients fall back to the scientific name.",
        nullable = true,
        example = "Lotier corniculé",
    )
    val vernacularName: String?,
    @get:Schema(
        description = "READY: observations are served. PENDING: images are being fetched from GBIF, ask " +
            "again in a few seconds. UNAVAILABLE: nothing to show, and asking again soon will not change that.",
    )
    val observationsStatus: ObservationsAvailability,
    @get:Schema(description = "At most three observations, pinned ones first; one displayable image each.")
    val observations: List<SpeciesObservationDtoOut>,
)
