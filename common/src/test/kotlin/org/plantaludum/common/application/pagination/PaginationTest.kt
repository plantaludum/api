package org.plantaludum.common.application.pagination

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test

class PaginationTest {

    @Test
    fun `PageQuery clamps size and page and computes offset`() {
        val over = PageQuery(page = -3, size = 999)
        assertThat(over.safePage).isEqualTo(0)
        assertThat(over.safeSize).isEqualTo(MAX_PAGE_SIZE)
        assertThat(over.offset).isEqualTo(0L)

        val p2 = PageQuery(page = 2, size = 20)
        assertThat(p2.offset).isEqualTo(40L)

        val defaults = PageQuery()
        assertThat(defaults.safeSize).isEqualTo(DEFAULT_PAGE_SIZE)
    }

    @Test
    fun `PagedResult totalPages rounds up and map transforms items`() {
        assertThat(PagedResult(emptyList<String>(), 0, 20, 0).totalPages).isEqualTo(0)
        assertThat(PagedResult(listOf("a"), 0, 20, 40).totalPages).isEqualTo(2)   // exact multiple
        assertThat(PagedResult(listOf("a"), 0, 20, 41).totalPages).isEqualTo(3)   // remainder

        val mapped = PagedResult(listOf(1, 2), page = 1, size = 20, totalElements = 2L).map { it * 10 }
        assertThat(mapped.items).isEqualTo(listOf(10, 20))
        assertThat(mapped.totalElements).isEqualTo(2L)
        assertThat(mapped.page).isEqualTo(1)
    }

    @Test
    fun `PagedResult of uses clamped page and size from the query`() {
        val result = PagedResult.of(listOf("x"), PageQuery(page = 1, size = 500), total = 1L)
        assertThat(result.page).isEqualTo(1)
        assertThat(result.size).isEqualTo(MAX_PAGE_SIZE)
    }
}
