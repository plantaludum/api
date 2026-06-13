package org.plantaludum.arch

import com.tngtech.archunit.core.domain.JavaClasses


class HexagonalArchitecture(basePackage: String) : org.plantaludum.arch.ArchitectureElement(basePackage) {
  private lateinit var adapters: org.plantaludum.arch.Adapters
  private lateinit var applicationLayer: org.plantaludum.arch.ApplicationLayer
  private lateinit var configurationPackage: String
  private val domainPackages: MutableList<String> = ArrayList()

  fun withAdaptersLayer(adaptersPackage: String): org.plantaludum.arch.Adapters {
    adapters = _root_ide_package_.org.plantaludum.arch.Adapters(this, fullQualifiedPackage(adaptersPackage))
    return adapters
  }

  fun withDomainLayer(domainPackage: String): HexagonalArchitecture {
    domainPackages.add(fullQualifiedPackage(domainPackage))
    return this
  }

  fun withApplicationLayer(applicationPackage: String): org.plantaludum.arch.ApplicationLayer {
    applicationLayer =
        _root_ide_package_.org.plantaludum.arch.ApplicationLayer(fullQualifiedPackage(applicationPackage), this)
    return applicationLayer
  }

  fun withConfiguration(packageName: String): HexagonalArchitecture {
    configurationPackage = fullQualifiedPackage(packageName)
    return this
  }

  private fun domainDoesNotDependOnOtherPackages(classes: JavaClasses) {
    denyAnyDependency(
      domainPackages, listOf(adapters.basePackage), classes
    )
    denyAnyDependency(
      domainPackages, listOf(applicationLayer.basePackage), classes
    )
  }

  fun check(classes: JavaClasses) {
    adapters.doesNotContainEmptyPackages()
    adapters.dontDependOnEachOther(classes)
    adapters.doesNotDependOn(configurationPackage, classes)
    applicationLayer.doesNotContainEmptyPackages()
    applicationLayer.doesNotDependOn(adapters.basePackage, classes)
    applicationLayer.doesNotDependOn(configurationPackage, classes)
    applicationLayer.incomingAndOutgoingPortsDoNotDependOnEachOther(classes)
    domainDoesNotDependOnOtherPackages(classes)
  }

  companion object {
    fun boundedContext(basePackage: String): HexagonalArchitecture {
      return HexagonalArchitecture(basePackage)
    }
  }
}
