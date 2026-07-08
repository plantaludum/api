package org.plantaludum.common.seeder

/** Whether a seeder produces fake local-dev data or fixed reference data for production. */
enum class SeederType { DEV, PROD }

/**
 * A unit of database seed data owned by a bounded context. Implementations live in the owning
 * module's `adapter/out/persistence/seeders/` package and are Spring beans; [SeederRunner] in
 * `server` discovers and orchestrates them. [up] inserts data, [down] removes exactly what [up]
 * created. Both run at the CLI framework boundary, so throwing on failure is expected — the
 * runner wraps each call in a transaction.
 */
interface Seeder {
    /** Owning bounded context, e.g. "quiz". */
    val module: String

    /** Kebab-case descriptor unique within the module, e.g. "demo-quizzes". */
    val name: String

    val type: SeederType

    /** Lower runs first (and reverses on `down`); use to satisfy cross-module ordering. */
    val order: Int

    fun up()
    fun down()

    /** Stable identity, e.g. "quiz:demo-quizzes". */
    val id: String get() = "$module:$name"
}
