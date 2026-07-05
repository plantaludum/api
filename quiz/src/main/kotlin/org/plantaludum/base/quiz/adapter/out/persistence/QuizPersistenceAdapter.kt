package org.plantaludum.base.quiz.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.QuizCreatedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizRetrievedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizEventPort
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.SystemGeneratedQuiz
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.UserId
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.data.jdbc.core.JdbcAggregateOperations

internal class QuizPersistenceAdapter(
    private val quizRepository: QuizRepository,
    private val jdbcAggregateOperations: JdbcAggregateOperations,
) : FindQuizPort, QuizEventPort {

    override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = withContextIO {
        either {
            val entity = workflowBoundary { quizRepository.findById(id).orElse(null) } ?: return@either null
            entity.toRegisteredQuiz().bind()
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : QuizEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
        either {
            when (event) {
                is QuizCreatedEvent -> {
                    // Assigned (non-generated) id: insert() explicitly rather than save().
                    workflowBoundary { jdbcAggregateOperations.insert(event.quizDto.toEntity()) }
                    event
                }
                is QuizRetrievedEvent -> raise(ServerError("QuizRetrievedEvent is not a persistable event"))
            }
        }
    }

    private fun QuizEntity.toRegisteredQuiz(): Either<WorkflowError, Quiz> =
        either<ValidationErrors, Quiz> {
            val quizId = QuizId.of(id)
            val quizName = name.toNonEmptyString()
            val quizAuthor = UserId.of(author)
            val quizSpecies = species.map { record ->
                QuizSpecies.of(record.taxonId, record.observations.map { it.observationId })
            }
            when (QuizType.valueOf(type)) {
                QuizType.USER_REGISTERED -> UserRegisteredQuiz.of(
                    id = quizId,
                    name = quizName,
                    visibility = QuizVisibility.valueOf(visibility),
                    author = quizAuthor,
                    species = quizSpecies,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                )
                QuizType.SYSTEM_GENERATED -> SystemGeneratedQuiz.of(
                    id = quizId,
                    name = quizName,
                    author = quizAuthor,
                    assignedTo = UserId.of(requireNotNull(assignedTo) { "SYSTEM_GENERATED quiz $id has no assignedTo" }),
                    species = quizSpecies,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                )
            }
        }.mapLeft { WorkflowValidationError(it) }

    private fun QuizDtoOut.toEntity(): QuizEntity = QuizEntity(
        id = id,
        name = name,
        type = type.name,
        visibility = visibility,
        author = author,
        assignedTo = assignedTo,
        createdAt = createdAt,
        updatedAt = updatedAt,
        species = species.map { s ->
            QuizSpeciesRecord(
                taxonId = s.taxonId,
                observations = s.observationIds.map { QuizSpeciesObservationRecord(it) }.toSet(),
            )
        }.toSet(),
    )
}
