package org.plantaludum.base.taxon.adapter.out.gbif

import arrow.core.Either
import arrow.core.raise.either
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.taxon.application.port.out.GbifVernacularNamePort
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.gbif.sdk.GbifClient
import org.plantaludum.gbif.sdk.species.model.Pageable
import org.plantaludum.gbif.sdk.species.model.VernacularName as GbifVernacularName

/**
 * The real GBIF ACL for vernacular names: reads `GET /v1/species/{usageKey}/vernacularNames` and
 * keeps the French (`fra`) entry, preferring the one GBIF flags `preferred`.
 *
 * A usage key that does not fit GBIF's `Int` path parameter returns "no name" instead of being
 * truncated — a wrong taxon's name is worse than a missing one.
 */
internal class GbifVernacularNameClientAdapter(
    private val gbifClient: GbifClient,
) : GbifVernacularNamePort {

    private val log by LoggerDelegate()

    override suspend fun findPreferredFrenchName(usageKey: Long): Either<WorkflowError, String?> = withContextIO {
        either {
            if (usageKey !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
                log.warn("Skipping GBIF vernacular lookup for usageKey=$usageKey: outside the Int range")
                return@either null
            }

            val response = try {
                gbifClient.species.species.getNameUsageVernacularNames(
                    usageKey = usageKey.toInt(),
                    arg1 = Pageable(),
                    limit = VERNACULAR_NAME_LIMIT,
                )
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                raise(ServerError("GBIF vernacular name lookup failed for usageKey=$usageKey: ${ex.message}"))
            }

            if (!response.success) {
                raise(ServerError("GBIF vernacular name lookup returned HTTP ${response.status} for usageKey=$usageKey"))
            }

            val names = try {
                response.body().results.orEmpty()
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                raise(ServerError("GBIF vernacular name response could not be parsed for usageKey=$usageKey: ${ex.message}"))
            }

            // Only French names with actual text; provider order is the stable fallback order.
            val french = names.filter {
                it.language == GbifVernacularName.Language.FRA && !it.vernacularName.isNullOrBlank()
            }
            (french.firstOrNull { it.preferred == true } ?: french.firstOrNull())
                ?.vernacularName
                ?.trim()
        }
    }

    private companion object {
        /** GBIF caps the page size; 20 is plenty to find the French entry among the first names. */
        const val VERNACULAR_NAME_LIMIT = 100
    }
}
