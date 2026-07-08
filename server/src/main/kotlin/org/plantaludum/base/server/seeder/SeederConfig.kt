package org.plantaludum.base.server.seeder

import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories

/** Registers the seeder-history repository; module repositories are enabled by their own configs. */
@Configuration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.server.seeder"])
class SeederConfig