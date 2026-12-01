@file:OptIn(ExperimentalKtorApi::class)

package org.enciyo.agentspawn.features.process

import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.ExperimentalKtorApi
import org.enciyo.agentspawn.features.auth.currentUser
import org.enciyo.agentspawn.getOrRespondError
import org.enciyo.agentspawn.respondError
import org.koin.ktor.ext.inject

private const val PATH = "processes"

fun Route.processRoute() = route(PATH) {
    val service by inject<ProcessService>()
    val systemStats by inject<SystemStatsService>()
    get { call.respond(service.list(currentUser())) }
    get("system") { call.respond(systemStats.stats()) }
    post("{pid}/kill") { kill(service) }
}.describe { tag(PATH) }

private suspend fun RoutingContext.kill(service: ProcessService) {
    val pid = call.parameters["pid"]?.toLongOrNull()
        ?: return call.respondError(HttpStatusCode.BadRequest, "Invalid pid")
    service.kill(currentUser(), pid).getOrRespondError() ?: return
    call.respond(HttpStatusCode.NoContent)
}
