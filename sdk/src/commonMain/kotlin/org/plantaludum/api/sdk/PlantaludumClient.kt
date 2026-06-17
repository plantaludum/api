package org.plantaludum.api.sdk

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import org.plantaludum.api.sdk.api.TestControllerApi
import org.plantaludum.api.sdk.api.UserControllerApi

/**
 * Convenience entry point to the Plantaludum API, for Kotlin Multiplatform.
 *
 * It wires every API group to a single shared Ktor [HttpClient] and the API base
 * URL. Each generated endpoint is a `suspend` function returning a Ktor
 * `HttpResponse<T>`; call `.body()` to get the deserialized payload.
 *
 * ```kotlin
 * val api = PlantaludumClient(
 *     baseUrl = "https://api.plantaludum.org",
 *     tokenProvider = { tokenStore.accessToken() },
 * )
 * val me = api.user.getUserInfo().body()
 * api.close()
 * ```
 *
 * On each platform the matching Ktor engine is picked up automatically from the
 * classpath (OkHttp on JVM/Android, Darwin/NSURLSession on iOS). Pass an explicit
 * [engine] to override it (e.g. a mock engine in tests), or [configure] to tweak
 * the shared client (timeouts, logging, …).
 *
 * Authentication: the Plantaludum API is protected by Keycloak-issued bearer
 * tokens. Supply a [tokenProvider] and the client installs Ktor's Bearer auth,
 * calling the provider to obtain (and lazily refresh) the `Authorization` header
 * on each request. When [tokenProvider] is `null` no auth is attached — use that
 * for the public endpoints, or wire your own scheme via [configure].
 *
 * The client owns the [HttpClient]; call [close] when done (or reuse a single
 * instance for the lifetime of the app to benefit from connection pooling).
 *
 * @param engine Ktor engine to use; when null the platform default is used.
 * @param baseUrl host root of the Plantaludum API (defaults to local dev).
 * @param tokenProvider supplies the current bearer access token, or null for none.
 * @param configure extra configuration applied to the shared [HttpClient].
 */
open class PlantaludumClient(
    engine: HttpClientEngine? = null,
    baseUrl: String = DEFAULT_BASE_URL,
    tokenProvider: (suspend () -> String?)? = null,
    configure: (HttpClientConfig<*>.() -> Unit)? = null,
) {
    private val root: String = baseUrl.trimEnd('/')

    /** JSON configuration shared by every API. */
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** The shared Ktor client used by every API group. */
    val httpClient: HttpClient = run {
        val block: HttpClientConfig<*>.() -> Unit = {
            install(ContentNegotiation) { json(this@PlantaludumClient.json) }
            install(UserAgent) { agent = USER_AGENT }
            if (tokenProvider != null) {
                install(Auth) {
                    bearer {
                        loadTokens {
                            tokenProvider()?.let { BearerTokens(it, "") }
                        }
                        // Re-invoke the provider when a request comes back 401.
                        refreshTokens {
                            tokenProvider()?.let { BearerTokens(it, "") }
                        }
                    }
                }
            }
            configure?.invoke(this)
        }
        if (engine != null) HttpClient(engine, block) else HttpClient(block)
    }

    /** Authenticated user information (`/api/user/...`). */
    val user: UserControllerApi by lazy { UserControllerApi(root, httpClient) }

    /** Test/sandbox endpoints (`/api/test/...`). */
    val test: TestControllerApi by lazy { TestControllerApi(root, httpClient) }

    /** Releases the underlying [HttpClient] and its resources. */
    fun close() {
        httpClient.close()
    }

    companion object {
        /** Default API host root (local development). */
        const val DEFAULT_BASE_URL: String = "http://localhost:8080"

        /** `User-Agent` sent with every request. */
        const val USER_AGENT: String = "plantaludum-api-kotlin-sdk (+https://github.com/plantaludum/api)"
    }
}
