package org.plantaludum.base.speciesdescription.adapter.out.botascopia

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Texts of the data export. The export writes a text as bytes: an ASCII character as itself, any
 * other byte as a backslash followed by its decimal value (`\195\169` for `é`), a line break as
 * `\n`, a quote as `\"`. Some cells hold raw UTF-8 instead, and the file has bytes that are not
 * valid UTF-8, written by a Windows-1252 editor.
 *
 * A cell is handled as a string that holds one character per byte of the file, which is what
 * reading the file as ISO-8859-1 gives, so that no byte is lost before it is decoded here.
 */
internal object ExportText {
    private val WINDOWS_1252: Charset = Charset.forName("windows-1252")

    /** The readable text of [cell]: escapes resolved, bytes read as UTF-8, else as Windows-1252. */
    fun decode(cell: String): String {
        if (cell.all { it.code < 0x80 && it != '\\' }) return cell
        val bytes = ByteArrayOutputStream(cell.length)
        var index = 0
        while (index < cell.length) {
            val c = cell[index]
            if (c != '\\' || index + 1 >= cell.length) {
                bytes.write(c.code)
                index++
                continue
            }
            val next = cell[index + 1]
            when {
                next.isAsciiDigit() -> {
                    var end = index + 1
                    while (end < cell.length && end < index + 4 && cell[end].isAsciiDigit()) end++
                    val value = cell.substring(index + 1, end).toInt()
                    if (value > 0xFF) {
                        // Not a byte: the first two digits are one, the third is a character.
                        bytes.write(cell.substring(index + 1, end - 1).toInt())
                        end--
                    } else {
                        bytes.write(value)
                    }
                    index = end
                }
                next == 'n' -> { bytes.write('\n'.code); index += 2 }
                next == '"' || next == '\\' -> { bytes.write(next.code); index += 2 }
                else -> { bytes.write(c.code); index++ }
            }
        }
        return decodeBytes(bytes.toByteArray())
    }

    private fun decodeBytes(bytes: ByteArray): String {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val input = ByteBuffer.wrap(bytes)
        val output = CharBuffer.allocate(bytes.size)
        while (true) {
            val result = decoder.decode(input, output, true)
            if (!result.isError) break
            repeat(result.length()) { output.put(WINDOWS_1252.decode(ByteBuffer.wrap(byteArrayOf(input.get())))) }
        }
        decoder.flush(output)
        output.flip()
        return output.toString()
    }

    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
}
