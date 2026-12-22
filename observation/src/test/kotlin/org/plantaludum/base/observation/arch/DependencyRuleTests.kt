package org.plantaludum.base.observation.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.plantaludum.arch.HexagonalArchitecture
import org.plantaludum.arch.ObservabilityRules
import org.plantaludum.common.context.ModuleApiRegistry
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  val module = "observation"

  @Test
  fun observabilityLibrariesStayInTheirLayers() {
    ObservabilityRules.check(
      ClassFileImporter()
        .withImportOption(ImportOption.DoNotIncludeTests())
        .importPackages("org.plantaludum.base.$module..")
    )
  }

  @Test
  fun validateObservationContextArchitecture() {
    HexagonalArchitecture.boundedContext("org.plantaludum.base.$module")

      .withDomainLayer("domain")

      .withAdaptersLayer("adapter")
      .incoming("in.web")
      .incoming("in.scheduling")
      .outgoing("out.persistence")
      .outgoing("out.module")
      .outgoing("out.gbif")
      .outgoing("out.dwca")
      .outgoing("out.async")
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
  fun testServicePackageDependencies() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module.application.service..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage(
        "org.plantaludum.base.$module.adapter..",
        "org.plantaludum.base.$module.application.workflows..",
        "org.plantaludum.base.$module.config..",
      )
      .check(
        ClassFileImporter()
          .withImportOption(ImportOption.DoNotIncludeTests())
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

  @Test
  fun onlyTheSchedulerImplementsTheFillQueue() {
    classes()
      .that()
      .implement("org.plantaludum.base.$module.application.port.out.MediaFillPort")
      .should()
      .resideInAPackage("org.plantaludum.base.$module.adapter.out.async..")
      .check(
        ClassFileImporter()
          .withImportOption(ImportOption.DoNotIncludeTests())
          .importPackages("org.plantaludum.base.$module..")
      )
  }
}
