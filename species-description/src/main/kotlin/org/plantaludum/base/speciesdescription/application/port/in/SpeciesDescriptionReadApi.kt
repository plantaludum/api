package org.plantaludum.base.speciesdescription.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.usecase.Query

/** [verification] is the raw request value: `all`, `verified` or `unverified`; null means `all`. */
data class GetTaxonDescriptionQuery(
    val taxonId: String,
    val verification: String? = null,
    val language: LanguagePreference = LanguagePreference.DEFAULT,
) : Query

/**
 * [knownTags] are the entity tags the reader already holds, as `If-None-Match` gives them, without
 * their quotes. [ANY_TAG] among them stands for whatever the reader holds.
 */
data class GetDescriptionSchemaQuery(
    val language: LanguagePreference = LanguagePreference.DEFAULT,
    val knownTags: List<String> = emptyList(),
) : Query {
    companion object {
        const val ANY_TAG = "*"
    }
}

sealed interface DescriptionSchemaRead {
    /** Changes with the schema version, with any of its texts and with the served languages. */
    val entityTag: String

    data class Found(override val entityTag: String, val schema: DescriptionSchemaDtoOut) : DescriptionSchemaRead

    /** The reader already holds this schema in these languages. */
    data class NotModified(override val entityTag: String) : DescriptionSchemaRead
}

data class InvalidVerificationFilterError(override val message: String) : ValidationApplicationError {
    override val code = "INVALID_VERIFICATION_FILTER"
    override val metadata: Map<String, String> = emptyMap()
}

data class DescribedTaxonNotFoundError(override val message: String) : NotFoundApplicationError {
    override val code = "TAXON_NOT_FOUND"
    override val metadata: Map<String, String> = emptyMap()
}

data class DescriptionSchemaNotFoundError(override val message: String) : NotFoundApplicationError {
    override val code = "DESCRIPTION_SCHEMA_NOT_FOUND"
    override val metadata: Map<String, String> = emptyMap()
}

/**
 * Reads of the descriptions and of their schema, served by the web adapter of this module only.
 * It is not part of the contract module because no other module consumes it; it is public so
 * that the public controller can receive it.
 */
interface SpeciesDescriptionReadApi {
    suspend fun getTaxonDescription(query: GetTaxonDescriptionQuery): Either<ApplicationError, TaxonDescriptionDtoOut>
    suspend fun getDescriptionSchema(query: GetDescriptionSchemaQuery): Either<ApplicationError, DescriptionSchemaRead>
}
