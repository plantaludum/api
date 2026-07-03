package org.plantaludum.base.web.integration.user

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest

class UserTest : BaseWebTest() {

  @Test
  fun `unauthenticated request cannot fetch user info`() {
    get("/api/user/info")
      .then()
      .statusCode(401)
  }

  @Test
  fun `authenticated user can fetch their own info`() {
    val token = tokenFor("token-info-user", subject = "test-subject-123456", username = "test-username", roles = listOf("USER"))

    val response = get("/api/user/info", token)
      .then()
      .statusCode(200)
      .extract()

    assertThat(response.jsonPath().getString("id")).isEqualTo("test-subject-123456")
    assertThat(response.jsonPath().getString("username")).isEqualTo("test-username")
    assertThat(response.jsonPath().getList<String>("roles")).isEqualTo(listOf("USER"))
  }
}
