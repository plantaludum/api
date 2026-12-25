package org.plantaludum.base.feedback.adapter.out.linear

import assertk.assertThat
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.plantaludum.base.feedback.application.port.out.IssueCreation
import org.plantaludum.base.feedback.domain.FeedbackIssue
import org.plantaludum.base.feedback.domain.FeedbackType
import org.plantaludum.base.feedback.domain.pendingFeedback
import org.plantaludum.base.feedback.domain.toIssue
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.ExpectedCount
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.ResponseCreator
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withException
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.net.SocketTimeoutException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64

class LinearIssueTrackerTest {

    private class MutableClock(var now: Instant) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?) = this
        override fun instant() = now
    }

    private val base = "http://linear.test"
    private val secret = "s3cr3t-value"
    private val clock = MutableClock(Instant.parse("2026-12-24T10:00:00Z"))
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val tracker = LinearIssueTracker(
        clientId = "client-1",
        clientSecret = secret,
        teamId = "team-1",
        projectId = "project-1",
        triageStateId = "state-triage",
        labelIds = mapOf(
            FeedbackType.IMPROVEMENT to "label-improvement",
            FeedbackType.IDEA to "label-idea",
            FeedbackType.BUG to "label-bug",
            FeedbackType.OTHER to "label-other",
        ),
        baseUrl = "$base/",
        restClientBuilder = builder,
        clock = clock,
    )

    private val issue: FeedbackIssue =
        pendingFeedback(type = "bug", message = "A private message.", contactEmail = "ada@example.org").toIssue()

    private fun create(issue: FeedbackIssue = this.issue): IssueCreation = runBlocking { tracker.create(issue) }

    private fun expectToken(token: String = "tok-1", expiresIn: Long = 2_591_999, times: ExpectedCount = ExpectedCount.once()) {
        server.expect(times, requestTo("$base/oauth/token"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder().encodeToString("client-1:$secret".toByteArray())))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
            .andExpect(content().string("grant_type=client_credentials&scope=read,issues:create"))
            .andRespond(withSuccess("""{"access_token":"$token","token_type":"Bearer","expires_in":$expiresIn}""", MediaType.APPLICATION_JSON))
    }

    private fun expectGraphql(token: String = "tok-1", response: ResponseCreator) {
        server.expect(requestTo("$base/graphql"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andRespond(response)
    }

    private fun created(identifier: String) = withSuccess(
        """{"data":{"issueCreate":{"success":true,"issue":{"identifier":"$identifier"}}}}""", MediaType.APPLICATION_JSON,
    )

    private fun graphqlError(extensions: String, status: HttpStatus = HttpStatus.BAD_REQUEST) =
        withStatus(status).contentType(MediaType.APPLICATION_JSON).body(
            """{"errors":[{"message":"Argument Validation Error: A private message.","extensions":$extensions}]}""",
        )

    @Test
    fun `the mutation carries the team, the project, the state, the label, the title and the description`() {
        expectToken()
        server.expect(requestTo("$base/graphql"))
            .andExpect(content().string(containsString("issueCreate(input: \$input)")))
            .andExpect(jsonPath("$.variables.input.teamId").value("team-1"))
            .andExpect(jsonPath("$.variables.input.projectId").value("project-1"))
            .andExpect(jsonPath("$.variables.input.stateId").value("state-triage"))
            .andExpect(jsonPath("$.variables.input.labelIds.length()").value(1))
            .andExpect(jsonPath("$.variables.input.labelIds[0]").value("label-bug"))
            .andExpect(jsonPath("$.variables.input.title").value("Bug: A private message."))
            .andExpect(jsonPath("$.variables.input.description").value(issue.description))
            .andRespond(created("PLANT-120"))

        assertThat(create()).isEqualTo(IssueCreation.Created("PLANT-120"))
        server.verify()
    }

    @Test
    fun `each type gets its own label`() {
        expectToken()
        server.expect(requestTo("$base/graphql"))
            .andExpect(jsonPath("$.variables.input.labelIds[0]").value("label-idea"))
            .andRespond(created("PLANT-121"))

        create(pendingFeedback(type = "idea").toIssue())
        server.verify()
    }

    @Test
    fun `one token request serves two issues`() {
        expectToken()
        expectGraphql(response = created("PLANT-1"))
        expectGraphql(response = created("PLANT-2"))

        assertThat(create()).isEqualTo(IssueCreation.Created("PLANT-1"))
        assertThat(create()).isEqualTo(IssueCreation.Created("PLANT-2"))
        server.verify()
    }

    @Test
    fun `a token is asked again 60 seconds before its expiry`() {
        expectToken(token = "tok-1", expiresIn = 3600)
        expectGraphql(token = "tok-1", response = created("PLANT-1"))
        expectGraphql(token = "tok-1", response = created("PLANT-2"))
        expectToken(token = "tok-2", expiresIn = 3600)
        expectGraphql(token = "tok-2", response = created("PLANT-3"))

        create()
        clock.now = clock.now.plusSeconds(3539)
        create()
        clock.now = clock.now.plusSeconds(1)
        assertThat(create()).isEqualTo(IssueCreation.Created("PLANT-3"))
        server.verify()
    }

    @Test
    fun `a 401 is a failure that can pass, and the next try asks for a new token`() {
        expectToken(token = "tok-1")
        expectGraphql(token = "tok-1", response = withStatus(HttpStatus.UNAUTHORIZED))
        expectToken(token = "tok-2")
        expectGraphql(token = "tok-2", response = created("PLANT-1"))

        assertThat(create()).isEqualTo(IssueCreation.Failed("http_401"))
        assertThat(create()).isEqualTo(IssueCreation.Created("PLANT-1"))
        server.verify()
    }

    @Test
    fun `an authentication error in the body drops the token too`() {
        expectToken(token = "tok-1")
        expectGraphql(token = "tok-1", response = graphqlError("""{"type":"authentication error","code":"AUTHENTICATION_ERROR"}"""))
        expectToken(token = "tok-2")
        expectGraphql(token = "tok-2", response = created("PLANT-1"))

        assertThat(create()).isEqualTo(IssueCreation.Failed("AUTHENTICATION_ERROR"))
        assertThat(create()).isEqualTo(IssueCreation.Created("PLANT-1"))
        server.verify()
    }

    @Test
    fun `a refused client secret is a failure that can pass`() {
        server.expect(requestTo("$base/oauth/token"))
            .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("""{"error":"invalid_client","error_description":"$secret"}"""))

        assertThat(create()).isEqualTo(IssueCreation.Failed("token_http_401"))
        server.verify()
    }

    @Test
    fun `a 5xx is a failure that can pass`() {
        expectToken()
        expectGraphql(response = withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("upstream: A private message."))

        assertThat(create()).isEqualTo(IssueCreation.Failed("http_503"))
    }

    @Test
    fun `a timeout is a failure that can pass`() {
        expectToken()
        expectGraphql(response = withException(SocketTimeoutException("Read timed out")))

        assertThat(create()).isEqualTo(IssueCreation.Failed("ResourceAccessException"))
    }

    @Test
    fun `a rate limit is a failure that can pass, with the delay Linear asks`() {
        expectToken()
        expectGraphql(
            response = graphqlError("""{"code":"RATELIMITED"}""", HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "120"),
        )

        assertThat(create()).isEqualTo(IssueCreation.Failed("RATELIMITED", Duration.ofSeconds(120)))
    }

    @Test
    fun `an input error is a refusal, whatever the status`() {
        expectToken()
        expectGraphql(response = graphqlError("""{"type":"invalid input","code":"INPUT_ERROR","userError":true}"""))
        expectGraphql(
            response = withSuccess(
                """{"errors":[{"message":"A private message.","extensions":{"type":"invalid input"}}],"data":null}""",
                MediaType.APPLICATION_JSON,
            ),
        )

        assertThat(create()).isEqualTo(IssueCreation.Refused("INPUT_ERROR"))
        assertThat(create()).isEqualTo(IssueCreation.Refused("invalid_input"))
    }

    @Test
    fun `an unknown error, a malformed query and an answer without an issue are failures that can pass`() {
        expectToken()
        expectGraphql(response = graphqlError("""{"type":"something new","code":"SOMETHING_NEW"}"""))
        expectGraphql(response = graphqlError("""{"type":"graphql error","code":"GRAPHQL_VALIDATION_FAILED"}"""))
        expectGraphql(response = graphqlError("""{}"""))
        expectGraphql(response = withSuccess("""{"data":{"issueCreate":{"success":false,"issue":null}}}""", MediaType.APPLICATION_JSON))
        expectGraphql(response = withSuccess("not json", MediaType.TEXT_PLAIN))

        assertThat(create()).isEqualTo(IssueCreation.Failed("SOMETHING_NEW"))
        assertThat(create()).isEqualTo(IssueCreation.Failed("GRAPHQL_VALIDATION_FAILED"))
        assertThat(create()).isEqualTo(IssueCreation.Failed("graphql_error"))
        assertThat(create()).isEqualTo(IssueCreation.Failed("no_issue_in_answer"))
        assertThat(create()).isEqualTo(IssueCreation.Failed("no_issue_in_answer"))
    }

    @Test
    fun `no result holds the secret, the token, the message or the email`() {
        expectToken(token = "tok-private")
        expectGraphql(token = "tok-private", response = graphqlError("""{"type":"A private message. ada@example.org","code":"tok-private $secret"}"""))
        expectGraphql(token = "tok-private", response = graphqlError("""{"type":"invalid input","code":"A private message."}"""))
        expectGraphql(token = "tok-private", response = withStatus(HttpStatus.BAD_GATEWAY).body("A private message. ada@example.org tok-private"))

        val results = listOf(create(), create(), create())

        assertThat(results[1]).isInstanceOf(IssueCreation.Refused::class)
        results.forEach { result ->
            val text = result.toString()
            listOf(secret, "tok-private", "private message", "ada@example.org").forEach { assertThat(text).doesNotContain(it) }
        }
    }
}
