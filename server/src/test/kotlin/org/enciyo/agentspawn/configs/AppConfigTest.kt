package org.enciyo.agentspawn.configs

import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigResolveOptions
import io.ktor.server.config.HoconApplicationConfig
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppConfigTest {

    @Test
    fun `defaults without environment variables`() {
        // Production has no database defaults, so it needs these to resolve at all; SECRETS_KEY has no default anywhere
        val database = mapOf(
            "DATABASE_URL" to "postgresql://u:p@db:5432/agentspawn",
            "HOME" to "/home/dev",
            "SECRETS_KEY" to SECRETS_KEY,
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
                "SECRETS_KEY" to SECRETS_KEY,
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
            env = mapOf("DATABASE_URL" to "postgresql://u:secret@db:5432/app", "SECRETS_KEY" to SECRETS_KEY),
        )
        assertEquals("jdbc:postgresql://db:5432/app?user=u&password=secret", config.database.jdbcUrl)
        assertNull(config.database.user)
        assertFalse("secret" in config.database.toString())
    }

    @Test
    fun `secrets key is never printed`() {
        val config = load("application-development.conf", env = mapOf("HOME" to "/home/dev", "SECRETS_KEY" to SECRETS_KEY))
        assertFalse(SECRETS_KEY in config.toString())
        assertEquals("SecretsKey(***)", config.secretsKey.toString())
    }

    @Test
    fun `missing or invalid SECRETS_KEY stops startup with a clear message`() {
        // Docker Compose passes an unset SECRETS_KEY as an empty string
        val cases = mapOf(
            null to "SECRETS_KEY is not set",
            "" to "SECRETS_KEY is not set",
            "not base64!" to "SECRETS_KEY is not valid base64",
            Base64.getEncoder().encodeToString(ByteArray(16)) to "SECRETS_KEY must decode to 32 bytes, not 16",
        )
        cases.forEach { (value, message) ->
            val env = mapOf("HOME" to "/home/dev") + listOfNotNull(value?.let { "SECRETS_KEY" to it })
            val error = assertFailsWith<IllegalArgumentException> { load("application-development.conf", env) }
            assertTrue(error.message.orEmpty().startsWith(message), error.message)
            assertTrue("openssl rand -base64 32" in error.message.orEmpty(), error.message)
        }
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

    private companion object {
        val SECRETS_KEY: String = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
    }
}
