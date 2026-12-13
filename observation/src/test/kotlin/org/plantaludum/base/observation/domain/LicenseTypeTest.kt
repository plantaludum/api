package org.plantaludum.base.observation.domain

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test

class LicenseTypeTest {

  @Test
  fun `reads Creative Commons URLs and labels`() {
    assertThat(LicenseType.parse("http://creativecommons.org/licenses/by-nc/4.0/")).isEqualTo(LicenseType.CC_BY_NC)
    assertThat(LicenseType.parse("https://creativecommons.org/licenses/by/4.0/legalcode")).isEqualTo(LicenseType.CC_BY)
    assertThat(LicenseType.parse("http://creativecommons.org/publicdomain/zero/1.0/")).isEqualTo(LicenseType.CC0)
    assertThat(LicenseType.parse("CC BY-NC-SA 4.0")).isEqualTo(LicenseType.CC_BY_NC_SA)
    assertThat(LicenseType.parse("CC_BY_4_0")).isEqualTo(LicenseType.CC_BY)
    assertThat(LicenseType.parse("All rights reserved")).isEqualTo(LicenseType.ALL_RIGHTS_RESERVED)
  }

  @Test
  fun `the licence in trailing parentheses wins over the author name`() {
    assertThat(LicenseType.parse("Susan Brown (cc-by-sa)")).isEqualTo(LicenseType.CC_BY_SA)
    assertThat(LicenseType.parse("cc-by Nelly (cc-by-nc)")).isEqualTo(LicenseType.CC_BY_NC)
  }

  @Test
  fun `an unknown or blank text gives null`() {
    assertThat(LicenseType.parse(null)).isNull()
    assertThat(LicenseType.parse("  ")).isNull()
    assertThat(LicenseType.parse("free to use")).isNull()
  }
}
