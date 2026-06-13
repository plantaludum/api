package org.plantaludum.common.security

import org.plantaludum.common.logging.LoggerDelegate
//import org.plantaludum.common.security.acl.ANONYMOUS_SUBJECT_ID
//import org.plantaludum.common.security.acl.AccessSubject
//import org.plantaludum.common.security.acl.AclChecker.Companion.ROLE_SYSTEM
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.stereotype.Component

@Component
class ExecutionContext(
) {
  val log by LoggerDelegate()

}
