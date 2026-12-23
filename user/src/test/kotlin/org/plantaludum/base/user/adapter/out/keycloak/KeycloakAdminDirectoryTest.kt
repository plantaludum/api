package org.plantaludum.base.user.adapter.out.keycloak

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.application.port.out.DirectoryUser
import org.plantaludum.common.observability.ObservationRecorder
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.ExpectedCount
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Response shapes are those of Keycloak 26.0.1 (newest-first events, day-only `dateFrom`). */
class KeycloakAdminDirectoryTest {

    private val base = "http://kc.test"
    private val now = Instant.parse("2026-12-07T10:00:00Z")
    private val observations = ObservationRecorder()
    private val builder = RestClient.builder().baseUrl(base).observationRegistry(observations.registry)
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val directory = KeycloakAdminDirectory(
        baseUrl = base, realm = "plantaludum", clientId = "plantaludum-sync", clientSecret = "s3cr3t",
        clock = Clock.fixed(now, ZoneOffset.UTC), restClientBuilder = builder, pageSize = 2,
    )

    private fun expectToken(times: ExpectedCount = ExpectedCount.once()) {
        server.expect(times, requestTo("$base/realms/plantaludum/protocol/openid-connect/token"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("grant_type=client_credentials")))
            .andRespond(withSuccess("""{"access_token":"tok-1","expires_in":300}""", MediaType.APPLICATION_JSON))
    }

    @Test
    fun `the token is obtained once then reused`() = runBlocking {
        expectToken()
        repeat(2) {
            server.expect(requestTo("$base/admin/realms/plantaludum/users?first=0&max=2&briefRepresentation=true"))
                .andExpect(header("Authorization", "Bearer tok-1"))
                .andRespond(withSuccess("""[{"id":"u-1","username":"alice"}]""", MediaType.APPLICATION_JSON))
        }
        repeat(2) { assertThat(directory.listUsers(0, 2)).isEqualTo(Either.Right(listOf(DirectoryUser("u-1", "alice")))) }
        server.verify()
    }

    @Test
    fun `events are paged newest first, asked from the previous UTC day and bounded on time`() = runBlocking {
        val since = now.minusSeconds(120)
        expectToken()
        val adminPath = "$base/admin/realms/plantaludum/admin-events?resourceTypes=USER&dateFrom=2026-12-06"
        server.expect(requestTo("$adminPath&first=0&max=2")).andRespond(
            withSuccess(
                """[{"time":${now.minusSeconds(10).toEpochMilli()},"operationType":"UPDATE","resourceType":"USER","resourcePath":"users/u-1"},
                    {"time":${now.minusSeconds(20).toEpochMilli()},"operationType":"DELETE","resourceType":"USER","resourcePath":"users/u-2"}]""",
                MediaType.APPLICATION_JSON,
            ),
        )
        server.expect(requestTo("$adminPath&first=2&max=2")).andRespond(
            withSuccess(
                """[{"time":${now.minusSeconds(30).toEpochMilli()},"operationType":"CREATE","resourceType":"USER","resourcePath":"users/u-3/role-mappings"},
                    {"time":${now.minusSeconds(3600).toEpochMilli()},"operationType":"UPDATE","resourceType":"USER","resourcePath":"users/u-old"}]""",
                MediaType.APPLICATION_JSON,
            ),
        )
        server.expect(requestTo("$base/admin/realms/plantaludum/events?type=UPDATE_PROFILE&type=DELETE_ACCOUNT&dateFrom=2026-12-06&first=0&max=2"))
            .andRespond(
                withSuccess(
                    """[{"time":${now.minusSeconds(5).toEpochMilli()},"type":"UPDATE_PROFILE","userId":"u-4",
                        "details":{"updated_username":"x","previous_username":"y","context":"ACCOUNT"}}]""",
                    MediaType.APPLICATION_JSON,
                ),
            )

        val ids = (directory.changedUserIdsSince(since) as Either.Right).value

        assertThat(ids).isEqualTo(setOf("u-1", "u-2", "u-3", "u-4"))
        assertThat(ids).doesNotContain("u-old")
        server.verify()
    }

    @Test
    fun `a user carries its registration date, and none when Keycloak does not state it`() = runBlocking {
        expectToken()
        server.expect(requestTo("$base/admin/realms/plantaludum/users/u-1"))
            .andRespond(
                withSuccess("""{"id":"u-1","username":"alice","createdTimestamp":1773480600000}""", MediaType.APPLICATION_JSON),
            )
        server.expect(requestTo("$base/admin/realms/plantaludum/users/u-2"))
            .andRespond(withSuccess("""{"id":"u-2","username":"bob"}""", MediaType.APPLICATION_JSON))

        assertThat(directory.findUser("u-1"))
            .isEqualTo(Either.Right(DirectoryUser("u-1", "alice", Instant.parse("2026-03-14T09:30:00Z"))))
        assertThat(directory.findUser("u-2")).isEqualTo(Either.Right(DirectoryUser("u-2", "bob", null)))
    }

    @Test
    fun `a missing user is null`() = runBlocking {
        expectToken()
        server.expect(requestTo("$base/admin/realms/plantaludum/users/u-9"))
            .andRespond(withStatus(HttpStatus.NOT_FOUND).body("""{"error":"User not found"}""").contentType(MediaType.APPLICATION_JSON))
        assertThat((directory.findUser("u-9") as Either.Right).value).isNull()
    }

    @Test
    fun `a rejected secret is an error that never leaks the secret`() = runBlocking {
        server.expect(requestTo("$base/realms/plantaludum/protocol/openid-connect/token"))
            .andRespond(withStatus(HttpStatus.UNAUTHORIZED))
        val error = (directory.listUsers(0, 2) as Either.Left).value
        assertThat(error.message).contains("HTTP 401")
        assertThat(error.message.contains("s3cr3t")).isEqualTo(false)
    }

    @Test
    fun `a missing role and a server error surface as errors`() = runBlocking {
        expectToken()
        server.expect(requestTo("$base/admin/realms/plantaludum/users/u-1")).andRespond(withStatus(HttpStatus.FORBIDDEN))
        server.expect(requestTo("$base/admin/realms/plantaludum/users/u-2")).andRespond(withStatus(HttpStatus.BAD_GATEWAY))
        assertThat((directory.findUser("u-1") as Either.Left).value.message).contains("HTTP 403")
        assertThat((directory.findUser("u-2") as Either.Left).value.message).contains("HTTP 502")
        assertThat(server.let { it.verify(); true }).isTrue()
    }

    @Test
    fun `each call is one HTTP client observation whose labels hold no user id and no page offset`() = runBlocking {
        expectToken()
        server.expect(requestTo("$base/admin/realms/plantaludum/users/u-secret-id"))
            .andRespond(withSuccess("""{"id":"u-secret-id","username":"alice"}""", MediaType.APPLICATION_JSON))
        server.expect(requestTo("$base/admin/realms/plantaludum/users?first=40&max=2&briefRepresentation=true"))
            .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON))

        directory.findUser("u-secret-id")
        directory.listUsers(40, 2)

        val calls = observations.stopped("http.client.requests")
        assertThat(calls.map { it.labels["uri"] }).isEqualTo(
            listOf(
                "/realms/{realm}/protocol/openid-connect/token",
                "/admin/realms/{realm}/users/{id}",
                "/admin/realms/{realm}/users?first={first}&max={max}&briefRepresentation=true",
            ),
        )
        assertThat(calls.map { it.labels["status"] }).isEqualTo(listOf("200", "200", "200"))
        assertThat(calls.joinToString { it.labels.toString() }).doesNotContain("u-secret-id")
    }

    @Test
    fun `a user id is encoded as one path segment`() = runBlocking {
        expectToken()
        server.expect(requestTo("$base/admin/realms/plantaludum/users/a%2Fb%20c"))
            .andRespond(withStatus(HttpStatus.NOT_FOUND))
        assertThat((directory.findUser("a/b c") as Either.Right).value).isNull()
        server.verify()
    }
}
