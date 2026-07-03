package org.plantaludum.base.user.application.port.`in`

/**
 * The set of roles this app grants via Keycloak. Values must match Keycloak realm role names
 * exactly — [KeycloackJwtAuthenticationConverter][org.plantaludum.base.user.adapter.in.keycloak.KeycloackJwtAuthenticationConverter]
 * resolves each entry in the JWT's `roles` claim with [valueOf], silently dropping any claim
 * value that isn't one of these names.
 *
 * See `docs/roles-and-permissions.md` for how a role flows from Keycloak to an authorized
 * request, and how to add a new one.
 */
enum class Role {
    USER,
    ADMIN,
    MODERATOR;

    /** Spring Security authority form (`ROLE_<name>`), as required by `hasRole(...)`. */
    val authority: String get() = "ROLE_$name"
}
