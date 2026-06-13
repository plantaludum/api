package org.plantaludum.base.user.adapter.`in`.keycloak

object HasRole {
    const val ADMIN     = "hasRole('ADMIN')"
    const val USER      = "hasRole('USER')"
    const val MODERATOR = "hasRole('MODERATOR')"

    // Expressions composées
    const val ADMIN_OR_MODERATOR = "hasRole('ADMIN') or hasRole('MODERATOR')"
}