package org.plantaludum.base.observation.adapter.`in`.web

internal object V1ObservationPaths {
  private const val API = "/api"
  private const val V1 = "$API/v1"

  const val GET_IMAGES = "$V1/observations/taxa/{taxonId}/images"
  const val INGEST_OBSERVATIONS = "$V1/observations/taxa/{taxonId}/ingest"
}
