package org.plantaludum.base.web.integration.feedback

import io.restassured.RestAssured
import io.restassured.http.ContentType
import io.restassured.response.Response

internal const val FEEDBACK_PATH = "/api/v1/feedback"

internal fun feedbackBody(message: String, vararg changes: Pair<String, Any?>): Map<String, Any?> = mapOf(
    "type" to "bug",
    "message" to message,
    "contactAllowed" to false,
    "appVersion" to "1.3.0",
    "platform" to "android",
    "osVersion" to "16",
    "deviceModel" to "Google Pixel 9",
    "language" to "fr",
    "environment" to "dev",
) + changes

/** [body] is sent as it is when it is a String, so that a test can send invalid JSON; null sends no body. */
internal fun postFeedback(port: Int, body: Any?, token: String? = null): Response =
    RestAssured.given().baseUri("http://localhost:$port").apply {
        token?.let { header("Authorization", "Bearer $it") }
        body?.let { body(it) }
    }
        .contentType(ContentType.JSON)
        .post(FEEDBACK_PATH)
