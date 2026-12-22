package org.plantaludum.base.taxon.arch

import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaCall
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.plantaludum.arch.HexagonalArchitecture
import org.plantaludum.arch.ObservabilityRules
import org.plantaludum.common.context.ModuleApiRegistry
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  val module = "taxon"

  @Test
  fun observabilityLibrariesStayInTheirLayers() {
    ObservabilityRules.check(
      ClassFileImporter()
        .withImportOption(ImportOption.DoNotIncludeTests())
        .importPackages("org.plantaludum.base.$module..")
    )
  }

  @Test
  fun validateTaxonContextArchitecture() {
    HexagonalArchitecture.boundedContext("org.plantaludum.base.$module")

      .withDomainLayer("domain")

      .withAdaptersLayer("adapter")
      .incoming("in.web")
      .outgoing("out.persistence")
      .outgoing("out.module")
      .outgoing("out.coldp")
      .and()

      .withApplicationLayer("application")
      .workflows("workflows")
      .incomingPorts("port.in")
      .outgoingPorts("port.out")
      .and()
      .withConfiguration("config")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }

  @Test
  fun testDomainPackageDependencies() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module.domain..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("org.plantaludum.base.$module.application..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )

    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module.domain..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("org.plantaludum.base.$module.adapter..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )

  }

  @Test
  fun testWorkflowPackageDependencies() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module.application.workflows..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("org.plantaludum.base.$module.adapter..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }

  @Test
  fun confineModuleApiRegistryToBoundaryAdaptersAndConfig() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..")
      .and()
      .resideOutsideOfPackage("org.plantaludum.base.$module.arch..")
      .and()
      .resideOutsideOfPackages(
        "org.plantaludum.base.$module.adapter.out.module..",
        "org.plantaludum.base.$module.config.."
      )
      .should()
      .dependOnClassesThat()
      .haveFullyQualifiedName(ModuleApiRegistry::class.java.name)
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }

  // Vernacular names come from the ingested referential only, so the taxon context has no GBIF
  // client. A GBIF dependency here would bring back a lookup that bypasses the referential.
  @Test
  fun noDependencyOnGbif() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("org.plantaludum.gbif..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }

  // taxon reads observation data through observation-api only (cached images, ingestion trigger).
  @Test
  fun noDependencyOnObservationImplementation() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage(
        "org.plantaludum.base.observation.domain..",
        "org.plantaludum.base.observation.application.workflows..",
        "org.plantaludum.base.observation.application.port.out..",
        "org.plantaludum.base.observation.adapter..",
        "org.plantaludum.base.observation.config..",
      )
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }

  // The header is parsed where the request arrives, so that the other layers receive a value.
  @Test
  fun onlyWebAdaptersReadTheLanguageHeader() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..")
      .and()
      .resideOutsideOfPackage("org.plantaludum.base.$module.adapter.in.web..")
      .should()
      .callMethodWhere(
        DescribedPredicate.describe("LanguagePreference.fromAcceptLanguage") { call: JavaCall<*> ->
          call.name == "fromAcceptLanguage"
        },
      )
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }
}
