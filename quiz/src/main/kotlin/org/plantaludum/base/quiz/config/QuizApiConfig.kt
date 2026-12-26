package org.plantaludum.base.quiz.config

import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.DeleteQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.GetLikedQuizzesQuery
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizGameHistoryQuery
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizProgressionQuery
import org.plantaludum.base.quiz.application.port.`in`.GetQuizDetailQuery
import org.plantaludum.base.quiz.application.port.`in`.GetQuizGamePhotosQuery
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.LikeQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameApi
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeApi
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionApi
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.base.quiz.application.port.`in`.UnlikeQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.UpdateQuizCommand
import org.plantaludum.base.quiz.application.port.out.game.FindUserQuizGamePort
import org.plantaludum.base.quiz.application.port.out.like.FindUserQuizLikePort
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.progression.FindUserQuizProgressionPort
import org.plantaludum.base.quiz.application.port.out.QuizEventPort
import org.plantaludum.base.quiz.application.port.out.game.ReadUserQuizStatisticsPort
import org.plantaludum.base.quiz.application.port.out.game.RecordUserQuizGamePort
import org.plantaludum.base.quiz.application.port.`in`.GetPublicUserQuizStatistics
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizStatistics
import org.plantaludum.base.quiz.application.workflows.game.GetPublicUserQuizStatisticsUseCase
import org.plantaludum.base.quiz.application.workflows.game.GetUserQuizStatisticsUseCase
import org.plantaludum.base.quiz.application.port.out.like.UserQuizLikeEventPort
import org.plantaludum.base.quiz.application.workflows.CreateQuizUseCase
import org.plantaludum.base.quiz.application.workflows.DeleteQuizUseCase
import org.plantaludum.base.quiz.application.workflows.like.GetLikedQuizzesUseCase
import org.plantaludum.base.quiz.application.workflows.game.GetUserQuizGameHistoryUseCase
import org.plantaludum.base.quiz.application.workflows.progression.GetUserQuizProgressionUseCase
import org.plantaludum.base.quiz.application.workflows.GetQuizDetailUseCase
import org.plantaludum.base.quiz.application.workflows.GetQuizGamePhotosUseCase
import org.plantaludum.base.quiz.application.workflows.GetQuizUseCase
import org.plantaludum.base.quiz.application.workflows.like.LikeQuizUseCase
import org.plantaludum.base.quiz.application.workflows.game.RecordUserQuizGameUseCase
import org.plantaludum.base.quiz.application.workflows.SearchQuizzesUseCase
import org.plantaludum.base.quiz.application.workflows.UpdateQuizUseCase
import org.plantaludum.base.quiz.application.workflows.like.UnlikeQuizUseCase
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.UserProfileApi
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class QuizApiConfig {

  @Bean
  internal fun quizApiRegistration(
    findQuizPort: FindQuizPort,
    quizEventPort: QuizEventPort,
    friendshipApi: FriendshipApi,
    observationApi: ObservationApi,
    taxonApi: TaxonApi,
    userProfileApi: UserProfileApi,
  ): ModuleApiRegistration<QuizApi> {
    val getQuizUseCase = GetQuizUseCase(findQuizPort, friendshipApi)
    val createQuizUseCase = CreateQuizUseCase(quizEventPort)
    val updateQuizUseCase = UpdateQuizUseCase(findQuizPort, quizEventPort, friendshipApi)
    val deleteQuizUseCase = DeleteQuizUseCase(findQuizPort, quizEventPort, friendshipApi)
    val searchQuizzesUseCase = SearchQuizzesUseCase(findQuizPort, friendshipApi, observationApi, taxonApi, userProfileApi)
    val getQuizDetailUseCase = GetQuizDetailUseCase(getQuizUseCase, taxonApi, userProfileApi, observationApi)
    val getQuizGamePhotosUseCase = GetQuizGamePhotosUseCase(getQuizUseCase, observationApi)

    return ModuleApiRegistry.register(QuizApi::class, object : QuizApi {
      override suspend fun getQuizWithId(query: GetQuizWithIdQuery) =
        getQuizUseCase.execute(query)

      override suspend fun createQuiz(command: CreateQuizCommand) =
        createQuizUseCase.execute(command)

      override suspend fun updateQuiz(command: UpdateQuizCommand) =
        updateQuizUseCase.execute(command)

      override suspend fun deleteQuiz(command: DeleteQuizCommand) =
        deleteQuizUseCase.execute(command)

      override suspend fun searchQuizzes(query: SearchQuizzesQuery) =
        searchQuizzesUseCase.execute(query)

      override suspend fun getQuizDetail(query: GetQuizDetailQuery) =
        getQuizDetailUseCase.execute(query)

      override suspend fun getQuizGamePhotos(query: GetQuizGamePhotosQuery) =
        getQuizGamePhotosUseCase.execute(query)
    })
  }

  @Bean
  internal fun quizLikeApiRegistration(
    findQuizPort: FindQuizPort,
    findUserQuizLikePort: FindUserQuizLikePort,
    quizLikeEventPort: UserQuizLikeEventPort,
    friendshipApi: FriendshipApi,
  ): ModuleApiRegistration<UserQuizLikeApi> {
    val likeQuizUseCase = LikeQuizUseCase(findQuizPort, findUserQuizLikePort, quizLikeEventPort, friendshipApi)
    val unlikeQuizUseCase = UnlikeQuizUseCase(findUserQuizLikePort, quizLikeEventPort)
    val getLikedQuizzesUseCase = GetLikedQuizzesUseCase(findUserQuizLikePort)

    return ModuleApiRegistry.register(UserQuizLikeApi::class, object : UserQuizLikeApi {
      override suspend fun likeQuiz(command: LikeQuizCommand) = likeQuizUseCase.execute(command)
      override suspend fun unlikeQuiz(command: UnlikeQuizCommand) = unlikeQuizUseCase.execute(command)
      override suspend fun getLikedQuizzes(query: GetLikedQuizzesQuery) = getLikedQuizzesUseCase.execute(query)
    })
  }

  @Bean
  internal fun quizGameApiRegistration(
    findQuizPort: FindQuizPort,
    recordUserQuizGamePort: RecordUserQuizGamePort,
    findUserQuizGamePort: FindUserQuizGamePort,
    friendshipApi: FriendshipApi,
    observationApi: ObservationApi,
  ): ModuleApiRegistration<UserQuizGameApi> {
    val recordUserQuizGameUseCase = RecordUserQuizGameUseCase(findQuizPort, recordUserQuizGamePort)
    val getUserQuizGameHistoryUseCase =
      GetUserQuizGameHistoryUseCase(findUserQuizGamePort, findQuizPort, friendshipApi, observationApi)

    return ModuleApiRegistry.register(UserQuizGameApi::class, object : UserQuizGameApi {
      override suspend fun recordUserQuizGame(command: RecordUserQuizGameCommand) = recordUserQuizGameUseCase.execute(command)
      override suspend fun getUserQuizGameHistory(query: GetUserQuizGameHistoryQuery) = getUserQuizGameHistoryUseCase.execute(query)
    })
  }

  @Bean
  internal fun getUserQuizStatistics(readUserQuizStatisticsPort: ReadUserQuizStatisticsPort): GetUserQuizStatistics =
    GetUserQuizStatisticsUseCase(readUserQuizStatisticsPort)

  @Bean
  internal fun getPublicUserQuizStatistics(
    userProfileApi: UserProfileApi,
    getUserQuizStatistics: GetUserQuizStatistics,
  ): GetPublicUserQuizStatistics =
    GetPublicUserQuizStatisticsUseCase(userProfileApi, getUserQuizStatistics)

  @Bean
  internal fun quizProgressionApiRegistration(
    findUserQuizProgressionPort: FindUserQuizProgressionPort,
  ): ModuleApiRegistration<UserQuizProgressionApi> {
    val getUserQuizProgressionUseCase = GetUserQuizProgressionUseCase(findUserQuizProgressionPort)

    return ModuleApiRegistry.register(UserQuizProgressionApi::class, object : UserQuizProgressionApi {
      override suspend fun getUserQuizProgression(query: GetUserQuizProgressionQuery) = getUserQuizProgressionUseCase.execute(query)
    })
  }
}
