package org.plantaludum.common.observability

/**
 * Names and label keys of the observations the API opens itself. Every label value comes from a
 * small fixed set (a module, a method name, an outcome, a class name), never from a request.
 */
object ObservationNames {
  const val USE_CASE = "plantaludum.usecase"
  const val JOB = "plantaludum.job"

  const val MODULE_KEY = "module"
  const val API_KEY = "api"
  const val USE_CASE_KEY = "use_case"

  /**
   * Not `job`: Prometheus gives every series a `job` label of its own, the service name, which
   * would replace this one and merge all jobs into one series.
   */
  const val JOB_KEY = "job.name"
  const val OUTCOME_KEY = "outcome"

  /** Simple class name of the business error or of the exception, [NO_FAILURE] otherwise. */
  const val FAILURE_KEY = "failure"

  /** `false` for a job pass that found nothing to do. */
  const val WORKED_KEY = "worked"

  const val OUTCOME_SUCCESS = "success"
  const val OUTCOME_FAILURE = "failure"
  const val OUTCOME_CANCELLED = "cancelled"
  const val NO_FAILURE = "none"
}
