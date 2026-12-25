package org.plantaludum.base.server.ratelimit

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import io.github.bucket4j.Bucket
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter
import java.util.concurrent.TimeUnit

/**
 * Limits `POST /api/v1/feedback` to [FeedbackRateLimitProperties.requests] per period, per account
 * for a caller with a valid token and per client address otherwise. Every other request passes
 * through untouched.
 *
 * It must run after the filter that authenticates the bearer token, which is the only way to know
 * the account. A request with an invalid token never reaches it: that filter has already answered
 * `401`. A request counts before its content is read, so a request refused for its content counts
 * too.
 *
 * The buckets live in the memory of this server instance, so several instances each apply their
 * own limit. The client address is [HttpServletRequest.getRemoteAddr]: behind a reverse proxy it is
 * the address of the proxy for every client unless `server.forward-headers-strategy` is set.
 */
class FeedbackRateLimitFilter(
    private val properties: FeedbackRateLimitProperties,
) : OncePerRequestFilter() {

    private val buckets: Cache<String, Bucket> = Caffeine.newBuilder()
        .maximumSize(properties.maxClients)
        .expireAfterAccess(properties.idleExpiry)
        .build()

    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        request.method != HttpMethod.POST.name() || request.requestURI.removePrefix(request.contextPath) != PATH

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val probe = buckets.get(callerKey(request)) { newBucket() }.tryConsumeAndReturnRemaining(1)
        if (probe.isConsumed) {
            chain.doFilter(request, response)
            return
        }
        val retryAfterSeconds = TimeUnit.NANOSECONDS.toSeconds(probe.nanosToWaitForRefill + SECOND_NANOS - 1).coerceAtLeast(1)
        response.status = HttpStatus.TOO_MANY_REQUESTS.value()
        response.setHeader(HttpHeaders.RETRY_AFTER, retryAfterSeconds.toString())
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.characterEncoding = Charsets.UTF_8.name()
        response.writer.write(
            """{"code":"TOO_MANY_REQUESTS","message":"Too many feedback requests, retry in $retryAfterSeconds s.","metadata":{}}""",
        )
    }

    // The two prefixes keep an account identifier and an address in separate key spaces.
    private fun callerKey(request: HttpServletRequest): String {
        val caller = SecurityContextHolder.getContext().authentication?.principal as? AuthenticatedUser
        return if (caller != null) "account:${caller.id}" else "address:${request.remoteAddr}"
    }

    // The whole allowance comes back at once, one period after the first request. A greedy refill
    // would give one request back every period / requests, and let more than `requests` through
    // within one period.
    private fun newBucket(): Bucket = Bucket.builder()
        .addLimit { limit -> limit.capacity(properties.requests).refillIntervally(properties.requests, properties.period) }
        .build()

    companion object {
        const val PATH = "/api/v1/feedback"
        private val SECOND_NANOS = TimeUnit.SECONDS.toNanos(1)
    }
}
