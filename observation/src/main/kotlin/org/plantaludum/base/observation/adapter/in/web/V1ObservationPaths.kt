package org.plantaludum.base.observation.adapter.`in`.web

internal object V1ObservationPaths {
  private const val API = "/api"
  private const val V1 = "$API/v1"

  const val GET_IMAGES = "$V1/observations/taxa/{taxonId}/images"
  const val GET_PHOTOS = "$V1/observations/taxa/{taxonId}/photos"
  const val GET_TAXA_PREVIEWS = "$V1/observations/taxa/previews"
  const val INGEST_OBSERVATIONS = "$V1/observations/taxa/{taxonId}/ingest"
  const val GET_RANDOM_IMAGES = "$V1/observations/random-images"
  const val GET_PHOTO_SOURCES = "$V1/observations/photo-sources"
}
