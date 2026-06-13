package org.plantaludum.base.server

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import org.plantaludum.gbif.sdk.GbifClient
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

//data class PostCarotteRequest @JsonCreator constructor(
//    @param:JsonProperty("length")
//    @field:Schema(
//        description = "Carotte length",
//        required = true,
//    )
//    val length: Int,
//)

//data class PostCarotteDto @JsonCreator constructor (
//    @param:JsonProperty("length")
//    val length: Int,
//)

data class PostCarotteDto(
    val name: String,
    val length: Int,
)

@RestController
@RequestMapping("/api/test")
class TestController(
//    val gbifClient: GbifClient,
) {

    @Operation(
        summary = "Post carotte",
        description = "Post carotte with name and length"
    )
    @PostMapping("/carotte")
    fun carotte(
        @Parameter(description = "Carotte name", required = true, example = "Mustermann")
        @RequestParam(value = "name") name: String,

        @RequestBody carotteDto: PostCarotteDto,
    ): String {
        return "Carotte $name, lenght ${carotteDto.length}"
    }

    @PostMapping("/carotte2")
    fun carotte2(
        @RequestBody carotteDto: PostCarotteDto,
    ): String {
        return "Carotte ${carotteDto.name}, lenght ${carotteDto.length}"
    }

//    @GetMapping("/occurrences")
//    suspend fun occurrences(): List<String?>? {
//        val page = gbifClient.occurrence.search.searchOccurrence(q = "Coquelicot").body();
//
//        return page.results?.map {
//            it.scientificName
//        }
//    }

}
