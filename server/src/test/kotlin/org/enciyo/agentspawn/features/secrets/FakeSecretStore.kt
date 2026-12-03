package org.enciyo.agentspawn.features.secrets

/** In-memory [SecretStore]; [failPut] makes every save throw, like a database that is down. */
internal class FakeSecretStore(
    /** Shared with other fakes to check the order of calls, e.g. `put GITHUB` before `gh auth logout`. */
    private val log: MutableList<String> = mutableListOf(),
) : SecretStore {
    private val secrets = mutableMapOf<Pair<Int, SecretKind>, String>()
    var failPut = false

    override suspend fun put(userId: Int, kind: SecretKind, value: String) {
        if (failPut) error("database is down")
        secrets[userId to kind] = value
        log += "put $kind"
    }

    override suspend fun get(userId: Int, kind: SecretKind): String? = secrets[userId to kind]

    override suspend fun delete(userId: Int, kind: SecretKind) {
        secrets.remove(userId to kind)
        log += "delete $kind"
    }

    override suspend fun envFor(userId: Int): Map<String, String> =
        secrets.filterKeys { it.first == userId }.mapKeys { it.key.second.envVar }
}
