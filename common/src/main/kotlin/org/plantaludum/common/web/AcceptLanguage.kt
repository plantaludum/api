package org.plantaludum.common.web

import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity

/** Name of the request header that carries the reader's languages. */
const val ACCEPT_LANGUAGE_HEADER: String = HttpHeaders.ACCEPT_LANGUAGE

/** OpenAPI description of the header, shared by every read that serves a vernacular name. */
const val ACCEPT_LANGUAGE_DESCRIPTION: String =
    "Languages for vernacular names, as a BCP 47 weighted list. A name is served in the first " +
        "requested language that has one, else in English, else it is null. Never causes a 400."

/** Tells caches that the body depends on the reader's languages. */
fun ResponseEntity.BodyBuilder.varyByLanguage(): ResponseEntity.BodyBuilder =
    header(HttpHeaders.VARY, ACCEPT_LANGUAGE_HEADER)
