package org.plantaludum.arch

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses

/**
 * Placement rules of the observability libraries, shared by the `DependencyRuleTests` of every
 * module. See `docs/observability.md`.
 */
object ObservabilityRules {

  private const val SERVER_PACKAGE = "org.plantaludum.base.server.."
  private const val OPENTELEMETRY = "io.opentelemetry.."
  private const val MICROMETER = "io.micrometer.."

  private val loggerPackages = arrayOf(
    "org.slf4j..",
    "io.github.oshai.kotlinlogging..",
    "org.plantaludum.common.logging..",
  )

  fun openTelemetryIsUsedOnlyInServer(classes: JavaClasses) {
    noClasses()
      .that()
      .resideOutsideOfPackage(SERVER_PACKAGE)
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage(OPENTELEMETRY)
      .allowEmptyShould(true)
      .check(classes)
  }

  fun domainAndApplicationUseNoTelemetryLibrary(classes: JavaClasses) {
    noClasses()
      .that()
      .resideInAnyPackage("..domain..", "..application..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage(MICROMETER, OPENTELEMETRY)
      .allowEmptyShould(true)
      .check(classes)
  }

  fun domainUsesNoLogger(classes: JavaClasses) {
    noClasses()
      .that()
      .resideInAPackage("..domain..")
      .should()
      .dependOnClassesThat()
      .resideInAnyPackage(*loggerPackages)
      .allowEmptyShould(true)
      .check(classes)
  }

  fun check(classes: JavaClasses) {
    openTelemetryIsUsedOnlyInServer(classes)
    domainAndApplicationUseNoTelemetryLibrary(classes)
    domainUsesNoLogger(classes)
  }
}
