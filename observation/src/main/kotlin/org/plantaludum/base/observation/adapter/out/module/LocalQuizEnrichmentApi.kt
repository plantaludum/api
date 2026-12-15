package org.plantaludum.base.observation.adapter.out.module

import org.plantaludum.base.observation.application.port.`in`.EnrichQuizSpeciesCommand
import org.plantaludum.base.observation.application.port.`in`.QuizEnrichmentApi
import org.plantaludum.common.context.ModuleApiRegistry

internal class LocalQuizEnrichmentApi : QuizEnrichmentApi {
    override suspend fun accept(command: EnrichQuizSpeciesCommand) =
        ModuleApiRegistry.require(QuizEnrichmentApi::class).accept(command)
}
