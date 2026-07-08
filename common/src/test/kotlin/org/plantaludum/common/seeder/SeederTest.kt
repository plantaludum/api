package org.plantaludum.common.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEmpty
import io.github.serpro69.kfaker.faker
import org.junit.jupiter.api.Test

class SeederTest {

    private class SampleSeeder : Seeder {
        override val module = "quiz"
        override val name = "demo-quizzes"
        override val type = SeederType.DEV
        override val order = 30
        override fun up() {}
        override fun down() {}
    }

    @Test
    fun `id combines module and name`() {
        assertThat(SampleSeeder().id).isEqualTo("quiz:demo-quizzes")
    }

    @Test
    fun `faker generates french data`() {
        val faker = faker { fakerConfig { locale = "fr" } }
        assertThat(faker.name.name()).isNotEmpty()
    }
}