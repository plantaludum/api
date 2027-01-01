package org.plantaludum.base.taxon.application.workflows

import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoOut
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoOut
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.base.taxon.domain.displayNameIn
import org.plantaludum.common.types.LanguagePreference

internal fun Taxon.toClassificationDtoOut(): ClassificationDtoOut = ClassificationDtoOut(
  kingdom = classification.kingdom,
  phylum = classification.phylum,
  clazz = classification.clazz,
  order = classification.order,
  family = classification.family,
  genus = classification.genus,
)

internal fun Taxon.toDtoOut(language: LanguagePreference): TaxonDtoOut = TaxonDtoOut(
  id = id.value,
  scientificName = scientificName.full.value,
  canonicalName = scientificName.canonical.value,
  classification = toClassificationDtoOut(),
  vernacularName = vernacularNames.displayNameIn(language)?.name?.value,
)
