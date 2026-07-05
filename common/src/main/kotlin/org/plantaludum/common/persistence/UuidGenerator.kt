package org.plantaludum.common.persistence

import java.util.UUID

/** Generates random UUID (v4) identifiers as their canonical 36-character string. */
object UuidGenerator {
  fun nextId(): String = UUID.randomUUID().toString()
}