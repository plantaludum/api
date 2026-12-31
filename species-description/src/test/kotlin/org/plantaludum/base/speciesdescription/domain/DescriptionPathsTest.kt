package org.plantaludum.base.speciesdescription.domain

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test

class DescriptionPathsTest {

    private fun schemaPathOf(dataPath: String) = DataPath.of(dataPath)!!.toSchemaPath().value

    @Test
    fun `a path outside a list is the same in the data and in the schema`() {
        assertThat(schemaPathOf("morphology.life-mode.milieu")).isEqualTo("morphology.life-mode.milieu")
        assertThat(schemaPathOf("morphology")).isEqualTo("morphology")
    }

    @Test
    fun `an item segment of the data is written as the items of its list in the schema`() {
        assertThat(schemaPathOf("morphology.vegetative.buds.type0.bud-length")).isEqualTo("morphology.vegetative.buds[].bud-length")
        assertThat(schemaPathOf("morphology.vegetative.buds.type1.bud-length")).isEqualTo("morphology.vegetative.buds[].bud-length")
        assertThat(schemaPathOf("morphology.vegetative.buds.type12")).isEqualTo("morphology.vegetative.buds[]")
    }

    @Test
    fun `two lists on one path are both converted`() {
        assertThat(schemaPathOf("a.leaves.type2.lobes.type0.shape")).isEqualTo("a.leaves[].lobes[].shape")
    }

    @Test
    fun `only a whole segment made of type and an index is an item`() {
        assertThat(DataPath.itemIndex("type0")).isEqualTo(0)
        assertThat(DataPath.itemIndex("type17")).isEqualTo(17)
        assertThat(DataPath.itemIndex("type")).isNull()
        assertThat(DataPath.itemIndex("type01")).isNull()
        assertThat(DataPath.itemIndex("types0")).isNull()
        assertThat(DataPath.itemIndex("leaf-type0")).isNull()
        assertThat(schemaPathOf("morphology.vegetative.type.herbaceous")).isEqualTo("morphology.vegetative.type.herbaceous")
        assertThat(schemaPathOf("type0.x")).isEqualTo("type0.x")
    }

    @Test
    fun `a path with an empty segment is not a path`() {
        assertThat(DataPath.of("")).isNull()
        assertThat(DataPath.of("a..b")).isNull()
        assertThat(DataPath.of("a.b.")).isNull()
    }

    @Test
    fun `a prefix keeps the first segments`() {
        val path = DataPath.of("morphology.vegetative.buds.type1.bud-length")!!

        assertThat(path.prefix(4).value).isEqualTo("morphology.vegetative.buds.type1")
        assertThat(path.prefix(5)).isEqualTo(path)
    }
}
