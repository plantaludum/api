package org.plantaludum.base.feedback.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.plantaludum.arch.HexagonalArchitecture
import org.plantaludum.arch.ObservabilityRules
import org.plantaludum.common.context.ModuleApiRegistry
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  val module = "feedback"

  @Test
  fun observabilityLibrariesStayInTheirLayers() {
    ObservabilityRules.check(
      ClassFileImporter()
        .withImportOption(ImportOption.DoNotIncludeTests())
        .importPackages("org.plantaludum.base.$module..")
    )
  }

  @Test
  fun validateFeedbackContextArchitecture() {
    HexagonalArchitecture.boundedContext("org.plantaludum.base.$module")

      .withDomainLayer("domain")

      .withAdaptersLayer("adapter")
      .incoming("in.web")
      .incoming("in.scheduling")
      .outgoing("out.persistence")
      .outgoing("out.linear")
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
  fun confineModuleApiRegistryToConfig() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..")
      .and()
      .resideOutsideOfPackage("org.plantaludum.base.$module.arch..")
      .and()
      .resideOutsideOfPackage("org.plantaludum.base.$module.config..")
      .should()
      .dependOnClassesThat()
      .haveFullyQualifiedName(ModuleApiRegistry::class.java.name)
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }

  // The account of a caller must never reach the application layer: only the web adapter sees
  // the authenticated caller, and it passes on the email alone.
  @Test
  fun onlyTheWebAdapterSeesTheAuthenticatedCaller() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..")
      .and()
      .resideOutsideOfPackages(
        "org.plantaludum.base.$module.adapter.in.web..",
        "org.plantaludum.base.$module.arch..",
      )
      .should()
      .dependOnClassesThat()
      .resideInAPackage("org.plantaludum.base.user..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }
}
