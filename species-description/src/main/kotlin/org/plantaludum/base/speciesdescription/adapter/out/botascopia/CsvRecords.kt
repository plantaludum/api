package org.plantaludum.base.speciesdescription.adapter.out.botascopia

import java.io.Reader

/**
 * Reads the records of a CSV file one at a time: comma-separated cells, a cell between double
 * quotes may hold commas, line breaks and doubled quotes.
 */
internal class CsvRecords(private val reader: Reader) {
    /** Line of the file the last record started on, from 1. */
    var recordLine = 0L
        private set
    private var line = 1L
    private var pushedBack = NONE

    /**
     * The cells of the next record, null at the end of the file. With [wanted], only the cells
     * at these indexes are read: the content of the others is dropped as it is met, and their
     * place holds null. Empty lines are skipped.
     */
    fun next(wanted: Set<Int>? = null): List<String?>? {
        while (true) {
            val first = read()
            if (first == NONE) return null
            if (first == '\n'.code) continue
            if (first == '\r'.code) continue
            pushedBack = first
            break
        }
        recordLine = line
        val cells = ArrayList<String?>()
        val cell = StringBuilder()
        var quoted = false
        var cellStart = true
        var index = 0
        fun keep() = wanted == null || index in wanted
        fun endCell() {
            cells += if (keep()) cell.toString() else null
            cell.setLength(0)
            cellStart = true
            index++
        }
        while (true) {
            val c = read()
            when {
                c == NONE -> {
                    endCell()
                    return cells
                }
                quoted && c == '"'.code -> {
                    val following = read()
                    if (following == '"'.code) {
                        if (keep()) cell.append('"')
                    } else {
                        quoted = false
                        pushedBack = following
                    }
                }
                quoted -> if (keep()) cell.append(c.toChar())
                c == '"'.code && cellStart -> {
                    quoted = true
                    cellStart = false
                }
                c == ','.code -> endCell()
                c == '\n'.code -> {
                    endCell()
                    return cells
                }
                c == '\r'.code -> Unit
                else -> {
                    cellStart = false
                    if (keep()) cell.append(c.toChar())
                }
            }
        }
    }

    private fun read(): Int {
        if (pushedBack != NONE) return pushedBack.also { pushedBack = NONE }
        val c = reader.read()
        if (c == '\n'.code) line++
        return c
    }

    private companion object {
        const val NONE = -1
    }
}
