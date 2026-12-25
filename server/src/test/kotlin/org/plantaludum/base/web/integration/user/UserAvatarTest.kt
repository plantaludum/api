package org.plantaludum.base.web.integration.user

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import assertk.assertions.startsWith
import io.restassured.response.Response
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.base.test.RealAvatarGenerator
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/** Runs with avatar generation on, against the generator built by `avatar-generator/build.sh`. */
class UserAvatarTest : BaseWebTest() {

  companion object {
    // An assumption in a @BeforeAll skips the class before the context starts. With generation
    // on and no generator, the context would refuse to start.
    @JvmStatic
    @BeforeAll
    fun requireTheGenerator() {
      assumeTrue(RealAvatarGenerator.pathOrNull() != null, "the avatar generator is not built: run avatar-generator/build.sh")
    }

    @DynamicPropertySource
    @JvmStatic
    fun turnGenerationOn(registry: DynamicPropertyRegistry) {
      registry.add("plantaludum.user.avatar.enabled") { "true" }
      registry.add("plantaludum.user.avatar.generator-path") { RealAvatarGenerator.pathOrNull()!! }
    }
  }

  @Autowired
  private lateinit var jdbc: JdbcTemplate

  /** Records the account of [subject] through an authenticated request and returns its token. */
  private fun recordedUser(subject: String, username: String): String {
    val token = tokenFor("token-$subject", subject = subject, username = username)
    get("/api/v1/quiz-statistics/$subject", token)
    assertThat(jdbc.queryForObject("SELECT count(*) FROM user_profile WHERE id = ?", Int::class.java, subject)).isEqualTo(1)
    return token
  }

  private fun avatarCount(subject: String): Int =
    jdbc.queryForObject("SELECT count(*) FROM user_avatar WHERE user_id = ?", Int::class.java, subject)!!

  private fun Response.svg(): String {
    then().statusCode(200)
    assertThat(contentType).isEqualTo("image/svg+xml")
    return body.asString().also { assertThat(it).startsWith("<svg") }
  }

  @Test
  fun `an anonymous caller and a signed-in caller get the same image`() {
    recordedUser("avatar-subject-1", "flora_montana")
    val reader = recordedUser("avatar-reader-1", "instelce")

    val anonymous = get("/api/v1/user-profiles/avatar-subject-1/avatar").svg()
    val signedIn = get("/api/v1/user-profiles/avatar-subject-1/avatar", reader).svg()

    assertThat(signedIn).isEqualTo(anonymous)
    assertThat(avatarCount("avatar-subject-1")).isEqualTo(1)
  }

  @Test
  fun `two accounts get two images`() {
    recordedUser("avatar-subject-2", "flora_alpina")
    recordedUser("avatar-subject-3", "flora_nivalis")

    val first = get("/api/v1/user-profiles/avatar-subject-2/avatar").svg()
    val second = get("/api/v1/user-profiles/avatar-subject-3/avatar").svg()

    assertThat(second).isNotEqualTo(first)
  }

  @Test
  fun `an invalid token is refused on the avatar`() {
    recordedUser("avatar-subject-4", "flora_minor")

    get("/api/v1/user-profiles/avatar-subject-4/avatar", "not-a-registered-token").then().statusCode(401)
  }

  @Test
  fun `the avatar of the literal me is not found`() {
    get("/api/v1/user-profiles/me/avatar")
      .then().statusCode(404)
      .extract().jsonPath().let { assertThat(it.getString("code")).isEqualTo("USER_PROFILE_NOT_FOUND") }
  }

  @Test
  fun `the own profile still needs a token`() {
    get("/api/v1/user-profiles/me").then().statusCode(401)
  }

  @Test
  fun `an id that no account has and a malformed id are not found`() {
    for (id in listOf("avatar-nobody-1", "a b")) {
      get("/api/v1/user-profiles/$id/avatar")
        .then().statusCode(404)
        .extract().jsonPath().let { assertThat(it.getString("code")).isEqualTo("USER_PROFILE_NOT_FOUND") }
    }
    assertThat(avatarCount("avatar-nobody-1")).isEqualTo(0)
  }

  @Test
  fun `the avatar of a deleted account is removed with its profile`() {
    recordedUser("avatar-deleted-1", "gone")
    get("/api/v1/user-profiles/avatar-deleted-1/avatar").svg()
    jdbc.update("DELETE FROM user_profile WHERE id = ?", "avatar-deleted-1")

    get("/api/v1/user-profiles/avatar-deleted-1/avatar")
      .then().statusCode(404)
      .extract().jsonPath().let { assertThat(it.getString("code")).isEqualTo("USER_PROFILE_NOT_FOUND") }
    assertThat(avatarCount("avatar-deleted-1")).isEqualTo(0)
  }

  @Test
  fun `the profile read after the avatar carries the address of the same image`() {
    val owner = recordedUser("avatar-subject-5", "flora_major")

    val withoutRevision = get("/api/v1/user-profiles/avatar-subject-5/avatar")
    val image = withoutRevision.svg()
    assertThat(withoutRevision.header("Cache-Control")).isEqualTo("no-cache")

    val publicAddress = get("/api/v1/user-profiles/avatar-subject-5").then().statusCode(200)
      .extract().jsonPath().getString("avatarUrl")
    val ownAddress = get("/api/v1/user-profiles/me", owner).then().statusCode(200)
      .extract().jsonPath().getString("avatarUrl")
    assertThat(publicAddress).isEqualTo("/api/v1/user-profiles/avatar-subject-5/avatar?v=1")
    assertThat(ownAddress).isEqualTo(publicAddress)

    val atAddress = get(publicAddress)
    assertThat(atAddress.svg()).isEqualTo(image)
    assertThat(atAddress.header("Cache-Control")).isEqualTo("public, max-age=31536000, immutable")

    val formerRevision = get("/api/v1/user-profiles/avatar-subject-5/avatar?v=0")
    assertThat(formerRevision.svg()).isEqualTo(image)
    assertThat(formerRevision.header("Cache-Control")).isEqualTo("no-cache")
  }

  @Test
  fun `the first read of a profile generates the avatar and both profiles carry its address`() {
    val token = tokenFor("token-avatar-new-1", subject = "avatar-new-subject-1", username = "newcomer")

    val own = get("/api/v1/user-profiles/me", token).then().statusCode(200).extract().jsonPath().getString("avatarUrl")
    val again = get("/api/v1/user-profiles/me", token).then().statusCode(200).extract().jsonPath().getString("avatarUrl")

    assertThat(own).isEqualTo("/api/v1/user-profiles/avatar-new-subject-1/avatar?v=1")
    assertThat(again).isEqualTo(own)
    assertThat(avatarCount("avatar-new-subject-1")).isEqualTo(1)
  }

  @Test
  fun `a profile written without any request gets its avatar at its first public read`() {
    jdbc.update(
      "INSERT INTO user_profile (id, username, source, source_as_of, created_at, updated_at) " +
        "VALUES (?, ?, 'SEED', TIMESTAMP '1970-01-01 00:00:00', now(), now())",
      "avatar-seeded-1", "demo_user",
    )

    val address = get("/api/v1/user-profiles/avatar-seeded-1").then().statusCode(200)
      .extract().jsonPath().getString("avatarUrl")

    assertThat(address).isEqualTo("/api/v1/user-profiles/avatar-seeded-1/avatar?v=1")
    get(address).svg()
  }
}
