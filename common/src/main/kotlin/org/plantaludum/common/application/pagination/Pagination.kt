package org.plantaludum.common.application.pagination

const val DEFAULT_PAGE_SIZE = 20
const val MAX_PAGE_SIZE = 100

/** Zero-based page request; self-clamping so callers and adapters never over-fetch. */
data class PageQuery(
    val page: Int = 0,
    val size: Int = DEFAULT_PAGE_SIZE,
) {
    val safePage: Int = page.coerceAtLeast(0)
    val safeSize: Int = size.coerceIn(1, MAX_PAGE_SIZE)
    val offset: Long = safePage.toLong() * safeSize
}

enum class SortDirection { ASC, DESC }

/** Stable, minimal response envelope — the JSON shape every list endpoint returns. */
data class PagedResult<T>(
    val items: List<T>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int = if (size == 0) 0 else ((totalElements + size - 1) / size).toInt()

    fun <R> map(transform: (T) -> R): PagedResult<R> =
        PagedResult(items.map(transform), page, size, totalElements)

    companion object {
        fun <T> of(items: List<T>, query: PageQuery, total: Long): PagedResult<T> =
            PagedResult(items, query.safePage, query.safeSize, total)
    }
}
