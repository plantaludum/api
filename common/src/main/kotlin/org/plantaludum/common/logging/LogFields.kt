package org.plantaludum.common.logging

/**
 * Names of the fields a log record may carry. A field that a developer filters by has one name
 * for the whole API, declared here. Add a new name to this file before using it.
 *
 * The values are low in number of names, not of values: a field may hold an identifier. Never
 * use one of them as a metric label, except [MODULE], [USE_CASE] and [JOB].
 */
object LogFields {
  /** Opaque identifier of the authenticated caller. The only way a record names a person. */
  const val USER_ID = "user.id"
  const val MODULE = "module"
  const val USE_CASE = "use_case"
  const val JOB = "job"
  const val BATCH_ID = "batch.id"
  const val TAXON_ID = "taxon.id"
  const val SPECIES = "species"
  const val DOWNLOAD_KEY = "download.key"

  /** Identifier the API gives to a feedback when it stores it. */
  const val FEEDBACK_ID = "feedback.id"

  /** GBIF identifier of one observation. */
  const val OBSERVATION_ID = "observation.id"

  /** Simple class name of an exception or of a business error, or the code of a known problem. */
  const val ERROR_TYPE = "error.type"

  /** Text of an error. Only for errors whose text cannot hold a name, an e-mail or a search term. */
  const val ERROR_MESSAGE = "error.message"
}
