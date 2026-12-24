package org.plantaludum.base.user.adapter.`in`.web

internal object V1UserProfilePaths {
    private const val API = "/api"
    private const val V1 = "$API/v1"

    const val GET_OWN_PROFILE = "$V1/user-profiles/me"
    const val GET_PROFILE = "$V1/user-profiles/{id}"
}
