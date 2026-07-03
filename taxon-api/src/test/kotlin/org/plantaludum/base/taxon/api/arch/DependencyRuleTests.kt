package org.plantaludum.base.taxon.api.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  @Test
  fun taxonApiMustNotDependOnLegacyWorkflowPackage() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.taxon..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("io.liquidsoftware.common.workflow..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.taxon..")
      )
  }

  @Test
  fun taxonApiMustNotDependOnSpring() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.taxon..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("org.springframework..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.taxon..")
      )
  }
}
