package org.plantaludum.base.server.observability

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.common.logging.LogFields
import org.slf4j.MDC
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Attaches the identifier of the authenticated caller to the log records of the request. It must
 * run after the filter that authenticates the bearer token. An anonymous request gets no field.
 *
 * Only the opaque identifier is written: the principal also holds a name and an e-mail address,
 * which must not reach a log record.
 */
class CallerIdentityFilter : OncePerRequestFilter() {

  override fun doFilterInternal(
    request: HttpServletRequest,
    response: HttpServletResponse,
    filterChain: FilterChain,
  ) {
    val caller = SecurityContextHolder.getContext().authentication?.principal as? AuthenticatedUser
    if (caller == null) {
      filterChain.doFilter(request, response)
      return
    }
    MDC.put(LogFields.USER_ID, caller.id)
    try {
      filterChain.doFilter(request, response)
    } finally {
      MDC.remove(LogFields.USER_ID)
    }
  }

  // A `suspend` controller answers in an asynchronous dispatch, on another thread. The records
  // of that second pass (response writing, error handling) need the identifier too.
  override fun shouldNotFilterAsyncDispatch(): Boolean = false
}
