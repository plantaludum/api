package org.plantaludum.base.server.seeder

import org.plantaludum.common.seeder.Seeder
import org.springframework.stereotype.Component

/** Supplies the current seeder ids as Picocli completion candidates (e.g. for `replay <TAB>`). */
@Component
class SeederIdCandidates(private val seeders: List<Seeder>) : Iterable<String> {
    override fun iterator(): Iterator<String> = seeders.map { it.id }.sorted().iterator()
}
