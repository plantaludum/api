package org.plantaludum.base.server.config

import org.plantaludum.base.server.observability.CallerIdentityFilter
import org.plantaludum.base.server.ratelimit.ClientAddressRateLimitFilter
import org.plantaludum.base.server.ratelimit.FeedbackRateLimitFilter
import org.plantaludum.base.server.ratelimit.FeedbackRateLimitProperties
import org.plantaludum.base.server.status.StatusController
import org.plantaludum.base.user.application.port.`in`.JwtAuthenticationConverter
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource


@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@Profile("!cli")
class SecurityConfig(
  private val jwtConverter: JwtAuthenticationConverter,
  private val feedbackRateLimit: FeedbackRateLimitProperties,
) {

  val log by LoggerDelegate()

  @Bean
  fun securityFilterChain(
    http: HttpSecurity,
  ): SecurityFilterChain {
    return http
      .csrf { it.disable() }
      .httpBasic { it.disable() }
      .cors {}
      .authorizeHttpRequests { it
        .requestMatchers("/api/test/**").permitAll()
        // Public quiz discovery: search is visibility-scoped in the query itself (anonymous -> GLOBAL
        // only), so it's safe unauthenticated. Must precede the /api/** rule (matched top-down).
        .requestMatchers(HttpMethod.GET, "/api/v1/quizzes/search").permitAll()
        // Public quiz detail: the use case applies the single-quiz read rule (anonymous -> GLOBAL
        // and official only) and answers 404 for an unreadable quiz. GET /api/v1/quizzes/{id} has
        // the same rule but stays authenticated: no client needs it anonymously, the
        // detail is the public read. Must precede the /api/** rule (matched top-down).
        .requestMatchers(HttpMethod.GET, "/api/v1/quizzes/*/detail").permitAll()
        // Public photos of a game: same read rule and same 404 as the detail. A POST only because
        // the ids of the photos already seen do not fit in a URL; it writes nothing. Must precede
        // the /api/** rule (matched top-down).
        .requestMatchers(HttpMethod.POST, "/api/v1/quizzes/*/game-photos").permitAll()
        // Public feed: like search, the query is visibility-scoped (anonymous -> GLOBAL only), so
        // it's safe unauthenticated. Must precede the /api/** rule (matched top-down).
        .requestMatchers(HttpMethod.GET, "/api/v1/feed").permitAll()
        // Public random photos: the route reads stored photos only, never GBIF, and is rate
        // limited per client address by a ClientAddressRateLimitFilter. Must precede the /api/**
        // rule (matched top-down).
        .requestMatchers(HttpMethod.GET, "/api/v1/observations/random-images").permitAll()
        // Public photo sources: the route lists the datasets to cite from stored data only, never
        // GBIF, the same for every caller, and has its own rate limit per client address. GET on
        // the exact path only. Must precede the /api/** rule (matched top-down).
        .requestMatchers(HttpMethod.GET, "/api/v1/observations/photo-sources").permitAll()
        // Public photos of a taxon: the route serves stored photos, the same for every caller, and
        // reaches GBIF only through a guarded background fetch, for a registered species that has
        // few photos. It has its own rate limit per client address. GET on this path only: the
        // other routes under /api/v1/observations/taxa/ stay closed. Must precede the /api/** rule
        // (matched top-down).
        .requestMatchers(HttpMethod.GET, "/api/v1/observations/taxa/*/photos").permitAll()
        // Public description of a taxon and public description schema: both read stored data only,
        // answer the same to every caller and hold nothing about a person. Each has its own rate
        // limit per client address (ClientAddressRateLimitFilter). GET on these paths only. Must
        // precede the /api/** rule (matched top-down).
        .requestMatchers(HttpMethod.GET, "/api/v1/taxons/*/description").permitAll()
        .requestMatchers(HttpMethod.GET, ClientAddressRateLimitFilter.DESCRIPTION_SCHEMA_PATH).permitAll()
        // Public read of a taxon and public read of its vernacular names: both read the referential
        // only, answer the same to every caller and hold nothing about a person. Each has its own
        // rate limit per client address (ClientAddressRateLimitFilter). The pattern of the taxon
        // read also matches the literal /search path, which reads the caller and needs a token, so
        // its rule comes first (matched top-down). All must precede the /api/** rule.
        .requestMatchers(HttpMethod.GET, "/api/v1/taxons/search").authenticated()
        .requestMatchers(HttpMethod.GET, "/api/v1/taxons/*").permitAll()
        .requestMatchers(HttpMethod.GET, "/api/v1/taxons/*/vernacular-names").permitAll()
        // Public profile of a user: the id, the username and the member-since date of an account,
        // the same for every caller. The literal /me path is the profile of the caller and needs a
        // token, so its rule comes first (matched top-down).
        .requestMatchers(HttpMethod.GET, "/api/v1/user-profiles/me").authenticated()
        .requestMatchers(HttpMethod.GET, "/api/v1/user-profiles/*").permitAll()
        // Public avatar image of a user: the same image for every caller. With the id "me", the
        // route answers 404, because "me" is not a valid account id.
        .requestMatchers(HttpMethod.GET, "/api/v1/user-profiles/*/avatar").permitAll()
        // Public play statistics of a user: the use case answers only for a user with a recorded
        // profile, and the same content to every caller. The pattern needs a user id segment, so
        // GET /api/v1/quiz-statistics, the statistics of the caller, stays behind the /api/** rule
        // and its USER role.
        .requestMatchers(HttpMethod.GET, "/api/v1/quiz-statistics/*").permitAll()
        // Public status: the route says only that the API answers, and a caller needs that answer
        // before it has a token or while it cannot get one. It reads nothing, so it gives nothing
        // away. GET only. Must precede the /api/** rule (matched top-down).
        .requestMatchers(HttpMethod.GET, StatusController.STATUS_PATH).permitAll()
        // Public feedback: the route only writes, it answers the same to every caller and returns
        // nothing that was stored, and FeedbackRateLimitFilter limits it per account and per
        // client address. Must precede the /api/** rule (matched top-down).
        .requestMatchers(HttpMethod.POST, FeedbackRateLimitFilter.PATH).permitAll()
        .requestMatchers("/api/**").authenticated()
        .requestMatchers("/error").permitAll() // required for proper error reporting back to client
        .requestMatchers("/actuator/**").permitAll()
        .requestMatchers(
          "/v3/api-docs/**",
          "/v3/api-docs.yaml",
          "/swagger-ui/**",
          "/swagger-ui.html"
        ).permitAll()
        .anyRequest().denyAll()
      }
      .sessionManagement { session ->
        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
      }
      .oauth2ResourceServer { oauth2 ->
        oauth2.jwt { jwt ->
          jwt.jwtAuthenticationConverter(jwtConverter)
        }
      }
      .addFilterAfter(CallerIdentityFilter(), BearerTokenAuthenticationFilter::class.java)
      // Built here and not as a bean: a filter bean would also be registered outside this chain,
      // where the caller is not known yet.
      .addFilterAfter(FeedbackRateLimitFilter(feedbackRateLimit), BearerTokenAuthenticationFilter::class.java)
      .build()
  }

  @Bean
  fun corsConfigurationSource(): CorsConfigurationSource {
    val configuration = CorsConfiguration()
    configuration.allowedOrigins = listOf("http://localhost:4040", "http://localhost:8080", "http://localhost:8090")
    configuration.allowedMethods = listOf("*")
    configuration.allowedHeaders = listOf("*")
    configuration.exposedHeaders = listOf("*")
    configuration.allowCredentials = true
    val source = UrlBasedCorsConfigurationSource()
    source.registerCorsConfiguration("/**", configuration)
    return source
  }
}

