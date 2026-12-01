package org.enciyo.agentspawn.configs

import io.ktor.server.plugins.requestvalidation.RequestValidationConfig
import io.ktor.server.plugins.requestvalidation.ValidationResult
import org.enciyo.agentspawn.api.CreateAgentRequest
import org.enciyo.agentspawn.api.CreateUserRequest
import org.enciyo.agentspawn.api.RunShellRequest
import org.enciyo.agentspawn.api.UpsertMcpServerRequest


fun RequestValidationConfig.handle() {
    validate<RunShellRequest> { request ->
        when {
            request.command.isEmpty() -> ValidationResult.Invalid("Command cannot be blank")
            request.timeout < 0 -> ValidationResult.Invalid("Timeout cannot be negative")
            else -> ValidationResult.Valid
        }
    }
    validate<CreateAgentRequest> { request ->
        when {
            request.prompt.isBlank() -> ValidationResult.Invalid("Prompt cannot be blank")
            // Blank repository means "start from scratch"; ref is only needed with a repository
            request.repository.isNotBlank() && request.ref.isBlank() -> ValidationResult.Invalid("Ref cannot be blank")
            request.model.isEmpty() -> ValidationResult.Invalid("Model cannot be blank")
            else -> ValidationResult.Valid
        }
    }
    validate<UpsertMcpServerRequest> { request ->
        when {
            request.name.isBlank() -> ValidationResult.Invalid("MCP server name cannot be blank")
            else -> ValidationResult.Valid
        }
    }
    validate<CreateUserRequest> { request ->
        when {
            !USERNAME_PATTERN.matches(request.username) ->
                ValidationResult.Invalid("Username must be 3-32 characters of a-z, 0-9, '_', '.' or '-'")
            request.password.length < MIN_PASSWORD_LENGTH ->
                ValidationResult.Invalid("Password must be at least $MIN_PASSWORD_LENGTH characters")
            else -> ValidationResult.Valid
        }
    }
}

private val USERNAME_PATTERN = Regex("^[a-z0-9_.-]{3,32}$")
private const val MIN_PASSWORD_LENGTH = 8