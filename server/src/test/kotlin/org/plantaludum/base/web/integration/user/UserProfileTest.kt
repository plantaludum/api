package org.plantaludum.base.web.integration.user

import assertk.assertThat
import assertk.assertions.isBetween
import assertk.assertions.isEqualTo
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
}
