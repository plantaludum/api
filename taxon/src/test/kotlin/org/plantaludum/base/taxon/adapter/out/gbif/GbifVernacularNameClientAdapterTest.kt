package org.plantaludum.base.taxon.adapter.out.gbif

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.gbif.sdk.GbifClient

/**
 * The GBIF vernacular ACL: French only, `preferred` first, provider order as the stable fallback,
 * "no name" and out-of-range keys degrade to null, and infrastructure failures surface as errors
 * (the workflow is what turns them into a best-effort null).
 */
class GbifVernacularNameClientAdapterTest {

    private fun adapterWithResponse(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ): Pair<GbifVernacularNameClientAdapter, MockEngine> {
        val engine = MockEngine {
            respond(
                content = body,
                status = status,
                headers = Headers.build { append(HttpHeaders.ContentType, "application/json") },
            )
        }
        return GbifVernacularNameClientAdapter(GbifClient(engine = engine)) to engine
    }

    private fun body(vararg names: Triple<String, String, Boolean>): String {
        val results = names.joinToString(",") { (name, language, preferred) ->
            """{"vernacularName":"$name","language":"$language","preferred":$preferred}"""
        }
        return """{"offset":0,"limit":20,"endOfRecords":true,"count":${names.size},"results":[$results]}"""
    }

    @Test
    fun `keeps the French name flagged preferred among several French names`() {
        runBlocking {
            val (adapter, _) = adapterWithResponse(
                body(
                    Triple("Pavot", "fra", false),
                    Triple("Coquelicot", "fra", true),
                ),
            )

            val result = adapter.findPreferredFrenchName(3170048L)

            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value).isEqualTo("Coquelicot")
        }
    }

    @Test
    fun `falls back to the first French name when none is flagged preferred`() {
        runBlocking {
            val (adapter, _) = adapterWithResponse(
                body(
                    Triple("Poppy", "eng", true),
                    Triple("Pavot", "fra", false),
                    Triple("Coquelicot", "fra", false),
                ),
            )

            val result = adapter.findPreferredFrenchName(3170048L)

            assertThat((result as Either.Right).value).isEqualTo("Pavot")
        }
    }

    @Test
    fun `returns null when GBIF knows no French name`() {
        runBlocking {
            val (adapter, _) = adapterWithResponse(
                body(
                    Triple("Poppy", "eng", true),
                    Triple("Mohn", "deu", false),
                ),
            )

            val result = adapter.findPreferredFrenchName(3170048L)

            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value).isNull()
        }
    }

    @Test
    fun `returns null for an empty result`() {
        runBlocking {
            val (adapter, _) = adapterWithResponse(
                """{"offset":0,"limit":20,"endOfRecords":true,"count":0,"results":[]}""",
            )

            val result = adapter.findPreferredFrenchName(3170048L)

            assertThat((result as Either.Right).value).isNull()
        }
    }

    @Test
    fun `surfaces an HTTP failure as a server error`() {
        runBlocking {
            val (adapter, _) = adapterWithResponse("""{"error":"boom"}""", status = HttpStatusCode.InternalServerError)

            val result = adapter.findPreferredFrenchName(3170048L)

            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(ServerError::class)
        }
    }

    @Test
    fun `does not call GBIF when the usage key is outside the Int range`() {
        runBlocking {
            val (adapter, engine) = adapterWithResponse(body(Triple("Coquelicot", "fra", true)))

            val result = adapter.findPreferredFrenchName(Int.MAX_VALUE.toLong() + 1)

            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value).isNull()
            assertThat(engine.requestHistory.size).isEqualTo(0)
        }
    }
}
