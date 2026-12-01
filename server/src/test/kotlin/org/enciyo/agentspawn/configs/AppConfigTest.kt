package org.enciyo.agentspawn.configs

import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigResolveOptions
import io.ktor.server.config.HoconApplicationConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class AppConfigTest {

    @Test
    fun `defaults without environment variables`() {
        // Production has no database defaults, so it needs these to resolve at all
        val database = mapOf(
            "DATABASE_URL" to "postgresql://u:p@db:5432/agentspawn",
            "HOME" to "/home/dev",
        )
        // /data/users is not writable on a developer machine, so development keeps the homes under HOME
        val usersRoots = mapOf(
            "application-development.conf" to "/home/dev/.agentspawn-users",
            "application-production.conf" to "/data/users",
        )
        usersRoots.forEach { (file, usersRoot) ->
            val config = load(file, env = database)
            assertEquals(usersRoot, config.usersRoot, file)
            assertFalse(config.isolationEnabled, file)
            assertNull(config.adminUsername, file)
            assertNull(config.adminPassword, file)
        }
    }

    @Test
    fun `environment variables override defaults`() {
        val config = load(
            "application-development.conf",
            env = mapOf(
                "HOME" to "/home/dev",
                "USERS_ROOT" to "/srv/users",
                "ISOLATION_ENABLED" to "true",
                "ADMIN_USERNAME" to "admin",
                "ADMIN_PASSWORD" to "pw",
            ),
        )
        assertEquals("/srv/users", config.usersRoot)
        assertEquals(true, config.isolationEnabled)
        assertEquals("admin", config.adminUsername)
        assertEquals("pw", config.adminPassword)
    }

    @Test
    fun `postgres uri becomes a jdbc url with its credentials`() {
        assertEquals(
            "jdbc:postgresql://db.internal:6432/agentspawn?sslmode=require&user=app&password=s3cr%40t",
            DatabaseConfig.toJdbcUrl("postgresql://app:s3cr%40t@db.internal:6432/agentspawn?sslmode=require"),
        )
        assertEquals("jdbc:postgresql://db/app", DatabaseConfig.toJdbcUrl("postgres://db/app"))
    }

    @Test
    fun `jdbc url is kept as it is`() {
        val url = "jdbc:postgresql://db:5432/app?user=u&password=p"
        assertEquals(url, DatabaseConfig.toJdbcUrl(url))
    }

    @Test
    fun `database url comes from DATABASE_URL and is never printed with its password`() {
        val config = load(
            "application-production.conf",
            env = mapOf("DATABASE_URL" to "postgresql://u:secret@db:5432/app"),
        )
        assertEquals("jdbc:postgresql://db:5432/app?user=u&password=secret", config.database.jdbcUrl)
        assertNull(config.database.user)
        assertFalse("secret" in config.database.toString())
    }

    /**
     * Resolves `${?VAR}` against [env] as root keys instead of the system environment,
     * so the machine's real environment does not leak into the test.
     */
    private fun load(file: String, env: Map<String, String>): AppConfig {
        val resolved = ConfigFactory.parseResources(file)
            .withFallback(ConfigFactory.parseMap(env))
            .resolve(ConfigResolveOptions.noSystem())
        return AppConfig.from(HoconApplicationConfig(resolved))
    }
}
