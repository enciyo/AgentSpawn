@file:OptIn(
    io.ktor.utils.io.ExperimentalKtorApi::class,
    kotlinx.serialization.ExperimentalSerializationApi::class,
)

package org.enciyo.agentspawn

import org.enciyo.agentspawn.features.agent.WorktreeCleanup
import io.github.smiley4.ktorredoc.redoc
import io.ktor.server.sse.SSE
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.cors.routing.*
import io.ktor.server.plugins.openapi.*
import io.ktor.server.plugins.requestvalidation.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.plugins.swagger.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.routing.openapi.*
import io.swagger.codegen.v3.generators.html.StaticHtmlCodegen
import org.enciyo.agentspawn.configs.AppConfig
import org.enciyo.agentspawn.configs.handle
import org.enciyo.agentspawn.di.appModule
import org.enciyo.agentspawn.features.agent.agentRoute
import org.enciyo.agentspawn.features.auth.AuthService
import org.enciyo.agentspawn.features.auth.LinuxUserProvisioner
import org.enciyo.agentspawn.features.auth.UserContextFactory
import org.enciyo.agentspawn.features.auth.UserRepository
import org.enciyo.agentspawn.features.auth.authRoute
import org.enciyo.agentspawn.features.auth.authenticated
import org.enciyo.agentspawn.features.auth.sessionAuth
import org.enciyo.agentspawn.features.auth.usersRoute
import org.enciyo.agentspawn.features.github.githubRoute
import org.enciyo.agentspawn.features.mcp.mcpRoute
import org.enciyo.agentspawn.features.process.processRoute
import org.enciyo.agentspawn.features.shell.shellRoute
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database
import org.koin.core.KoinKtorApplication
import org.koin.ktor.ext.inject
import org.koin.ktor.plugin.Koin
import org.koin.logger.slf4jLogger

fun main(args: Array<String>) {
    EngineMain.main(args)
}

suspend fun Application.module() {
    install(Koin) { handle() }
    val appConfig by inject<AppConfig>()
    configurePlugins()
    configureDatabases(appConfig)
    // Needs the users table, so it runs after migrations
    inject<AuthService>().value.bootstrapAdmin(appConfig.adminUsername, appConfig.adminPassword)
    ensureUserAccounts()
    configureRouting()
    // Needs the database, so it starts after migrations
    inject<WorktreeCleanup>().value.start()
}

/** Container rebuilds wipe `/etc/passwd` but keep the homes, so every start recreates the users' accounts. */
private suspend fun Application.ensureUserAccounts() {
    val users by inject<UserRepository>()
    val contexts by inject<UserContextFactory>()
    inject<LinuxUserProvisioner>().value.ensureAll(users.all().map(contexts::of))
}

internal fun Application.configurePlugins() {
    val authService by inject<AuthService>()
    install(ContentNegotiation) { handle() }
    install(CORS) { handle() }
    install(RequestValidation) { handle() }
    install(StatusPages) { handle() }
    install(SSE)
    install(Authentication) { sessionAuth(authService) }
}

context(application: Application)
private fun KoinKtorApplication.handle() {
    slf4jLogger()
    modules(application.appModule)
}

internal fun Application.configureRouting() {
    routing {
        get("/") { call.respondRedirect("/swagger", permanent = true) }
        authRoute()
        authenticated {
            usersRoute()
            shellRoute()
            agentRoute()
            githubRoute()
            mcpRoute()
            processRoute()
            swaggerUI(path = "swagger") { handle() }
            openAPI(path = "openapi") { handle() }
            route("redoc") {
                redoc(openApiUrl = "openapi")
            }
        }
    }
}

private fun SwaggerConfig.handle() {
    version = "5.31.0"
    source = OpenApiDocSource.Routing(ContentType.Application.Json) { routingRoot.descendants() }
}

private fun OpenAPIConfig.handle() {
    openapiVersion = "3.1.0"
    codegen = StaticHtmlCodegen()
    source = OpenApiDocSource.Routing(ContentType.Application.Json) { routingRoot.descendants() }
}


private fun Application.configureDatabases(appConfig: AppConfig) {
    val jdbcUrl = appConfig.database.jdbcUrl
    val user = appConfig.database.user
    val password = appConfig.database.password

    Flyway.configure()
        .dataSource(jdbcUrl, user, password)
        .locations("classpath:db/migration")
        .ignoreMigrationPatterns("*:missing", "*:future")
        .load()
        .migrate()

    // DriverManager skips a null user/password, so credentials inside the connection string still apply
    Database.connect(getNewConnection = { java.sql.DriverManager.getConnection(jdbcUrl, user, password) })
}