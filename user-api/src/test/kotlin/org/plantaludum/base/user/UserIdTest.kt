package org.plantaludum.base.user

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test

class UserIdTest {

  @Test
  fun `accepts a Keycloak-style UUID subject`() {
    val result = either { UserId.of("3f2504e0-4f89-11d3-9a0c-0305e82c3301") }
    assertThat(result.isRight()).isTrue()
  }

  @Test
  fun `rejects a value shorter than 8 characters`() {
    val result = either { UserId.of("short") }
    assertThat(result.isLeft()).isTrue()
  }

  @Test
  fun `rejects a value with disallowed characters`() {
    val result = either { UserId.of("has a space") }
    assertThat(result.isLeft()).isTrue()
  }
}
