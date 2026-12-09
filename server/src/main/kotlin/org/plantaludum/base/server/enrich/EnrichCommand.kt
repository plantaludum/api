package org.plantaludum.base.server.enrich

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.taxon.application.port.`in`.RefreshTaxonVernacularNameCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.common.enrichment.RefreshOutcome
import org.springframework.context.annotation.Scope
import org.springframework.stereotype.Component
import picocli.CommandLine.Command
import picocli.CommandLine.Model.CommandSpec
import picocli.CommandLine.Option
import picocli.CommandLine.ParameterException
import picocli.CommandLine.Spec
import java.util.concurrent.Callable

/**
 * One-shot operational CLI for the enrichment catch-up (chantiers A/B/C/D). Sibling of `seed`: same
 * quiet boot (`cli` / `cli-quiet` profiles), same jar wrapper, same "schema is already migrated"
 * prerequisite. Selection is SQL-only ([EnrichmentTargets]); every write goes through the module
 * APIs, so the guard, licence non-degradation and naming rules are the ones the application uses.
 */
@Component
@Command(
    name = "enrich",
    mixinStandardHelpOptions = true,
    description = ["Refresh taxon enrichment (media, licences, French vernacular names)."],
    subcommands = [
        EnrichStatusCommand::class,
        EnrichMediaCommand::class,
        EnrichVernacularCommand::class,
    ],
)
class EnrichCommand : Runnable {
    @Spec lateinit var spec: CommandSpec

    override fun run() = throw ParameterException(
        spec.commandLine(),
        "Missing subcommand (status|media|vernacular)",
    )
}

@Component
@Scope("prototype")
@Command(name = "status", description = ["Show enrichment counters before/after a backfill."])
class EnrichStatusCommand(
    private val targets: EnrichmentTargets,
) : Callable<Int> {

    override fun call(): Int {
        val status = targets.status()
        println("quiz_species_without_observation ${status.quizSpeciesWithoutObservation}")
        println("taxa_without_observation        ${status.taxaWithoutObservation}")
        println("media_with_unknown_licence      ${status.mediaWithUnknownLicence}")
        println("taxa_without_french_name        ${status.taxaWithoutFrenchName}")
        println("observations_without_detail     ${status.observationsWithoutDetail}")
        println("observations_without_displayable_media ${status.observationsWithoutDisplayableMedia}")
        printStates("media_refresh_state", targets.mediaRefreshStates())
        printStates("vernacular_lookup_state", targets.vernacularLookupStates())
        return 0
    }

    private fun printStates(label: String, states: Map<String, Int>) {
        if (states.isEmpty()) {
            println("$label (none)")
        } else {
            println("$label ${states.entries.joinToString(" ") { "${it.key}=${it.value}" }}")
        }
    }
}

@Component
@Scope("prototype")
@Command(
    name = "media",
    description = ["Refresh cached observations, media licences and occurrence details (chantiers A, C and D)."],
)
class EnrichMediaCommand(
    private val observationApi: ObservationApi,
    private val targets: EnrichmentTargets,
) : Callable<Int> {

    @Option(names = ["--taxon"], description = ["Refresh a single taxon id (GBIF usage key)."])
    var taxonId: Long? = null

    @Option(names = ["--force"], description = ["Bypass the anti-retry guard (never degrades a known licence)."])
    var force: Boolean = false

    @Option(names = ["--dry-run"], description = ["List targets without calling GBIF."])
    var dryRun: Boolean = false

    @Option(names = ["--limit"], description = ["Process at most N targets."])
    var limit: Int? = null

    @Option(names = ["--pause-ms"], defaultValue = "350", description = ["Pause between taxa (GBIF politeness)."])
    var pauseMs: Long = 350

    override fun call(): Int = runBlocking {
        val ids = (taxonId?.let { listOf(it) } ?: targets.mediaTargets()).let { all ->
            limit?.let { all.take(it) } ?: all
        }

        if (ids.isEmpty()) {
            println("No taxon to refresh.")
            return@runBlocking 0
        }
        if (dryRun) {
            ids.forEach { println("WOULD_REFRESH taxon=$it") }
            println("dry-run: ${ids.size} media target(s), no GBIF call")
            return@runBlocking 0
        }

        var failures = 0
        ids.forEachIndexed { index, id ->
            observationApi.refreshTaxonMedia(RefreshTaxonMediaCommand(taxonId = id, force = force)).fold(
                { error ->
                    failures++
                    println("FAILED taxon=$id error=${error.message}")
                },
                { event ->
                    if (event.outcome == RefreshOutcome.FAILED) failures++
                    println(
                        "${event.outcome} taxon=$id added=${event.observationsAdded} " +
                            "licences=${event.mediaLicensesUpdated} details=${event.occurrencesDetailUpdated} " +
                            "notRefreshed=${event.mediaNotRefreshed}" +
                            (event.detail?.let { " detail=$it" } ?: "")
                    )
                },
            )
            if (index < ids.lastIndex && pauseMs > 0) delay(pauseMs)
        }
        println("Summary: ${ids.size} media target(s), $failures failure(s)")
        if (failures > 0) 1 else 0
    }
}

@Component
@Scope("prototype")
@Command(
    name = "vernacular",
    description = ["Refresh French vernacular names from GBIF (chantier B)."],
)
class EnrichVernacularCommand(
    private val taxonApi: TaxonApi,
    private val targets: EnrichmentTargets,
) : Callable<Int> {

    @Option(names = ["--taxon"], description = ["Refresh a single taxon id (GBIF usage key)."])
    var taxonId: Long? = null

    @Option(names = ["--force"], description = ["Bypass the anti-retry guard (never overwrites an existing name)."])
    var force: Boolean = false

    @Option(names = ["--dry-run"], description = ["List targets without calling GBIF."])
    var dryRun: Boolean = false

    @Option(names = ["--limit"], description = ["Process at most N targets."])
    var limit: Int? = null

    @Option(names = ["--pause-ms"], defaultValue = "350", description = ["Pause between taxa (GBIF politeness)."])
    var pauseMs: Long = 350

    override fun call(): Int = runBlocking {
        val ids = (taxonId?.let { listOf(it) } ?: targets.vernacularTargets()).let { all ->
            limit?.let { all.take(it) } ?: all
        }

        if (ids.isEmpty()) {
            println("No taxon to refresh.")
            return@runBlocking 0
        }
        if (dryRun) {
            ids.forEach { println("WOULD_REFRESH taxon=$it") }
            println("dry-run: ${ids.size} vernacular target(s), no GBIF call")
            return@runBlocking 0
        }

        var failures = 0
        ids.forEachIndexed { index, id ->
            taxonApi.refreshTaxonVernacularName(RefreshTaxonVernacularNameCommand(taxonId = id, force = force)).fold(
                { error ->
                    failures++
                    println("FAILED taxon=$id error=${error.message}")
                },
                { event ->
                    if (event.outcome == RefreshOutcome.FAILED) failures++
                    println(
                        "${event.outcome} taxon=$id name=${event.vernacularName ?: "-"}" +
                            (event.detail?.let { " detail=$it" } ?: "")
                    )
                },
            )
            if (index < ids.lastIndex && pauseMs > 0) delay(pauseMs)
        }
        println("Summary: ${ids.size} vernacular target(s), $failures failure(s)")
        if (failures > 0) 1 else 0
    }
}
