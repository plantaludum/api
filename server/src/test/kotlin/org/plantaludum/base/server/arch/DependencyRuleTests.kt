package org.plantaludum.base.server.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.plantaludum.arch.ObservabilityRules
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.server.config.ServerConfig
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  @Test
  fun observabilityLibrariesStayInTheirLayers() {
    ObservabilityRules.check(
      ClassFileImporter()
        .withImportOption(ImportOption.DoNotIncludeTests())
        .importPackages("org.plantaludum..")
    )
  }

  @Test
  fun onlyCompositionRootMayDependOnBoundedContextImplementations() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.server..")
      .and()
      .resideOutsideOfPackages("org.plantaludum.base.server.config..")
      .and()
      .doNotHaveFullyQualifiedName(PlantaludumApplication::class.java.name)
      .and()
      .doNotHaveFullyQualifiedName("org.plantaludum.base.server.ModulithApplicationKt")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage(
        "org.plantaludum.base.user.adapter..",
        "org.plantaludum.base.user.config..",
      )
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.server..")
      )
  }

  @Test
  fun onlyServerConfigMayImportLocalModuleAdapterConfigurations() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.server.config..")
      .and()
      .doNotHaveFullyQualifiedName(ServerConfig::class.java.name)
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage(
        "org.plantaludum.base.user.adapter..",
        "org.plantaludum.base.user.config..",
      )
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.server..")
      )
  }
}
