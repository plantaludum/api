package org.plantaludum.base.feed.adapter.out.module

import org.plantaludum.base.feed.application.port.`in`.FeedApi
import org.plantaludum.base.feed.application.port.`in`.GetFeedQuery
import org.plantaludum.common.context.ModuleApiRegistry

// The bean other modules inject: delegates to the real impl registered in FeedApiConfig.
class LocalFeedApi : FeedApi {
  override suspend fun getFeed(query: GetFeedQuery) =
    ModuleApiRegistry.require(FeedApi::class).getFeed(query)
}
