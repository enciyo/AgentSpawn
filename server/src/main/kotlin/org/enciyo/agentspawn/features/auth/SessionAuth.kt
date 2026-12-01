package org.enciyo.agentspawn.features.auth

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.Hook
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.isHandled
import io.ktor.server.auth.AuthenticationChecked
import io.ktor.server.auth.AuthenticationConfig
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.bearer
import io.ktor.server.auth.principal
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.coroutines.withContext

/** Name of the bearer provider that checks session tokens. */
private const val SESSION_AUTH = "session"

/** `Authorization: Bearer <token>`; the principal is the token's [UserContext]. */
fun AuthenticationConfig.sessionAuth(authService: AuthService) {
    bearer(SESSION_AUTH) {
        authenticate { credential -> authService.authenticate(credential.token) }
    }
}

/**
 * Routes that need a session. Their handlers run with the user in the coroutine context,
 * so any service they call can read it with [currentUser].
 */
fun Route.authenticated(build: Route.() -> Unit): Route = authenticate(SESSION_AUTH) {
    install(UserInCoroutineContext)
    build()
}

/**
 * Lets only admins through. Everyone else gets the same empty 404 as a route that does not exist,
 * so the admin routes do not reveal themselves. Install it inside [authenticated].
 */
val AdminOnly = createRouteScopedPlugin("AdminOnly") {
    on(AuthenticationChecked) { call ->
        if (call.isHandled) return@on
        if (call.principal<UserContext>()?.isAdmin != true) call.respond(HttpStatusCode.NotFound)
    }
}

/**
 * Runs [block] with the call's user in the coroutine context. For SSE handlers: an engine may write the event
 * stream outside the call's coroutine (Ktor's test engine does), where [authenticated] has not put the user.
 */
suspend fun <T> ApplicationCall.withUser(block: suspend () -> T): T {
    val user = principal<UserContext>() ?: error("No user for this call")
    return withContext(user) { block() }
}

private val UserInCoroutineContext = createRouteScopedPlugin("UserInCoroutineContext") {
    on(WrapCall, Unit)
}

/** Route-scoped plugins cannot wrap a call through `onCall`, so this hook intercepts the pipeline itself. */
private object WrapCall : Hook<Unit> {
    override fun install(pipeline: ApplicationCallPipeline, handler: Unit) {
        pipeline.intercept(ApplicationCallPipeline.Call) {
            // Null only when authentication already answered 401; the handler is skipped then
            val user = call.principal<UserContext>() ?: return@intercept
            withContext(user) { proceed() }
        }
    }
}
