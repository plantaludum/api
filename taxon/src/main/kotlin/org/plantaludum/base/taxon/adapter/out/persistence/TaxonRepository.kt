package org.plantaludum.base.taxon.adapter.out.persistence

import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository

@Repository
internal interface TaxonRepository : CrudRepository<TaxonEntity, Long> {
    fun findByGbifUsageKey(gbifUsageKey: Long): TaxonEntity?
}