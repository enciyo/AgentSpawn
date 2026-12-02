@file:OptIn(ExperimentalKtorApi::class)

package org.enciyo.agentspawn.features.auth

import io.ktor.http.HttpStatusCode
import io.ktor.http.auth.HttpAuthHeader
import io.ktor.server.auth.parseAuthorizationHeader
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.ExperimentalKtorApi
import org.enciyo.agentspawn.api.CreatePersonalTokenRequest
import org.enciyo.agentspawn.api.CreateUserRequest
import org.enciyo.agentspawn.api.LoginRequest
import org.enciyo.agentspawn.api.UserDto
import org.enciyo.agentspawn.getOrRespondError
import org.enciyo.agentspawn.respondError
import org.koin.ktor.ext.inject

private const val AUTH_PATH = "auth"
private const val USERS_PATH = "users"
private const val TOKENS_PATH = "tokens"

/** `POST /auth/login` is public; the rest needs a session. */
fun Route.authRoute() = route(AUTH_PATH) {
    val service by inject<AuthService>()
    post("login") { login(service) }
    authenticated {
        post("logout") { logout(service) }
        get("me") { call.respond(currentUser().toDto()) }
        route(TOKENS_PATH) {
            get { call.respond(service.listPersonalTokens()) }
            post { createToken(service) }
            delete("{id}") { revokeToken(service) }
        }
    }
}.describe { tag(AUTH_PATH) }

/** User management for admins; declare it inside [authenticated]. */
fun Route.usersRoute() = route(USERS_PATH) {
    install(AdminOnly)
    val service by inject<AuthService>()
    get { call.respond(service.listUsers()) }
    post { create(service) }
    delete("{id}") { delete(service) }
}.describe { tag(USERS_PATH) }

private suspend fun RoutingContext.login(service: AuthService) {
    val request = call.receive<LoginRequest>()
    val result = service.login(request).getOrRespondError() ?: return
    call.respond(result)
}

private suspend fun RoutingContext.logout(service: AuthService) {
    // The bearer provider already accepted this header, so it is a single Bearer token
    val token = (call.request.parseAuthorizationHeader() as HttpAuthHeader.Single).blob
    service.logout(token)
    call.respond(HttpStatusCode.NoContent)
}

private suspend fun RoutingContext.createToken(service: AuthService) {
    val request = call.receive<CreatePersonalTokenRequest>()
    val result = service.createPersonalToken(request).getOrRespondError() ?: return
    call.respond(result)
}

private suspend fun RoutingContext.revokeToken(service: AuthService) {
    val id = call.parameters["id"]?.toIntOrNull() ?: run {
        call.respondError(HttpStatusCode.BadRequest, "Invalid token id")
        return
    }
    service.revokePersonalToken(id).getOrRespondError() ?: return
    call.respond(HttpStatusCode.NoContent)
}

private suspend fun RoutingContext.create(service: AuthService) {
    val request = call.receive<CreateUserRequest>()
    val result = service.createUser(request).getOrRespondError() ?: return
    call.respond(result)
}

private suspend fun RoutingContext.delete(service: AuthService) {
    val id = call.parameters["id"]?.toIntOrNull() ?: run {
        call.respondError(HttpStatusCode.BadRequest, "Invalid user id")
        return
    }
    service.deleteUser(id).getOrRespondError() ?: return
    call.respond(HttpStatusCode.NoContent)
}

private fun UserContext.toDto() = UserDto(id = userId, username = username, isAdmin = isAdmin)
