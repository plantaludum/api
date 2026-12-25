package org.plantaludum.base.feedback.adapter.out.linear

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.plantaludum.base.feedback.application.port.out.IssueCreation
import org.plantaludum.base.feedback.application.port.out.IssueTrackerPort
import org.plantaludum.base.feedback.domain.FeedbackIssue
import org.plantaludum.base.feedback.domain.FeedbackType
import org.plantaludum.common.ext.withContextIO
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Creates issues in Linear as an OAuth application, with a `client_credentials` token. Such a
 * token has no refresh token: it is kept until shortly before its expiry, and dropped when Linear
 * answers `401`, because Linear can revoke it earlier.
 *
 * An issue created without a state takes a default state of its team, so the state is always sent.
 *
 * An answer is a refusal of the content only when Linear names it as an input error. Every other
 * failure, known or not, is tried again: an unknown error must never drop a feedback.
 *
 * Nothing Linear answers is copied into an [IssueCreation]: its error texts can quote the title of
 * the issue, and its token answer holds the token.
 */
internal class LinearIssueTracker(
    private val clientId: String,
    private val clientSecret: String,
    private val teamId: String,
    private val projectId: String,
    private val triageStateId: String,
    private val labelIds: Map<FeedbackType, String>,
    baseUrl: String,
    restClientBuilder: RestClient.Builder,
    private val clock: Clock = Clock.systemUTC(),
) : IssueTrackerPort {

    private val restClient: RestClient = restClientBuilder.baseUrl(baseUrl.trimEnd('/')).build()

    private val mapper = ObjectMapper()

    @Volatile
    private var cachedToken: Pair<String, Instant>? = null

    override suspend fun create(issue: FeedbackIssue): IssueCreation = withContextIO {
        val labelId = labelIds[issue.type] ?: return@withContextIO IssueCreation.Failed("label_not_configured")
        when (val token = token()) {
            is Token.Unavailable -> IssueCreation.Failed(token.reason)
            is Token.Available -> createWith(token.value, issue, labelId)
        }
    }

    private fun createWith(token: String, issue: FeedbackIssue, labelId: String): IssueCreation {
        val body = mapper.writeValueAsString(
            mapOf(
                "query" to ISSUE_CREATE,
                "variables" to mapOf(
                    "input" to mapOf(
                        "teamId" to teamId,
                        "projectId" to projectId,
                        "stateId" to triageStateId,
                        "labelIds" to listOf(labelId),
                        "title" to issue.title,
                        "description" to issue.description,
                    ),
                ),
            ),
        )
        return try {
            val text = restClient.post()
                .uri(GRAPHQL_PATH)
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String::class.java)
            sort(parse(text), retryAfter = null) ?: IssueCreation.Failed("no_issue_in_answer")
        } catch (ex: RestClientResponseException) {
            val status = ex.statusCode.value()
            if (status == 401) cachedToken = null
            val retryAfter = retryAfter(ex.responseHeaders)
            // Linear answers a GraphQL error with an HTTP error status too, so the body decides
            // first and the status is the fallback.
            sort(parse(ex.responseBodyAsString), retryAfter) ?: IssueCreation.Failed("http_$status", retryAfter)
        } catch (ex: RestClientException) {
            IssueCreation.Failed(ex.javaClass.simpleName)
        }
    }

    /** Null when [answer] holds neither an issue nor an error. */
    private fun sort(answer: JsonNode?, retryAfter: Duration?): IssueCreation? {
        if (answer == null) return null
        val errors = answer.path("errors")
        if (errors.isArray && !errors.isEmpty) {
            val extensions = errors.map { it.path("extensions") }
            val codes = extensions.map { it.path("code").asText("") }
            val types = extensions.map { it.path("type").asText("") }
            return when {
                codes.any { it in TRANSIENT_CODES } || types.any { it in TRANSIENT_TYPES } -> {
                    if (codes.any { it == AUTHENTICATION_CODE } || types.any { it == AUTHENTICATION_TYPE }) cachedToken = null
                    IssueCreation.Failed(reason(codes, types), retryAfter)
                }
                codes.any { it in INPUT_CODES } || types.any { it in INPUT_TYPES } -> IssueCreation.Refused(reason(codes, types))
                else -> IssueCreation.Failed(reason(codes, types), retryAfter)
            }
        }
        val created = answer.path("data").path("issueCreate")
        val identifier = created.path("issue").path("identifier").asText("")
        return if (created.path("success").asBoolean(false) && identifier.isNotBlank()) {
            IssueCreation.Created(identifier)
        } else {
            null
        }
    }

    // A code or a type of Linear is a short constant. Anything else is replaced, so that no free
    // text of an answer becomes a reason.
    private fun reason(codes: List<String>, types: List<String>): String =
        (codes + types).firstOrNull { it.isNotBlank() && REASON.matches(it) }?.replace(' ', '_') ?: "graphql_error"

    private fun parse(text: String?): JsonNode? =
        try {
            text?.takeIf { it.isNotBlank() }?.let(mapper::readTree)
        } catch (_: Exception) {
            null
        }

    private fun retryAfter(headers: HttpHeaders?): Duration? =
        headers?.getFirst(HttpHeaders.RETRY_AFTER)?.trim()?.toLongOrNull()?.takeIf { it > 0 }?.let(Duration::ofSeconds)

    private fun token(): Token {
        val now = clock.instant()
        cachedToken?.let { (value, expiresAt) -> if (now.isBefore(expiresAt)) return Token.Available(value) }
        return try {
            val text = restClient.post()
                .uri(TOKEN_PATH)
                .headers { it.setBasicAuth(clientId, clientSecret) }
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body("grant_type=client_credentials&scope=read,issues:create")
                .retrieve()
                .body(String::class.java)
            val json = parse(text)
            val value = json?.path("access_token")?.asText("").orEmpty()
            if (value.isBlank()) return Token.Unavailable("token_missing_in_answer")
            val lifetime = (json!!.path("expires_in").asLong(0) - EXPIRY_MARGIN_SECONDS).coerceAtLeast(0)
            cachedToken = value to now.plusSeconds(lifetime)
            Token.Available(value)
        } catch (ex: RestClientResponseException) {
            Token.Unavailable("token_http_${ex.statusCode.value()}")
        } catch (ex: RestClientException) {
            Token.Unavailable("token_${ex.javaClass.simpleName}")
        }
    }

    private sealed interface Token {
        data class Available(val value: String) : Token {
            override fun toString(): String = "Available(<token>)"
        }

        data class Unavailable(val reason: String) : Token
    }

    companion object {
        /** One call must end well before the lease of the feedback it forwards does. */
        fun requestFactory(): ClientHttpRequestFactory = SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(Duration.ofSeconds(5))
            setReadTimeout(Duration.ofSeconds(15))
        }

        private const val TOKEN_PATH = "/oauth/token"
        private const val GRAPHQL_PATH = "/graphql"

        /** A token is renewed this long before Linear says it expires. */
        private const val EXPIRY_MARGIN_SECONDS = 60L

        private const val ISSUE_CREATE =
            "mutation IssueCreate(\$input: IssueCreateInput!) { issueCreate(input: \$input) { success issue { identifier } } }"

        private const val AUTHENTICATION_CODE = "AUTHENTICATION_ERROR"
        private const val AUTHENTICATION_TYPE = "authentication error"

        // `RATELIMITED` is the code of the Linear documentation. The other names are the error
        // types of the Linear TypeScript SDK, which the documentation does not list.
        private val TRANSIENT_CODES = setOf("RATELIMITED", AUTHENTICATION_CODE, "FORBIDDEN", "INTERNAL_SERVER_ERROR")
        private val TRANSIENT_TYPES = setOf(
            "ratelimited", AUTHENTICATION_TYPE, "forbidden", "internal error", "network error", "lock timeout",
            "usage limit exceeded", "feature not accessible", "bootstrap error", "unknown", "other",
        )
        // A malformed query (`graphql error`) is left out on purpose: it is a defect of this client,
        // not of one feedback, and a refusal would set every feedback aside.
        private val INPUT_CODES = setOf("INPUT_ERROR", "BAD_USER_INPUT")
        private val INPUT_TYPES = setOf("invalid input", "user error")

        private val REASON = Regex("[A-Za-z_ ]{1,40}")
    }
}
