package org.plantaludum.base.server.ratelimit

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import io.github.bucket4j.Bucket
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.filter.OncePerRequestFilter
import java.util.concurrent.TimeUnit

/**
 * Limits `GET /api/v1/observations/random-images`, the only public route that any visitor can call
 * in a loop, to [RandomImagesRateLimitProperties.requests] per period and per client address.
 * Every other request passes through untouched.
 *
 * The buckets live in the memory of this server instance, so several instances each apply their
 * own limit. The client address is [HttpServletRequest.getRemoteAddr]: behind a reverse proxy it is
 * the address of the proxy for every client unless `server.forward-headers-strategy` is set.
 */
class RandomImagesRateLimitFilter(
    private val properties: RandomImagesRateLimitProperties,
) : OncePerRequestFilter() {

    private val buckets: Cache<String, Bucket> = Caffeine.newBuilder()
        .maximumSize(properties.maxClients)
        .expireAfterAccess(properties.idleExpiry)
        .build()

    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        request.method != HttpMethod.GET.name() || request.requestURI.removePrefix(request.contextPath) != PATH

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val probe = buckets.get(request.remoteAddr) { newBucket() }.tryConsumeAndReturnRemaining(1)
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
            """{"code":"TOO_MANY_REQUESTS","message":"Too many requests for random images, retry in $retryAfterSeconds s.","metadata":{}}""",
        )
    }

    private fun newBucket(): Bucket = Bucket.builder()
        .addLimit { limit -> limit.capacity(properties.requests).refillGreedy(properties.requests, properties.period) }
        .build()

    companion object {
        const val PATH = "/api/v1/observations/random-images"
        private val SECOND_NANOS = TimeUnit.SECONDS.toNanos(1)
    }
}
