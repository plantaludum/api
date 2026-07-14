package org.plantaludum.base.feed.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError

interface FeedApi {
    suspend fun getFeed(query: GetFeedQuery): Either<ApplicationError, FeedRetrievedEvent>
}
