package org.plantaludum.base.user.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.plantaludum.arch.HexagonalArchitecture
import org.plantaludum.common.context.ModuleApiRegistry
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  val module = "user"

  // user has no workflows, persistence, or outbound ports by design (see UserModuleConfig's
  // KDoc) — only the layers actually present are declared here.
  @Test
  fun validateUserContextArchitecture() {
    HexagonalArchitecture.boundedContext("org.plantaludum.base.$module")

      .withDomainLayer("domain")

      .withAdaptersLayer("adapter")
      .incoming("in.web")
      .incoming("in.keycloak")
      .and()

      .withApplicationLayer("application")
      .incomingPorts("port.in")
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

}
