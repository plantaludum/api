package org.plantaludum.base.observation.config

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * The GBIF occurrence download of `./ingest gbif` (FR-005). The defaults select the Pl@ntNet
 * dataset under the Plantae root of the Catalogue of Life, records under a reusable licence only.
 * The account comes from the environment (`GBIF_USERNAME`, `GBIF_PASSWORD`), never from a file in
 * the repository.
 */
@ConfigurationProperties(prefix = "observation.ingest.gbif")
class ObservationIngestProperties(
  val datasetKey: String = "7a3679ef-5582-4aaa-81f0-8c2545cafc81",
  val rootTaxonKey: String = "P",
  /** Record licences in the GBIF enumeration; the media licences are checked again at import. */
  val licenses: List<String> = listOf("CC0_1_0", "CC_BY_4_0", "CC_BY_NC_4_0"),
  /** A request is refused above this live count unless forced. */
  val maxRecords: Long = 3_000_000,
  val username: String = "",
  val password: String = "",
)
