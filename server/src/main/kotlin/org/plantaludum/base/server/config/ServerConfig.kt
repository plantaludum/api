package org.plantaludum.base.server.config

import org.plantaludum.base.feed.config.FeedModuleConfig
import org.plantaludum.base.feedback.config.FeedbackModuleConfig
import org.plantaludum.base.observation.config.ObservationModuleConfig
import org.plantaludum.base.quiz.config.QuizModuleConfig
import org.plantaludum.base.speciesdescription.config.SpeciesDescriptionModuleConfig
import org.plantaludum.base.taxon.config.TaxonModuleConfig
import org.plantaludum.base.user.config.UserModuleConfig
import org.plantaludum.common.config.CommonConfig
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import

@Configuration
@Import(
  CommonConfig::class,
  UserModuleConfig::class,
  TaxonModuleConfig::class,
  ObservationModuleConfig::class,
  QuizModuleConfig::class,
  FeedModuleConfig::class,
  FeedbackModuleConfig::class,
  SpeciesDescriptionModuleConfig::class,
)
class ServerConfig

