package org.plantaludum.base.taxon.adapter.`in`.web

internal object V1TaxonPaths {
  private const val API = "/api"
  private const val V1 = "$API/v1"

  const val GET_TAXON = "$V1/taxons/{id}"
  const val GET_TAXON_VERNACULAR_NAMES = "$V1/taxons/{id}/vernacular-names"
  const val SEARCH_TAXA = "$V1/taxons/search"
}
