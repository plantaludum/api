package org.plantaludum.base.speciesdescription.adapter.`in`.web

internal object V1SpeciesDescriptionPaths {
  private const val API = "/api"
  private const val V1 = "$API/v1"

  const val TAXON_DESCRIPTION = "$V1/taxons/{id}/description"
  const val DESCRIPTION_SCHEMA = "$V1/description-schema"
}
