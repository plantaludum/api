package org.plantaludum.common.seeder

import io.github.serpro69.kfaker.Faker
import io.github.serpro69.kfaker.faker
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Lazy

/**
 * Shared French-locale fake-data generator for DEV seeders. Lazy so it is only built when a
 * seeder actually injects it — it never loads its dictionaries during a normal app boot.
 */
@Configuration
class SeederFakerConfig {
    @Bean
    @Lazy
    fun faker(): Faker = faker { fakerConfig { locale = "fr" } }
}
