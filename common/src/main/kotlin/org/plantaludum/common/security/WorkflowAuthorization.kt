package org.plantaludum.common.security
//
//import arrow.core.raise.Raise
//import arrow.core.raise.context.ensure
//import arrow.core.raise.context.raise
//import arrow.core.raise.either
//import org.plantaludum.common.ext.toWorkflowError
//import org.plantaludum.common.security.acl.AccessDenied
//import org.plantaludum.common.security.acl.AccessSubject
//import org.plantaludum.common.security.acl.Acl
//import org.plantaludum.common.security.acl.AclChecker
//import org.plantaludum.common.security.acl.AuthorizationError
//import org.plantaludum.common.security.acl.DenialContext
//import org.plantaludum.common.security.acl.Permission
//import org.plantaludum.common.security.acl.SecuredResource
//import org.plantaludum.common.security.acl.authorizer
//import org.plantaludum.common.security.acl.arrow.ensureCanManage
//import org.plantaludum.common.security.acl.arrow.ensureCanRead
//import org.plantaludum.common.security.acl.arrow.ensureCanWrite
//import org.plantaludum.common.security.spring.SpringSecurityAccessSubjectProvider
//import org.plantaludum.common.workflow.WorkflowError
//
//private val aclChecker = AclChecker()
//
//private val securedResourceAccess = authorizer<AccessSubject, SecuredResource> {
//  canManage { subject, resource ->
//    aclChecker.hasPermission(resource.acl(), subject, Permission.MANAGE)
//  }
//  canWrite { subject, resource ->
//    aclChecker.hasPermission(resource.acl(), subject, Permission.WRITE)
//  }
//  canRead { subject, resource ->
//    aclChecker.hasPermission(resource.acl(), subject, Permission.READ)
//  }
//}
//
//context(_: Raise<WorkflowError>)
//suspend fun SpringSecurityAccessSubjectProvider.ensureCurrentUserCanRead(acl: Acl) {
//  either {
//    aclChecker.ensureCanRead(currentSubject(), acl)
//  }.fold(
//    { raise(it.toWorkflowError()) },
//    {},
//  )
//}
//
//context(_: Raise<WorkflowError>)
//suspend fun SpringSecurityAccessSubjectProvider.ensureCurrentUserCanWrite(acl: Acl) {
//  either {
//    aclChecker.ensureCanWrite(currentSubject(), acl)
//  }.fold(
//    { raise(it.toWorkflowError()) },
//    {},
//  )
//}
//
//context(_: Raise<WorkflowError>)
//suspend fun SpringSecurityAccessSubjectProvider.ensureCurrentUserCanManage(acl: Acl) {
//  either {
//    aclChecker.ensureCanManage(currentSubject(), acl)
//  }.fold(
//    { raise(it.toWorkflowError()) },
//    {},
//  )
//}
//
//context(_: Raise<WorkflowError>)
//suspend fun SpringSecurityAccessSubjectProvider.ensureCurrentUserCanRead(resource: SecuredResource) {
//  ensureCurrentUserHasAccess(resource, Permission.READ)
//}
//
//context(_: Raise<WorkflowError>)
//suspend fun SpringSecurityAccessSubjectProvider.ensureCurrentUserCanWrite(resource: SecuredResource) {
//  ensureCurrentUserHasAccess(resource, Permission.WRITE)
//}
//
//context(_: Raise<WorkflowError>)
//suspend fun SpringSecurityAccessSubjectProvider.ensureCurrentUserCanManage(resource: SecuredResource) {
//  ensureCurrentUserHasAccess(resource, Permission.MANAGE)
//}
//
//context(_: Raise<WorkflowError>)
//private suspend fun SpringSecurityAccessSubjectProvider.ensureCurrentUserHasAccess(
//  resource: SecuredResource,
//  permission: Permission,
//) {
//  val subject = currentSubject()
//  either<AuthorizationError, Unit> {
//    ensure(securedResourceAccess.hasAccess(subject, resource, permission)) {
//      AccessDenied(
//        permission = permission,
//        context = DenialContext.Acl(
//          resourceId = resource.acl().resourceId,
//          subjectId = subject.userId,
//        ),
//      )
//    }
//  }.fold(
//    { raise(it.toWorkflowError()) },
//    {},
//  )
//}
