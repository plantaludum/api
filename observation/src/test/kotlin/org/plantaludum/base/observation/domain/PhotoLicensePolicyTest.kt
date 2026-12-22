package org.plantaludum.base.observation.domain

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test

class PhotoLicensePolicyTest {
    @Test
    fun `both CC ND families are recognized and are never reusable`() {
        listOf(
            "https://creativecommons.org/licenses/by-nd/4.0/",
            "https://creativecommons.org/licenses/by-nc-nd/3.0/legalcode",
            "CC BY-NC-ND 4.0",
            "CC_BY_ND_4_0",
            "Photographer (cc-by-nd)",
            "Creative Commons Attribution-NoDerivatives 4.0",
        ).forEach { raw ->
            val type = requireNotNull(LicenseType.parse(raw))
            assertThat(type.name).isEqualTo("NO_DERIVATIVES")
            assertThat(License(type).allowsReuse()).isEqualTo(false)
        }
    }

    @Test
    fun `five approved photo licences remain reusable`() {
        listOf("CC0", "CC BY 4.0", "CC BY-NC 4.0", "CC BY-SA 4.0", "CC BY-NC-SA 4.0").forEach { raw ->
            assertThat(License(requireNotNull(LicenseType.parse(raw))).allowsReuse()).isEqualTo(true)
        }
    }

    @Test
    fun `an unknown licence is never reusable`() {
        assertThat(License(LicenseType.UNKNOWN, rightsHolder = "Ed Dolphin").allowsReuse()).isEqualTo(false)
    }
}
