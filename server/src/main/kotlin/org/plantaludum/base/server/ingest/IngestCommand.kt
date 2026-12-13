package org.plantaludum.base.server.ingest

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.plantaludum.base.observation.application.port.`in`.CountGbifOccurrencesQuery
import org.plantaludum.base.observation.application.port.`in`.GbifDownloadStatusEvent
import org.plantaludum.base.observation.application.port.`in`.GetGbifDownloadQuery
import org.plantaludum.base.observation.application.port.`in`.ImportDwcaCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationImportApi
import org.plantaludum.base.observation.application.port.`in`.RequestGbifDownloadCommand
import org.plantaludum.base.observation.application.port.`in`.SaveGbifDownloadCommand
import org.plantaludum.base.taxon.application.port.`in`.ColdpImportCounters
import org.plantaludum.base.taxon.application.port.`in`.ImportColdpCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonImportApi
import org.springframework.context.annotation.Scope
import org.springframework.stereotype.Component
import picocli.CommandLine.Command
import picocli.CommandLine.Model.CommandSpec
import picocli.CommandLine.Option
import picocli.CommandLine.Parameters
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
    description = ["Ingest the taxon referential (ColDP) and the GBIF occurrences (docs/ingestion.md)."],
    subcommands = [IngestColdpCommand::class, IngestGbifCommand::class],
)
class IngestCommand : Runnable {
    @Spec lateinit var spec: CommandSpec

    override fun run() = throw ParameterException(spec.commandLine(), "Missing subcommand (coldp|gbif)")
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

@Component
@Command(
    name = "gbif",
    mixinStandardHelpOptions = true,
    description = ["GBIF occurrences: count and download (DWCA), then import an archive."],
    subcommands = [IngestGbifStatusCommand::class, IngestGbifRequestCommand::class, IngestGbifFromZipCommand::class],
)
class IngestGbifCommand : Runnable {
    @Spec lateinit var spec: CommandSpec

    override fun run() = throw ParameterException(spec.commandLine(), "Missing subcommand (status|request|from-zip)")
}

@Component
@Scope("prototype")
@Command(
    name = "status",
    mixinStandardHelpOptions = true,
    description = [
        "Without --key: live count of the occurrences the download would select, and its predicate.",
        "With --key: status of a download; with --download, save its archive to --out.",
    ],
)
class IngestGbifStatusCommand(
    private val observationImportApi: ObservationImportApi,
) : Callable<Int> {

    @Option(names = ["--key"], description = ["Key of a requested download."])
    var key: String? = null

    @Option(names = ["--download"], description = ["Save the archive of a succeeded download (needs --key and --out)."])
    var download: Boolean = false

    @Option(names = ["--out"], description = ["Directory to save the archive to."])
    var out: String? = null

    override fun call(): Int = runBlocking {
        val downloadKey = key ?: return@runBlocking printCount(observationImportApi)
        val status = observationImportApi.getGbifDownload(GetGbifDownloadQuery(downloadKey)).fold(
            { error -> System.err.println("FAILED ${error.message}"); return@runBlocking 1 },
            { it },
        )
        printStatus(status)
        if (!download) return@runBlocking 0
        val directory = out ?: run { System.err.println("FAILED --download needs --out"); return@runBlocking 2 }
        save(observationImportApi, downloadKey, directory)
    }
}

@Component
@Scope("prototype")
@Command(
    name = "request",
    mixinStandardHelpOptions = true,
    description = [
        "Request a DWCA download of the configured occurrences (needs GBIF_USERNAME and GBIF_PASSWORD).",
        "The live count is checked first: above observation.ingest.gbif.max-records, --force is required.",
    ],
)
class IngestGbifRequestCommand(
    private val observationImportApi: ObservationImportApi,
) : Callable<Int> {

    @Option(names = ["--force"], description = ["Request even above the configured maximum."])
    var force: Boolean = false

    @Option(names = ["--wait"], description = ["Poll the download until it ends, then save it when --out is given."])
    var wait: Boolean = false

    @Option(names = ["--out"], description = ["Directory to save the archive to (with --wait)."])
    var out: String? = null

    @Option(names = ["--poll-seconds"], defaultValue = "60", description = ["Pause between two status polls."])
    var pollSeconds: Long = 60

    @Option(names = ["--dry-run"], description = ["Print the live count and the predicate, request nothing."])
    var dryRun: Boolean = false

    override fun call(): Int = runBlocking {
        if (dryRun) return@runBlocking printCount(observationImportApi)
        val requested = observationImportApi.requestGbifDownload(RequestGbifDownloadCommand(force)).fold(
            { error -> System.err.println("FAILED ${error.message}"); return@runBlocking 1 },
            { it },
        )
        println("download_key  ${requested.key}")
        println("records       ${requested.count}")
        if (!wait) return@runBlocking 0
        awaitDownload(requested.key)
    }

    private suspend fun awaitDownload(key: String): Int {
        while (true) {
            val status = observationImportApi.getGbifDownload(GetGbifDownloadQuery(key)).fold(
                { error -> System.err.println("FAILED ${error.message}"); return 1 },
                { it },
            )
            println("status        ${status.status}")
            when (status.status) {
                "SUCCEEDED" -> {
                    printStatus(status)
                    return out?.let { save(observationImportApi, key, it) } ?: 0
                }
                "FAILED", "CANCELLED", "KILLED", "FILE_ERASED" -> return 1
            }
            delay(pollSeconds * 1000)
        }
    }
}

@Component
@Scope("prototype")
@Command(
    name = "from-zip",
    mixinStandardHelpOptions = true,
    description = [
        "Import a GBIF DWCA archive (zip) into the observation cache. Run ./ingest coldp first.",
        "The archive is streamed; batches commit on their own, so a stopped run can simply be run again.",
    ],
)
class IngestGbifFromZipCommand(
    private val observationImportApi: ObservationImportApi,
) : Callable<Int> {

    @Parameters(index = "0", description = ["Path of the DWCA zip."])
    lateinit var zip: String

    @Option(names = ["--limit"], description = ["Stop after N occurrences (test on a real archive)."])
    var limit: Int? = null

    @Option(names = ["--dry-run"], description = ["Read and count, write nothing."])
    var dryRun: Boolean = false

    override fun call(): Int = runBlocking {
        observationImportApi.importDwca(ImportDwcaCommand(zip, limit, dryRun)).fold(
            { error ->
                System.err.println("FAILED ${error.message}")
                1
            },
            { event ->
                val counters = event.counters
                println(if (counters.dryRun) "DWCA dry-run (nothing written)" else "DWCA import")
                println("occurrence_lines            ${counters.occurrenceLines}")
                println("media_lines                 ${counters.mediaLines}")
                counters.occurrencesSkipped.forEach { (reason, count) -> println("occurrences_skipped[$reason] $count") }
                counters.mediaSkipped.forEach { (reason, count) -> println("media_skipped[$reason] $count") }
                if (!counters.dryRun) {
                    println("observations_inserted       ${counters.observationsInserted}")
                    println("observations_updated        ${counters.observationsUpdated}")
                    println("media_written               ${counters.mediaWritten}")
                    println("observations_without_species ${counters.withoutSpecies}")
                }
                println("duration_ms                 ${counters.durationMillis}")
                0
            },
        )
    }
}

private suspend fun printCount(api: ObservationImportApi): Int =
    api.countGbifOccurrences(CountGbifOccurrencesQuery).fold(
        { error ->
            System.err.println("FAILED ${error.message}")
            1
        },
        { counted ->
            println("records       ${counted.count}")
            println("max_records   ${counted.maxRecords}")
            println("predicate     ${counted.predicate}")
            0
        },
    )

private fun printStatus(status: GbifDownloadStatusEvent) {
    println("download_key  ${status.key}")
    println("status        ${status.status}")
    status.totalRecords?.let { println("records       $it") }
    status.sizeBytes?.let { println("size_bytes    $it") }
    status.doi?.let { println("doi           $it") }
    status.downloadLink?.let { println("link          $it") }
}

private suspend fun save(api: ObservationImportApi, key: String, directory: String): Int =
    api.saveGbifDownload(SaveGbifDownloadCommand(key, directory)).fold(
        { error ->
            System.err.println("FAILED ${error.message}")
            1
        },
        { saved ->
            println("saved         ${saved.path} (${saved.sizeBytes} bytes)")
            0
        },
    )
