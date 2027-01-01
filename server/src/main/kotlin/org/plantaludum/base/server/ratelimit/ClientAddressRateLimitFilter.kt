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
import org.springframework.http.server.PathContainer
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.pattern.PathPatternParser
import java.util.concurrent.TimeUnit

/**
 * Limits `GET` on [path], a public route that any visitor can call in a loop, to
 * [ClientAddressRateLimit.requests] per period and per client address. Every other request passes
 * through untouched. Each instance of the filter has its own buckets, so two routes are counted
 * apart. [subject] names the limited content in the refusal message.
 *
 * [path] is a path pattern: `{name}` stands for one segment, and every value of it shares the
 * buckets. The request path is matched decoded, as the controllers match it: a path written with
 * percent-encoded letters reaches the same controller and must be counted too.
 *
 * The buckets live in the memory of this server instance, so several instances each apply their
 * own limit. The client address is [HttpServletRequest.getRemoteAddr]: behind a reverse proxy it is
 * the address of the proxy for every client unless `server.forward-headers-strategy` is set.
 */
class ClientAddressRateLimitFilter(
    path: String,
    private val subject: String,
    private val limit: ClientAddressRateLimit,
) : OncePerRequestFilter() {

    private val pattern = PathPatternParser.defaultInstance.parse(path)

    private val buckets: Cache<String, Bucket> = Caffeine.newBuilder()
        .maximumSize(limit.maxClients)
        .expireAfterAccess(limit.idleExpiry)
        .build()

    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        request.method != HttpMethod.GET.name() ||
            !pattern.matches(PathContainer.parsePath(request.requestURI.removePrefix(request.contextPath)))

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
            """{"code":"TOO_MANY_REQUESTS","message":"Too many requests for $subject, retry in $retryAfterSeconds s.","metadata":{}}""",
        )
    }

    private fun newBucket(): Bucket = Bucket.builder()
        .addLimit { bucket -> bucket.capacity(limit.requests).refillGreedy(limit.requests, limit.period) }
        .build()

    companion object {
        const val RANDOM_IMAGES_PATH = "/api/v1/observations/random-images"
        const val PHOTO_SOURCES_PATH = "/api/v1/observations/photo-sources"
        const val TAXON_PHOTOS_PATH = "/api/v1/observations/taxa/{taxonId}/photos"
        // `search` is left out because GET /api/v1/taxons/search is another route, which this
        // pattern would otherwise count as the read of a taxon.
        const val TAXON_READ_PATH = "/api/v1/taxons/{id:(?!search$).+}"
        const val TAXON_VERNACULAR_NAMES_PATH = "/api/v1/taxons/{id}/vernacular-names"
        const val TAXON_DESCRIPTION_PATH = "/api/v1/taxons/{id}/description"
        const val DESCRIPTION_SCHEMA_PATH = "/api/v1/description-schema"
        private val SECOND_NANOS = TimeUnit.SECONDS.toNanos(1)
    }
}
