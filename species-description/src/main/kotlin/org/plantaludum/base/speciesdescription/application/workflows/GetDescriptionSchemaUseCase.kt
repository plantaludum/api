package org.plantaludum.base.speciesdescription.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaNotFoundError
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaRead
import org.plantaludum.base.speciesdescription.application.port.`in`.GetDescriptionSchemaQuery
import org.plantaludum.base.speciesdescription.application.port.`in`.SchemaNodeDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.SchemaOptionDtoOut
import org.plantaludum.base.speciesdescription.application.port.out.SchemaRevision
import org.plantaludum.base.speciesdescription.application.port.out.StoredSchema
import org.plantaludum.base.speciesdescription.application.service.CurrentDescriptionSchema
import org.plantaludum.base.speciesdescription.domain.FieldDefinition
import org.plantaludum.base.speciesdescription.domain.LabelKind
import org.plantaludum.base.speciesdescription.domain.LabelPosition
import org.plantaludum.base.speciesdescription.domain.SchemaNode
import org.plantaludum.common.application.error.ApplicationError
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Serves the current schema with its texts in the languages of the reader.
 *
 * The entity tag is computed from the revision of the stored schema and from the languages, so
 * a reader that already holds the schema is answered without building it.
 */
internal class GetDescriptionSchemaUseCase(
    private val currentSchema: CurrentDescriptionSchema,
) {
    suspend fun execute(query: GetDescriptionSchemaQuery): Either<ApplicationError, DescriptionSchemaRead> = either {
        val current = currentSchema.get().mapLeft { it.toApplicationError() }.bind()
            ?: raise(DescriptionSchemaNotFoundError("No description schema is loaded"))
        val languages = query.language.languages
        val entityTag = entityTag(current.revision, languages)
        if (entityTag in query.knownTags || GetDescriptionSchemaQuery.ANY_TAG in query.knownTags) {
            return@either DescriptionSchemaRead.NotModified(entityTag)
        }

        val version = current.schema.version
        DescriptionSchemaRead.Found(
            entityTag,
            DescriptionSchemaDtoOut(
                version = version.commit,
                sourceRef = version.ref,
                committedAt = version.committedAt,
                sections = current.schema.sections.map { it.toDto(current, languages) },
            ),
        )
    }

    private fun entityTag(revision: SchemaRevision, languages: List<String>): String {
        val content = listOf(revision.schemaId, revision.labelCount, revision.labelsUpdatedAt, languages.joinToString(",")).joinToString("|")
        return MessageDigest.getInstance("SHA-256")
            .digest(content.toByteArray(StandardCharsets.UTF_8))
            .take(ENTITY_TAG_BYTES)
            .joinToString("") { "%02x".format(it) }
    }

    private fun SchemaNode.toDto(current: StoredSchema, languages: List<String>): SchemaNodeDtoOut {
        fun text(position: LabelPosition, kind: LabelKind) = current.labels.text(position, kind, languages)
        val position = LabelPosition(path)
        val base = SchemaNodeDtoOut(
            path = path.value,
            key = key,
            type = GROUP,
            label = text(position, LabelKind.LABEL),
            help = text(position, LabelKind.HELP),
            openedBy = openedBy,
            children = children.map { it.toDto(current, languages) },
        )
        return when (this) {
            is SchemaNode.Group -> base
            is SchemaNode.RepeatableList -> base.copy(
                type = LIST,
                itemLabel = text(LabelPosition(itemsPath), LabelKind.LABEL),
                itemHelp = text(LabelPosition(itemsPath), LabelKind.HELP),
            )
            is SchemaNode.Field -> {
                val withKind = base.copy(type = FIELD, kind = kind.name, identifiesItem = identifiesItem)
                when (val definition = definition) {
                    is FieldDefinition.Choice -> withKind.copy(
                        options = definition.options.map { option ->
                            val optionPosition = LabelPosition(path, option.key)
                            SchemaOptionDtoOut(option.key, text(optionPosition, LabelKind.LABEL), text(optionPosition, LabelKind.HELP), option.defaultWeight)
                        },
                    )
                    is FieldDefinition.Range -> withKind.copy(unit = definition.unit, min = definition.min, max = definition.max)
                    is FieldDefinition.Text -> withKind.copy(
                        maxLength = definition.maxLength,
                        markdown = definition.markdown,
                        placeholder = text(position, LabelKind.PLACEHOLDER),
                    )
                    FieldDefinition.TaxonName -> withKind.copy(placeholder = text(position, LabelKind.PLACEHOLDER))
                    FieldDefinition.Photo -> withKind
                }
            }
        }
    }

    private companion object {
        const val GROUP = "GROUP"
        const val LIST = "LIST"
        const val FIELD = "FIELD"

        /** 128 bits of the digest: enough to tell two revisions apart. */
        const val ENTITY_TAG_BYTES = 16
    }
}
