package org.plantaludum.base.user.adapter.out.persistence

import org.junit.jupiter.api.AfterEach
import org.springframework.security.core.context.SecurityContextHolder

class UserPersistenceAdapterArrowContractTest {

  @AfterEach
  fun clearSecurityContext() {
    SecurityContextHolder.clearContext()
  }

  private fun authenticate(userId: String) {
    // SecurityContextHolder.getContext().authentication =
  }

  // private fun userRepository(
  // ): UserRepository =
  //   Proxy.newProxyInstance(
  //     UserRepository::class.java.classLoader,
  //     arrayOf(UserRepository::class.java)
  //   ) { _, method, args ->
  //     when (method.name) {
  //       //
  //       "toString" -> "UserRepositoryProxy"
  //       "hashCode" -> System.identityHashCode(this)
  //       "equals" -> false
  //       else -> error("Unexpected repository method: ${method.name}")
  //     }
  //   } as UserRepository
}
