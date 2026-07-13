package org.plantaludum.base.observation.domain

/**
 * How strictly a media query filters on licensing.
 *
 * GBIF media come with a wide range of licenses, and some (all-rights-reserved, or unknown) don't
 * legally permit us to re-display or redistribute the image. This policy lets each caller pick, at
 * the query, whether it needs to stay on the safe side of that line or not — the persistence adapter
 * applies it as a filter on [org.plantaludum.base.observation.domain.License.allowsReuse].
 *
 * - [REUSABLE_ONLY] keeps only media whose license allows reuse. Use it for anything shown to users
 *   in a public-facing, redistributive way (e.g. serving images to display).
 * - [ANY] returns media regardless of license. Use it only where reuse rights don't apply — internal
 *   lookups, or contexts where attribution/license is handled elsewhere.
 */
internal enum class MediaReusePolicy {
    ANY,
    REUSABLE_ONLY,
}
