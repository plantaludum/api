package org.plantaludum.base.quiz.application.port.`in`

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.base.observation.application.port.`in`.SpeciesObservationDtoOut

@Schema(description = "Request for the photos of one game on a quiz.")
data class QuizGamePhotosDtoIn(
    @get:Schema(description = "Photos wanted for each species of the quiz.", minimum = "1", maximum = "6", example = "6")
    val photosPerSpecies: Int,
    // The HTTP message converter does not apply Kotlin default values: without this, a body that
    // omits the list is refused instead of being read as a player who has seen nothing.
    @param:JsonSetter(nulls = Nulls.AS_EMPTY)
    @get:Schema(
        description = "Photos the player has already seen, per species. Optional. These photos are served " +
            "last. A species outside the quiz and an unknown photo id are ignored.",
    )
    val seen: List<SeenPhotosDtoIn> = emptyList(),
)

@Schema(description = "The photos of one species that a player has already seen.")
data class SeenPhotosDtoIn(
    @get:Schema(description = "Catalogue of Life id of the species.", example = "3W7ZK")
    val taxonId: String,
    @get:Schema(
        description = "Ids of the photos seen (the id of their observation), from the oldest seen to the latest; 500 at most.",
        example = "[201, 305]",
    )
    val photoIds: List<Long>,
)

@Schema(description = "The photos of one game: one entry per species of the quiz, in the quiz order. Not paginated.")
data class QuizGamePhotosDtoOut(
    val species: List<QuizGameSpeciesPhotosDtoOut>,
)

@Schema(description = "The photos drawn for one species.")
data class QuizGameSpeciesPhotosDtoOut(
    @get:Schema(description = "Catalogue of Life id of the species.", example = "3W7ZK")
    val taxonId: String,
    @get:Schema(
        description = "Photos drawn at random, one per observation, those never seen first; then the seen ones, " +
            "the oldest seen first. Fewer than asked when the species has fewer stored photos, and empty when it has none.",
    )
    val photos: List<SpeciesObservationDtoOut>,
)
