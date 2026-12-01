package org.enciyo.agentspawn.features.auth

/** Creates and removes the Linux account and home directory behind an app user. */
interface UserProvisioner {
    /** Idempotent: safe to call for a user whose account already exists. */
    suspend fun ensure(user: UserContext)
    suspend fun remove(user: UserContext)
}

/** Placeholder until per-user Linux accounts exist. */
class NoopUserProvisioner : UserProvisioner {
    override suspend fun ensure(user: UserContext) = Unit
    override suspend fun remove(user: UserContext) = Unit
}
