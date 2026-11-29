package org.plantaludum.base.feed.application.mappers

import org.plantaludum.base.feed.application.port.`in`.FeedItemDtoOut
import org.plantaludum.base.feed.application.port.`in`.FeedPageDtoOut
import org.plantaludum.common.application.pagination.PagedResult

/**
 * Strict relay of [PagedResult]'s five fields into the concrete page contract: nothing is
 * recomputed, so the announced envelope can never drift from what the workflow selected.
 */
internal fun PagedResult<FeedItemDtoOut>.toPageDtoOut(): FeedPageDtoOut = FeedPageDtoOut(
  items = items,
  page = page,
  size = size,
  totalElements = totalElements,
  totalPages = totalPages,
)
