package org.plantaludum.common.seeder

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class DemoIdentitiesTest {

    @Test
    fun `ids are deterministic name-based uuids`() {
        assertThat(DemoIdentities.authorId(0)).isEqualTo(UUID.nameUUIDFromBytes("demo-author:0".toByteArray()).toString())
        assertThat(DemoIdentities.authors.size).isEqualTo(8)
        assertThat(DemoIdentities.authors.keys.size).isEqualTo(DemoIdentities.AUTHOR_COUNT)
    }

    @Test
    fun `the pool demonstrates an accent and every separator`() {
        val names = DemoIdentities.authorUsernames
        assertThat(names.any { it.contains('é') }).isTrue()
        listOf('.', '_', '-').forEach { sep -> assertThat(names.any { it.contains(sep) }).isTrue() }
    }

    @Test
    fun `an index outside the pool is refused`() {
        assertFailure { DemoIdentities.authorId(8) }
    }
}
