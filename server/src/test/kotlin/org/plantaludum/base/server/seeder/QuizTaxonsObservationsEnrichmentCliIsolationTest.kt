package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.test.TestPostgres
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.testcontainers.containers.PostgreSQLContainer

/** The CLI shares the module composition but must never start the durable enrichment workers, even when they are enabled. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = [PlantaludumApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("cli")
@Order(Int.MAX_VALUE - 2)
@TestPropertySource(properties = ["observation.taxon-observations-enrichment.enabled=true"])
class QuizTaxonsObservationsEnrichmentCliIsolationTest {
    companion object {
        @JvmStatic
        val postgres: PostgreSQLContainer<*> = TestPostgres.start()

        @DynamicPropertySource
        @JvmStatic
        fun registerProperties(registry: DynamicPropertyRegistry) {
            TestPostgres.registerDatasource(registry, postgres)
        }

        @JvmStatic
        @BeforeAll
        fun runMigrations() {
            TestPostgres.migrate(postgres)
        }
    }

    @Autowired lateinit var context: ApplicationContext

    @Test
    fun `no worker bean exists in the cli profile even when the workers are enabled`() {
        assertThat(context.containsBean("quizTaxonsObservationsEnrichmentScheduler")).isEqualTo(false)
        assertThat(context.containsBean("observationTaxonObservationsEnrichmentScheduler")).isEqualTo(false)
        assertThat(context.containsBean("quizBatchStore")).isEqualTo(false)
        assertThat(context.containsBean("quizMediaFillStore")).isEqualTo(false)
    }

    @Test
    fun `seeders never publish a quiz creation event`() {
        noClasses().that().resideInAPackage("org.plantaludum.base.server..")
            .should().dependOnClassesThat().haveSimpleName("QuizCreatedEvent")
            .orShould().dependOnClassesThat().haveSimpleName("QuizEventPort")
            .check(ClassFileImporter().importPackages("org.plantaludum.base.server.."))
    }
}
