package org.plantaludum.base.user.adapter.`in`.web.api.v1

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.adapter.`in`.web.V1UserProfilePaths
import org.plantaludum.base.user.application.port.`in`.GetUserAvatar
import org.plantaludum.base.user.application.port.`in`.UserAvatarGenerationFailedError
import org.plantaludum.base.user.application.port.`in`.UserAvatarImage
import org.plantaludum.base.user.application.port.`in`.UserProfileNotFoundError
import org.plantaludum.common.application.error.ApplicationError
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity

class UserProfileControllerAvatarTest {

    private val userId = "3f8b1c2d-1e2a-4c3b-9d4e-5f6a7b8c9d0e"
    private val image = UserAvatarImage(svg = "<svg>é</svg>", revision = 3)

    private fun controller(avatar: GetUserAvatar) = UserProfileController(
        getOwnUserProfile = { error("not used") },
        getUserProfile = { error("not used") },
        getUserAvatar = avatar,
    )

    private fun getAvatar(revision: String?, avatar: GetUserAvatar = GetUserAvatar { Either.Right(image) }): ResponseEntity<*> =
        runBlocking { controller(avatar).getAvatar(userId, revision) }

    @Test
    fun `the current revision may be cached for one year without asking again`() {
        val response = getAvatar(revision = "3")

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.headers.getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("public, max-age=31536000, immutable")
        assertThat(response.headers.contentType).isEqualTo(MediaType.parseMediaType("image/svg+xml"))
        assertThat(String(response.body as ByteArray, Charsets.UTF_8)).isEqualTo("<svg>é</svg>")
    }

    @Test
    fun `a request without a revision gets the current image and must ask again`() {
        val response = getAvatar(revision = null)

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.headers.getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-cache")
        assertThat(String(response.body as ByteArray, Charsets.UTF_8)).isEqualTo("<svg>é</svg>")
    }

    @Test
    fun `a former or malformed revision gets the current image and must ask again`() {
        for (revision in listOf("2", "4", "03", "abc", "")) {
            val response = getAvatar(revision)

            assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
            assertThat(response.headers.getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-cache")
            assertThat(String(response.body as ByteArray, Charsets.UTF_8)).isEqualTo("<svg>é</svg>")
        }
    }

    @Test
    fun `an error is answered as JSON with its status`() {
        val notFound = getAvatar("3") { Either.Left(UserProfileNotFoundError("none")) }
        val failed = getAvatar("3") { Either.Left(UserAvatarGenerationFailedError("none")) }

        assertThat(notFound.statusCode).isEqualTo(HttpStatus.NOT_FOUND)
        assertThat(notFound.headers.contentType).isEqualTo(MediaType.APPLICATION_JSON)
        assertThat((notFound.body as ApplicationError).code).isEqualTo("USER_PROFILE_NOT_FOUND")
        assertThat(failed.statusCode).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat((failed.body as ApplicationError).code).isEqualTo("USER_AVATAR_GENERATION_FAILED")
    }

    @Test
    fun `the address of an avatar is the path of the image with its revision`() {
        assertThat(V1UserProfilePaths.avatarUrl(userId, 3)).isEqualTo("/api/v1/user-profiles/$userId/avatar?v=3")
        assertThat(V1UserProfilePaths.avatarUrl("auth0|abc.def_1", 1)).isEqualTo("/api/v1/user-profiles/auth0%7Cabc.def_1/avatar?v=1")
    }
}
