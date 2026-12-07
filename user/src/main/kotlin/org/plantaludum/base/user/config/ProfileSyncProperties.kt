package org.plantaludum.base.user.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * `plantaludum.user.profile-sync.*` — Keycloak catch-up of the profile mirror (EXP-02C, voie 2).
 * The JWT path needs no configuration. An empty [Keycloak.clientSecret] disables the catch-up
 * (warning at startup, never a boot failure). Secrets come from the environment only
 * (`KEYCLOAK_SYNC_CLIENT_SECRET`), never from the repository. Setup: `docs/keycloak-profile-sync.md`.
 */
@ConfigurationProperties("plantaludum.user.profile-sync")
data class ProfileSyncProperties(
    /** Master switch of the scheduler (polls + periodic and startup reconciliation). */
    val enabled: Boolean = true,
    val keycloak: Keycloak = Keycloak(),
    /** Delay between two events polls (bound of the third-party rename gap). */
    val eventsPollInterval: Duration = Duration.ofSeconds(15),
    /** Each poll re-reads events from `cursor − overlap` (an event may be stored after its `time`). */
    val eventsOverlap: Duration = Duration.ofMinutes(2),
    /** Delay between two full reconciliations (one also runs right after startup). */
    val fullScanInterval: Duration = Duration.ofHours(6),
) {
    data class Keycloak(
        val baseUrl: String = "http://localhost:8095",
        val realm: String = "plantaludum",
        val clientId: String = "plantaludum-sync",
        val clientSecret: String = "",
    ) {
        override fun toString(): String =
            "Keycloak(baseUrl=$baseUrl, realm=$realm, clientId=$clientId, clientSecret=${if (clientSecret.isBlank()) "<empty>" else "<set>"})"
    }
}
