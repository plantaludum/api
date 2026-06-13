package org.plantaludum.common.security.auth

import org.springframework.security.core.Authentication
import org.springframework.stereotype.Component

@Component("authorization")
class Authorization {

  fun hasGroup(authentication: Authentication?, group: String): Boolean {
    val authority = "GROUP_$group"
    return authentication?.authorities?.any { it.authority == authority } == true
  }

  fun hasClientAuthority(authentication: Authentication?, client: String, role: String): Boolean {
    val authority = "CLIENT_${client}_$role"
    return authentication?.authorities?.any { it.authority == authority } == true
  }

  fun hasRealmRole(authentication: Authentication?, role: String): Boolean {
    val authority = "ROLE_$role"
    return authentication?.authorities?.any { it.authority == authority } == true
  }
}