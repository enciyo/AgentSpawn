package org.enciyo.agentspawn.api

import kotlinx.serialization.Serializable

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
) {
    /** Never prints the password, so it cannot end up in a log or an error message. */
    override fun toString() = "LoginRequest(username=$username, password=***)"
}

@Serializable
data class LoginResponse(
    /** Sent back as `Authorization: Bearer <token>`. */
    val token: String,
    val user: UserDto,
)

@Serializable
data class UserDto(
    val id: Int,
    val username: String,
    val isAdmin: Boolean,
)

@Serializable
data class CreateUserRequest(
    val username: String,
    val password: String,
    val isAdmin: Boolean = false,
) {
    /** Never prints the password, so it cannot end up in a log or an error message. */
    override fun toString() = "CreateUserRequest(username=$username, password=***, isAdmin=$isAdmin)"
}

@Serializable
data class PersonalTokenDto(
    val id: Int,
    val name: String,
    /** Epoch millis. */
    val createdAt: Long,
)

@Serializable
data class CreatePersonalTokenRequest(val name: String)

@Serializable
data class PersonalTokenCreated(
    /** Shown once; sent as `Authorization: Bearer <token>`. Only its hash is stored. */
    val token: String,
    val info: PersonalTokenDto,
) {
    /** Never prints the token, so it cannot end up in a log or an error message. */
    override fun toString() = "PersonalTokenCreated(token=***, info=$info)"
}
