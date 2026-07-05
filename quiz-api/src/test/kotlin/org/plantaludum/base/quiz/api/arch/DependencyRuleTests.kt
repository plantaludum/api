package org.plantaludum.base.quiz.api.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  @Test
  fun quizApiMustNotDependOnLegacyWorkflowPackage() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.quiz..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("io.liquidsoftware.common.workflow..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.quiz..")
      )
  }

  @Test
  fun quizApiMustNotDependOnSpring() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.quiz..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage("org.springframework..")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.quiz..")
      )
  }
}
