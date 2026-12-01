package org.enciyo.agentspawn.di

import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.sse.SSE
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import org.enciyo.agentspawn.API_BASE_URL
import org.enciyo.agentspawn.data.Client
import org.enciyo.agentspawn.ui.features.chat.ChatViewModel
import org.enciyo.agentspawn.ui.features.customize.CustomizeViewModel
import org.enciyo.agentspawn.ui.features.processes.ProcessesViewModel
import org.enciyo.agentspawn.ui.features.accounts.AccountsViewModel
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val appModule = module {
    single { provideHttpClient() }
    singleOf(::Client)
    viewModelOf(::AccountsViewModel)
    viewModelOf(::ChatViewModel)
    viewModelOf(::CustomizeViewModel)
    viewModelOf(::ProcessesViewModel)
}


private fun provideHttpClient() = HttpClient(Js) {
    defaultRequest {
        url(API_BASE_URL)
    }
    install(SSE)
    install(ContentNegotiation) {
        json(Json {
            ignoreUnknownKeys = true
        })
    }
}
