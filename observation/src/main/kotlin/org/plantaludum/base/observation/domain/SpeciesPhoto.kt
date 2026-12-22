package org.plantaludum.base.observation.domain

import org.plantaludum.base.taxon.TaxonId

/**
 * One displayable photo standing for a species: the species of its observation, or the exact
 * taxon of the observation when the referential has no species for it.
 */
internal data class SpeciesPhoto(val speciesId: TaxonId, val image: MediaItem)
