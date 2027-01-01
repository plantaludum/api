package org.plantaludum.base.speciesdescription.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema
import java.math.BigDecimal
import java.time.Instant

@Schema(
    description = "The description of a taxon: the nodes of the description schema that lead to a value, " +
        "in the order of the schema.",
)
data class TaxonDescriptionDtoOut(
    @get:Schema(description = "Catalogue of Life id of the taxon.", example = "3W7ZK")
    val taxonId: String,
    @get:Schema(
        description = "Commit of the Botascopia scheme repository the current schema was produced from. " +
            "Null while no schema is loaded.",
        nullable = true,
        example = "580e655ddcb1a9e04f72f5ff9d860448e25a4803",
    )
    val schemaVersion: String?,
    @get:Schema(description = "Number of values of the whole description, whatever the verification filter.", example = "227")
    val filledCount: Int,
    @get:Schema(description = "Number of verified values of the whole description, whatever the verification filter.", example = "180")
    val verifiedCount: Int,
    @get:Schema(description = "Top-level nodes that lead to a value. Empty when the taxon has no value.")
    val sections: List<DescriptionNodeDtoOut>,
)

@Schema(description = "A node of a description. It is in the response because it holds a value or leads to one.")
data class DescriptionNodeDtoOut(
    @get:Schema(
        description = "Keys from the top of the schema joined by dots. An item of a repeatable list is its " +
            "own segment, `type` followed by its index from 0.",
        example = "morphology.vegetative.buds.type0.bud-length",
    )
    val path: String,
    @get:Schema(description = "Last segment of the path.", example = "bud-length")
    val key: String,
    @get:Schema(
        description = "GROUP: a group of nodes. LIST: a repeatable list, whose children are its items. " +
            "ITEM: one item of a list. FIELD: a field, which may hold a value.",
        allowableValues = ["GROUP", "LIST", "ITEM", "FIELD"],
    )
    val type: String,
    @get:Schema(description = "Label in the first requested language that has one, else in French.", nullable = true)
    val label: String?,
    @get:Schema(description = "Key of the option of the parent choice field that opens this node.", nullable = true, example = "perennial")
    val openedBy: String?,
    @get:Schema(
        description = "Kind of a field. Null for the other node types.",
        nullable = true,
        allowableValues = ["WEIGHTED_CHOICE", "MULTIPLE_CHOICE", "SINGLE_CHOICE", "TEXT", "RANGE", "TAXON_NAME"],
    )
    val kind: String?,
    @get:Schema(description = "Unit of a range field. Null for a number without unit and for the other kinds.", nullable = true, example = "cm")
    val unit: String?,
    @get:Schema(description = "Value of a field. Null for a field that only leads to the fields its options open.", nullable = true)
    val value: DescriptionValueDtoOut?,
    @get:Schema(description = "Sources of the value, in the order they were given. Null without a value.", nullable = true)
    val sources: List<DescriptionSourceDtoOut>?,
    @get:Schema(description = "Verification state of the value. Null without a value.", nullable = true)
    val verified: Boolean?,
    @get:Schema(description = "Child nodes in the order of the schema; the items of a list in the order of their index.")
    val children: List<DescriptionNodeDtoOut>,
)

@Schema(description = "A value. The kind of its field tells which properties are set.")
data class DescriptionValueDtoOut(
    @get:Schema(description = "Chosen options of a choice field, in the order of the schema.", nullable = true)
    val options: List<ChosenOptionDtoOut>? = null,
    @get:Schema(description = "Minimum of a range.", nullable = true, example = "10")
    val min: BigDecimal? = null,
    @get:Schema(description = "Maximum of a range. Equal to the minimum for a single number.", nullable = true, example = "60")
    val max: BigDecimal? = null,
    @get:Schema(description = "Content of a text field.", nullable = true)
    val text: String? = null,
    @get:Schema(description = "Scientific name held by a taxon name field, as it was entered.", nullable = true)
    val name: String? = null,
    @get:Schema(
        description = "For a taxon name field, the Catalogue of Life id of the accepted taxon whose canonical " +
            "name is exactly `name`. Null when no taxon or several taxa have this name, when the referential " +
            "could not be read, and for the other kinds.",
        nullable = true,
        example = "3W7ZK",
    )
    val taxonId: String? = null,
)

@Schema(description = "One chosen option of a choice value.")
data class ChosenOptionDtoOut(
    @get:Schema(example = "terrestrial")
    val key: String,
    @get:Schema(description = "Label in the first requested language that has one, else in French.", nullable = true, example = "terrestre")
    val label: String?,
    @get:Schema(description = "Frequency of the option, above 0 and at most 1.", example = "0.5")
    val weight: BigDecimal,
)

@Schema(description = "Where a value comes from.")
data class DescriptionSourceDtoOut(
    @get:Schema(
        description = "REFERENCE is a work cited as free text, OBSERVATION a personal observation.",
        allowableValues = ["ISBN", "URL", "DOI", "REFERENCE", "OBSERVATION"],
    )
    val kind: String,
    @get:Schema(example = "9782410013184")
    val reference: String,
)

@Schema(description = "The current description schema, as a tree in the order of the Botascopia scheme.")
data class DescriptionSchemaDtoOut(
    @get:Schema(
        description = "Commit of the Botascopia scheme repository the schema was produced from.",
        example = "580e655ddcb1a9e04f72f5ff9d860448e25a4803",
    )
    val version: String,
    @get:Schema(description = "Branch or reference of that repository the commit was read from.", example = "production")
    val sourceRef: String,
    @get:Schema(description = "Date of the commit.")
    val committedAt: Instant,
    val sections: List<SchemaNodeDtoOut>,
)

@Schema(description = "A node of the description schema.")
data class SchemaNodeDtoOut(
    @get:Schema(
        description = "Keys from the top of the schema joined by dots. The items of a repeatable list are " +
            "written `[]` after the key of the list.",
        example = "morphology.vegetative.buds[].bud-length",
    )
    val path: String,
    @get:Schema(description = "Last key of the path.", example = "bud-length")
    val key: String,
    @get:Schema(
        description = "GROUP: a group of nodes. LIST: a repeatable list, whose children are the nodes of " +
            "one item. FIELD: a field, whose children are the nodes its options open.",
        allowableValues = ["GROUP", "LIST", "FIELD"],
    )
    val type: String,
    @get:Schema(description = "Label in the first requested language that has one, else in French.", nullable = true)
    val label: String?,
    @get:Schema(description = "Help text, in the same language rule as the label.", nullable = true)
    val help: String?,
    @get:Schema(description = "Key of the option of the parent choice field that opens this node.", nullable = true, example = "perennial")
    val openedBy: String?,
    @get:Schema(description = "Label of one item of a list. Null for the other node types.", nullable = true)
    val itemLabel: String? = null,
    @get:Schema(description = "Help text of one item of a list. Null for the other node types.", nullable = true)
    val itemHelp: String? = null,
    @get:Schema(
        description = "Kind of a field. Null for the other node types.",
        nullable = true,
        allowableValues = ["WEIGHTED_CHOICE", "MULTIPLE_CHOICE", "SINGLE_CHOICE", "TEXT", "RANGE", "PHOTO", "TAXON_NAME"],
    )
    val kind: String? = null,
    @get:Schema(description = "Unit of a range field. Null for a number without unit and for the other kinds.", nullable = true, example = "cm")
    val unit: String? = null,
    @get:Schema(description = "Smallest number a range field accepts at data entry.", nullable = true)
    val min: BigDecimal? = null,
    @get:Schema(description = "Largest number a range field accepts at data entry.", nullable = true)
    val max: BigDecimal? = null,
    @get:Schema(description = "Longest text a text field accepts at data entry, in characters.", nullable = true, example = "150")
    val maxLength: Int? = null,
    @get:Schema(description = "True when a text field holds Markdown. Null for the other kinds.", nullable = true)
    val markdown: Boolean? = null,
    @get:Schema(description = "Input hint of a text or taxon name field, in the same language rule as the label.", nullable = true)
    val placeholder: String? = null,
    @get:Schema(description = "True for a field that names the item of the list it belongs to. Null for the other node types.", nullable = true)
    val identifiesItem: Boolean? = null,
    @get:Schema(description = "Options of a choice field, in the order of the Botascopia scheme. Null for the other kinds.", nullable = true)
    val options: List<SchemaOptionDtoOut>? = null,
    val children: List<SchemaNodeDtoOut>,
)

@Schema(description = "One option of a choice field.")
data class SchemaOptionDtoOut(
    @get:Schema(example = "perennial")
    val key: String,
    @get:Schema(description = "Label in the first requested language that has one, else in French.", nullable = true)
    val label: String?,
    @get:Schema(description = "Help text, in the same language rule as the label.", nullable = true)
    val help: String?,
    @get:Schema(description = "Default weight the Botascopia scheme gives the option.", nullable = true, example = "1")
    val defaultWeight: BigDecimal?,
)
