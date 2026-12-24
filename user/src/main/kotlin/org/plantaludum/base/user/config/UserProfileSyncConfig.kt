package org.plantaludum.base.user.config

import org.plantaludum.base.user.adapter.out.keycloak.KeycloakAdminDirectory
import org.plantaludum.base.user.application.port.`in`.RecordSeenUser
import org.plantaludum.base.user.application.port.`in`.SyncUserProfiles
import org.plantaludum.base.user.application.port.out.ProfileSyncStatePort
import org.plantaludum.base.user.application.port.out.UsageStatisticsConsentPort
import org.plantaludum.base.user.application.port.out.UserProfilePort
import org.plantaludum.base.user.application.workflows.RecordSeenUserUseCase
import org.plantaludum.base.user.application.workflows.SyncUserProfilesUseCase
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.springframework.beans.factory.ObjectProvider
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

/**
 * The JWT path is always on. The Keycloak catch-up is on only when a service-account secret is
 * configured; otherwise a no-op [SyncUserProfiles] is registered and a warning explains the
 * degraded mode.
 */
@Configuration
class UserProfileSyncConfig {

    private val log = structuredLogger(UserProfileSyncConfig::class)

    @Bean
    internal fun recordSeenUser(userProfilePort: UserProfilePort): RecordSeenUser =
        RecordSeenUserUseCase(userProfilePort)

    @Bean
    internal fun syncUserProfiles(
        properties: ProfileSyncProperties,
        userProfilePort: UserProfilePort,
        usageStatisticsConsentPort: UsageStatisticsConsentPort,
        profileSyncStatePort: ProfileSyncStatePort,
        // The builder Spring Boot configures measures each call. A context without it (a module
        // test) gets a plain builder.
        restClientBuilder: ObjectProvider<RestClient.Builder>,
    ): SyncUserProfiles {
        val keycloak = properties.keycloak
        if (keycloak.clientSecret.isBlank()) {
            log.atWarn {
                message = "Profile sync: Keycloak catch-up inactive, no secret for its client " +
                    "(set KEYCLOAK_SYNC_CLIENT_SECRET). Only the token path keeps the profile mirror fresh; " +
                    "see docs/keycloak-profile-sync.md"
                fields("keycloak.client" to keycloak.clientId)
            }
            return DisabledProfileSync
        }
        log.atInfo {
            message = "Profile sync: Keycloak catch-up active"
            fields(
                "keycloak.realm" to keycloak.realm,
                "keycloak.url" to keycloak.baseUrl,
                "keycloak.client" to keycloak.clientId,
                "poll_interval" to properties.eventsPollInterval,
                "full_scan_interval" to properties.fullScanInterval,
            )
        }
        val directory = KeycloakAdminDirectory(
            baseUrl = keycloak.baseUrl,
            realm = keycloak.realm,
            clientId = keycloak.clientId,
            clientSecret = keycloak.clientSecret,
            restClientBuilder = restClientBuilder.getIfAvailable { RestClient.builder() },
        )
        return SyncUserProfilesUseCase(
            directory,
            userProfilePort,
            usageStatisticsConsentPort,
            profileSyncStatePort,
            properties.eventsOverlap,
        )
    }
}

/** Degraded mode: no service account configured, the catch-up does nothing (never calls Keycloak). */
internal object DisabledProfileSync : SyncUserProfiles {
    override suspend fun catchUp() = Unit
    override suspend fun reconcile() = Unit
}
