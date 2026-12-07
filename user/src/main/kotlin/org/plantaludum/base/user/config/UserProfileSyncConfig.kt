package org.plantaludum.base.user.config

import org.plantaludum.base.user.adapter.out.keycloak.KeycloakAdminDirectory
import org.plantaludum.base.user.application.port.`in`.RecordSeenUser
import org.plantaludum.base.user.application.port.`in`.SyncUserProfiles
import org.plantaludum.base.user.application.port.out.ProfileSyncStatePort
import org.plantaludum.base.user.application.port.out.UserProfilePort
import org.plantaludum.base.user.application.workflows.RecordSeenUserUseCase
import org.plantaludum.base.user.application.workflows.SyncUserProfilesUseCase
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Wiring of the profile mirror synchronization (EXP-02C): the JWT path is always on; the
 * Keycloak catch-up is on only when a service-account secret is configured — otherwise a no-op
 * [SyncUserProfiles] is registered and a warning explains the degraded mode.
 */
@Configuration
class UserProfileSyncConfig {

    private val log by LoggerDelegate()

    @Bean
    internal fun recordSeenUser(userProfilePort: UserProfilePort): RecordSeenUser =
        RecordSeenUserUseCase(userProfilePort)

    @Bean
    internal fun syncUserProfiles(
        properties: ProfileSyncProperties,
        userProfilePort: UserProfilePort,
        profileSyncStatePort: ProfileSyncStatePort,
    ): SyncUserProfiles {
        val keycloak = properties.keycloak
        if (keycloak.clientSecret.isBlank()) {
            log.warn(
                "profile sync: Keycloak catch-up inactive — no secret for client '{}' " +
                    "(set KEYCLOAK_SYNC_CLIENT_SECRET). Only the JWT path keeps the profile mirror fresh; " +
                    "see docs/keycloak-profile-sync.md",
                keycloak.clientId,
            )
            return DisabledProfileSync
        }
        log.info(
            "profile sync: Keycloak catch-up active (realm '{}' at {}, client '{}', poll every {}, full scan every {})",
            keycloak.realm, keycloak.baseUrl, keycloak.clientId, properties.eventsPollInterval, properties.fullScanInterval,
        )
        val directory = KeycloakAdminDirectory(
            baseUrl = keycloak.baseUrl,
            realm = keycloak.realm,
            clientId = keycloak.clientId,
            clientSecret = keycloak.clientSecret,
        )
        return SyncUserProfilesUseCase(directory, userProfilePort, profileSyncStatePort, properties.eventsOverlap)
    }
}

/** Degraded mode: no service account configured, the catch-up does nothing (never calls Keycloak). */
internal object DisabledProfileSync : SyncUserProfiles {
    override suspend fun catchUp() = Unit
    override suspend fun reconcile() = Unit
}
