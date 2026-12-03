package org.enciyo.agentspawn.configs

import io.ktor.server.config.*
import io.ktor.util.reflect.*
import org.enciyo.agentspawn.features.secrets.SecretsKey


data class AppConfig(
    val database: DatabaseConfig,
    /** Parent of every user's home directory (`<usersRoot>/<userId>`). */
    val usersRoot: String,
    /** Runs each user's processes as that user's Linux account; off for local development. */
    val isolationEnabled: Boolean,
    /** First admin, created only while there are no users. */
    val adminUsername: String?,
    val adminPassword: String?,
    /** Encrypts the users' stored CLI tokens; startup fails without a valid one. */
    val secretsKey: SecretsKey,
) {
    companion object {
        fun from(config: ApplicationConfig) =
            AppConfig(
                database = DatabaseConfig.from(config),
                usersRoot = config["settings.users_root"],
                isolationEnabled = config["settings.isolation.enabled"],
                adminUsername = config.propertyOrNull("settings.admin.username")?.getString(),
                adminPassword = config.propertyOrNull("settings.admin.password")?.getString(),
                secretsKey = SecretsKey.fromBase64(config.propertyOrNull("settings.secrets_key")?.getString()),
            )
    }
}


/**
 * Database connection from one connection string (`DATABASE_URL`).
 * Accepts a JDBC URL (`jdbc:postgresql://host:5432/db?user=u&password=p`) or a Postgres URI
 * (`postgresql://u:p@host:5432/db`); [user]/[password] are only needed when the string has none.
 */
data class DatabaseConfig(
    val jdbcUrl: String,
    val user: String?,
    val password: String?,
) {
    // Keeps the password out of logs and error messages
    override fun toString() = "DatabaseConfig(jdbcUrl=${jdbcUrl.substringBefore('?')}, user=$user, password=***)"

    companion object {
        fun from(config: ApplicationConfig): DatabaseConfig =
            DatabaseConfig(
                jdbcUrl = toJdbcUrl(config["database.url"]),
                user = config.propertyOrNull("database.user")?.getString()?.ifBlank { null },
                password = config.propertyOrNull("database.password")?.getString()?.ifBlank { null },
            )

        /** `postgresql://u:p@host:5432/db?sslmode=require` → `jdbc:postgresql://host:5432/db?sslmode=require&user=u&password=p` */
        fun toJdbcUrl(connectionString: String): String {
            if (connectionString.startsWith("jdbc:")) return connectionString
            val uri = java.net.URI(connectionString)
            require(uri.scheme == "postgres" || uri.scheme == "postgresql") {
                "DATABASE_URL must start with jdbc:postgresql://, postgresql:// or postgres://"
            }
            val port = if (uri.port == -1) "" else ":${uri.port}"
            val credentials = uri.rawUserInfo?.split(":", limit = 2).orEmpty()
            val params = listOfNotNull(
                uri.rawQuery,
                credentials.getOrNull(0)?.let { "user=$it" },
                credentials.getOrNull(1)?.let { "password=$it" },
            )
            val query = if (params.isEmpty()) "" else params.joinToString("&", prefix = "?")
            return "jdbc:postgresql://${uri.host}$port${uri.rawPath}$query"
        }
    }
}

inline operator fun <reified T> ApplicationConfig.get(key: String): T {
    val value = property(key)
    return value.getAs(typeInfo<T>()) as T
}
