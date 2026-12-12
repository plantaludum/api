package org.plantaludum.base.taxon.application.workflows

import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoOut
import org.plantaludum.base.taxon.domain.Taxon

internal fun Taxon.toClassificationDtoOut(): ClassificationDtoOut = ClassificationDtoOut(
  kingdom = lineage.kingdom?.name?.value,
  phylum = lineage.phylum?.name?.value,
  clazz = lineage.clazz?.name?.value,
  order = lineage.order?.name?.value,
  family = lineage.family?.name?.value,
  genus = lineage.genus?.name?.value,
)
