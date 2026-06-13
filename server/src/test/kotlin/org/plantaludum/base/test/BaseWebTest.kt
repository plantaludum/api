package org.plantaludum.base.test

import org.plantaludum.common.logging.LoggerDelegate
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestMethodOrder
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.junit.jupiter.SpringExtension

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(SpringExtension::class)
@SpringBootTest(
  classes = [
//    plantaludumApplication::class,
//    ServerConfig::class,
//    UserModuleConfig::class,
  ],
  webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
open class BaseWebTest {

  val log by LoggerDelegate()

//  @Autowired
//  lateinit var objectMapper: ObjectMapper
//
//  @Autowired
//  lateinit var registerUserApi: RegisterUserApi
//
//  @Autowired
//  lateinit var findUserApi: FindUserApi
//
//  @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
//  @LocalServerPort
//  lateinit var port: Integer
//
//  companion object {
//  }
//
//  protected fun createUser(email: String, msisdn: String): RegisteredUserDto {
//    return registerUser(RegisterUserInputDto(
//      email = email,
//      msisdn = msisdn,
//      password = "password",
//    ))
//  }
//
//  protected fun authorizeUser(email: String, msisdn: String) : SuccessfulLogin = try {
//    loginUser(UserLoginInputDto(email, "password"))
//  } catch (ex: Throwable) {
//    createUser(email, msisdn)
//    loginUser(UserLoginInputDto(email, "password"))
//  }
//
//  protected fun authorizeAdminUser() : SuccessfulLogin {
//    val email = "admin@liquidsoftware.io"
//    val password = "password"
//    runAsSuperUserBlocking {
//      registerUserApi.registerUser(
//        RegisterUserCommand(
//          msisdn = "5125551234",
//          email = email,
//          password = password,
//          role = RoleDto.ROLE_ADMIN.name
//        )
//      ).getOrElse { failWithApplicationError("register admin user", it) }
//    }
//    return loginUser(UserLoginInputDto(email, "password"))
//  }
//
//  protected fun findUserByEmail(email: String): UserDto =
//    runAsSuperUserBlocking {
//      findUserApi.findUserByEmail(FindUserByEmailQuery(email))
//        .getOrElse { failWithApplicationError("find user by email", it) }
//        .userDto
//    }
//
//  protected fun registerUser(newUser: RegisterUserInputDto): RegisteredUserDto {
//    log.info("Registering User with email: ${newUser.email}")
//    return post("/user/register", newUser)
//      .then()
//      .statusCode(200)
//      .extract().`as`(RegisteredUserDto::class.java)
//  }
//
//  protected fun loginUser(loginDto: UserLoginInputDto): SuccessfulLogin {
//    log.info("Authenticating User with email ${loginDto.username}")
//    return post("/auth/login", loginDto)
//      .then()
//      .statusCode(200)
//      .extract().`as`(SuccessfulLogin::class.java)
//  }
//
//  protected fun get(path: String, token: String? = null): Response =
//    RestAssured.given().baseUri("http://localhost:${port}").apply {
//      token?.let {
//        this.header("Authorization", "Bearer $token")
//      }
//    }.get(path)
//
//  protected fun post(path: String, body: Any, token: String? = null): Response =
//    RestAssured.given().baseUri("http://localhost:${port}").apply {
//      token?.let {
//        this.header("Authorization", "Bearer $token")
//      }
//    }
//      .contentType(ContentType.JSON)
//      .body(body)
//      .post(path)
//
//
//  protected fun asJson(payload: Any) : String = objectMapper.writeValueAsString(payload)
//
//  private fun failWithApplicationError(action: String, error: ApplicationError): Nothing =
//    error("Failed to $action: [${error.code}] ${error.message}")

}
