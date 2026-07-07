package org.plantaludum.base.user.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.user.adapter.`in`.web.V1UserSocialPaths
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.BlockApi
import org.plantaludum.base.user.application.port.`in`.BlockDtoOut
import org.plantaludum.base.user.application.port.`in`.BlockUserCommand
import org.plantaludum.base.user.application.port.`in`.BlockUserDtoIn
import org.plantaludum.base.user.application.port.`in`.GetBlockedUsersQuery
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.base.user.application.port.`in`.UnblockUserCommand
import org.plantaludum.common.application.error.ApplicationError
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

@Tag(name = "blocks", description = "Users the authenticated user has blocked.")
@RestController
@PreAuthorize(HasRole.USER)
class BlockController(
    private val blockApi: BlockApi,
) {

    @Operation(
        operationId = "blockUser",
        summary = "Block a user",
        description = "Blocks another user on behalf of the authenticated user.",
    )
    @ApiResponse(
        responseCode = "201",
        description = "The created block.",
        content = [Content(schema = Schema(implementation = BlockDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description = "The user is already blocked.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @PostMapping(V1UserSocialPaths.BLOCK_USER)
    suspend fun block(@CurrentUser user: AuthenticatedUser, @RequestBody dto: BlockUserDtoIn): ResponseEntity<*> =
        blockApi.blockUser(BlockUserCommand(blockerId = user.id, blockedId = dto.blockedUserId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.block) })

    @Operation(
        operationId = "unblockUser",
        summary = "Unblock a user",
        description = "Removes a block the authenticated user previously placed.",
    )
    @ApiResponse(responseCode = "204", description = "The block was removed.", content = [Content()])
    @ApiResponse(
        responseCode = "404",
        description = "No such block.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @DeleteMapping(V1UserSocialPaths.UNBLOCK_USER)
    suspend fun unblock(
        @CurrentUser user: AuthenticatedUser,
        @Parameter(description = "Id of the user to unblock.") @PathVariable blockedUserId: String,
    ): ResponseEntity<*> =
        blockApi.unblockUser(UnblockUserCommand(blockerId = user.id, blockedId = blockedUserId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.noContent().build<Any>() })

    @Operation(
        operationId = "getBlockedUsers",
        summary = "List blocked users",
        description = "Returns the users the authenticated user has blocked.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The user's active blocks.",
        content = [Content(array = ArraySchema(schema = Schema(implementation = BlockDtoOut::class)))],
    )
    @GetMapping(V1UserSocialPaths.GET_BLOCKS)
    suspend fun blocks(@CurrentUser user: AuthenticatedUser): ResponseEntity<*> =
        blockApi.getBlockedUsers(GetBlockedUsersQuery(user.id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.blocks) })
}
