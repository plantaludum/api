package org.plantaludum.api.sdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import org.plantaludum.api.sdk.model.AuthenticatedUser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val USER_JSON = """
{
  "id": "u-1",
  "email": "celestin@example.org",
  "emailVerified": true,
  "username": "celestin",
  "givenName": "Célestin",
  "familyName": "Besson",
  "roles": ["USER", "ADMIN"]
}
"""

private fun jsonEngine(capture: (HttpRequestData) -> Unit = {}) = MockEngine { request ->
    capture(request)
    respond(
        content = ByteReadChannel(USER_JSON),
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, "application/json"),
    )
}

class PlantaludumClientTest {

    @Test
    fun deserializesAuthenticatedUser() = runTest {
        val client = PlantaludumClient(engine = jsonEngine())

        val user: AuthenticatedUser = client.users.getUserInfo().body()

        assertEquals("u-1", user.id)
        assertEquals("celestin", user.username)
        assertTrue(AuthenticatedUser.Roles.ADMIN in user.roles)
        client.close()
    }

    @Test
    fun attachesBearerTokenWhenProviderGiven() = runTest {
        var authHeader: String? = null
        val client = PlantaludumClient(
            engine = jsonEngine { req -> authHeader = req.headers[HttpHeaders.Authorization] },
            tokenProvider = { "test-token" },
        )

        client.users.getUserInfo().body()

        assertEquals("Bearer test-token", authHeader)
        client.close()
    }

    @Test
    fun noAuthorizationHeaderWithoutProvider() = runTest {
        var authHeader: String? = "unset"
        val client = PlantaludumClient(
            engine = jsonEngine { req -> authHeader = req.headers[HttpHeaders.Authorization] },
        )

        client.users.getUserInfo().body()

        assertNull(authHeader)
        client.close()
    }
}
