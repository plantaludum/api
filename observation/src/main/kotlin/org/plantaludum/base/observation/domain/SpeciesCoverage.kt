package org.plantaludum.base.observation.domain

internal data class SpeciesCoverage(val observations: Long, val media: Long) {
    fun isBatchCandidate(threshold: Int): Boolean = observations < threshold
    fun needsFastFill(): Boolean = media < FAST_MEDIA_TARGET
    fun deficit(target: Int): Long = (target - observations).coerceAtLeast(0)

    companion object {
        const val FAST_MEDIA_TARGET = 20
    }
}
