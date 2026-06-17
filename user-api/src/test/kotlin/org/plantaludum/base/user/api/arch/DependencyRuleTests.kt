package org.plantaludum.base.user.api.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  @Test
  fun userApiMustNotDependOnLegacyWorkflowPackage() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.user..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("io.liquidsoftware.common.workflow..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.user..")
      )
  }

  @Test
  fun userApiMustNotDependOnSpring() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.user..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("org.springframework..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.user..")
      )
  }
}
