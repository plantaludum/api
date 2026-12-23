package org.plantaludum.base.user.adapter.out.keycloak

import arrow.core.Either
import arrow.core.raise.either
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.plantaludum.base.user.application.port.out.DirectoryUser
import org.plantaludum.base.user.application.port.out.KeycloakDirectoryPort
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Read-only client of the Keycloak admin REST API for the profile catch-up.
 *
 * Authenticates as the confidential client's service account (`client_credentials`), caching the
 * access token until shortly before it expires. Needs only the `realm-management` roles
 * `view-users` and `view-events`.
 *
 * On Keycloak 26.0.1, `dateFrom` accepts only a **day** (`yyyy-MM-dd`; epoch ms is rejected) and
 * events come newest first. The query therefore asks from the UTC day before `since`, and the
 * exact bound is applied client-side on each event's `time`.
 *
 * Never logs the secret nor a token; failures surface as [ServerError] with the HTTP status only.
 */
internal class KeycloakAdminDirectory(
    baseUrl: String,
    private val realm: String,
    private val clientId: String,
    private val clientSecret: String,
    private val clock: Clock = Clock.systemUTC(),
    restClientBuilder: RestClient.Builder = RestClient.builder(),
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
) : KeycloakDirectoryPort {

    private val restClient: RestClient = restClientBuilder.baseUrl(baseUrl.trimEnd('/')).build()

    private val mapper = ObjectMapper()

    @Volatile
    private var cachedToken: Pair<String, Instant>? = null

    override suspend fun changedUserIdsSince(since: Instant): Either<WorkflowError, Set<String>> = withContextIO {
        either {
            val dateFrom = LocalDate.ofInstant(since, ZoneOffset.UTC).minusDays(1)
            val adminIds = collectEvents(
                "/admin/realms/{realm}/admin-events?resourceTypes=USER&dateFrom={dateFrom}",
                dateFrom,
                since,
            ) { event ->
                event.path("resourcePath").asText("").split('/')
                    .takeIf { it.size >= 2 && it[0] == "users" && it[1].isNotBlank() }?.get(1)
            }.bind()
            val selfServiceIds = collectEvents(
                "/admin/realms/{realm}/events?type=UPDATE_PROFILE&type=DELETE_ACCOUNT&dateFrom={dateFrom}",
                dateFrom,
                since,
            ) { event -> event.path("userId").asText("").takeIf { it.isNotBlank() } }.bind()
            adminIds + selfServiceIds
        }
    }

    override suspend fun findUser(id: String): Either<WorkflowError, DirectoryUser?> = withContextIO {
        either {
            val body = get("/admin/realms/{realm}/users/{id}", realm, id, notFoundIsNull = true).bind()
                ?: return@either null
            body.toDirectoryUser()
        }
    }

    override suspend fun listUsers(first: Int, max: Int): Either<WorkflowError, List<DirectoryUser>> = withContextIO {
        either {
            val body = get(
                "/admin/realms/{realm}/users?first={first}&max={max}&briefRepresentation=true", realm, first, max,
            ).bind()
            body?.mapNotNull { it.toDirectoryUser() }.orEmpty()
        }
    }

    /** Pages newest-first events until a short page or an event older than [since]. */
    private fun collectEvents(
        template: String,
        dateFrom: LocalDate,
        since: Instant,
        idOf: (JsonNode) -> String?,
    ): Either<WorkflowError, Set<String>> = either {
        val ids = mutableSetOf<String>()
        var first = 0
        while (true) {
            val page = get("$template&first={first}&max={max}", realm, dateFrom, first, pageSize)
                .bind()?.toList().orEmpty()
            var reachedOlder = false
            for (event in page) {
                val time = Instant.ofEpochMilli(event.path("time").asLong(0))
                if (time.isBefore(since)) { reachedOlder = true; continue }
                idOf(event)?.let(ids::add)
            }
            if (page.size < pageSize || reachedOlder) break
            first += pageSize
        }
        ids
    }

    private fun JsonNode.toDirectoryUser(): DirectoryUser? {
        val id = path("id").asText("")
        val username = path("username").asText("")
        if (id.isBlank() || username.isBlank()) return null
        val createdTimestamp = path("createdTimestamp").asLong(0)
        return DirectoryUser(id, username, createdTimestamp.takeIf { it > 0 }?.let(Instant::ofEpochMilli))
    }

    /**
     * Every changing part of the URL is a variable of [template], never text written into it. The
     * template is the `uri` label of the HTTP client metric: a user identifier or a page offset
     * written into it would create one time series per value.
     */
    private fun get(
        template: String,
        vararg variables: Any,
        notFoundIsNull: Boolean = false,
    ): Either<WorkflowError, JsonNode?> = either {
        val token = token().bind()
        try {
            val text = restClient.get()
                .uri(template, *variables)
                .header("Authorization", "Bearer $token")
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(String::class.java)
            text?.let { mapper.readTree(it) }
        } catch (ex: RestClientResponseException) {
            if (notFoundIsNull && ex.statusCode == HttpStatusCode.valueOf(404)) return@either null
            if (ex.statusCode.value() == 401) cachedToken = null
            raise(ServerError("Keycloak admin API ${template.substringBefore('?')} answered HTTP ${ex.statusCode.value()}"))
        } catch (ex: RestClientException) {
            raise(ServerError("Keycloak admin API unreachable: ${ex.javaClass.simpleName}"))
        }
    }

    private fun token(): Either<WorkflowError, String> = either {
        val now = clock.instant()
        cachedToken?.let { (value, expiresAt) -> if (now.isBefore(expiresAt)) return@either value }
        val form = listOf(
            "grant_type" to "client_credentials",
            "client_id" to clientId,
            "client_secret" to clientSecret,
        ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, StandardCharsets.UTF_8)}" }
        try {
            val text = restClient.post()
                .uri("/realms/{realm}/protocol/openid-connect/token", realm)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String::class.java)
            val json = mapper.readTree(text.orEmpty())
            val value = json.path("access_token").asText("")
            if (value.isBlank()) raise(ServerError("Keycloak token endpoint returned no access_token"))
            // Refresh a little before expiry so an in-flight call never carries a dead token.
            val ttl = (json.path("expires_in").asLong(60) - 30).coerceAtLeast(5)
            cachedToken = value to now.plusSeconds(ttl)
            value
        } catch (ex: RestClientResponseException) {
            raise(ServerError("Keycloak token endpoint answered HTTP ${ex.statusCode.value()} (check client id/secret)"))
        } catch (ex: RestClientException) {
            raise(ServerError("Keycloak token endpoint unreachable: ${ex.javaClass.simpleName}"))
        }
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 100
    }
}
