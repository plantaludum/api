package org.plantaludum.base.speciesdescription.adapter.out.botascopia

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import com.fasterxml.jackson.core.JacksonException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.SchemaFile
import org.plantaludum.base.speciesdescription.application.port.out.SchemaFilePort
import org.plantaludum.base.speciesdescription.domain.DescriptionSchema
import org.plantaludum.base.speciesdescription.domain.FieldDefinition
import org.plantaludum.base.speciesdescription.domain.FieldKind
import org.plantaludum.base.speciesdescription.domain.FieldOption
import org.plantaludum.base.speciesdescription.domain.LabelKind
import org.plantaludum.base.speciesdescription.domain.LabelPosition
import org.plantaludum.base.speciesdescription.domain.SchemaLabel
import org.plantaludum.base.speciesdescription.domain.SchemaLabels
import org.plantaludum.base.speciesdescription.domain.SchemaNode
import org.plantaludum.base.speciesdescription.domain.SchemaPath
import org.plantaludum.base.speciesdescription.domain.SchemaVersion
import java.io.IOException
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * Reads the file the schema script writes (`scripts/botascopia-schema`), whose format is that
 * script's `schema_file.py`. The file is the only contract with the script, so everything the
 * load relies on is checked here, and every problem is reported at once.
 */
internal class SchemaFileReader : SchemaFilePort {

    private val mapper = ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)

    override fun read(path: String): Either<DescriptionFailure, SchemaFile> {
        val file = Path.of(path)
        if (!Files.isRegularFile(file)) return DescriptionFailure.InvalidInput("Schema file not found: $path").left()
        val root = try {
            Files.newBufferedReader(file).use { mapper.readTree(it) }
        } catch (ex: JacksonException) {
            return DescriptionFailure.InvalidInput("Schema file is not valid JSON: ${ex.originalMessage}").left()
        } catch (ex: IOException) {
            return DescriptionFailure.InvalidInput("Schema file cannot be read: ${ex.javaClass.simpleName}").left()
        }
        if (root == null || !root.isObject) return DescriptionFailure.InvalidInput("Schema file is not a JSON object").left()

        val formatVersion = root.get("formatVersion")
        if (formatVersion == null || !formatVersion.isInt || formatVersion.intValue() != FORMAT_VERSION) {
            return DescriptionFailure.InvalidInput(
                "Schema file has formatVersion ${formatVersion ?: "none"}, this version reads $FORMAT_VERSION: " +
                    "produce the file again with the schema script of this version",
            ).left()
        }
        return Parse(root).result()
    }

    private class Parse(private val root: JsonNode) {
        private val problems = mutableListOf<String>()
        private val labels = mutableListOf<SchemaLabel>()
        private val paths = HashSet<String>()

        fun result(): Either<DescriptionFailure, SchemaFile> {
            val language = root.text("language")
            if (language != SchemaLabels.SOURCE_LANGUAGE) problems += "language is ${language ?: "missing"}, expected ${SchemaLabels.SOURCE_LANGUAGE}"
            val version = version()
            val sections = root.get("sections")
            val nodes = when {
                sections == null || !sections.isArray -> emptyList<SchemaNode>().also { problems += "sections is missing" }
                else -> sections.mapNotNull { node(it, "sections") }
            }
            if (problems.isEmpty() && nodes.isEmpty()) problems += "sections is empty"
            if (problems.isNotEmpty() || version == null) {
                val shown = problems.take(MAX_PROBLEMS).joinToString("; ")
                val more = if (problems.size > MAX_PROBLEMS) "; and ${problems.size - MAX_PROBLEMS} more" else ""
                return DescriptionFailure.InvalidInput("Schema file is not valid: $shown$more").left()
            }
            return SchemaFile(DescriptionSchema(version, nodes), labels).right()
        }

        private fun version(): SchemaVersion? {
            val source = root.get("source")
            if (source == null || !source.isObject) {
                problems += "source is missing"
                return null
            }
            val repository = source.required("repository", "source")
            val ref = source.required("ref", "source")
            val commit = source.required("commit", "source")
            val committedAt = source.required("committedAt", "source")?.let { raw ->
                try {
                    Instant.parse(raw)
                } catch (_: DateTimeParseException) {
                    problems += "source.committedAt is not a date"
                    null
                }
            }
            if (commit != null && !COMMIT.matches(commit)) problems += "source.commit is not a commit hash"
            return if (repository == null || ref == null || commit == null || committedAt == null) null
            else SchemaVersion(repository, ref, commit, committedAt)
        }

        private fun node(json: JsonNode, parent: String): SchemaNode? {
            if (!json.isObject) {
                problems += "a child of $parent is not an object"
                return null
            }
            val path = json.text("path")
            val where = path ?: "a child of $parent"
            val key = json.text("key")
            if (path == null) problems += "a child of $parent has no path"
            if (key == null) problems += "$where has no key"
            if (path != null && !paths.add(path)) problems += "$where is defined twice"
            val type = json.text("type")
            val openedBy = json.text("openedBy")
            val childrenJson = json.get("children")
            val children = when {
                childrenJson == null || !childrenJson.isArray -> emptyList<SchemaNode>().also { problems += "$where has no children list" }
                else -> childrenJson.mapNotNull { node(it, where) }
            }
            if (path == null || key == null) return null
            val schemaPath = SchemaPath(path)
            label(LabelPosition(schemaPath), LabelKind.LABEL, json.text("label"))
            label(LabelPosition(schemaPath), LabelKind.HELP, json.text("help"))

            return when (type) {
                GROUP -> SchemaNode.Group(schemaPath, key, openedBy, children)
                LIST -> SchemaNode.RepeatableList(schemaPath, key, openedBy, children).also { list ->
                    label(LabelPosition(list.itemsPath), LabelKind.LABEL, json.text("itemLabel"))
                    label(LabelPosition(list.itemsPath), LabelKind.HELP, json.text("itemHelp"))
                }
                FIELD -> definition(json, schemaPath)?.let { definition ->
                    label(LabelPosition(schemaPath), LabelKind.PLACEHOLDER, json.text("placeholder"))
                    SchemaNode.Field(schemaPath, key, openedBy, children, definition, json.get("identifiesItem")?.asBoolean(false) ?: false)
                }
                null -> null.also { problems += "$where has no type" }
                else -> null.also { problems += "$where has the unknown type $type" }
            }
        }

        private fun definition(json: JsonNode, path: SchemaPath): FieldDefinition? {
            val raw = json.text("kind")
            if (raw == null) {
                problems += "field $path has no kind"
                return null
            }
            val kind = FieldKind.entries.firstOrNull { it.name == raw }
            if (kind == null) {
                problems += "field $path has the unknown kind $raw"
                return null
            }
            return when (kind) {
                FieldKind.WEIGHTED_CHOICE -> options(json, path)?.let { FieldDefinition.Choice(FieldDefinition.Choice.Mode.WEIGHTED, it) }
                FieldKind.MULTIPLE_CHOICE -> options(json, path)?.let { FieldDefinition.Choice(FieldDefinition.Choice.Mode.MULTIPLE, it) }
                FieldKind.SINGLE_CHOICE -> options(json, path)?.let { FieldDefinition.Choice(FieldDefinition.Choice.Mode.SINGLE, it) }
                FieldKind.RANGE -> FieldDefinition.Range(json.text("unit"), json.number("min", path), json.number("max", path))
                FieldKind.TEXT -> FieldDefinition.Text(
                    maxLength = json.get("maxLength")?.takeIf { it.isInt }?.intValue(),
                    markdown = json.get("markdown")?.asBoolean(false) ?: false,
                )
                FieldKind.TAXON_NAME -> FieldDefinition.TaxonName
                FieldKind.PHOTO -> FieldDefinition.Photo
            }
        }

        private fun options(json: JsonNode, path: SchemaPath): List<FieldOption>? {
            val array = json.get("options")
            if (array == null || !array.isArray || array.isEmpty) {
                problems += "choice field $path has no options"
                return null
            }
            val keys = HashSet<String>()
            return array.mapNotNull { option ->
                val key = option.text("key")
                when {
                    key == null -> null.also { problems += "an option of $path has no key" }
                    !keys.add(key) -> null.also { problems += "option $key of $path is defined twice" }
                    else -> {
                        label(LabelPosition(path, key), LabelKind.LABEL, option.text("label"))
                        label(LabelPosition(path, key), LabelKind.HELP, option.text("help"))
                        FieldOption(key, option.number("defaultWeight", path))
                    }
                }
            }
        }

        private fun label(position: LabelPosition, kind: LabelKind, text: String?) {
            if (text != null) labels += SchemaLabel(position, kind, SchemaLabels.SOURCE_LANGUAGE, text)
        }

        private fun JsonNode.required(name: String, owner: String): String? =
            text(name) ?: null.also { problems += "$owner.$name is missing" }

        private fun JsonNode.number(name: String, path: SchemaPath): BigDecimal? {
            val value = get(name)
            return when {
                value == null || value.isNull -> null
                value.isNumber -> value.decimalValue()
                else -> null.also { problems += "$name of $path is not a number" }
            }
        }
    }

    private companion object {
        const val FORMAT_VERSION = 1
        const val MAX_PROBLEMS = 20
        const val GROUP = "GROUP"
        const val LIST = "LIST"
        const val FIELD = "FIELD"
        val COMMIT = Regex("[0-9a-f]{40}([0-9a-f]{24})?")
    }
}

/** The text of a property, null when it is absent, null, not a text or blank. */
private fun JsonNode.text(name: String): String? =
    get(name)?.takeIf { it.isTextual }?.textValue()?.takeIf { it.isNotBlank() }
