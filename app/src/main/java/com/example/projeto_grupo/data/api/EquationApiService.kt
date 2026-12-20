package com.example.projeto_grupo.data.api

import com.example.projeto_grupo.data.model.ApiEquationResponse
import com.example.projeto_grupo.data.model.ApiKeyResponse
import com.example.projeto_grupo.data.model.AuthResponse
import com.example.projeto_grupo.data.model.CreateEquationRequest
import com.example.projeto_grupo.data.model.CreateShareTokenRequest
import com.example.projeto_grupo.data.model.EquationModel
import com.example.projeto_grupo.data.model.LoginRequest
import com.example.projeto_grupo.data.model.PdeSolveRequest
import com.example.projeto_grupo.data.model.PdeSolveResponse
import com.example.projeto_grupo.data.model.PipelineTelemetryRequest
import com.example.projeto_grupo.data.model.PointOfInterest
import com.example.projeto_grupo.data.model.PointType
import com.example.projeto_grupo.data.model.RegisterRequest
import com.example.projeto_grupo.data.model.ShareTokenResponse
import com.example.projeto_grupo.data.model.UpdateEquationRequest
import com.example.projeto_grupo.data.model.UpdateVariablesRequest
import com.example.projeto_grupo.data.model.UserResponse
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

class UnauthorizedException(message: String) : Exception(message)

@Serializable
data class OcrApiResponse(
    val latex: String,
    val backend: String = "",
    @SerialName("latency_ms") val latencyMs: Double? = null
)

class EquationApiService(
    private var defaultBaseUrl: String = "https://projetogrupo.duckdns.org"
) {
    private val client = HttpClient(OkHttp) {
        engine {
            config {
                retryOnConnectionFailure(true)
            }
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 5_000
            requestTimeoutMillis = 10_000
            socketTimeoutMillis = 10_000
        }
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                prettyPrint = true
                isLenient = true
                encodeDefaults = true
            })
        }
    }

    fun close() {
        client.close()
    }

    fun setBaseUrl(url: String) {
        var formatted = url.trim()
        if (!formatted.startsWith("http://") && !formatted.startsWith("https://")) {
            formatted = "http://$formatted"
        }
        if (formatted.endsWith("/")) {
            formatted = formatted.dropLast(1)
        }
        defaultBaseUrl = formatted
    }

    fun getBaseUrl(): String = defaultBaseUrl

    suspend fun healthCheck(baseUrl: String = defaultBaseUrl): Boolean {
        return try {
            val response = client.get("$baseUrl/health")
            response.status.isSuccess()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            false
        }
    }

    suspend fun recognizeEquation(
        imageBytes: ByteArray,
        fileName: String = "equation.jpg",
        baseUrl: String = defaultBaseUrl,
        token: String? = null
    ): Result<OcrApiResponse> {
        return try {
            val response = client.submitFormWithBinaryData(
                url = "$baseUrl/ocr/recognize",
                formData = formData {
                    append(
                        key = "file",
                        value = imageBytes,
                        headers = Headers.build {
                            append(HttpHeaders.ContentType, "image/jpeg")
                            append(HttpHeaders.ContentDisposition, "filename=\"$fileName\"")
                        }
                    )
                }
            ) {
                timeout {
                    connectTimeoutMillis = 10_000
                    requestTimeoutMillis = 90_000
                    socketTimeoutMillis = 90_000
                }
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(
                    response.bodyAsText(),
                    "Erro ao reconhecer equação no servidor."
                )
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor de OCR."))
        }
    }

    suspend fun register(
        baseUrl: String = defaultBaseUrl,
        request: RegisterRequest
    ): Result<AuthResponse> {
        return try {
            val response = client.post("$baseUrl/auth/register") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Falha ao registar utilizador.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun login(
        baseUrl: String = defaultBaseUrl,
        request: LoginRequest
    ): Result<AuthResponse> {
        return try {
            val response = client.post("$baseUrl/auth/login") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Credenciais inválidas.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun getMe(
        baseUrl: String = defaultBaseUrl,
        token: String
    ): Result<UserResponse> {
        return try {
            val response = client.get("$baseUrl/auth/me") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else if (response.status == HttpStatusCode.Unauthorized || response.status == HttpStatusCode.Forbidden) {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Sessão expirada.")
                Result.failure(UnauthorizedException(errorMsg))
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Sessão inválida.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun getEquations(
        baseUrl: String = defaultBaseUrl,
        token: String? = null
    ): Result<List<ApiEquationResponse>> {
        return try {
            val response = client.get("$baseUrl/equations") {
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Erro ao carregar equações.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun getEquationRaw(
        id: String,
        baseUrl: String = defaultBaseUrl,
        token: String? = null
    ): Result<ApiEquationResponse> {
        return try {
            val response = client.get("$baseUrl/equations/$id") {
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Erro ao obter equação.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun rotateApiKey(
        baseUrl: String = defaultBaseUrl,
        token: String
    ): Result<ApiKeyResponse> {
        return try {
            val response = client.post("$baseUrl/auth/api-key/rotate") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Erro ao gerar nova API key.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun createShareToken(
        equationId: String,
        allowedVars: List<String>,
        expiresInMinutes: Int = 30,
        baseUrl: String = defaultBaseUrl,
        token: String
    ): Result<ShareTokenResponse> {
        return try {
            val response = client.post("$baseUrl/equations/$equationId/share") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer $token")
                setBody(
                    CreateShareTokenRequest(
                        allowedVars = allowedVars,
                        expiresInMinutes = expiresInMinutes
                    )
                )
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Erro ao gerar link temporário.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun updateEquationVariables(
        id: String,
        variables: Map<String, Double>,
        baseUrl: String = defaultBaseUrl,
        token: String? = null,
        apiKey: String? = null
    ): Result<ApiEquationResponse> {
        return try {
            val response = client.patch("$baseUrl/equations/$id/variables") {
                contentType(ContentType.Application.Json)
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                setBody(UpdateVariablesRequest(variables = variables, apiKey = apiKey))
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Erro ao atualizar variáveis.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun getEquation(
        id: String,
        baseUrl: String = defaultBaseUrl,
        token: String? = null
    ): EquationModel {
        return try {
            val response = client.get("$baseUrl/equations/$id") {
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            }
            if (response.status.isSuccess()) {
                val apiEq: ApiEquationResponse = response.body()
                apiEqToModel(apiEq)
            } else {
                fallbackMockEquation()
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            fallbackMockEquation()
        }
    }

    suspend fun createEquation(
        baseUrl: String = defaultBaseUrl,
        request: CreateEquationRequest,
        token: String
    ): Result<ApiEquationResponse> {
        return try {
            val response = client.post("$baseUrl/equations") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer $token")
                setBody(request)
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Erro ao criar equação.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun updateEquationRaw(
        id: String,
        request: UpdateEquationRequest,
        baseUrl: String = defaultBaseUrl,
        token: String? = null
    ): Result<ApiEquationResponse> {
        return try {
            val response = client.put("$baseUrl/equations/$id") {
                contentType(ContentType.Application.Json)
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                setBody(request)
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Erro ao atualizar equação.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun updateEquation(
        id: String,
        request: UpdateEquationRequest,
        baseUrl: String = defaultBaseUrl,
        token: String? = null
    ): EquationModel {
        return try {
            val response = client.put("$baseUrl/equations/$id") {
                contentType(ContentType.Application.Json)
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                setBody(request)
            }
            if (response.status.isSuccess()) {
                val apiEq: ApiEquationResponse = response.body()
                apiEqToModel(apiEq)
            } else {
                calculateLocalFallbackModel(request)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            calculateLocalFallbackModel(request)
        }
    }

    suspend fun deleteEquation(
        id: String,
        baseUrl: String = defaultBaseUrl,
        token: String
    ): Result<Boolean> {
        return try {
            val response = client.delete("$baseUrl/equations/$id") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            if (response.status.isSuccess() || response.status == HttpStatusCode.NoContent) {
                Result.success(true)
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "Erro ao eliminar equação.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun solvePde(
        request: PdeSolveRequest,
        baseUrl: String = defaultBaseUrl,
        token: String? = null
    ): Result<PdeSolveResponse> {
        return try {
            val response = client.post("$baseUrl/pde/solve") {
                contentType(ContentType.Application.Json)
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                setBody(request)
            }
            if (response.status.isSuccess()) {
                Result.success(response.body())
            } else {
                val errorMsg = extractErrorMessage(response.bodyAsText(), "EDP não suportada ou inválida.")
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(Exception(e.localizedMessage ?: "Erro de ligação ao servidor."))
        }
    }

    suspend fun sendPipelineTelemetry(
        request: PipelineTelemetryRequest,
        baseUrl: String = defaultBaseUrl,
        token: String? = null
    ) {
        runCatching {
            client.post("$baseUrl/telemetry/pipeline") {
                contentType(ContentType.Application.Json)
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                setBody(request)
            }
        }
    }

    private fun extractErrorMessage(bodyText: String, defaultMsg: String): String {
        return runCatching {
            val json = JSONObject(bodyText)
            if (json.has("detail")) {
                val detail = json.get("detail")
                if (detail is String) return@runCatching detail
                if (detail is JSONArray && detail.length() > 0) {
                    val first = detail.optJSONObject(0)
                    if (first != null && first.has("msg")) {
                        return@runCatching first.getString("msg")
                    }
                }
            }
            null
        }.getOrNull() ?: defaultMsg
    }

    private fun apiEqToModel(apiEq: ApiEquationResponse): EquationModel {
        val effectiveParams = apiEq.params.ifEmpty {
            mapOf("a" to apiEq.a, "b" to apiEq.b, "c" to apiEq.c)
        }
        return EquationModel(
            id = apiEq.id,
            title = apiEq.title,
            expression = apiEq.expression,
            a = apiEq.a,
            b = apiEq.b,
            c = apiEq.c,
            params = effectiveParams,
            pointsOfInterest = apiEq.pointsOfInterest
        )
    }

    private fun calculateLocalFallbackModel(request: UpdateEquationRequest): EquationModel {
        val effectiveParams = request.params.ifEmpty {
            mapOf("a" to request.a, "b" to request.b, "c" to request.c)
        }
        return EquationModel(
            id = "eq_1",
            title = "z = f(x, y) = ${request.expression}",
            expression = request.expression,
            a = request.a,
            b = request.b,
            c = request.c,
            params = effectiveParams,
            pointsOfInterest = emptyList()
        )
    }

    private fun fallbackMockEquation(): EquationModel {
        return EquationModel(
            id = "eq_1",
            title = "Quadratic Function: f(x) = ax² + bx + c",
            expression = "a * x^2 + b * x + c",
            a = 1.0,
            b = -2.0,
            c = 1.0,
            pointsOfInterest = listOf(
                PointOfInterest("p1", PointType.MINIMA, 1.0, 0.0, 0.0, "Vertex (Minima): (1.00, 0.00)"),
                PointOfInterest("p2", PointType.ZERO, 1.0, 0.0, 0.0, "Root/Zero: x = 1.00")
            )
        )
    }

    private fun calculateRoots(a: Double, b: Double, c: Double): List<Double> {
        if (a == 0.0) {
            return if (b != 0.0) listOf(-c / b) else emptyList()
        }
        val discriminant = b * b - 4 * a * c
        return when {
            discriminant > 0 -> listOf(
                (-b + sqrt(discriminant)) / (2 * a),
                (-b - sqrt(discriminant)) / (2 * a)
            )
            discriminant == 0.0 -> listOf(-b / (2 * a))
            else -> emptyList()
        }
    }
}
