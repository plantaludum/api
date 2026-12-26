package org.plantaludum.base.test

import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.ApplicationContext
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.test.context.TestContext
import org.springframework.test.context.support.AbstractTestExecutionListener

/**
 * Gives each test class the module APIs of its own Spring context, whatever the order of the classes.
 *
 * [ModuleApiRegistry] is static for the whole JVM, while Spring caches the contexts of the suite. A
 * class that reuses a cached context would otherwise call the APIs of the last context started, which
 * can use another database, or find none once that context is closed.
 *
 * `META-INF/spring.factories` registers it for every Spring test of the module.
 */
class ModuleApiIsolationListener : AbstractTestExecutionListener() {

  // The default order is the lowest precedence, so Spring has already loaded the context here.
  override fun prepareTestInstance(testContext: TestContext) {
    apisByContext.keys.removeIf { it is ConfigurableApplicationContext && !it.isActive }
    val ownApis = apisByContext.getOrPut(testContext.applicationContext) { registeredApis.toMap() }
    registeredApis.clear()
    registeredApis.putAll(ownApis)
  }

  private companion object {
    val apisByContext = mutableMapOf<ApplicationContext, Map<Any, Any>>()

    @Suppress("UNCHECKED_CAST")
    val registeredApis = ModuleApiRegistry::class.java.getDeclaredField("apis")
      .apply { isAccessible = true }
      .get(null) as MutableMap<Any, Any>
  }
}
