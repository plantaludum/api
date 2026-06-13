package org.plantaludum.common.ext

//import com.mongodb.MongoException
//import org.plantaludum.common.security.acl.AccessDenied
//import org.plantaludum.common.security.acl.DenialContext
//import org.plantaludum.common.security.acl.Permission

class UsefulExtensionsTest {
//
//  @Test
//  fun `permission denied maps to UnauthorizedWorkflowError`() {
//    val error = AccessDenied(
//      permission = Permission.WRITE,
//      context = DenialContext.Acl(
//        resourceId = "appointment-1",
//        subjectId = "user-1",
//      ),
//    ).toWorkflowError()
//
//    assertInstanceOf(UnauthorizedWorkflowError::class.java, error)
//    assertEquals(
//      "No access to: appointment-1 Permission: WRITE Subject: user-1",
//      error.message
//    )
//  }
//
//  @Test
//  fun `access denied without acl context maps to generic UnauthorizedWorkflowError`() {
//    val error = AccessDenied(
//      permission = Permission.READ,
//      context = DenialContext.Unknown,
//    ).toWorkflowError()
//
//    assertInstanceOf(UnauthorizedWorkflowError::class.java, error)
//    assertEquals("No access. Permission: READ", error.message)
//  }
//
//  @Test
//  fun `workflowBoundary maps data access exceptions to ServerError`() = runBlocking {
//    val result = either<WorkflowError, Unit> {
//      workflowBoundary { throw DataAccessResourceFailureException("db down") }
//    }
//
//    val error = (result as Either.Left).value
//    assertInstanceOf(ServerError::class.java, error)
//    assertEquals("Server Error: db down", error.message)
//  }
//
//  @Test
//  fun `workflowBoundary maps mongo exceptions to ServerError`() = runBlocking {
//    val result = either<WorkflowError, Unit> {
//      workflowBoundary { throw MongoException(1, "mongo down") }
//    }
//
//    val error = (result as Either.Left).value
//    assertInstanceOf(ServerError::class.java, error)
//    assertEquals("Server Error: mongo down", error.message)
//  }
//
//  @Test
//  fun `workflowBoundary rethrows cancellation exceptions`() {
//    assertThrows(CancellationException::class.java) {
//      runBlocking {
//        either<WorkflowError, Unit> {
//          workflowBoundary { throw CancellationException("cancelled") }
//        }
//      }
//    }
//  }
}
