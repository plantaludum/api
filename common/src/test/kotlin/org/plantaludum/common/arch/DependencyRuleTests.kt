package org.plantaludum.common.arch

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import org.junit.jupiter.api.Test
import org.plantaludum.arch.ObservabilityRules

class DependencyRuleTests {

  @Test
  fun observabilityLibrariesStayInTheirLayers() {
    ObservabilityRules.check(
      ClassFileImporter()
        .withImportOption(ImportOption.DoNotIncludeTests())
        .importPackages("org.plantaludum.common..")
    )
  }
}
