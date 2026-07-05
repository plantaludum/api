package org.plantaludum.base.user.adapter.`in`.web.api.v1

import org.plantaludum.base.user.adapter.`in`.web.V1UserSocialPaths
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.BlockApi
import org.plantaludum.base.user.application.port.`in`.BlockUserCommand
import org.plantaludum.base.user.application.port.`in`.BlockUserDtoIn
import org.plantaludum.base.user.application.port.`in`.GetBlockedUsersQuery
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.base.user.application.port.`in`.UnblockUserCommand
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
@PreAuthorize(HasRole.USER)
class BlockController(
    private val blockApi: BlockApi,
) {

    @PostMapping(V1UserSocialPaths.BLOCK_USER)
    suspend fun block(@CurrentUser user: AuthenticatedUser, @RequestBody dto: BlockUserDtoIn): ResponseEntity<*> =
        blockApi.blockUser(BlockUserCommand(blockerId = user.id, blockedId = dto.blockedUserId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.block) })

    @DeleteMapping(V1UserSocialPaths.UNBLOCK_USER)
    suspend fun unblock(@CurrentUser user: AuthenticatedUser, @PathVariable blockedUserId: String): ResponseEntity<*> =
        blockApi.unblockUser(UnblockUserCommand(blockerId = user.id, blockedId = blockedUserId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.noContent().build<Any>() })

    @GetMapping(V1UserSocialPaths.GET_BLOCKS)
    suspend fun blocks(@CurrentUser user: AuthenticatedUser): ResponseEntity<*> =
        blockApi.getBlockedUsers(GetBlockedUsersQuery(user.id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.blocks) })
}
