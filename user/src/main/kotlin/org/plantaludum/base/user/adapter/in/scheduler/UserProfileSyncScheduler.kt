package org.plantaludum.base.user.adapter.`in`.scheduler

import kotlinx.coroutines.runBlocking
import org.plantaludum.base.user.application.port.`in`.SyncUserProfiles
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled

/**
 * Drives the Keycloak catch-up of the profile mirror (EXP-02C, voie 2): an events poll every
 * `events-poll-interval` (default 15 s), a full reconciliation right after startup (on its own
 * virtual thread: the boot is never blocked) and then every `full-scan-interval` (default 6 h).
 *
 * `fixedDelay`: one run at a time per instance. Never active in the `cli` profile (seed/enrich
 * commands) nor when `plantaludum.user.profile-sync.enabled=false`. Any failure is logged and the
 * next run retries; the read path (search/feed) never depends on it.
 */
@Configuration
@EnableScheduling
@Profile("!cli")
@ConditionalOnProperty(prefix = "plantaludum.user.profile-sync", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class UserProfileSyncScheduler(
    private val sync: SyncUserProfiles,
) {
    private val log by LoggerDelegate()

    @Scheduled(
        initialDelayString = "\${plantaludum.user.profile-sync.events-poll-interval:PT15S}",
        fixedDelayString = "\${plantaludum.user.profile-sync.events-poll-interval:PT15S}",
    )
    fun pollEvents() = guarded("catch-up") { sync.catchUp() }

    @Scheduled(
        initialDelayString = "\${plantaludum.user.profile-sync.full-scan-interval:PT6H}",
        fixedDelayString = "\${plantaludum.user.profile-sync.full-scan-interval:PT6H}",
    )
    fun periodicReconciliation() = guarded("reconciliation") { sync.reconcile() }

    @EventListener(ApplicationReadyEvent::class)
    fun reconcileAtStartup() {
        Thread.ofVirtual().name("profile-sync-startup").start { guarded("startup reconciliation") { sync.reconcile() } }
    }

    private fun guarded(what: String, block: suspend () -> Unit) {
        try {
            runBlocking { block() }
        } catch (ex: Exception) {
            log.warn("profile sync: {} failed: {}", what, ex.message ?: ex.javaClass.simpleName)
        }
    }
}
