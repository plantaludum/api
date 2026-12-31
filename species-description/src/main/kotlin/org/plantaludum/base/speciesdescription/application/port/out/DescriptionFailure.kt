package org.plantaludum.base.speciesdescription.application.port.out

/** Why an outgoing port could not answer. */
internal sealed interface DescriptionFailure {
    val message: String

    /** A file given by the operator is missing or is not what the command expects. */
    data class InvalidInput(override val message: String) : DescriptionFailure

    /** The database or another module failed. */
    data class Unavailable(override val message: String) : DescriptionFailure
}
