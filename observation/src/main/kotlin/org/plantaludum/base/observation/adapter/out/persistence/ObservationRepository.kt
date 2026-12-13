package org.plantaludum.base.observation.adapter.out.persistence

import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository

@Repository
internal interface ObservationRepository : CrudRepository<ObservationEntity, Long> {
    fun findByGbifId(gbifId: Long): ObservationEntity?
    fun findByTaxonId(taxonId: String): List<ObservationEntity>
    fun findByTaxonIdIn(taxonIds: Collection<String>): List<ObservationEntity>
}
