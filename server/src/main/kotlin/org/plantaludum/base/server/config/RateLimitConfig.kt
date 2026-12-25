package org.plantaludum.base.server.config

import org.plantaludum.base.server.ratelimit.FeedbackRateLimitProperties
import org.plantaludum.base.server.ratelimit.RandomImagesRateLimitFilter
import org.plantaludum.base.server.ratelimit.RandomImagesRateLimitProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

@Configuration
@Profile("!cli")
@EnableConfigurationProperties(RandomImagesRateLimitProperties::class, FeedbackRateLimitProperties::class)
class RateLimitConfig {

    /**
     * Runs before the Spring Security filter chain, so that a caller over the limit is refused
     * whether it sends a token or not, and before the token is decoded.
     */
    @Bean
    fun randomImagesRateLimitFilter(properties: RandomImagesRateLimitProperties): FilterRegistrationBean<RandomImagesRateLimitFilter> =
        FilterRegistrationBean(RandomImagesRateLimitFilter(properties)).apply {
            urlPatterns = listOf(RandomImagesRateLimitFilter.PATH)
            order = SecurityFilterProperties.DEFAULT_FILTER_ORDER - 1
        }
}
