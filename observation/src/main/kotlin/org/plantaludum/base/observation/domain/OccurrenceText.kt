package org.plantaludum.base.observation.domain

import java.time.LocalDate
import java.time.LocalTime

/**
 * How a GBIF occurrence field written as free text becomes an observation value. The GBIF API
 * adapter and the DWCA import read the same Darwin Core fields, so they share these rules.
 */
internal object OccurrenceText {

    /** `HH:mm[:ss]` at the start of the value; anything after it (offset, interval end) is ignored. */
    private val LOCAL_TIME = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?""")

    /** The day of `eventDate`: its first 10 characters, so an interval reads as its first day. */
    fun eventDate(raw: String?): LocalDate? = raw?.trim()?.takeIf { it.length >= 10 }
        ?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }

    /**
     * The time the plant was seen, as the local time of the place. `eventTime` comes as published
     * (`10:59:13+02:00`, `14:35`, sometimes an interval): the offset is dropped on purpose, because
     * the value served is the time at which the observer saw the plant there. Without `eventTime`, the
     * time part of `eventDate` is used, except midnight, which GBIF also writes for a date-only record.
     */
    fun localTime(eventTime: String?, eventDate: String?): LocalTime? =
        eventTime?.let(::toLocalTime)
            ?: eventDate?.substringAfter('T', missingDelimiterValue = "")?.let(::toLocalTime)?.takeIf { it != LocalTime.MIDNIGHT }

    /** The most precise place name, in the language of the source: never translated, never geocoded. */
    fun preciseLocality(locality: String?, verbatimLocality: String?, stateProvince: String?): String? =
        locality.trimmedOrNull() ?: verbatimLocality.trimmedOrNull() ?: stateProvince.trimmedOrNull()

    /** The record's page on the publisher's site: `references`, else `occurrenceID`, if it is a web URL. */
    fun sourceUrl(references: String?, occurrenceId: String?): String? =
        listOf(references, occurrenceId)
            .mapNotNull { it.trimmedOrNull() }
            .firstOrNull(::isWebUrl)

    fun isWebUrl(value: String): Boolean =
        value.startsWith("https://", ignoreCase = true) || value.startsWith("http://", ignoreCase = true)

    fun String?.trimmedOrNull(): String? = this?.trim()?.ifEmpty { null }

    private fun toLocalTime(raw: String): LocalTime? {
        val match = LOCAL_TIME.find(raw.trim()) ?: return null
        val (hour, minute, second) = match.destructured
        return runCatching { LocalTime.of(hour.toInt(), minute.toInt(), second.ifEmpty { "0" }.toInt()) }.getOrNull()
    }
}
