package com.example.projeto_grupo.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class RegisterRequest(
    val username: String,
    val email: String,
    val password: String
)

@Serializable
data class LoginRequest(
    val username: String? = null,
    val email: String? = null,
    val identifier: String? = null,
    val password: String
)

@Serializable
data class UserResponse(
    val id: String,
    val username: String,
    val email: String,
    @SerialName("createdAt")
    val createdAt: String? = null
)

@Serializable
data class AuthResponse(
    @SerialName("access_token")
    val accessToken: String,
    @SerialName("token_type")
    val tokenType: String = "bearer",
    val user: UserResponse,
    @SerialName("api_key")
    val apiKey: String? = null
)

@Serializable
data class ApiKeyResponse(
    @SerialName("api_key")
    val apiKey: String,
    @SerialName("api_key_prefix")
    val apiKeyPrefix: String? = null
)

@Serializable
data class CreateEquationRequest(
    val title: String? = null,
    val expression: String,
    val a: Double = 1.0,
    val b: Double = 1.0,
    val c: Double = 0.0,
    val params: Map<String, Double> = emptyMap()
)

@Serializable
data class ApiEquationResponse(
    val id: String,
    val title: String,
    val expression: String,
    val a: Double = 1.0,
    val b: Double = 1.0,
    val c: Double = 0.0,
    val params: Map<String, Double> = emptyMap(),
    @SerialName("pointsOfInterest")
    val pointsOfInterest: List<PointOfInterest> = emptyList(),
    @SerialName("ownerId")
    val ownerId: String? = null,
    @SerialName("updatedAt")
    val updatedAt: String? = null
)

@Serializable
data class UpdateVariablesRequest(
    val variables: Map<String, Double>,
    @SerialName("api_key")
    val apiKey: String? = null
)

@Serializable
data class CreateShareTokenRequest(
    @SerialName("allowed_vars")
    val allowedVars: List<String>? = null,
    @SerialName("expires_in_minutes")
    val expiresInMinutes: Int = 30
)

@Serializable
data class ShareTokenResponse(
    val token: String,
    val equationId: String,
    val allowedVars: List<String> = emptyList(),
    val expiresAt: String
)

@Serializable
data class PdeSolveRequest(
    val latex: String,
    val params: Map<String, Double> = emptyMap(),
    val nx: Int = 48,
    val ny: Int = 48,
    @SerialName("initial_condition")
    val initialCondition: String = "sine",
    @SerialName("boundary_condition")
    val boundaryCondition: String = "sine_top",
    @SerialName("x_max")
    val xMax: Double? = null,
    @SerialName("y_max")
    val yMax: Double? = null
)

@Serializable
data class PdeSolveResponse(
    @SerialName("pde_type")
    val pdeType: String,
    val title: String,
    val latex: String,
    val method: String,
    @SerialName("x_label")
    val xLabel: String,
    @SerialName("y_label")
    val yLabel: String,
    @SerialName("z_label")
    val zLabel: String,
    @SerialName("x_axis")
    val xAxis: List<Double>,
    @SerialName("y_axis")
    val yAxis: List<Double>,
    @SerialName("z_grid")
    val zGrid: List<List<Double>>,
    val params: Map<String, Double> = emptyMap(),
    @SerialName("initial_condition")
    val initialCondition: String = "sine",
    @SerialName("boundary_condition")
    val boundaryCondition: String = "sine_top",
    @SerialName("solve_ms")
    val solveMs: Double = 0.0
)

@Serializable
data class PipelineTelemetryRequest(
    val source: String = "android",
    @SerialName("expression_type")
    val expressionType: String = "explicit",
    @SerialName("pde_type")
    val pdeType: String? = null,
    @SerialName("hmer_ms")
    val hmerMs: Double? = null,
    @SerialName("pde_solve_ms")
    val pdeSolveMs: Double? = null,
    @SerialName("mesh_render_ms")
    val meshRenderMs: Double? = null,
    @SerialName("total_ms")
    val totalMs: Double? = null,
    @SerialName("device_model")
    val deviceModel: String? = null
)
