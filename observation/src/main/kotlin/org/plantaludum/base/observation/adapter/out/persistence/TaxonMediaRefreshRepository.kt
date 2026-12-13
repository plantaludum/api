package org.plantaludum.base.observation.adapter.out.persistence

import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository

@Repository
internal interface TaxonMediaRefreshRepository : CrudRepository<TaxonMediaRefreshEntity, String>
