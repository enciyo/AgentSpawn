package org.enciyo.agentspawn.di

import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.request
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import org.enciyo.agentspawn.API_BASE_URL
import org.enciyo.agentspawn.data.AgentContentCache
import org.enciyo.agentspawn.data.Client
import org.enciyo.agentspawn.data.ListCache
import org.enciyo.agentspawn.data.SessionStore
import org.enciyo.agentspawn.ui.features.accounts.AccountsViewModel
import org.enciyo.agentspawn.ui.features.accounts.PersonalTokensViewModel
import org.enciyo.agentspawn.ui.features.accounts.UsersViewModel
import org.enciyo.agentspawn.ui.features.chat.ChatViewModel
import org.enciyo.agentspawn.ui.features.customize.CustomizeViewModel
import org.enciyo.agentspawn.ui.features.login.LoginViewModel
import org.enciyo.agentspawn.ui.features.processes.ProcessesViewModel
import org.enciyo.agentspawn.ui.features.splash.StartupViewModel
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val appModule = module {
    singleOf(::SessionStore)
    single { provideHttpClient(get()) }
    singleOf(::Client)
    singleOf(::ListCache)
    singleOf(::AgentContentCache)
    viewModelOf(::AccountsViewModel)
    viewModelOf(::ChatViewModel)
    viewModelOf(::CustomizeViewModel)
    viewModelOf(::ProcessesViewModel)
    viewModelOf(::LoginViewModel)
    viewModelOf(::StartupViewModel)
    viewModelOf(::UsersViewModel)
    viewModelOf(::PersonalTokensViewModel)
}


private fun provideHttpClient(sessionStore: SessionStore) = HttpClient(Js) {
    defaultRequest {
        url(API_BASE_URL)
        // Runs for every request, SSE streams included, so a new login or logout applies right away
        sessionStore.token.value?.let { bearerAuth(it) }
    }
    HttpResponseValidator {
        validateResponse { response ->
            if (response.status == HttpStatusCode.Unauthorized) onUnauthorized(response, sessionStore)
        }
    }
    install(SSE)
    install(ContentNegotiation) {
        json(Json {
            ignoreUnknownKeys = true
        })
    }
}

/**
 * Drops the token when the session is gone (expired, revoked, user deleted); the app then returns to Login.
 * Some routes answer 401 for their own reasons (`agents/status` when a provider CLI is not logged in,
 * `auth/login` for a wrong password), so only a 401 from `auth/me` counts. Any other 401 asks `auth/me`,
 * and that answer comes back through this check.
 */
private suspend fun onUnauthorized(response: HttpResponse, sessionStore: SessionStore) {
    val path = response.request.url.encodedPath
    when {
        path.endsWith(ME_PATH) -> sessionStore.clear()
        path.endsWith(LOGIN_PATH) -> Unit
        sessionStore.token.value != null -> response.call.client.get(ME_PATH)
    }
}

private const val ME_PATH = "auth/me"
private const val LOGIN_PATH = "auth/login"
