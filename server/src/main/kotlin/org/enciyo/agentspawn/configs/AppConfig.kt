package org.enciyo.agentspawn.configs

import io.ktor.server.config.*
import io.ktor.util.reflect.*


data class AppConfig(
    val database: DatabaseConfig,
    /** Parent of every user's home directory (`<usersRoot>/<userId>`). */
    val usersRoot: String,
    /** Runs each user's processes as that user's Linux account; off for local development. */
    val isolationEnabled: Boolean,
    /** First admin, created only while there are no users. */
    val adminUsername: String?,
    val adminPassword: String?,
) {
    companion object {
        fun from(config: ApplicationConfig) =
            AppConfig(
                database = DatabaseConfig.from(config),
                usersRoot = config["settings.users_root"],
                isolationEnabled = config["settings.isolation.enabled"],
                adminUsername = config.propertyOrNull("settings.admin.username")?.getString(),
                adminPassword = config.propertyOrNull("settings.admin.password")?.getString(),
            )
    }
}


data class DatabaseConfig(
    val host: String,
    val port: Int,
    val name: String,
    val user: String,
    val password: String,
) {
    companion object {
        fun from(config: ApplicationConfig): DatabaseConfig =
            DatabaseConfig(
                host = config["database.host"],
                port = config["database.port"],
                name = config["database.name"],
                user = config["database.user"],
                password = config["database.password"],
            )
    }

    val jdbcUrl = "jdbc:postgresql://$host:$port/$name"

}

inline operator fun <reified T> ApplicationConfig.get(key: String): T {
    val value = property(key)
    return value.getAs(typeInfo<T>()) as T
}
