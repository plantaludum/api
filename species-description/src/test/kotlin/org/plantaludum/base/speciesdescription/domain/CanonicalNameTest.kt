package org.plantaludum.base.speciesdescription.domain

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test

class CanonicalNameTest {

    private fun canonical(name: String) = CanonicalName.of(name)

    @Test
    fun `a species name loses its author`() {
        assertThat(canonical("Trifolium pratense L.")).isEqualTo("Trifolium pratense")
        assertThat(canonical("Mutarda arvensis D.A.German")).isEqualTo("Mutarda arvensis")
        assertThat(canonical("Broussonetia papyrifera L'Hér. ex Vent.")).isEqualTo("Broussonetia papyrifera")
        assertThat(canonical("Fallopia convolvulus Á.Löve")).isEqualTo("Fallopia convolvulus")
        assertThat(canonical("Crepis setosa Haller f.")).isEqualTo("Crepis setosa")
        assertThat(canonical("Carex pilulifera")).isEqualTo("Carex pilulifera")
    }

    @Test
    fun `a name of one word is a genus or a family`() {
        assertThat(canonical("Geraniaceae ")).isEqualTo("Geraniaceae")
        assertThat(canonical("Acer L.")).isEqualTo("Acer")
        assertThat(canonical("Erodium L'Hér.")).isEqualTo("Erodium")
        assertThat(canonical("Castanea Daubenton")).isEqualTo("Castanea")
    }

    @Test
    fun `a name below the species keeps its rank marker and its last epithet`() {
        assertThat(canonical("Bryonia cretica subsp. dioica Tutin")).isEqualTo("Bryonia cretica subsp. dioica")
        assertThat(canonical("Alnus alnobetula subsp. alnobetula ")).isEqualTo("Alnus alnobetula subsp. alnobetula")
        assertThat(canonical("Carex oederi var. oederi")).isEqualTo("Carex oederi var. oederi")
        assertThat(canonical("Rosa canina f. alba Auct.")).isEqualTo("Rosa canina f. alba")
    }

    @Test
    fun `the hybrid sign is kept where the name has it`() {
        assertThat(canonical("Fragaria × ananassa Duchesne ex Rozier")).isEqualTo("Fragaria × ananassa")
        assertThat(canonical("Iris × germanica L.")).isEqualTo("Iris × germanica")
        assertThat(canonical("Mentha ×piperita L.")).isEqualTo("Mentha ×piperita")
        assertThat(canonical("× Cupressocyparis leylandii Dallim.")).isEqualTo("× Cupressocyparis leylandii")
    }

    @Test
    fun `a division of a genus is not its genus`() {
        assertThat(canonical("Taraxacum sect. Taraxacum F.H.Wigg.")).isEqualTo("Taraxacum sect. Taraxacum")
        assertThat(canonical("Rosa subg. Rosa")).isEqualTo("Rosa subg. Rosa")
        assertThat(canonical("Taraxacum F.H.Wigg.")).isEqualTo("Taraxacum")
    }

    @Test
    fun `spaces around and inside the name are normalised`() {
        assertThat(canonical("  Bellis   perennis  L. ")).isEqualTo("Bellis perennis")
    }

    @Test
    fun `a blank name has no canonical form`() {
        assertThat(canonical("")).isNull()
        assertThat(canonical("   ")).isNull()
    }
}
