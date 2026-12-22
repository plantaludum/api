package org.plantaludum.base.quiz.arch

import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaCall
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.plantaludum.arch.HexagonalArchitecture
import org.plantaludum.arch.ObservabilityRules
import org.plantaludum.common.context.ModuleApiRegistry
import org.plantaludum.common.seeder.Seeder
import org.junit.jupiter.api.Test

class DependencyRuleTests {

  val module = "quiz"

  @Test
  fun observabilityLibrariesStayInTheirLayers() {
    ObservabilityRules.check(
      ClassFileImporter()
        .withImportOption(ImportOption.DoNotIncludeTests())
        .importPackages("org.plantaludum.base.$module..")
    )
  }

  @Test
  fun validateQuizContextArchitecture() {
    HexagonalArchitecture.boundedContext("org.plantaludum.base.$module")

      .withDomainLayer("domain")

      .withAdaptersLayer("adapter")
      .incoming("in.web")
      .incoming("in.scheduling")
      .outgoing("out.persistence")
      .outgoing("out.module")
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
  fun seederClassesFollowConvention() {
    classes()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..seeders..")
      .and(JavaClass.Predicates.TOP_LEVEL_CLASSES)
      .should()
      .implement(Seeder::class.java)
      .andShould()
      .haveSimpleNameEndingWith("Seeder")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }


  /**
   * `quiz` reads author names and name matches through `UserProfileApi` (user-api) only, never
   * through the `user` module's persistence, Keycloak client, workflows or domain. Maven already
   * enforces this (quiz has no dependency on `user`); the rule keeps the guard explicit.
   */
  @Test
  fun quizUsesOnlyTheUserApiContract() {
    noClasses()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage(
        "org.plantaludum.base.user.adapter..",
        "org.plantaludum.base.user.domain..",
        "org.plantaludum.base.user.config..",
        "org.plantaludum.base.user.application.workflows..",
        "org.plantaludum.base.user.application.port.out..",
      )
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
