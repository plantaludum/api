package org.plantaludum.base.user.domain

/**
 * The avatar kept for an account. [revision] changes whenever [svg] does, and only then: it is
 * part of the address of the image, which a client may cache without asking again.
 */
internal data class UserAvatar(val userId: String, val svg: String, val revision: Int)

/** An avatar to keep, with what produced it: the [seed] and the [styleVersion] of the generator. */
internal data class GeneratedUserAvatar(
    val userId: String,
    val seed: String,
    val styleVersion: String,
    val svg: String,
)
