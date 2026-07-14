package org.plantaludum.base.feed.api.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  @Test
  fun feedApiMustNotDependOnLegacyWorkflowPackage() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.feed..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("io.liquidsoftware.common.workflow..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.feed..")
      )
  }

  @Test
  fun feedApiMustNotDependOnSpring() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.feed..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("org.springframework..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.feed..")
      )
  }
}
