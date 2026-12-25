package org.plantaludum.base.user.adapter.`in`.web

import org.springframework.web.util.UriUtils

internal object V1UserProfilePaths {
    private const val API = "/api"
    private const val V1 = "$API/v1"

    const val GET_OWN_PROFILE = "$V1/user-profiles/me"
    const val GET_PROFILE = "$V1/user-profiles/{id}"
    const val GET_AVATAR = "$V1/user-profiles/{id}/avatar"

    /** Query parameter of [GET_AVATAR] that holds the revision of the image. */
    const val AVATAR_REVISION = "v"

    /**
     * The address of the avatar image of [userId] at [revision], relative to the root of the API.
     * It is relative because the API does not know its public address behind a proxy.
     */
    fun avatarUrl(userId: String, revision: Int): String =
        GET_AVATAR.replace("{id}", UriUtils.encodePathSegment(userId, Charsets.UTF_8)) + "?$AVATAR_REVISION=$revision"
}
