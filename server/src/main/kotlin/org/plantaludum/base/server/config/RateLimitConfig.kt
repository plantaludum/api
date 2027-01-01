package org.plantaludum.base.server.config

import org.plantaludum.base.server.ratelimit.ClientAddressRateLimit
import org.plantaludum.base.server.ratelimit.ClientAddressRateLimitFilter
import org.plantaludum.base.server.ratelimit.DescriptionSchemaRateLimitProperties
import org.plantaludum.base.server.ratelimit.FeedbackRateLimitProperties
import org.plantaludum.base.server.ratelimit.PhotoSourcesRateLimitProperties
import org.plantaludum.base.server.ratelimit.RandomImagesRateLimitProperties
import org.plantaludum.base.server.ratelimit.TaxonDescriptionRateLimitProperties
import org.plantaludum.base.server.ratelimit.TaxonPhotosRateLimitProperties
import org.plantaludum.base.server.ratelimit.TaxonReadRateLimitProperties
import org.plantaludum.base.server.ratelimit.TaxonVernacularNamesRateLimitProperties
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
    TaxonPhotosRateLimitProperties::class,
    TaxonReadRateLimitProperties::class,
    TaxonVernacularNamesRateLimitProperties::class,
    TaxonDescriptionRateLimitProperties::class,
    DescriptionSchemaRateLimitProperties::class,
    FeedbackRateLimitProperties::class,
)
class RateLimitConfig {

    @Bean
    fun randomImagesRateLimitFilter(properties: RandomImagesRateLimitProperties): FilterRegistrationBean<ClientAddressRateLimitFilter> =
        beforeSecurity(ClientAddressRateLimitFilter.RANDOM_IMAGES_PATH, "random images", properties)

    @Bean
    fun photoSourcesRateLimitFilter(properties: PhotoSourcesRateLimitProperties): FilterRegistrationBean<ClientAddressRateLimitFilter> =
        beforeSecurity(ClientAddressRateLimitFilter.PHOTO_SOURCES_PATH, "photo sources", properties)

    @Bean
    fun taxonPhotosRateLimitFilter(properties: TaxonPhotosRateLimitProperties): FilterRegistrationBean<ClientAddressRateLimitFilter> =
        beforeSecurity(ClientAddressRateLimitFilter.TAXON_PHOTOS_PATH, "taxon photos", properties, mapping = "/api/v1/observations/taxa/*")

    @Bean
    fun taxonReadRateLimitFilter(properties: TaxonReadRateLimitProperties): FilterRegistrationBean<ClientAddressRateLimitFilter> =
        beforeSecurity(ClientAddressRateLimitFilter.TAXON_READ_PATH, "taxa", properties, mapping = "/api/v1/taxons/*")

    @Bean
    fun taxonVernacularNamesRateLimitFilter(properties: TaxonVernacularNamesRateLimitProperties): FilterRegistrationBean<ClientAddressRateLimitFilter> =
        beforeSecurity(ClientAddressRateLimitFilter.TAXON_VERNACULAR_NAMES_PATH, "vernacular names", properties, mapping = "/api/v1/taxons/*")

    @Bean
    fun taxonDescriptionRateLimitFilter(properties: TaxonDescriptionRateLimitProperties): FilterRegistrationBean<ClientAddressRateLimitFilter> =
        beforeSecurity(ClientAddressRateLimitFilter.TAXON_DESCRIPTION_PATH, "species descriptions", properties, mapping = "/api/v1/taxons/*")

    @Bean
    fun descriptionSchemaRateLimitFilter(properties: DescriptionSchemaRateLimitProperties): FilterRegistrationBean<ClientAddressRateLimitFilter> =
        beforeSecurity(ClientAddressRateLimitFilter.DESCRIPTION_SCHEMA_PATH, "the description schema", properties)

    /**
     * Runs before the Spring Security filter chain, so that a caller over the limit is refused
     * whether it sends a token or not, and before the token is decoded.
     *
     * [mapping] is the servlet mapping the filter is registered on. A servlet mapping has no
     * wildcard inside a path, so a [path] with a variable is registered on its prefix, and the
     * filter itself keeps the requests of its path.
     */
    private fun beforeSecurity(path: String, subject: String, limit: ClientAddressRateLimit, mapping: String = path) =
        FilterRegistrationBean(ClientAddressRateLimitFilter(path, subject, limit)).apply {
            urlPatterns = listOf(mapping)
            order = SecurityFilterProperties.DEFAULT_FILTER_ORDER - 1
        }
}
