package org.plantaludum.base.taxon.application.port.`in`

import arrow.core.Either
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Query

/** [language] orders the groups of the answer; it removes no name. */
internal data class GetTaxonVernacularNamesQuery(
    val taxonId: String,
    val language: LanguagePreference = LanguagePreference.DEFAULT,
) : Query

internal data class TaxonVernacularNamesRetrievedEvent(
    val result: TaxonVernacularNamesDtoOut,
) : AppEvent()

/**
 * All the vernacular names of a taxon, served by the web adapter of this module only. It is not
 * part of `TaxonApi` because no other module consumes it.
 */
internal interface TaxonVernacularNamesPort {
    suspend fun getVernacularNames(query: GetTaxonVernacularNamesQuery): Either<ApplicationError, TaxonVernacularNamesRetrievedEvent>
}

@Schema(description = "Every vernacular name kept for a taxon, grouped by language.")
internal data class TaxonVernacularNamesDtoOut(
    @get:Schema(description = "Catalogue of Life id of the taxon.", example = "3W7ZK")
    val taxonId: String,
    @get:Schema(
        description = "One group per language that has a name; empty when the taxon has no name. First the " +
            "requested languages in the order of the request, then English when it was not requested, then " +
            "the other languages by language code.",
    )
    val groups: List<VernacularNameGroupDtoOut>,
)

@Schema(description = "The vernacular names of a taxon in one language.")
internal data class VernacularNameGroupDtoOut(
    @get:Schema(
        description = "Language of the names: the two-letter ISO 639-1 code when the language has one, else " +
            "its three-letter ISO 639-3 code.",
        example = "fr",
    )
    val language: String,
    @get:Schema(
        description = "Names in this language, never empty: the preferred name first, then the others in " +
            "alphabetical order, an accented letter sorting with its base letter.",
    )
    val names: List<VernacularNameDtoOut>,
)

@Schema(description = "One vernacular name of a taxon.")
internal data class VernacularNameDtoOut(
    @get:Schema(example = "Coquelicot")
    val name: String,
    @get:Schema(description = "True for the name to prefer in its language. At most one name per language is preferred.")
    val preferred: Boolean,
)
