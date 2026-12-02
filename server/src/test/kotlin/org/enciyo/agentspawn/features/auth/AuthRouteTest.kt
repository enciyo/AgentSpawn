package org.enciyo.agentspawn.features.auth

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.enciyo.agentspawn.api.CreateUserRequest
import org.enciyo.agentspawn.api.ErrorResponse
import org.enciyo.agentspawn.api.LoginRequest
import org.enciyo.agentspawn.api.LoginResponse
import org.enciyo.agentspawn.api.UserDto
import org.enciyo.agentspawn.configurePlugins
import org.enciyo.agentspawn.configureRouting
import org.koin.dsl.module
import org.koin.ktor.plugin.Koin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AuthRouteTest {

    private val fixture = AuthFixture()
    private val json = Json { ignoreUnknownKeys = true }

    init {
        runBlocking {
            fixture.service.createUser(CreateUserRequest("admin", ADMIN_PASSWORD, isAdmin = true))
            fixture.service.createUser(CreateUserRequest("ayse", AYSE_PASSWORD))
        }
    }

    @Test
    fun `login then me`() = authTest {
        val token = login("ayse", AYSE_PASSWORD)

        val response = client.get("/auth/me") { bearerAuth(token) }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(UserDto(id = 2, username = "ayse", isAdmin = false), response.decode<UserDto>())
    }

    @Test
    fun `wrong password is 401 with its own message`() = authTest {
        val response = client.post("/auth/login") { jsonBody("""{"username":"ayse","password":"wrong-password"}""") }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertEquals("Invalid username or password", response.decode<ErrorResponse>().message)
    }

    @Test
    fun `no token is 401`() = authTest {
        val response = client.get("/agents/list")

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertEquals(NOT_AUTHORIZED, response.decode<ErrorResponse>().message)
    }

    @Test
    fun `garbage token is 401`() = authTest {
        val response = client.get("/agents/list") { bearerAuth("xyz") }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertEquals(NOT_AUTHORIZED, response.decode<ErrorResponse>().message)
    }

    @Test
    fun `after logout token is 401`() = authTest {
        val token = login("ayse", AYSE_PASSWORD)

        assertEquals(HttpStatusCode.NoContent, client.post("/auth/logout") { bearerAuth(token) }.status)

        assertEquals(HttpStatusCode.Unauthorized, client.get("/auth/me") { bearerAuth(token) }.status)
    }

    @Test
    fun `api docs open in a browser without a token but the api itself needs one`() = authTest {
        // A browser cannot send an Authorization header when opening a page; Swagger's Authorize button adds it to calls
        assertEquals(HttpStatusCode.OK, client.get("/swagger").status)
        assertEquals(HttpStatusCode.OK, client.get("/openapi").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/auth/me").status)
    }

    @Test
    fun `non admin cannot list users`() = authTest {
        val token = login("ayse", AYSE_PASSWORD)

        val response = client.get("/users") { bearerAuth(token) }

        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `admin lists users`() = authTest {
        val token = login("admin", ADMIN_PASSWORD)

        val response = client.get("/users") { bearerAuth(token) }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(listOf("admin", "ayse"), response.decode<List<UserDto>>().map { it.username })
    }

    @Test
    fun `admin creates a user who can log in`() = authTest {
        val token = login("admin", ADMIN_PASSWORD)

        val response = client.post("/users") {
            bearerAuth(token)
            jsonBody("""{"username":"mehmet","password":"mehmet-password"}""")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(UserDto(id = 3, username = "mehmet", isAdmin = false), response.decode<UserDto>())
        login("mehmet", "mehmet-password")
    }

    @Test
    fun `create user rejects bad username and short password`() = authTest {
        val token = login("admin", ADMIN_PASSWORD)
        val bodies = listOf(
            """{"username":"","password":"long-enough"}""",
            """{"username":"Ayse Kaya","password":"long-enough"}""",
            """{"username":"ab","password":"long-enough"}""",
            """{"username":"mehmet","password":"short"}""",
        )

        for (body in bodies) {
            val response = client.post("/users") {
                bearerAuth(token)
                jsonBody(body)
            }
            assertEquals(HttpStatusCode.BadRequest, response.status, body)
        }
        assertEquals(2, fixture.users.rows.size)
    }

    @Test
    fun `rejected create user never echoes the password`() = authTest {
        val token = login("admin", ADMIN_PASSWORD)

        val response = client.post("/users") {
            bearerAuth(token)
            jsonBody("""{"username":"Ayse Kaya","password":"Secret-Pass-42"}""")
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
        val body = response.bodyAsText()
        assertFalse("Secret-Pass-42" in body, body)
        assertEquals("Username must be 3-32 characters of a-z, 0-9, '_', '.' or '-'", json.decodeFromString<ErrorResponse>(body).message)
    }

    @Test
    fun `auth requests never print their password`() {
        assertFalse("Secret-Pass-42" in LoginRequest("ayse", "Secret-Pass-42").toString())
        assertFalse("Secret-Pass-42" in CreateUserRequest("ayse", "Secret-Pass-42").toString())
    }

    @Test
    fun `admin cannot delete themself`() = authTest {
        val token = login("admin", ADMIN_PASSWORD)

        val response = client.delete("/users/1") { bearerAuth(token) }

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertEquals(2, fixture.users.rows.size)
    }

    @Test
    fun `admin deletes a user and ends their sessions`() = authTest {
        val adminToken = login("admin", ADMIN_PASSWORD)
        val ayseToken = login("ayse", AYSE_PASSWORD)

        assertEquals(HttpStatusCode.NoContent, client.delete("/users/2") { bearerAuth(adminToken) }.status)

        assertEquals(HttpStatusCode.Unauthorized, client.get("/auth/me") { bearerAuth(ayseToken) }.status)
    }

    @Test
    fun `non admin cannot delete users`() = authTest {
        val token = login("ayse", AYSE_PASSWORD)

        assertEquals(HttpStatusCode.NotFound, client.delete("/users/1") { bearerAuth(token) }.status)
        assertEquals(2, fixture.users.rows.size)
    }

    @Test
    fun `handler sees current user`() = authTest {
        val token = login("ayse", AYSE_PASSWORD)

        val response = client.get("/test/whoami") { bearerAuth(token) }

        assertEquals("ayse", response.bodyAsText())
    }

    /** The production plugins and routes over fake repositories, plus a probe route that reads [currentUser]. */
    private fun authTest(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        install(Koin) { modules(module { single { fixture.service } }) }
        application {
            configurePlugins()
            configureRouting()
            routing {
                authenticated {
                    get("test/whoami") { call.respondText(whoAmI()) }
                }
            }
        }
        block()
    }

    private suspend fun ApplicationTestBuilder.login(username: String, password: String): String {
        val response = client.post("/auth/login") { jsonBody("""{"username":"$username","password":"$password"}""") }
        assertEquals(HttpStatusCode.OK, response.status, "login of $username")
        return response.decode<LoginResponse>().token
    }

    private fun HttpRequestBuilder.jsonBody(body: String) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend inline fun <reified T> HttpResponse.decode(): T = json.decodeFromString(bodyAsText())

    private companion object {
        const val ADMIN_PASSWORD = "admin-password"
        const val AYSE_PASSWORD = "ayse-password"
        const val NOT_AUTHORIZED = "You are not authorized to perform this action"
    }
}

/** Stands in for a service the handler calls: it gets the user from the coroutine context, not a parameter. */
private suspend fun whoAmI(): String = currentUser().username
