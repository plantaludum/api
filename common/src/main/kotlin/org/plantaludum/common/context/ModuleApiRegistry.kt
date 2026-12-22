package org.plantaludum.common.context

import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass
import org.plantaludum.common.observability.observedModuleApi
import org.springframework.beans.factory.DisposableBean

object ModuleApiRegistry {
  private val apis = ConcurrentHashMap<KClass<*>, Any>()

  /**
   * Publishes [api] under the interface [type]. Callers get it through a proxy that measures
   * every call as one use case, so a method added to a module API is measured without any code.
   */
  fun <T : Any> register(type: KClass<T>, api: T): ModuleApiRegistration<T> {
    val observed = observedModuleApi(type, api)
    apis[type] = observed
    return ModuleApiRegistration(type, observed)
  }

  @Suppress("UNCHECKED_CAST")
  fun <T : Any> require(type: KClass<T>): T =
    apis[type] as? T
      ?: throw IllegalStateException("No module API registered for ${type.qualifiedName}")

  internal fun <T : Any> unregister(type: KClass<T>, api: T) {
    apis.remove(type, api)
  }
}

class ModuleApiRegistration<T : Any> internal constructor(
  private val type: KClass<T>,
  private val api: T,
) : DisposableBean {
  override fun destroy() {
    ModuleApiRegistry.unregister(type, api)
  }
}
