package org.plantaludum.base.server.config

import org.plantaludum.base.server.ratelimit.ClientAddressRateLimit
import org.plantaludum.base.server.ratelimit.ClientAddressRateLimitFilter
import org.plantaludum.base.server.ratelimit.FeedbackRateLimitProperties
import org.plantaludum.base.server.ratelimit.PhotoSourcesRateLimitProperties
import org.plantaludum.base.server.ratelimit.RandomImagesRateLimitProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

@Configuration
@Profile("!cli")
@EnableConfigurationProperties(
    RandomImagesRateLimitProperties::class,
    PhotoSourcesRateLimitProperties::class,
    FeedbackRateLimitProperties::class,
)
class RateLimitConfig {

    @Bean
    fun randomImagesRateLimitFilter(properties: RandomImagesRateLimitProperties): FilterRegistrationBean<ClientAddressRateLimitFilter> =
        beforeSecurity(ClientAddressRateLimitFilter.RANDOM_IMAGES_PATH, "random images", properties)

    @Bean
    fun photoSourcesRateLimitFilter(properties: PhotoSourcesRateLimitProperties): FilterRegistrationBean<ClientAddressRateLimitFilter> =
        beforeSecurity(ClientAddressRateLimitFilter.PHOTO_SOURCES_PATH, "photo sources", properties)

    /**
     * Runs before the Spring Security filter chain, so that a caller over the limit is refused
     * whether it sends a token or not, and before the token is decoded.
     */
    private fun beforeSecurity(path: String, subject: String, limit: ClientAddressRateLimit) =
        FilterRegistrationBean(ClientAddressRateLimitFilter(path, subject, limit)).apply {
            urlPatterns = listOf(path)
            order = SecurityFilterProperties.DEFAULT_FILTER_ORDER - 1
        }
}
