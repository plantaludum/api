package org.plantaludum.base.server.ingest

import kotlinx.coroutines.runBlocking
import org.plantaludum.base.taxon.application.port.`in`.ColdpImportCounters
import org.plantaludum.base.taxon.application.port.`in`.ImportColdpCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonImportApi
import org.springframework.context.annotation.Scope
import org.springframework.stereotype.Component
import picocli.CommandLine.Command
import picocli.CommandLine.Model.CommandSpec
import picocli.CommandLine.Option
import picocli.CommandLine.ParameterException
import picocli.CommandLine.Spec
import java.util.concurrent.Callable

/**
 * Data ingestion CLI (`./ingest`, FR-009): the Catalogue of Life referential and the GBIF
 * occurrences. Same quiet boot and prerequisites as `seed` and `enrich` (the schema is migrated).
 * Every write goes through the module import APIs. Unlike a seeder, it may run in production.
 */
@Component
@Command(
    name = "ingest",
    mixinStandardHelpOptions = true,
    description = ["Ingest the taxon referential (ColDP) and the GBIF occurrences."],
    subcommands = [IngestColdpCommand::class],
)
class IngestCommand : Runnable {
    @Spec lateinit var spec: CommandSpec

    override fun run() = throw ParameterException(spec.commandLine(), "Missing subcommand (coldp)")
}

@Component
@Scope("prototype")
@Command(
    name = "coldp",
    mixinStandardHelpOptions = true,
    description = [
        "Import a Catalogue of Life archive in ColDP format (NameUsage.tsv, VernacularName.tsv).",
        "Files are streamed; a failed import writes nothing; a second run only writes what changed.",
    ],
)
class IngestColdpCommand(
    private val taxonImportApi: TaxonImportApi,
) : Callable<Int> {

    @Option(names = ["--path"], required = true, description = ["Directory of the unzipped ColDP archive."])
    lateinit var path: String

    @Option(names = ["--root"], description = ["Keep only this taxon id and its descendants (default: the whole archive)."])
    var root: String? = null

    @Option(names = ["--limit"], description = ["Stop after N accepted usages (test on the real files)."])
    var limit: Int? = null

    @Option(names = ["--dry-run"], description = ["Read and count, write nothing."])
    var dryRun: Boolean = false

    override fun call(): Int = runBlocking {
        taxonImportApi.importColdp(ImportColdpCommand(path = path, rootTaxonId = root, limit = limit, dryRun = dryRun)).fold(
            { error ->
                System.err.println("FAILED ${error.message}")
                1
            },
            { event ->
                print(event.counters)
                0
            },
        )
    }

    private fun print(counters: ColdpImportCounters) {
        println(if (counters.dryRun) "ColDP dry-run (nothing written)" else "ColDP import")
        println("name_usage_lines            ${counters.nameUsageLines}")
        println("usages_retained             ${counters.usagesRetained}")
        counters.usagesSkipped.forEach { (reason, count) -> println("usages_skipped[$reason] $count") }
        println("vernacular_lines            ${counters.vernacularLines}")
        println("vernacular_retained         ${counters.vernacularRetained}")
        counters.vernacularSkipped.forEach { (reason, count) -> println("vernacular_skipped[$reason] $count") }
        if (!counters.dryRun) {
            println("taxa_inserted               ${counters.taxaInserted}")
            println("taxa_updated                ${counters.taxaUpdated}")
            println("taxa_unchanged              ${counters.taxaUnchanged}")
            println("taxa_kept_outside_archive   ${counters.taxaKeptOutsideArchive}")
            println("vernacular_names_written    ${counters.vernacularNamesWritten}")
        }
        println("duration_ms                 ${counters.durationMillis}")
    }
}
