package org.plantaludum.base.taxon.adapter.out.coldp

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.taxon.application.port.out.ColdpLine
import org.plantaludum.base.taxon.application.port.out.ColdpNameUsageRow
import org.plantaludum.base.taxon.application.port.out.ColdpVernacularNameRow
import java.nio.file.Files
import java.nio.file.Path

class ColdpFileReaderTest {

  @TempDir
  lateinit var dir: Path

  private val reader = ColdpFileReader()

  private fun write(file: String, vararg lines: String) {
    Files.writeString(dir.resolve(file), lines.joinToString("\n", postfix = "\n"))
  }

  private fun usages(): List<ColdpLine<ColdpNameUsageRow>> = buildList {
    reader.readNameUsages(dir.toString()) { add(it); true }.getOrNull()!!
  }

  @Test
  fun `reads columns by header name, whatever their order`() {
    write(
      "NameUsage.tsv",
      "col:rank\tcol:scientificName\tcol:ID\tcol:status\tcol:parentID\tcol:genus\tcol:extra",
      "species\tPapaver rhoeas\t4QHKG\taccepted\t6QK\tPapaver\tx",
    )

    val row = (usages().single() as ColdpLine.Row).value

    assertThat(row.id).isEqualTo("4QHKG")
    assertThat(row.parentId).isEqualTo("6QK")
    assertThat(row.rank).isEqualTo("species")
    assertThat(row.genus).isEqualTo("Papaver")
    assertThat(row.family).isEqualTo(null)
  }

  @Test
  fun `unescapes tabs, newlines and backslashes and reads empty cells as null`() {
    write(
      "NameUsage.tsv",
      "col:ID\tcol:status\tcol:scientificName\tcol:authorship",
      "A1\taccepted\tName\\twith tab\\\\ and \\nline\t",
    )

    val row = (usages().single() as ColdpLine.Row).value

    assertThat(row.scientificName).isEqualTo("Name\twith tab\\ and \nline")
    assertThat(row.authorship).isEqualTo(null)
  }

  @Test
  fun `a short line is reported as malformed with its line number`() {
    write("NameUsage.tsv", "col:ID\tcol:status\tcol:scientificName", "A1\taccepted", "A2\taccepted\tFine")

    val lines = usages()

    assertThat(lines[0]).isEqualTo(ColdpLine.Malformed(2))
    assertThat(lines[1]).isInstanceOf(ColdpLine.Row::class)
  }

  @Test
  fun `stops when the callback asks to`() {
    write("NameUsage.tsv", "col:ID\tcol:status", "A1\taccepted", "A2\taccepted", "A3\taccepted")

    val seen = mutableListOf<String>()
    reader.readNameUsages(dir.toString()) { line -> seen += (line as ColdpLine.Row).value.id; seen.size < 2 }

    assertThat(seen).containsExactly("A1", "A2")
  }

  @Test
  fun `a missing NameUsage file is an error, a missing VernacularName file reads as empty`() {
    assertThat(reader.readNameUsages(dir.toString()) { true }.isLeft()).isTrue()

    val names = mutableListOf<ColdpLine<ColdpVernacularNameRow>>()
    assertThat(reader.readVernacularNames(dir.toString()) { names += it; true }.isRight()).isTrue()
    assertThat(names.size).isEqualTo(0)
  }

  @Test
  fun `reads UTF-8 vernacular names`() {
    write("VernacularName.tsv", "col:taxonID\tcol:sourceID\tcol:name\tcol:language", "4QHKG\t12\tPâquerette\tfra")

    val names = buildList { reader.readVernacularNames(dir.toString()) { add(it); true } }

    assertThat((names.single() as ColdpLine.Row).value).isEqualTo(ColdpVernacularNameRow("4QHKG", "12", "Pâquerette", "fra"))
  }
}
