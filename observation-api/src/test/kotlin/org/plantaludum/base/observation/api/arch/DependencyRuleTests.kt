package org.plantaludum.base.observation.api.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  @Test
  fun observationApiMustNotDependOnLegacyWorkflowPackage() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.observation..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("io.liquidsoftware.common.workflow..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.observation..")
      )
  }

  @Test
  fun observationApiMustNotDependOnSpring() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.observation..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("org.springframework..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.observation..")
      )
  }
}
