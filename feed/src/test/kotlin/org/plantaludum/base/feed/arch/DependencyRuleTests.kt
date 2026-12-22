package org.plantaludum.base.feed.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaCall
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.plantaludum.arch.HexagonalArchitecture
import org.plantaludum.arch.ObservabilityRules
import org.plantaludum.common.context.ModuleApiRegistry
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  val module = "feed"

  @Test
  fun observabilityLibrariesStayInTheirLayers() {
    ObservabilityRules.check(
      ClassFileImporter()
        .withImportOption(ImportOption.DoNotIncludeTests())
        .importPackages("org.plantaludum.base.$module..")
    )
  }

  @Test
  fun validateFeedContextArchitecture() {
    // v1 feed is a read-through context: no domain, no persistence, no outbound ports yet.
    // Those layers are declared here as they are introduced (e.g. with the recommendation algorithm).
    HexagonalArchitecture.boundedContext("org.plantaludum.base.$module")

      .withAdaptersLayer("adapter")
      .incoming("in.web")
      .outgoing("out.module")
      .and()

      .withApplicationLayer("application")
      .workflows("workflows")
      .incomingPorts("port.in")
      .and()
      .withConfiguration("config")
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

  // taxon is reached through taxon-api only.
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
}
