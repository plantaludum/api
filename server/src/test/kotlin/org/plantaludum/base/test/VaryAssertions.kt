package org.plantaludum.base.test

import assertk.assertThat
import assertk.assertions.contains
import io.restassured.response.Response

/** The response tells caches that it depends on `Accept-Language`. */
fun Response.assertVariesByLanguage() {
  val varied = headers.getValues("Vary").flatMap { it.split(",") }.map { it.trim() }
  assertThat(varied).contains("Accept-Language")
}
