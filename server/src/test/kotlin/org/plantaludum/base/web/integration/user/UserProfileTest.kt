package org.plantaludum.base.web.integration.user

import assertk.assertThat
import assertk.assertions.isBetween
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

class UserProfileTest : BaseWebTest() {

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `unauthenticated request cannot fetch a profile`() {
        get("/api/v1/user-profiles/me")
            .then()
            .statusCode(401)
    }

    @Test
    fun `the first request of a new user answers with the time of this request`() {
        val token = tokenFor("token-profile-new", subject = "profile-new-subject-1", username = "newcomer")
        val before = Instant.now().minusSeconds(1)

        val response = get("/api/v1/user-profiles/me", token).then().statusCode(200).extract().jsonPath()

        assertThat(response.getString("id")).isEqualTo("profile-new-subject-1")
        assertThat(response.getString("username")).isEqualTo("newcomer")
        assertThat(Instant.parse(response.getString("memberSince"))).isBetween(before, Instant.now().plusSeconds(1))
    }

    @Test
    fun `a user without any role gets the registration date of their account`() {
        val token = tokenFor("token-profile-known", subject = "profile-known-subject-1", username = "instelce")
        get("/api/v1/user-profiles/me", token).then().statusCode(200)
        jdbc.update(
            "UPDATE user_profile SET registered_at = ? WHERE id = ?",
            LocalDateTime.ofInstant(Instant.parse("2026-03-14T09:30:00Z"), ZoneOffset.UTC),
            "profile-known-subject-1",
        )

        val response = get("/api/v1/user-profiles/me", token).then().statusCode(200).extract().jsonPath()

        assertThat(response.getString("username")).isEqualTo("instelce")
        assertThat(response.getString("memberSince")).isEqualTo("2026-03-14T09:30:00Z")
    }

    /** Records the account of [subject] through an authenticated request, then sets its registration date. */
    private fun recordedUser(subject: String, username: String, registeredAt: String? = null): String {
        val token = tokenFor("token-$subject", subject = subject, username = username)
        get("/api/v1/user-profiles/me", token).then().statusCode(200)
        registeredAt?.let {
            jdbc.update(
                "UPDATE user_profile SET registered_at = ? WHERE id = ?",
                LocalDateTime.ofInstant(Instant.parse(it), ZoneOffset.UTC),
                subject,
            )
        }
        return token
    }

    @Test
    fun `an anonymous caller reads the public profile of a user with exactly four fields`() {
        recordedUser("public-profile-subject-1", "flora_montana", registeredAt = "2024-03-14T09:30:00Z")

        val response = get("/api/v1/user-profiles/public-profile-subject-1")
            .then().statusCode(200).extract().jsonPath()

        assertThat(response.getMap<String, Any?>("")).isEqualTo(
            mapOf(
                "id" to "public-profile-subject-1",
                "username" to "flora_montana",
                "memberSince" to "2024-03-14T09:30:00Z",
                // Avatar generation is off in the default test configuration.
                "avatarUrl" to null,
            ),
        )
    }

    @Test
    fun `a signed-in caller reads the public profile of another user`() {
        recordedUser("public-profile-subject-2", "flora_alpina", registeredAt = "2024-03-14T09:30:00Z")
        val reader = recordedUser("public-profile-reader-1", "instelce")

        val response = get("/api/v1/user-profiles/public-profile-subject-2", reader)
            .then().statusCode(200).extract().jsonPath()

        assertThat(response.getMap<String, Any?>("").keys).isEqualTo(setOf("id", "username", "memberSince", "avatarUrl"))
        assertThat(response.getString("username")).isEqualTo("flora_alpina")
    }

    @Test
    fun `a caller reads their own id as a public profile`() {
        val owner = recordedUser("public-profile-owner-1", "instelce")

        val response = get("/api/v1/user-profiles/public-profile-owner-1", owner)
            .then().statusCode(200).extract().jsonPath()

        assertThat(response.getMap<String, Any?>("").keys).isEqualTo(setOf("id", "username", "memberSince", "avatarUrl"))
        assertThat(response.getString("id")).isEqualTo("public-profile-owner-1")
        assertThat(response.getString("username")).isEqualTo("instelce")
        assertThat(response.getString("memberSince")).isNotNull()
    }

    @Test
    fun `an id that no account has is not found`() {
        get("/api/v1/user-profiles/public-profile-nobody-1")
            .then().statusCode(404)
            .extract().jsonPath().let { assertThat(it.getString("code")).isEqualTo("USER_PROFILE_NOT_FOUND") }
    }

    @Test
    fun `a deleted account is not found`() {
        recordedUser("public-profile-deleted-1", "gone")
        get("/api/v1/user-profiles/public-profile-deleted-1").then().statusCode(200)
        jdbc.update("DELETE FROM user_profile WHERE id = ?", "public-profile-deleted-1")

        get("/api/v1/user-profiles/public-profile-deleted-1")
            .then().statusCode(404)
            .extract().jsonPath().let { assertThat(it.getString("code")).isEqualTo("USER_PROFILE_NOT_FOUND") }
    }

    @Test
    fun `an id that is not a valid account id is not found`() {
        get("/api/v1/user-profiles/a b")
            .then().statusCode(404)
            .extract().jsonPath().let { assertThat(it.getString("code")).isEqualTo("USER_PROFILE_NOT_FOUND") }
    }

    @Test
    fun `with generation switched off the avatar of an account without one cannot be served`() {
        val owner = recordedUser("avatar-off-subject-1", "flora_minor")

        assertThat(get("/api/v1/user-profiles/me", owner).then().statusCode(200).extract().jsonPath().getString("avatarUrl"))
            .isEqualTo(null)
        get("/api/v1/user-profiles/avatar-off-subject-1/avatar")
            .then().statusCode(500)
            .extract().jsonPath().let { assertThat(it.getString("code")).isEqualTo("USER_AVATAR_GENERATION_FAILED") }
    }

    @Test
    fun `with generation switched off a kept avatar is still served and its address is given`() {
        recordedUser("avatar-off-subject-2", "flora_major")
        jdbc.update(
            "INSERT INTO user_avatar (user_id, seed, style_version, svg, created_at) VALUES (?, ?, '0.1.0', ?, now())",
            "avatar-off-subject-2", "avatar-off-subject-2", "<svg>kept</svg>",
        )

        val address = get("/api/v1/user-profiles/avatar-off-subject-2").then().statusCode(200)
            .extract().jsonPath().getString("avatarUrl")
        assertThat(address).isEqualTo("/api/v1/user-profiles/avatar-off-subject-2/avatar?v=1")

        val response = get(address)
        response.then().statusCode(200)
        assertThat(response.contentType).isEqualTo("image/svg+xml")
        assertThat(response.body.asString()).isEqualTo("<svg>kept</svg>")
        assertThat(response.header("Cache-Control")).isEqualTo("public, max-age=31536000, immutable")
    }

    @Test
    fun `an invalid token is refused on the public profile`() {
        recordedUser("public-profile-subject-3", "flora_nivalis")

        get("/api/v1/user-profiles/public-profile-subject-3", "not-a-registered-token")
            .then()
            .statusCode(401)
    }
}
