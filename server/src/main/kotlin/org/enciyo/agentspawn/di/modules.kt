package org.enciyo.agentspawn.di

import com.typesafe.config.ConfigFactory
import io.ktor.server.application.Application
import io.ktor.server.config.HoconApplicationConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.enciyo.agentspawn.cli.providers.ClaudeCli
import org.enciyo.agentspawn.cli.providers.CursorCli
import org.enciyo.agentspawn.cli.FileCli
import org.enciyo.agentspawn.cli.GitCli
import org.enciyo.agentspawn.cli.GitHubCli
import org.enciyo.agentspawn.cli.McpProbe
import org.enciyo.agentspawn.cli.McpSdkClient
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.cli.ShellRunner
import org.enciyo.agentspawn.cli.SqlLiteCli
import org.enciyo.agentspawn.cli.agent.AgentProviderFactory
import org.enciyo.agentspawn.cli.agent.DefaultAgentProviderFactory
import org.enciyo.agentspawn.configs.AppConfig
import org.enciyo.agentspawn.features.agent.AgentRepository
import org.enciyo.agentspawn.features.agent.AgentRepositoryImpl
import org.enciyo.agentspawn.features.agent.AgentService
import org.enciyo.agentspawn.features.agent.WorktreeCleanup
import org.enciyo.agentspawn.features.agent.AgentStreamHub
import org.enciyo.agentspawn.features.auth.AuthService
import org.enciyo.agentspawn.features.auth.LauncherServerShell
import org.enciyo.agentspawn.features.auth.LinuxUserProvisioner
import org.enciyo.agentspawn.features.auth.PendingLogins
import org.enciyo.agentspawn.features.auth.ServerShell
import org.enciyo.agentspawn.features.auth.PersonalTokenRepository
import org.enciyo.agentspawn.features.auth.PersonalTokenRepositoryImpl
import org.enciyo.agentspawn.features.auth.SessionRepository
import org.enciyo.agentspawn.features.auth.SessionRepositoryImpl
import org.enciyo.agentspawn.features.auth.UserContextFactory
import org.enciyo.agentspawn.features.auth.UserProvisioner
import org.enciyo.agentspawn.features.auth.UserRepository
import org.enciyo.agentspawn.features.auth.UserRepositoryImpl
import org.enciyo.agentspawn.features.github.GithubService
import org.enciyo.agentspawn.features.mcp.McpStatusService
import org.enciyo.agentspawn.features.mcp.McpService
import org.enciyo.agentspawn.features.process.ProcessService
import org.enciyo.agentspawn.features.process.SystemStatsService
import org.enciyo.agentspawn.features.secrets.SecretCipher
import org.enciyo.agentspawn.features.secrets.SecretStore
import org.enciyo.agentspawn.features.secrets.SecretStoreImpl
import org.enciyo.agentspawn.features.shell.ShellService
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.bind
import org.koin.dsl.module


val Application.appModule
    get() =
        module {
            single { CoroutineScope(SupervisorJob()) }

            //Cli
            // Every process of a user gets that user's stored CLI tokens (GH_TOKEN, ...) in its environment
            single { ProcessLauncher(get<AppConfig>().isolationEnabled, get<SecretStore>()::envFor) }
            singleOf(::SqlLiteCli)
            singleOf(::GitCli)
            singleOf(::FileCli)
            singleOf(::GitHubCli)
            singleOf(::CursorCli)
            singleOf(::ClaudeCli) bind PendingLogins::class

            //Services
            singleOf(::ShellService) bind ShellRunner::class
            singleOf(::AgentService)
            // Retention/interval keep their defaults, so Koin must not try to inject them
            single { WorktreeCleanup(get(), get(), get(), get(), get(), get()) }
            singleOf(::AgentStreamHub)
            singleOf(::GithubService)
            singleOf(::McpSdkClient) bind McpProbe::class
            singleOf(::McpStatusService)
            singleOf(::McpService)
            single { ProcessService(get<AppConfig>().isolationEnabled) }
            single { SystemStatsService(get<AppConfig>().usersRoot) }
            // The clock keeps its default, so Koin must not try to inject it
            single { AuthService(get(), get(), get(), get(), get(), get()) }
            single { UserContextFactory(get<AppConfig>().usersRoot) }
            singleOf(::LauncherServerShell) bind ServerShell::class
            single {
                val config = get<AppConfig>()
                LinuxUserProvisioner(get(), config.isolationEnabled, config.usersRoot)
            } bind UserProvisioner::class

            singleOf(::AgentRepositoryImpl) bind AgentRepository::class
            singleOf(::UserRepositoryImpl) bind UserRepository::class
            singleOf(::SessionRepositoryImpl) bind SessionRepository::class
            singleOf(::PersonalTokenRepositoryImpl) bind PersonalTokenRepository::class
            single { SecretCipher(get<AppConfig>().secretsKey) }
            singleOf(::SecretStoreImpl) bind SecretStore::class
            singleOf(::DefaultAgentProviderFactory) bind AgentProviderFactory::class

            single {
                val env = System.getenv("KTOR_ENV")
                    ?: this@appModule.environment.config.propertyOrNull("ktor.environment")?.getString()
                    ?: "development"
                val config = HoconApplicationConfig(ConfigFactory.load("application-$env.conf"))
                AppConfig.from(config)
            }

        }