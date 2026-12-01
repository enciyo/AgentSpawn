package org.enciyo.agentspawn

import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/**
 * Points Exposed at a fresh in-memory database migrated with the real Flyway scripts.
 * DATABASE_TO_LOWER folds unquoted identifiers to lower case like Postgres does.
 */
fun connectTestDatabase() {
    val url = "jdbc:h2:mem:test-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
    Flyway.configure()
        .dataSource(url, "sa", "")
        .locations("classpath:db/migration")
        .load()
        .migrate()
    TransactionManager.defaultDatabase = Database.connect(url, user = "sa", password = "")
}
