package org.enciyo.agentspawn.api

import kotlinx.serialization.Serializable

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
)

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
)
