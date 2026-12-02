package org.enciyo.agentspawn

import org.h2.tools.RunScript
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.sql.DriverManager
import java.util.UUID

/**
 * Points Exposed at a fresh in-memory database created from src/test/resources/schema.sql.
 * DATABASE_TO_LOWER folds unquoted identifiers to lower case like Postgres does.
 */
fun connectTestDatabase() {
    val url = "jdbc:h2:mem:test-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
    DriverManager.getConnection(url, "sa", "").use { connection ->
        val schema = checkNotNull(object {}.javaClass.getResourceAsStream("/schema.sql")) { "schema.sql missing" }
        schema.reader().use { RunScript.execute(connection, it) }
    }
    TransactionManager.defaultDatabase = Database.connect(url, user = "sa", password = "")
}
