package org.plantaludum.base.user.config

import assertk.assertThat
import assertk.assertions.isInstanceOf
import assertk.assertions.isSameInstanceAs
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.application.workflows.FakeSyncStatePort
import org.plantaludum.base.user.application.workflows.FakeUserProfilePort
import org.plantaludum.base.user.application.workflows.SyncUserProfilesUseCase

/** Degraded mode (US3 #7): no service-account secret ⇒ catch-up inactive, boot never fails. */
class UserProfileSyncConfigTest {

    private val config = UserProfileSyncConfig()

    @Test
    fun `an empty secret registers the no-op sync, which never reaches Keycloak`() = runBlocking {
        // Nothing listens on this port: any HTTP call would fail the test.
        val properties = ProfileSyncProperties(keycloak = ProfileSyncProperties.Keycloak(baseUrl = "http://127.0.0.1:1", clientSecret = ""))
        val sync = config.syncUserProfiles(properties, FakeUserProfilePort(), FakeSyncStatePort())
        assertThat(sync).isSameInstanceAs(DisabledProfileSync)
        sync.catchUp()
        sync.reconcile()
    }

    @Test
    fun `a configured secret activates the Keycloak catch-up`() {
        val properties = ProfileSyncProperties(keycloak = ProfileSyncProperties.Keycloak(clientSecret = "from-env"))
        val sync = config.syncUserProfiles(properties, FakeUserProfilePort(), FakeSyncStatePort())
        assertThat(sync).isInstanceOf(SyncUserProfilesUseCase::class)
    }

    @Test
    fun `the secret never appears in the properties rendering`() {
        val rendered = ProfileSyncProperties(keycloak = ProfileSyncProperties.Keycloak(clientSecret = "from-env")).toString()
        assertThat(rendered.contains("from-env")).isInstanceOf(Boolean::class)
        check(!rendered.contains("from-env")) { rendered }
    }
}
