package org.plantaludum.base.web.integration.user

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest

class UserSocialTest : BaseWebTest() {

    @Test
    fun `unauthenticated request cannot list friends`() {
        get("/api/v1/friends")
            .then()
            .statusCode(401)
    }

    @Test
    fun `a user cannot send a friend request to themselves`() {
        val token = tokenFor("token-self", subject = "self-subject-1", roles = listOf("USER"))

        post("/api/v1/friend-requests", mapOf("targetUserId" to "self-subject-1"), token)
            .then()
            .statusCode(400)
    }

    @Test
    fun `send, accept, then the friendship appears in both users' friend lists`() {
        val alice = tokenFor("token-alice", subject = "alice-subject-1", roles = listOf("USER"))
        val bob = tokenFor("token-bob", subject = "bob-subject-1", roles = listOf("USER"))

        val friendshipId = post("/api/v1/friend-requests", mapOf("targetUserId" to "bob-subject-1"), alice)
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getString("id")

        post("/api/v1/friend-requests/$friendshipId/response", mapOf("accept" to true), bob)
            .then()
            .statusCode(200)

        val aliceFriends = get("/api/v1/friends", alice).then().statusCode(200).extract()
        assertThat(aliceFriends.jsonPath().getList<Any>("").size).isEqualTo(1)
        assertThat(aliceFriends.jsonPath().getString("[0].status")).isEqualTo("ACCEPTED")

        // areFriends query is symmetric
        val status = get("/api/v1/friends/alice-subject-1/status", bob).then().statusCode(200).extract()
        assertThat(status.jsonPath().getBoolean("areFriends")).isEqualTo(true)
    }

    @Test
    fun `a user can block another user and see them in the block list`() {
        val blocker = tokenFor("token-blocker", subject = "blocker-subject-1", roles = listOf("USER"))

        post("/api/v1/blocks", mapOf("blockedUserId" to "target-subject-1"), blocker)
            .then()
            .statusCode(201)

        val blocks = get("/api/v1/blocks", blocker).then().statusCode(200).extract()
        assertThat(blocks.jsonPath().getList<Any>("").size).isEqualTo(1)
        assertThat(blocks.jsonPath().getString("[0].blocked")).isEqualTo("target-subject-1")
    }
}
