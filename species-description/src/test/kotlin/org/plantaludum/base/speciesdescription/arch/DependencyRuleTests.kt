package org.plantaludum.base.speciesdescription.arch

import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaCall
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test
import org.plantaludum.arch.HexagonalArchitecture
import org.plantaludum.arch.ObservabilityRules
import org.plantaludum.common.context.ModuleApiRegistry

class DependencyRuleTests {

  val module = "speciesdescription"

  @Test
  fun observabilityLibrariesStayInTheirLayers() {
    ObservabilityRules.check(
      ClassFileImporter()
        .withImportOption(ImportOption.DoNotIncludeTests())
        .importPackages("org.plantaludum.base.$module..")
    )
  }

  @Test
  fun validateSpeciesDescriptionContextArchitecture() {
    HexagonalArchitecture.boundedContext("org.plantaludum.base.$module")

      .withDomainLayer("domain")

      .withAdaptersLayer("adapter")
      .incoming("in.web")
      .outgoing("out.persistence")
      .outgoing("out.module")
      .outgoing("out.botascopia")
      .and()

      .withApplicationLayer("application")
      .workflows("workflows")
      .incomingPorts("port.in")
      .outgoingPorts("port.out")
      .and()
      .withConfiguration("config")
      .check(
        ClassFileImporter()
          .withImportOption(ImportOption.DoNotIncludeTests())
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
  fun testDomainPackageDependencies() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module.domain..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage(
        "org.plantaludum.base.$module.application..",
        "org.plantaludum.base.$module.adapter..",
      )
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
        "org.plantaludum.base.$module.config..",
      )
      .should()
      .dependOnClassesThat()
      .haveFullyQualifiedName(ModuleApiRegistry::class.java.name)
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }

  // The referential is read through taxon-api only: its tables and its aggregate belong to the
  // taxon module, which is the only writer of the referential.
  @Test
  fun noDependencyOnTaxonImplementation() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage(
        "org.plantaludum.base.taxon.domain..",
        "org.plantaludum.base.taxon.application.workflows..",
        "org.plantaludum.base.taxon.application.port.out..",
        "org.plantaludum.base.taxon.adapter..",
        "org.plantaludum.base.taxon.config..",
      )
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }

  // Only the adapter that calls the referential knows its contract, so that the rest of the
  // module depends on its own port.
  @Test
  fun onlyTheModuleAdapterUsesTheTaxonContract() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..")
      .and()
      .resideOutsideOfPackages(
        "org.plantaludum.base.$module.adapter.out.module..",
        "org.plantaludum.base.$module.arch..",
      )
      .should()
      .dependOnClassesThat()
      .resideInAPackage("org.plantaludum.base.taxon..")
      .check(
        ClassFileImporter()
          .withImportOption(ImportOption.DoNotIncludeTests())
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
