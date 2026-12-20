package com.example.projeto_grupo.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.RectF
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.projeto_grupo.data.api.EquationApiService
import com.example.projeto_grupo.data.local.AuthTokenManager
import com.example.projeto_grupo.data.local.LocalEquationRepository
import com.example.projeto_grupo.data.local.SavedEquation
import com.example.projeto_grupo.data.model.ApiEquationResponse
import com.example.projeto_grupo.data.model.CreateEquationRequest
import com.example.projeto_grupo.data.model.EquationModel
import com.example.projeto_grupo.data.model.PdeSolveRequest
import com.example.projeto_grupo.data.model.PdeSolveResponse
import com.example.projeto_grupo.data.model.PipelineTelemetryRequest
import com.example.projeto_grupo.data.model.LoginRequest
import com.example.projeto_grupo.data.model.RegisterRequest
import com.example.projeto_grupo.data.model.UpdateEquationRequest
import com.example.projeto_grupo.data.model.UserResponse
import com.example.projeto_grupo.ml.OcrResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class EquationPreset(
    val name: String,
    val expression: String,
    val a: Double,
    val b: Double,
    val c: Double
)

val defaultEquationPresets = listOf(
    EquationPreset(
        name = "Onda Circular (Ripple)",
        expression = "a * cos(b * sqrt(x^2 + y^2)) * exp(-0.35 * (x^2 + y^2)) + c",
        a = 1.2,
        b = 3.0,
        c = 0.0
    ),
    EquationPreset(
        name = "Interferência Senoidal",
        expression = "a * sin(b * x) * cos(b * y) + c",
        a = 1.0,
        b = 2.2,
        c = 0.0
    ),
    EquationPreset(
        name = "Sela Hiperbólica",
        expression = "a * (x^2 - y^2) + b * x + c",
        a = 0.35,
        b = 0.2,
        c = 0.0
    ),
    EquationPreset(
        name = "Pico Gaussiano",
        expression = "a * exp(-b * (x^2 + y^2)) + c",
        a = 1.5,
        b = 0.8,
        c = -0.3
    ),
    EquationPreset(
        name = "Paraboloide 3D",
        expression = "a * (x^2 + y^2) + b * x + c",
        a = 0.35,
        b = 0.0,
        c = -0.6
    )
)

private const val DEFAULT_EXPRESSION =
    "a * cos(b * sqrt(x^2 + y^2)) * exp(-0.35 * (x^2 + y^2)) + c"

data class EquationUiState(
    val equation: EquationModel = EquationModel(
        title = "z = f(x, y) = $DEFAULT_EXPRESSION",
        expression = DEFAULT_EXPRESSION
    ),
    val isLoading: Boolean = false,
    val showMaxima: Boolean = true,
    val showMinima: Boolean = true,
    val showZeros: Boolean = true,
    val showVariableComparison: Boolean = false,
    val previousEquation: EquationModel? = null,
    val isComparisonBaselineLocked: Boolean = false,
    val isAnimatingParam: Boolean = false,
    val animatedParamName: String? = null,
    val animationStartInput: String = "-5",
    val animationEndInput: String = "5",
    val animationStepPerSecInput: String = "1",
    val xDomain: Double = 2.0,
    val yDomain: Double = 2.0,
    val isBottomSheetVisible: Boolean = false,
    val selectedTab: Int = 0,
    val expressionInput: String = DEFAULT_EXPRESSION,
    val paramsInput: Map<String, String> = mapOf("a" to "1.2", "b" to "3.0", "c" to "0.0"),
    val aInput: String = "1.2",
    val bInput: String = "3.0",
    val cInput: String = "0.0",
    val expressionError: String? = null,
    val presets: List<EquationPreset> = defaultEquationPresets,
    val savedEquations: List<SavedEquation> = emptyList(),
    val saveNameInput: String = "",
    val saveFeedbackMessage: String? = null,

    // Server & Auth State
    val baseUrlInput: String = "https://projetogrupo.duckdns.org",
    val isLoggedIn: Boolean = false,
    val currentUser: UserResponse? = null,
    val authToken: String? = null,
    val userApiKey: String? = null,
    val isServerConnected: Boolean? = null,
    val authLoading: Boolean = false,
    val authErrorMessage: String? = null,
    val authSuccessMessage: String? = null,
    val serverEquations: List<ApiEquationResponse> = emptyList(),
    val isSyncingCloud: Boolean = false,
    val activeCloudEquationId: String? = null,
    val activeCloudUpdatedAt: String? = null,
    val pendingAutoPlaceOnTap: Boolean = false,
    val activePdeSolution: PdeSolveResponse? = null,
    val previousPdeSolution: PdeSolveResponse? = null,
    val isSolvingPde: Boolean = false,
    val pdeError: String? = null
)

class EquationViewModel(application: Application) : AndroidViewModel(application) {
    private val apiService = EquationApiService()
    private val localRepo = LocalEquationRepository(application.applicationContext)
    private val authManager = AuthTokenManager(application.applicationContext)
    private var poiJob: Job? = null
    private var cloudWatchJob: Job? = null
    private var cloudSyncJob: Job? = null
    private var paramAnimationJob: Job? = null
    private var lastRemoteUpdatedAt: String? = null
    private var lastRemoteExpression: String? = null
    private var lastRemoteParams: Map<String, Double> = emptyMap()
    private var editSessionBaseline: EquationModel? = null
    private var lastRemoteChangeMs: Long = 0L
    private var lastHmerLatencyMs: Double? = null
    private var lastPdeSolveMs: Double? = null
    private var pdeSolveJob: Job? = null

    private val _uiState = MutableStateFlow(EquationUiState())
    val uiState: StateFlow<EquationUiState> = _uiState.asStateFlow()

    init {
        val storedList = localRepo.getSavedEquations()
        val storedActive = localRepo.loadActiveEquation()

        val savedBaseUrl = authManager.getBaseUrl()
        apiService.setBaseUrl(savedBaseUrl)

        val token = authManager.getToken()
        val storedApiKey = authManager.getApiKey()
        val user = authManager.getUser()
        val loggedIn = authManager.isLoggedIn()

        val activeExpr = storedActive?.expression ?: _uiState.value.equation.expression
        val activeParams = storedActive?.getUsedParams() ?: filterParamsForExpression(
            activeExpr,
            mapOf("a" to 1.2, "b" to 3.0, "c" to 0.0)
        )
        val activeA = activeParams["a"] ?: 1.0
        val activeB = activeParams["b"] ?: 1.0
        val activeC = activeParams["c"] ?: 0.0

        _uiState.update { state ->
            state.copy(
                equation = state.equation.copy(
                    title = "z = f(x, y) = $activeExpr",
                    expression = activeExpr,
                    a = activeA,
                    b = activeB,
                    c = activeC,
                    params = activeParams,
                    pointsOfInterest = emptyList()
                ),
                expressionInput = activeExpr,
                paramsInput = activeParams.mapValues { it.value.toString() },
                aInput = activeParams["a"]?.toString() ?: "",
                bInput = activeParams["b"]?.toString() ?: "",
                cInput = activeParams["c"]?.toString() ?: "",
                savedEquations = storedList,
                baseUrlInput = savedBaseUrl,
                isLoggedIn = loggedIn,
                currentUser = user,
                authToken = token,
                userApiKey = storedApiKey
            )
        }
        if (isPdeInput(activeExpr)) {
            solveAndApplyPde(
                latex = activeExpr,
                params = activeParams,
                autoPlaceOnTap = false
            )
        } else {
            recomputePoisAsync(activeExpr, activeParams, _uiState.value.xDomain, _uiState.value.yDomain)
        }

        viewModelScope.launch {
            checkServerHealth()
            if (loggedIn && !token.isNullOrBlank()) {
                verifySessionAndLoadServerData()
            } else {
                fetchServerEquations()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cloudWatchJob?.cancel()
        cloudSyncJob?.cancel()
        paramAnimationJob?.cancel()
        apiService.close()
    }

    private fun stopCloudEquationWatcher() {
        cloudWatchJob?.cancel()
        cloudWatchJob = null
        cloudSyncJob?.cancel()
        cloudSyncJob = null
        lastRemoteUpdatedAt = null
        lastRemoteExpression = null
        lastRemoteParams = emptyMap()
        _uiState.update {
            it.copy(
                activeCloudEquationId = null,
                activeCloudUpdatedAt = null
            )
        }
    }

    private fun startCloudEquationWatcher(
        equationId: String,
        initialUpdatedAt: String?,
        initialExpression: String,
        initialParams: Map<String, Double>
    ) {
        cloudWatchJob?.cancel()
        lastRemoteUpdatedAt = initialUpdatedAt
        lastRemoteExpression = initialExpression
        lastRemoteParams = initialParams

        cloudWatchJob = viewModelScope.launch {
            while (isActive) {
                delay(1_500L)
                val current = _uiState.value
                if (current.activeCloudEquationId != equationId) break
                if ((current.isBottomSheetVisible && current.selectedTab == 1) ||
                    current.isAnimatingParam ||
                    cloudSyncJob?.isActive == true
                ) {
                    continue
                }

                val res = apiService.getEquationRaw(
                    id = equationId,
                    baseUrl = current.baseUrlInput,
                    token = current.authToken
                )
                res.onSuccess { remote ->
                    val latest = _uiState.value
                    if (latest.activeCloudEquationId != equationId) return@onSuccess
                    if ((latest.isBottomSheetVisible && latest.selectedTab == 1) ||
                        latest.isAnimatingParam ||
                        cloudSyncJob?.isActive == true
                    ) {
                        return@onSuccess
                    }

                    val remoteSource = remote.params.ifEmpty {
                        mapOf("a" to remote.a, "b" to remote.b, "c" to remote.c)
                    }
                    val remoteParams = filterParamsForExpression(remote.expression, remoteSource)
                    val remoteChanged = remote.updatedAt != lastRemoteUpdatedAt ||
                        remoteParams != lastRemoteParams ||
                        remote.expression != lastRemoteExpression

                    lastRemoteUpdatedAt = remote.updatedAt
                    lastRemoteExpression = remote.expression
                    lastRemoteParams = remoteParams

                    if (remoteChanged && isPdeInput(remote.expression)) {
                        val nowMs = System.currentTimeMillis()
                        lastRemoteChangeMs = nowMs
                        localRepo.saveActiveEquation(remote.expression, remoteParams)
                        _uiState.update { it.copy(activeCloudUpdatedAt = remote.updatedAt) }
                        solveAndApplyPde(
                            latex = remote.expression,
                            params = remoteParams,
                            autoPlaceOnTap = false
                        )
                    } else if (remoteChanged && MathExpressionEvaluator.validate(remote.expression, remoteParams) == null) {
                        val nowMs = System.currentTimeMillis()
                        val isContinuationBurst = (nowMs - lastRemoteChangeMs) < 3_500L
                        lastRemoteChangeMs = nowMs
                        localRepo.saveActiveEquation(remote.expression, remoteParams)
                        pdeSolveJob?.cancel()
                        _uiState.update { state ->
                            val keepBurstBaseline = isContinuationBurst &&
                                state.previousEquation != null &&
                                state.previousEquation.expression == remote.expression
                            state.copy(
                                previousEquation = computeNextPreviousEquation(
                                    current = state.equation,
                                    nextExpression = remote.expression,
                                    nextParams = remoteParams,
                                    existingPrevious = state.previousEquation,
                                    isBaselineLocked = state.isComparisonBaselineLocked || keepBurstBaseline
                                ),
                                previousPdeSolution = null,
                                activePdeSolution = null,
                                pdeError = null,
                                equation = state.equation.copy(
                                    id = remote.id,
                                    title = remote.title,
                                    expression = remote.expression,
                                    a = remoteParams["a"] ?: remote.a,
                                    b = remoteParams["b"] ?: remote.b,
                                    c = remoteParams["c"] ?: remote.c,
                                    params = remoteParams
                                ),
                                expressionInput = remote.expression,
                                paramsInput = remoteParams.mapValues { e -> e.value.toString() },
                                aInput = remoteParams["a"]?.toString() ?: "",
                                bInput = remoteParams["b"]?.toString() ?: "",
                                cInput = remoteParams["c"]?.toString() ?: "",
                                activeCloudUpdatedAt = remote.updatedAt,
                                expressionError = null
                            )
                        }
                        recomputePoisAsync(remote.expression, remoteParams, latest.xDomain, latest.yDomain)
                    } else if (remote.updatedAt != latest.activeCloudUpdatedAt) {
                        _uiState.update { it.copy(activeCloudUpdatedAt = remote.updatedAt) }
                    }
                }
            }
        }
    }

    private fun recordRemoteSyncSuccess(updated: ApiEquationResponse) {
        val updatedSource = updated.params.ifEmpty {
            mapOf("a" to updated.a, "b" to updated.b, "c" to updated.c)
        }
        val updatedParams = filterParamsForExpression(updated.expression, updatedSource)
        lastRemoteUpdatedAt = updated.updatedAt
        lastRemoteExpression = updated.expression
        lastRemoteParams = updatedParams

        _uiState.update { state ->
            state.copy(
                activeCloudUpdatedAt = if (state.activeCloudEquationId == updated.id) {
                    updated.updatedAt
                } else {
                    state.activeCloudUpdatedAt
                },
                serverEquations = state.serverEquations.map { existing ->
                    if (existing.id == updated.id) updated else existing
                }
            )
        }
    }

    private fun syncActiveCloudEquation(
        equationId: String,
        expression: String,
        params: Map<String, Double>,
        debounceMs: Long
    ) {
        cloudSyncJob?.cancel()
        cloudSyncJob = viewModelScope.launch {
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            val current = _uiState.value
            if (current.activeCloudEquationId != equationId) return@launch

            val res = if (expression == lastRemoteExpression) {
                apiService.updateEquationVariables(
                    id = equationId,
                    variables = params,
                    baseUrl = current.baseUrlInput,
                    token = current.authToken,
                    apiKey = current.userApiKey
                )
            } else {
                apiService.updateEquationRaw(
                    id = equationId,
                    request = UpdateEquationRequest(
                        expression = expression,
                        a = params["a"] ?: 1.0,
                        b = params["b"] ?: 1.0,
                        c = params["c"] ?: 0.0,
                        params = params
                    ),
                    baseUrl = current.baseUrlInput,
                    token = current.authToken
                )
            }

            res.onSuccess { updated ->
                recordRemoteSyncSuccess(updated)
            }
        }
    }

    suspend fun recognizeHandwrittenEquation(
        bitmap: Bitmap,
        cropRect: RectF? = null
    ): Result<OcrResult> {
        val jpegBytes = try {
            withContext(Dispatchers.Default) {
                encodeCroppedJpeg(bitmap, cropRect, maxDim = 1280, quality = 92)
            }
        } catch (e: Exception) {
            return Result.failure(e)
        }

        val targetUrl = _uiState.value.baseUrlInput
        val token = _uiState.value.authToken
        return apiService.recognizeEquation(
            imageBytes = jpegBytes,
            baseUrl = targetUrl,
            token = token
        ).map { resp ->
            lastHmerLatencyMs = resp.latencyMs
            val conversion = LatexToExpressionConverter.convert(resp.latex)
            OcrResult(rawLatex = resp.latex, conversion = conversion)
        }
    }

    fun isPdeInput(text: String): Boolean = MathExpressionEvaluator.isPdeExpression(text)

    fun solveAndApplyPde(
        latex: String,
        params: Map<String, Double> = emptyMap(),
        initialCondition: String = "sine",
        boundaryCondition: String = "sine_top",
        autoPlaceOnTap: Boolean = true,
        debounceMs: Long = 0L,
        onSuccess: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        val cleaned = latex.trim()
        if (cleaned.isEmpty()) {
            val msg = "Expressão EDP vazia."
            _uiState.update { it.copy(pdeError = msg, isSolvingPde = false) }
            onError?.invoke(msg)
            return
        }
        pdeSolveJob?.cancel()
        _uiState.update { it.copy(isSolvingPde = true, pdeError = null, expressionError = null) }
        pdeSolveJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val state = _uiState.value
            val res = apiService.solvePde(
                request = PdeSolveRequest(
                    latex = cleaned,
                    params = params,
                    nx = 48,
                    ny = 48,
                    initialCondition = initialCondition,
                    boundaryCondition = boundaryCondition,
                    xMax = state.xDomain,
                    yMax = state.yDomain
                ),
                baseUrl = state.baseUrlInput,
                token = state.authToken
            )
            res.fold(
                onSuccess = { pde ->
                    lastPdeSolveMs = pde.solveMs
                    val effectiveParams = pde.params
                    localRepo.saveActiveEquation(cleaned, effectiveParams)
                    val eq = state.equation.copy(
                        title = pde.title,
                        expression = cleaned,
                        a = effectiveParams["a"] ?: 1.0,
                        b = effectiveParams["b"] ?: 1.0,
                        c = effectiveParams["c"] ?: 0.0,
                        params = effectiveParams,
                        pointsOfInterest = emptyList()
                    )
                    _uiState.update {
                        val sameLatex = it.activePdeSolution?.latex == cleaned
                        val nextPrevPde = when {
                            !sameLatex -> null
                            it.isComparisonBaselineLocked && it.previousPdeSolution != null -> it.previousPdeSolution
                            it.activePdeSolution != null && it.activePdeSolution.params != effectiveParams -> it.activePdeSolution
                            else -> it.previousPdeSolution
                        }
                        val nextPrevEq = when {
                            !sameLatex -> null
                            it.isComparisonBaselineLocked && it.previousEquation != null -> it.previousEquation
                            it.activePdeSolution != null && it.equation.getEffectiveParams() != effectiveParams -> it.equation
                            else -> it.previousEquation
                        }
                        it.copy(
                            equation = eq,
                            previousEquation = nextPrevEq,
                            previousPdeSolution = nextPrevPde,
                            expressionInput = cleaned,
                            paramsInput = effectiveParams.mapValues { e -> e.value.toString() },
                            aInput = effectiveParams["a"]?.toString() ?: "",
                            bInput = effectiveParams["b"]?.toString() ?: "",
                            cInput = effectiveParams["c"]?.toString() ?: "",
                            activePdeSolution = pde,
                            isSolvingPde = false,
                            pdeError = null,
                            expressionError = null,
                            pendingAutoPlaceOnTap = autoPlaceOnTap
                        )
                    }
                    onSuccess?.invoke()
                },
                onFailure = { err ->
                    val msg = err.localizedMessage ?: "EDP não suportada."
                    _uiState.update {
                        it.copy(
                            isSolvingPde = false,
                            pdeError = msg,
                            expressionError = msg
                        )
                    }
                    onError?.invoke(msg)
                }
            )
        }
    }

    fun reportPipelineTelemetry(meshRenderMs: Double) {
        val state = _uiState.value
        val activePde = state.activePdeSolution
        val hmer = lastHmerLatencyMs
        val pdeMs = if (activePde != null) (lastPdeSolveMs ?: activePde.solveMs) else null
        val totalMs = listOfNotNull(hmer, pdeMs, meshRenderMs).sum()
        val req = PipelineTelemetryRequest(
            source = "android",
            expressionType = if (activePde != null) "pde" else "explicit",
            pdeType = activePde?.pdeType,
            hmerMs = hmer,
            pdeSolveMs = pdeMs,
            meshRenderMs = meshRenderMs,
            totalMs = totalMs,
            deviceModel = android.os.Build.MODEL
        )
        viewModelScope.launch(Dispatchers.IO) {
            apiService.sendPipelineTelemetry(
                request = req,
                baseUrl = state.baseUrlInput,
                token = state.authToken
            )
        }
    }

    private fun encodeCroppedJpeg(
        bitmap: Bitmap,
        cropRect: RectF?,
        maxDim: Int,
        quality: Int
    ): ByteArray {
        val cropped: Bitmap = if (cropRect != null) {
            val left = (cropRect.left.coerceIn(0f, 1f) * bitmap.width).roundToInt()
                .coerceIn(0, (bitmap.width - 1).coerceAtLeast(0))
            val top = (cropRect.top.coerceIn(0f, 1f) * bitmap.height).roundToInt()
                .coerceIn(0, (bitmap.height - 1).coerceAtLeast(0))
            val right = (cropRect.right.coerceIn(0f, 1f) * bitmap.width).roundToInt()
                .coerceIn(left + 1, bitmap.width.coerceAtLeast(1))
            val bottom = (cropRect.bottom.coerceIn(0f, 1f) * bitmap.height).roundToInt()
                .coerceIn(top + 1, bitmap.height.coerceAtLeast(1))
            Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
        } else {
            bitmap
        }

        val longest = max(cropped.width, cropped.height)
        val scaled: Bitmap = if (longest > maxDim) {
            val scale = maxDim.toFloat() / longest.toFloat()
            val w = (cropped.width * scale).roundToInt().coerceAtLeast(1)
            val h = (cropped.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(cropped, w, h, true)
        } else {
            cropped
        }

        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        } finally {
            if (scaled !== cropped && scaled !== bitmap) scaled.recycle()
            if (cropped !== bitmap) cropped.recycle()
        }
    }

    private fun recomputePoisAsync(
        expression: String,
        params: Map<String, Double>,
        xDomain: Double,
        yDomain: Double
    ) {
        poiJob?.cancel()
        poiJob = viewModelScope.launch(Dispatchers.Default) {
            val pois = MathExpressionEvaluator.computePointsOfInterest(
                expression = expression,
                params = params,
                xDomain = xDomain,
                yDomain = yDomain
            )
            _uiState.update { state ->
                if (state.equation.expression == expression &&
                    state.equation.getEffectiveParams() == params &&
                    state.xDomain == xDomain &&
                    state.yDomain == yDomain
                ) {
                    state.copy(equation = state.equation.copy(pointsOfInterest = pois))
                } else {
                    state
                }
            }
        }
    }

    // --- Server & Auth Actions ---

    fun checkServerHealth(customUrl: String? = null) {
        val targetUrl = customUrl?.trim()?.ifBlank { null } ?: _uiState.value.baseUrlInput
        _uiState.update { it.copy(isServerConnected = null) }
        viewModelScope.launch {
            val isOk = apiService.healthCheck(targetUrl)
            _uiState.update { it.copy(isServerConnected = isOk) }
        }
    }

    fun updateBaseUrl(newUrl: String) {
        val trimmed = newUrl.trim()
        authManager.saveBaseUrl(trimmed)
        val storedUrl = authManager.getBaseUrl()
        apiService.setBaseUrl(storedUrl)
        _uiState.update { it.copy(baseUrlInput = storedUrl) }
        checkServerHealth(storedUrl)
        viewModelScope.launch {
            val state = _uiState.value
            if (state.isLoggedIn && !state.authToken.isNullOrBlank()) {
                verifySessionAndLoadServerData()
            } else {
                fetchServerEquations()
            }
        }
    }

    fun registerUser(username: String, email: String, pass: String) {
        val uName = username.trim()
        val uEmail = email.trim()
        val uPass = pass.trim()

        if (uName.length < 3) {
            _uiState.update { it.copy(authErrorMessage = "O nome de utilizador deve ter pelo menos 3 caracteres.") }
            return
        }
        if (!uEmail.contains("@")) {
            _uiState.update { it.copy(authErrorMessage = "Por favor, insira um email válido.") }
            return
        }
        if (uPass.length < 6) {
            _uiState.update { it.copy(authErrorMessage = "A palavra-passe deve ter pelo menos 6 caracteres.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(authLoading = true, authErrorMessage = null, authSuccessMessage = null) }
            val req = RegisterRequest(username = uName, email = uEmail, password = uPass)
            val res = apiService.register(_uiState.value.baseUrlInput, req)

            res.fold(
                onSuccess = { authResp ->
                    authManager.saveAuthSession(authResp.accessToken, authResp.user)
                    authResp.apiKey?.let { authManager.saveApiKey(it) }
                    _uiState.update {
                        it.copy(
                            authLoading = false,
                            isLoggedIn = true,
                            currentUser = authResp.user,
                            authToken = authResp.accessToken,
                            userApiKey = authResp.apiKey ?: authManager.getApiKey(),
                            authSuccessMessage = "Registo efetuado com sucesso!",
                            authErrorMessage = null
                        )
                    }
                    fetchServerEquations()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            authLoading = false,
                            authErrorMessage = err.message ?: "Falha ao registar utilizador."
                        )
                    }
                }
            )
        }
    }

    fun loginUser(identifier: String, pass: String) {
        val idInput = identifier.trim()
        val uPass = pass.trim()

        if (idInput.isEmpty()) {
            _uiState.update { it.copy(authErrorMessage = "Insira o seu utilizador ou email.") }
            return
        }
        if (uPass.isEmpty()) {
            _uiState.update { it.copy(authErrorMessage = "Insira a sua palavra-passe.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(authLoading = true, authErrorMessage = null, authSuccessMessage = null) }
            val req = LoginRequest(identifier = idInput, password = uPass)
            val res = apiService.login(_uiState.value.baseUrlInput, req)

            res.fold(
                onSuccess = { authResp ->
                    authManager.saveAuthSession(authResp.accessToken, authResp.user)
                    _uiState.update {
                        it.copy(
                            authLoading = false,
                            isLoggedIn = true,
                            currentUser = authResp.user,
                            authToken = authResp.accessToken,
                            authSuccessMessage = "Sessão iniciada com sucesso!",
                            authErrorMessage = null
                        )
                    }
                    fetchServerEquations()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            authLoading = false,
                            authErrorMessage = err.message ?: "Credenciais inválidas."
                        )
                    }
                }
            )
        }
    }

    suspend fun generateShareToken(
        equationId: String,
        allowedVars: List<String>,
        expiresInMinutes: Int = 30
    ): Result<com.example.projeto_grupo.data.model.ShareTokenResponse> {
        val token = _uiState.value.authToken
        if (!_uiState.value.isLoggedIn || token.isNullOrBlank()) {
            return Result.failure(Exception("Inicie sessão para gerar um link temporário."))
        }
        return apiService.createShareToken(
            equationId = equationId,
            allowedVars = allowedVars,
            expiresInMinutes = expiresInMinutes,
            baseUrl = _uiState.value.baseUrlInput,
            token = token
        )
    }

    fun rotateApiKey() {
        val token = _uiState.value.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(authLoading = true, authErrorMessage = null, authSuccessMessage = null) }
            val res = apiService.rotateApiKey(_uiState.value.baseUrlInput, token)
            res.fold(
                onSuccess = { resp ->
                    authManager.saveApiKey(resp.apiKey)
                    _uiState.update {
                        it.copy(
                            authLoading = false,
                            userApiKey = resp.apiKey,
                            authSuccessMessage = "Nova API Key gerada com sucesso!"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            authLoading = false,
                            authErrorMessage = err.message ?: "Erro ao gerar API Key."
                        )
                    }
                }
            )
        }
    }

    fun logoutUser() {
        stopCloudEquationWatcher()
        authManager.clearAuthSession()
        _uiState.update {
            it.copy(
                isLoggedIn = false,
                currentUser = null,
                authToken = null,
                userApiKey = null,
                authSuccessMessage = "Sessão terminada.",
                authErrorMessage = null,
                serverEquations = emptyList()
            )
        }
    }

    fun clearAuthFeedback() {
        _uiState.update { it.copy(authErrorMessage = null, authSuccessMessage = null) }
    }

    fun clearSaveFeedback() {
        _uiState.update { it.copy(saveFeedbackMessage = null) }
    }

    private suspend fun verifySessionAndLoadServerData() {
        val token = _uiState.value.authToken ?: return
        val res = apiService.getMe(_uiState.value.baseUrlInput, token)
        res.fold(
            onSuccess = { updatedUser ->
                authManager.saveAuthSession(token, updatedUser)
                _uiState.update { it.copy(currentUser = updatedUser) }
                fetchServerEquations()
            },
            onFailure = { err ->
                if (err is com.example.projeto_grupo.data.api.UnauthorizedException) {
                    logoutUser()
                } else {
                    fetchServerEquations()
                }
            }
        )
    }

    fun fetchServerEquations() {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingCloud = true) }
            val res = apiService.getEquations(_uiState.value.baseUrlInput, _uiState.value.authToken)
            res.fold(
                onSuccess = { list ->
                    val userCloudEquations = list.filterNot { it.id == "eq_1" }
                    _uiState.update {
                        it.copy(
                            serverEquations = userCloudEquations,
                            isSyncingCloud = false,
                            isServerConnected = true
                        )
                    }
                },
                onFailure = {
                    _uiState.update { it.copy(isSyncingCloud = false) }
                }
            )
        }
    }

    fun saveEquationToCloud(
        name: String,
        expression: String,
        paramsInput: Map<String, String>,
        onResult: ((Result<String>) -> Unit)? = null
    ): String? {
        val token = _uiState.value.authToken
        if (!_uiState.value.isLoggedIn || token.isNullOrBlank()) {
            return "Inicie sessão no separador Perfil para guardar na nuvem."
        }

        val expr = expression.trim()
        val usedNames = MathExpressionEvaluator.extractParameters(expr)
        val parsedParams = mutableMapOf<String, Double>()
        for (param in usedNames) {
            val raw = paramsInput[param] ?: defaultParamValueFor(expr, param).toString()
            val value = parseParameterNumber(raw) ?: return "Valor inválido para '$param'."
            parsedParams[param] = value
        }

        val error = if (isPdeInput(expr)) {
            if (MathExpressionEvaluator.classifySupportedPde(expr) == null) {
                MathExpressionEvaluator.UNSUPPORTED_PDE_MESSAGE
            } else {
                null
            }
        } else {
            MathExpressionEvaluator.validate(expr, parsedParams)
        }
        if (error != null) {
            return error
        }

        val a = parsedParams["a"] ?: 1.0
        val b = parsedParams["b"] ?: 1.0
        val c = parsedParams["c"] ?: 0.0
        val cleanName = name.trim().ifEmpty { if (isPdeInput(expr)) expr else "z = f(x, y) = $expr" }

        if (_uiState.value.serverEquations.any { it.title.equals(cleanName, ignoreCase = true) }) {
            return "Já existe uma equação na nuvem com o nome '$cleanName'. Escolha outro nome."
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, saveFeedbackMessage = null) }
            val req = CreateEquationRequest(
                title = cleanName,
                expression = expr,
                a = a,
                b = b,
                c = c,
                params = parsedParams
            )
            val res = apiService.createEquation(_uiState.value.baseUrlInput, req, token)
            res.fold(
                onSuccess = { created ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            saveFeedbackMessage = "Equação guardada na nuvem com o nome '$cleanName'!",
                            saveNameInput = "",
                            activeCloudEquationId = created.id,
                            activeCloudUpdatedAt = created.updatedAt
                        )
                    }
                    val createdSource = created.params.ifEmpty {
                        mapOf("a" to created.a, "b" to created.b, "c" to created.c)
                    }
                    val createdParams = filterParamsForExpression(created.expression, createdSource)
                    startCloudEquationWatcher(
                        equationId = created.id,
                        initialUpdatedAt = created.updatedAt,
                        initialExpression = created.expression,
                        initialParams = createdParams
                    )
                    fetchServerEquations()
                    onResult?.invoke(Result.success(cleanName))
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            saveFeedbackMessage = "Erro ao guardar na nuvem: ${err.message}"
                        )
                    }
                    onResult?.invoke(Result.failure(err))
                }
            )
        }
        return null
    }

    fun saveCurrentEquationToCloud(title: String? = null) {
        val customName = title?.trim()?.ifBlank { null }
            ?: _uiState.value.saveNameInput.trim().ifBlank { null }
        val expr = _uiState.value.expressionInput.trim()
        val err = saveEquationToCloud(
            name = customName ?: "z = f(x, y) = $expr",
            expression = expr,
            paramsInput = _uiState.value.paramsInput
        )
        if (err != null) {
            _uiState.update { it.copy(saveFeedbackMessage = err) }
        }
    }

    fun deleteServerEquation(id: String) {
        val token = _uiState.value.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val res = apiService.deleteEquation(id = id, baseUrl = _uiState.value.baseUrlInput, token = token)
            res.fold(
                onSuccess = {
                    if (_uiState.value.activeCloudEquationId == id) {
                        stopCloudEquationWatcher()
                    }
                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            serverEquations = state.serverEquations.filterNot { it.id == id },
                            saveFeedbackMessage = "Equação eliminada da nuvem."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            saveFeedbackMessage = "Erro ao eliminar: ${err.message}"
                        )
                    }
                }
            )
        }
    }

    fun consumePendingAutoPlace() {
        _uiState.update { it.copy(pendingAutoPlaceOnTap = false) }
    }

    fun applyApiEquation(
        apiEq: ApiEquationResponse,
        autoPlaceOnTap: Boolean = false
    ): EquationModel {
        val expr = apiEq.expression
        val sourceParams = apiEq.params.ifEmpty { mapOf("a" to apiEq.a, "b" to apiEq.b, "c" to apiEq.c) }
        val effectiveParams = filterParamsForExpression(expr, sourceParams)
        localRepo.saveActiveEquation(expr, effectiveParams)

        val currentState = _uiState.value
        val updatedEquation = currentState.equation.copy(
            id = apiEq.id,
            title = apiEq.title,
            expression = expr,
            a = effectiveParams["a"] ?: apiEq.a,
            b = effectiveParams["b"] ?: apiEq.b,
            c = effectiveParams["c"] ?: apiEq.c,
            params = effectiveParams
        )

        stopParamAnimation()
        pdeSolveJob?.cancel()
        editSessionBaseline = null
        lastRemoteChangeMs = 0L
        _uiState.update {
            it.copy(
                equation = updatedEquation,
                previousEquation = null,
                previousPdeSolution = null,
                isComparisonBaselineLocked = false,
                activePdeSolution = null,
                pdeError = null,
                expressionInput = expr,
                paramsInput = effectiveParams.mapValues { e -> e.value.toString() },
                aInput = effectiveParams["a"]?.toString() ?: "",
                bInput = effectiveParams["b"]?.toString() ?: "",
                cInput = effectiveParams["c"]?.toString() ?: "",
                activeCloudEquationId = apiEq.id,
                activeCloudUpdatedAt = apiEq.updatedAt,
                pendingAutoPlaceOnTap = autoPlaceOnTap,
                expressionError = null,
                saveFeedbackMessage = null
            )
        }
        startCloudEquationWatcher(
            equationId = apiEq.id,
            initialUpdatedAt = apiEq.updatedAt,
            initialExpression = expr,
            initialParams = effectiveParams
        )
        if (isPdeInput(expr)) {
            solveAndApplyPde(
                latex = expr,
                params = effectiveParams,
                autoPlaceOnTap = autoPlaceOnTap
            )
        } else {
            recomputePoisAsync(expr, effectiveParams, currentState.xDomain, currentState.yDomain)
        }
        return updatedEquation
    }

    // --- Original Local / AR Methods ---

    fun loadEquation() {
        if (localRepo.loadActiveEquation() != null) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val remote = runCatching {
                apiService.getEquation("eq_1", _uiState.value.baseUrlInput, _uiState.value.authToken)
            }.getOrNull()

            if (remote != null) {
                val remoteParams = filterParamsForExpression(
                    remote.expression,
                    mapOf("a" to remote.a, "b" to remote.b, "c" to remote.c)
                )
                if (MathExpressionEvaluator.validate(remote.expression, remoteParams) == null) {
                    localRepo.saveActiveEquation(remote.expression, remoteParams)
                    val currentState = _uiState.value
                    _uiState.update {
                        it.copy(
                            equation = remote.copy(
                                title = "z = f(x, y) = ${remote.expression}",
                                params = remoteParams
                            ),
                            isLoading = false,
                            expressionInput = remote.expression,
                            paramsInput = remoteParams.mapValues { e -> e.value.toString() },
                            aInput = remoteParams["a"]?.toString() ?: "",
                            bInput = remoteParams["b"]?.toString() ?: "",
                            cInput = remoteParams["c"]?.toString() ?: "",
                            expressionError = null
                        )
                    }
                    recomputePoisAsync(remote.expression, remoteParams, currentState.xDomain, currentState.yDomain)
                    return@launch
                }
            }
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    fun updateEquationFromInputs() {
        val expr = _uiState.value.expressionInput.trim()
        if (isPdeInput(expr)) {
            val activePde = _uiState.value.activePdeSolution
            val parsedPde = mutableMapOf<String, Double>()
            _uiState.value.paramsInput.forEach { (k, v) ->
                parseParameterNumber(v)?.let { parsedPde[k] = it }
            }
            solveAndApplyPde(
                latex = expr,
                params = parsedPde,
                initialCondition = activePde?.initialCondition ?: "sine",
                boundaryCondition = activePde?.boundaryCondition ?: "sine_top",
                autoPlaceOnTap = false
            )
            return
        }
        val parsedParams = parseUsedParams(expr, _uiState.value.paramsInput)
        if (parsedParams == null) {
            _uiState.update {
                it.copy(
                    expressionError = "Valor inválido num dos parâmetros.",
                    saveFeedbackMessage = null
                )
            }
            return
        }

        val error = MathExpressionEvaluator.validate(expr, parsedParams)
        if (error != null) {
            _uiState.update { it.copy(expressionError = error, saveFeedbackMessage = null) }
            return
        }

        localRepo.saveActiveEquation(expr, parsedParams)
        pdeSolveJob?.cancel()

        val a = parsedParams["a"] ?: 1.0
        val b = parsedParams["b"] ?: 1.0
        val c = parsedParams["c"] ?: 0.0

        val currentState = _uiState.value
        val activeCloudId = currentState.activeCloudEquationId
        val nextTitle = if (activeCloudId != null && currentState.equation.title.isNotBlank()) {
            currentState.equation.title
        } else {
            "z = f(x, y) = $expr"
        }
        val localUpdated = currentState.equation.copy(
            title = nextTitle,
            expression = expr,
            a = a,
            b = b,
            c = c,
            params = parsedParams
        )

        _uiState.update {
            val baselineCandidate = editSessionBaseline?.takeIf { b -> b.expression == expr } ?: it.equation
            it.copy(
                previousEquation = computeNextPreviousEquation(
                    current = baselineCandidate,
                    nextExpression = expr,
                    nextParams = parsedParams,
                    existingPrevious = it.previousEquation,
                    isBaselineLocked = it.isComparisonBaselineLocked
                ),
                equation = localUpdated,
                previousPdeSolution = null,
                activePdeSolution = null,
                pdeError = null,
                expressionError = null,
                isLoading = true
            )
        }
        if (editSessionBaseline?.expression != expr) {
            editSessionBaseline = localUpdated
        }
        recomputePoisAsync(expr, parsedParams, currentState.xDomain, currentState.yDomain)

        if (activeCloudId != null) {
            cloudSyncJob?.cancel()
            cloudSyncJob = viewModelScope.launch {
                val res = if (expr == lastRemoteExpression) {
                    apiService.updateEquationVariables(
                        id = activeCloudId,
                        variables = parsedParams,
                        baseUrl = _uiState.value.baseUrlInput,
                        token = _uiState.value.authToken,
                        apiKey = _uiState.value.userApiKey
                    )
                } else {
                    apiService.updateEquationRaw(
                        id = activeCloudId,
                        request = UpdateEquationRequest(
                            expression = expr,
                            a = a,
                            b = b,
                            c = c,
                            params = parsedParams
                        ),
                        baseUrl = _uiState.value.baseUrlInput,
                        token = _uiState.value.authToken
                    )
                }
                res.onSuccess { updated ->
                    recordRemoteSyncSuccess(updated)
                }
                _uiState.update { it.copy(isLoading = false) }
            }
        } else {
            viewModelScope.launch {
                val request = UpdateEquationRequest(
                    expression = expr,
                    a = a,
                    b = b,
                    c = c,
                    params = parsedParams
                )
                val remoteUpdated = runCatching {
                    apiService.updateEquation("eq_1", request, _uiState.value.baseUrlInput, _uiState.value.authToken)
                }.getOrNull()

                _uiState.update { state ->
                    val latestPois = state.equation.pointsOfInterest
                    val shouldApplyRemote = state.activeCloudEquationId == null &&
                        remoteUpdated != null &&
                        state.equation.expression == expr &&
                        state.equation.getEffectiveParams() == parsedParams
                    state.copy(
                        equation = if (shouldApplyRemote) {
                            remoteUpdated.copy(
                                title = "z = f(x, y) = $expr",
                                params = parsedParams,
                                pointsOfInterest = latestPois
                            )
                        } else {
                            state.equation
                        },
                        isLoading = false
                    )
                }
            }
        }
    }

    fun saveCurrentEquationToDevice() {
        val expr = _uiState.value.expressionInput.trim()
        val parsedParams = parseUsedParams(expr, _uiState.value.paramsInput)
        if (parsedParams == null) {
            _uiState.update {
                it.copy(
                    expressionError = "Valor inválido num dos parâmetros.",
                    saveFeedbackMessage = null
                )
            }
            return
        }

        val error = if (isPdeInput(expr)) {
            if (MathExpressionEvaluator.classifySupportedPde(expr) == null) {
                MathExpressionEvaluator.UNSUPPORTED_PDE_MESSAGE
            } else {
                null
            }
        } else {
            MathExpressionEvaluator.validate(expr, parsedParams)
        }
        if (error != null) {
            _uiState.update { it.copy(expressionError = error, saveFeedbackMessage = null) }
            return
        }

        val updatedList = localRepo.saveEquation(
            name = _uiState.value.saveNameInput,
            expression = expr,
            params = parsedParams
        )

        val currentState = _uiState.value
        _uiState.update {
            it.copy(
                equation = it.equation.copy(
                    title = if (isPdeInput(expr)) expr else "z = f(x, y) = $expr",
                    expression = expr,
                    a = parsedParams["a"] ?: 1.0,
                    b = parsedParams["b"] ?: 1.0,
                    c = parsedParams["c"] ?: 0.0,
                    params = parsedParams
                ),
                savedEquations = updatedList,
                saveNameInput = "",
                expressionError = null,
                saveFeedbackMessage = "Equação guardada no dispositivo."
            )
        }
        if (!isPdeInput(expr)) {
            recomputePoisAsync(expr, parsedParams, currentState.xDomain, currentState.yDomain)
        }
    }

    fun saveEquationToDevice(
        name: String,
        expression: String,
        paramsInput: Map<String, String>
    ): String? {
        val expr = expression.trim()
        val usedNames = MathExpressionEvaluator.extractParameters(expr)
        val parsedParams = mutableMapOf<String, Double>()
        for (param in usedNames) {
            val raw = paramsInput[param] ?: defaultParamValueFor(expr, param).toString()
            val value = parseParameterNumber(raw) ?: return "Valor inválido para '$param'."
            parsedParams[param] = value
        }

        val error = if (isPdeInput(expr)) {
            if (MathExpressionEvaluator.classifySupportedPde(expr) == null) {
                MathExpressionEvaluator.UNSUPPORTED_PDE_MESSAGE
            } else {
                null
            }
        } else {
            MathExpressionEvaluator.validate(expr, parsedParams)
        }
        if (error != null) {
            return error
        }

        val updatedList = localRepo.saveEquation(
            name = name,
            expression = expr,
            params = parsedParams
        )

        val currentState = _uiState.value
        _uiState.update {
            it.copy(
                equation = it.equation.copy(
                    title = if (isPdeInput(expr)) expr else "z = f(x, y) = $expr",
                    expression = expr,
                    a = parsedParams["a"] ?: 1.0,
                    b = parsedParams["b"] ?: 1.0,
                    c = parsedParams["c"] ?: 0.0,
                    params = parsedParams
                ),
                expressionInput = expr,
                paramsInput = parsedParams.mapValues { e -> e.value.toString() },
                aInput = parsedParams["a"]?.toString() ?: "",
                bInput = parsedParams["b"]?.toString() ?: "",
                cInput = parsedParams["c"]?.toString() ?: "",
                savedEquations = updatedList,
                saveNameInput = "",
                expressionError = null,
                saveFeedbackMessage = "Equação guardada no dispositivo."
            )
        }
        if (isPdeInput(expr)) {
            solveAndApplyPde(
                latex = expr,
                params = parsedParams,
                autoPlaceOnTap = false
            )
        } else {
            recomputePoisAsync(expr, parsedParams, currentState.xDomain, currentState.yDomain)
        }
        return null
    }

    fun applyCustomEquation(
        expression: String,
        params: Map<String, Double>,
        autoPlaceOnTap: Boolean = false
    ): EquationModel {
        stopCloudEquationWatcher()
        val expr = expression.trim()
        val effectiveParams = filterParamsForExpression(expr, params)
        val a = effectiveParams["a"] ?: 1.0
        val b = effectiveParams["b"] ?: 1.0
        val c = effectiveParams["c"] ?: 0.0

        localRepo.saveActiveEquation(expr, effectiveParams)

        val currentState = _uiState.value
        val updatedEquation = currentState.equation.copy(
            title = "z = f(x, y) = $expr",
            expression = expr,
            a = a,
            b = b,
            c = c,
            params = effectiveParams
        )

        stopParamAnimation()
        pdeSolveJob?.cancel()
        editSessionBaseline = null
        lastRemoteChangeMs = 0L
        _uiState.update {
            it.copy(
                equation = updatedEquation,
                previousEquation = null,
                previousPdeSolution = null,
                isComparisonBaselineLocked = false,
                activePdeSolution = null,
                pdeError = null,
                expressionInput = expr,
                paramsInput = effectiveParams.mapValues { e -> e.value.toString() },
                aInput = effectiveParams["a"]?.toString() ?: "",
                bInput = effectiveParams["b"]?.toString() ?: "",
                cInput = effectiveParams["c"]?.toString() ?: "",
                pendingAutoPlaceOnTap = autoPlaceOnTap,
                expressionError = null,
                saveFeedbackMessage = null
            )
        }
        if (isPdeInput(expr)) {
            solveAndApplyPde(
                latex = expr,
                params = effectiveParams,
                autoPlaceOnTap = autoPlaceOnTap
            )
        } else {
            recomputePoisAsync(expr, effectiveParams, currentState.xDomain, currentState.yDomain)
        }
        return updatedEquation
    }

    fun applySavedEquation(
        saved: SavedEquation,
        autoPlaceOnTap: Boolean = false
    ): EquationModel {
        stopCloudEquationWatcher()
        val usedParams = saved.getUsedParams()
        localRepo.saveActiveEquation(saved.expression, usedParams)

        val currentState = _uiState.value
        val updatedEquation = currentState.equation.copy(
            title = if (isPdeInput(saved.expression)) saved.expression else "z = f(x, y) = ${saved.expression}",
            expression = saved.expression,
            a = usedParams["a"] ?: 1.0,
            b = usedParams["b"] ?: 1.0,
            c = usedParams["c"] ?: 0.0,
            params = usedParams
        )

        stopParamAnimation()
        pdeSolveJob?.cancel()
        editSessionBaseline = null
        lastRemoteChangeMs = 0L
        _uiState.update {
            it.copy(
                equation = updatedEquation,
                previousEquation = null,
                previousPdeSolution = null,
                isComparisonBaselineLocked = false,
                activePdeSolution = null,
                pdeError = null,
                expressionInput = saved.expression,
                paramsInput = usedParams.mapValues { e -> e.value.toString() },
                aInput = usedParams["a"]?.toString() ?: "",
                bInput = usedParams["b"]?.toString() ?: "",
                cInput = usedParams["c"]?.toString() ?: "",
                pendingAutoPlaceOnTap = autoPlaceOnTap,
                expressionError = null,
                saveFeedbackMessage = null
            )
        }
        if (isPdeInput(saved.expression)) {
            solveAndApplyPde(
                latex = saved.expression,
                params = usedParams,
                autoPlaceOnTap = autoPlaceOnTap
            )
        } else {
            recomputePoisAsync(saved.expression, usedParams, currentState.xDomain, currentState.yDomain)
        }
        return updatedEquation
    }

    fun deleteSavedEquation(id: String) {
        val updatedList = localRepo.deleteEquation(id)
        _uiState.update {
            it.copy(
                savedEquations = updatedList,
                saveFeedbackMessage = null
            )
        }
    }

    fun applyPreset(preset: EquationPreset) {
        stopCloudEquationWatcher()
        val presetParams = filterParamsForExpression(
            preset.expression,
            mapOf("a" to preset.a, "b" to preset.b, "c" to preset.c)
        )
        stopParamAnimation()
        pdeSolveJob?.cancel()
        editSessionBaseline = null
        lastRemoteChangeMs = 0L
        _uiState.update {
            it.copy(
                previousEquation = null,
                previousPdeSolution = null,
                activePdeSolution = null,
                pdeError = null,
                isComparisonBaselineLocked = false,
                expressionInput = preset.expression,
                paramsInput = presetParams.mapValues { e -> e.value.toString() },
                aInput = presetParams["a"]?.toString() ?: "",
                bInput = presetParams["b"]?.toString() ?: "",
                cInput = presetParams["c"]?.toString() ?: "",
                expressionError = null,
                saveFeedbackMessage = null
            )
        }
        updateEquationFromInputs()
    }

    fun updateSaveNameInput(input: String) {
        _uiState.update { it.copy(saveNameInput = input, saveFeedbackMessage = null) }
    }

    fun setBottomSheetVisible(visible: Boolean) {
        editSessionBaseline = if (visible) _uiState.value.equation else null
        _uiState.update {
            it.copy(
                isBottomSheetVisible = visible,
                saveFeedbackMessage = if (!visible) null else it.saveFeedbackMessage
            )
        }
    }

    fun setSelectedTab(tab: Int) {
        _uiState.update { it.copy(selectedTab = tab, saveFeedbackMessage = null) }
    }

    fun toggleMaxima(show: Boolean) {
        _uiState.update { it.copy(showMaxima = show) }
    }

    fun toggleMinima(show: Boolean) {
        _uiState.update { it.copy(showMinima = show) }
    }

    fun toggleZeros(show: Boolean) {
        _uiState.update { it.copy(showZeros = show) }
    }

    fun toggleVariableComparison(show: Boolean) {
        _uiState.update { state ->
            state.copy(
                showVariableComparison = show,
                isComparisonBaselineLocked = if (!show) false else state.isComparisonBaselineLocked,
                previousEquation = if (show) (state.previousEquation ?: state.equation) else state.previousEquation,
                previousPdeSolution = if (show) (state.previousPdeSolution ?: state.activePdeSolution) else state.previousPdeSolution
            )
        }
    }

    fun toggleComparisonBaselineLock() {
        _uiState.update { state ->
            if (state.isComparisonBaselineLocked) {
                state.copy(isComparisonBaselineLocked = false)
            } else {
                state.copy(
                    isComparisonBaselineLocked = true,
                    showVariableComparison = true,
                    previousEquation = state.equation,
                    previousPdeSolution = state.activePdeSolution
                )
            }
        }
    }

    fun selectAnimatedParam(param: String) {
        _uiState.update { it.copy(animatedParamName = param) }
    }

    fun updateAnimationStart(input: String) {
        _uiState.update { it.copy(animationStartInput = input) }
    }

    fun updateAnimationEnd(input: String) {
        _uiState.update { it.copy(animationEndInput = input) }
    }

    fun updateAnimationStepPerSec(input: String) {
        _uiState.update { it.copy(animationStepPerSecInput = input) }
    }

    fun stopParamAnimation() {
        val wasRunning = paramAnimationJob?.isActive == true || _uiState.value.isAnimatingParam
        paramAnimationJob?.cancel()
        paramAnimationJob = null
        if (wasRunning) {
            _uiState.update { it.copy(isAnimatingParam = false) }
            val state = _uiState.value
            recomputePoisAsync(
                state.equation.expression,
                state.equation.getEffectiveParams(),
                state.xDomain,
                state.yDomain
            )
        }
    }

    fun toggleParamAnimation() {
        if (_uiState.value.isAnimatingParam) {
            stopParamAnimation()
            return
        }
        val state = _uiState.value
        val expr = state.equation.expression
        val usedParams = state.activePdeSolution?.params?.keys?.sorted()
            ?: MathExpressionEvaluator.extractParameters(expr)
        if (usedParams.isEmpty()) return

        val targetParam = state.animatedParamName?.takeIf { it in usedParams } ?: usedParams.first()
        val startVal = parseParameterNumber(state.animationStartInput) ?: -5.0
        val endVal = parseParameterNumber(state.animationEndInput) ?: 5.0
        val initialStep = kotlin.math.abs(parseParameterNumber(state.animationStepPerSecInput) ?: 1.0)
            .coerceAtLeast(0.01)
        if (kotlin.math.abs(endVal - startVal) < 1e-6) return

        var currentVal = startVal
        var direction = if (endVal >= startVal) 1.0 else -1.0

        _uiState.update { cur ->
            val roundedStart = kotlin.math.round(startVal * 100.0) / 100.0
            val updatedParams = cur.equation.getEffectiveParams().toMutableMap().apply {
                put(targetParam, roundedStart)
            }
            val valStr = roundedStart.toString()
            val updatedParamsInput = cur.paramsInput.toMutableMap().apply {
                put(targetParam, valStr)
            }
            cur.copy(
                isAnimatingParam = true,
                animatedParamName = targetParam,
                previousEquation = if (cur.isComparisonBaselineLocked) (cur.previousEquation ?: cur.equation) else cur.equation,
                previousPdeSolution = if (cur.isComparisonBaselineLocked) (cur.previousPdeSolution ?: cur.activePdeSolution) else cur.activePdeSolution,
                equation = cur.equation.copy(
                    a = updatedParams["a"] ?: cur.equation.a,
                    b = updatedParams["b"] ?: cur.equation.b,
                    c = updatedParams["c"] ?: cur.equation.c,
                    params = updatedParams
                ),
                paramsInput = updatedParamsInput,
                aInput = if (targetParam == "a") valStr else cur.aInput,
                bInput = if (targetParam == "b") valStr else cur.bInput,
                cInput = if (targetParam == "c") valStr else cur.cInput
            )
        }

        paramAnimationJob?.cancel()
        paramAnimationJob = viewModelScope.launch {
            while (isActive) {
                val isPdeMode = _uiState.value.activePdeSolution != null
                val frameMs = if (isPdeMode) 160L else 50L
                val dtSec = frameMs / 1000.0
                delay(frameMs)
                val latest = _uiState.value
                val s = parseParameterNumber(latest.animationStartInput) ?: startVal
                val e = parseParameterNumber(latest.animationEndInput) ?: endVal
                val step = kotlin.math.abs(parseParameterNumber(latest.animationStepPerSecInput) ?: initialStep)
                    .coerceAtLeast(0.01)
                val lo = minOf(s, e)
                val hi = maxOf(s, e)
                if (hi - lo < 1e-6) continue

                currentVal += direction * step * dtSec
                if (currentVal >= hi) {
                    currentVal = hi
                    direction = -1.0
                } else if (currentVal <= lo) {
                    currentVal = lo
                    direction = 1.0
                }

                val nextVal = kotlin.math.round(currentVal * 100.0) / 100.0
                val updatedParams = latest.equation.getEffectiveParams().toMutableMap().apply {
                    put(targetParam, nextVal)
                }
                val valStr = nextVal.toString()

                val activePde = latest.activePdeSolution
                if (activePde != null) {
                    val solveRes = apiService.solvePde(
                        request = PdeSolveRequest(
                            latex = activePde.latex,
                            params = updatedParams,
                            nx = 48,
                            ny = 48,
                            initialCondition = activePde.initialCondition,
                            boundaryCondition = activePde.boundaryCondition,
                            xMax = latest.xDomain,
                            yMax = latest.yDomain
                        ),
                        baseUrl = latest.baseUrlInput,
                        token = latest.authToken
                    )
                    solveRes.onSuccess { pde ->
                        lastPdeSolveMs = pde.solveMs
                        _uiState.update { cur ->
                            val updatedParamsInput = cur.paramsInput.toMutableMap().apply {
                                put(targetParam, valStr)
                            }
                            cur.copy(
                                activePdeSolution = pde,
                                equation = cur.equation.copy(
                                    a = pde.params["a"] ?: cur.equation.a,
                                    b = pde.params["b"] ?: cur.equation.b,
                                    c = pde.params["c"] ?: cur.equation.c,
                                    params = pde.params
                                ),
                                paramsInput = updatedParamsInput,
                                aInput = if (targetParam == "a") valStr else cur.aInput,
                                bInput = if (targetParam == "b") valStr else cur.bInput,
                                cInput = if (targetParam == "c") valStr else cur.cInput
                            )
                        }
                    }
                } else {
                    _uiState.update { cur ->
                        val updatedParamsInput = cur.paramsInput.toMutableMap().apply {
                            put(targetParam, valStr)
                        }
                        cur.copy(
                            equation = cur.equation.copy(
                                a = updatedParams["a"] ?: cur.equation.a,
                                b = updatedParams["b"] ?: cur.equation.b,
                                c = updatedParams["c"] ?: cur.equation.c,
                                params = updatedParams
                            ),
                            paramsInput = updatedParamsInput,
                            aInput = if (targetParam == "a") valStr else cur.aInput,
                            bInput = if (targetParam == "b") valStr else cur.bInput,
                            cInput = if (targetParam == "c") valStr else cur.cInput
                        )
                    }
                }
            }
        }
    }

    fun updateXDomain(domain: Double) {
        val clamped = (kotlin.math.round(domain * 10.0) / 10.0).coerceIn(0.5, 10.0)
        _uiState.update { state ->
            state.copy(xDomain = clamped)
        }
        val state = _uiState.value
        val activePde = state.activePdeSolution
        if (activePde != null) {
            solveAndApplyPde(
                latex = activePde.latex,
                params = activePde.params,
                initialCondition = activePde.initialCondition,
                boundaryCondition = activePde.boundaryCondition,
                autoPlaceOnTap = false,
                debounceMs = 120L
            )
            return
        }
        recomputePoisAsync(
            state.equation.expression,
            state.equation.getEffectiveParams(),
            clamped,
            state.yDomain
        )
    }

    fun updateYDomain(domain: Double) {
        val clamped = (kotlin.math.round(domain * 10.0) / 10.0).coerceIn(0.5, 10.0)
        _uiState.update { state ->
            state.copy(yDomain = clamped)
        }
        val state = _uiState.value
        val activePde = state.activePdeSolution
        if (activePde != null) {
            solveAndApplyPde(
                latex = activePde.latex,
                params = activePde.params,
                initialCondition = activePde.initialCondition,
                boundaryCondition = activePde.boundaryCondition,
                autoPlaceOnTap = false,
                debounceMs = 120L
            )
            return
        }
        recomputePoisAsync(
            state.equation.expression,
            state.equation.getEffectiveParams(),
            state.xDomain,
            clamped
        )
    }

    fun updateExpressionInput(input: String) {
        val usedNames = MathExpressionEvaluator.extractParameters(input)
        _uiState.update { state ->
            val nextParams = usedNames.associateWith { param ->
                state.paramsInput[param] ?: if (param == "c") "0.0" else "1.0"
            }
            state.copy(
                expressionInput = input,
                paramsInput = nextParams,
                aInput = nextParams["a"] ?: "",
                bInput = nextParams["b"] ?: "",
                cInput = nextParams["c"] ?: "",
                expressionError = null,
                saveFeedbackMessage = null
            )
        }
    }

    fun updateParamInput(param: String, input: String) {
        _uiState.update { state ->
            val nextParams = state.paramsInput.toMutableMap().apply {
                put(param, input)
            }
            state.copy(
                paramsInput = nextParams,
                aInput = if (param == "a") input else state.aInput,
                bInput = if (param == "b") input else state.bInput,
                cInput = if (param == "c") input else state.cInput,
                saveFeedbackMessage = null
            )
        }
        applyLiveParameterChange()
    }

    private fun parseParameterNumber(raw: String): Double? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        trimmed.toDoubleOrNull()?.let { return it }
        return runCatching {
            MathExpressionEvaluator.evaluate(trimmed, 0.0, 0.0, emptyMap())
        }.getOrNull()?.takeIf { it.isFinite() }
    }

    private fun defaultParamValueFor(expression: String, param: String): Double {
        if (isPdeInput(expression)) {
            return MathExpressionEvaluator.extractPdeDefaultParams(expression)[param] ?: 1.0
        }
        return if (param == "c") 0.0 else 1.0
    }

    private fun parseUsedParams(
        expression: String,
        paramsInput: Map<String, String>
    ): Map<String, Double>? {
        val usedNames = MathExpressionEvaluator.extractParameters(expression)
        if (usedNames.isEmpty()) return emptyMap()
        val parsed = mutableMapOf<String, Double>()
        for (param in usedNames) {
            val raw = paramsInput[param] ?: defaultParamValueFor(expression, param).toString()
            val value = parseParameterNumber(raw) ?: return null
            parsed[param] = value
        }
        return parsed
    }

    private fun filterParamsForExpression(
        expression: String,
        source: Map<String, Double>
    ): Map<String, Double> {
        val usedNames = MathExpressionEvaluator.extractParameters(expression)
        if (usedNames.isEmpty()) return emptyMap()
        return usedNames.associateWith { key ->
            source[key] ?: defaultParamValueFor(expression, key)
        }
    }

    private fun computeNextPreviousEquation(
        current: EquationModel,
        nextExpression: String,
        nextParams: Map<String, Double>,
        existingPrevious: EquationModel?,
        isBaselineLocked: Boolean
    ): EquationModel? {
        if (current.expression != nextExpression) return null
        if (isBaselineLocked && existingPrevious != null) return existingPrevious
        return if (current.getEffectiveParams() != nextParams) current else existingPrevious
    }

    private fun applyLiveParameterChange() {
        val state = _uiState.value
        val activePde = state.activePdeSolution
        if (activePde != null) {
            val parsedPde = mutableMapOf<String, Double>()
            state.paramsInput.forEach { (k, v) ->
                parseParameterNumber(v)?.let { parsedPde[k] = it }
            }
            solveAndApplyPde(
                latex = activePde.latex,
                params = parsedPde,
                initialCondition = activePde.initialCondition,
                boundaryCondition = activePde.boundaryCondition,
                autoPlaceOnTap = false,
                debounceMs = 200L,
                onSuccess = {
                    val latest = _uiState.value
                    latest.activeCloudEquationId?.let { cloudId ->
                        syncActiveCloudEquation(
                            equationId = cloudId,
                            expression = activePde.latex,
                            params = latest.activePdeSolution?.params ?: parsedPde,
                            debounceMs = 350L
                        )
                    }
                }
            )
            return
        }
        val expr = state.expressionInput.trim()
        val parsedParams = parseUsedParams(expr, state.paramsInput) ?: return
        if (MathExpressionEvaluator.validate(expr, parsedParams) != null) return

        localRepo.saveActiveEquation(expr, parsedParams)

        _uiState.update {
            val nextTitle = if (it.activeCloudEquationId != null && it.equation.title.isNotBlank()) {
                it.equation.title
            } else {
                "z = f(x, y) = $expr"
            }
            val baselineCandidate = editSessionBaseline?.takeIf { b -> b.expression == expr } ?: it.equation
            it.copy(
                previousEquation = computeNextPreviousEquation(
                    current = baselineCandidate,
                    nextExpression = expr,
                    nextParams = parsedParams,
                    existingPrevious = it.previousEquation,
                    isBaselineLocked = it.isComparisonBaselineLocked
                ),
                equation = it.equation.copy(
                    title = nextTitle,
                    expression = expr,
                    a = parsedParams["a"] ?: 1.0,
                    b = parsedParams["b"] ?: 1.0,
                    c = parsedParams["c"] ?: 0.0,
                    params = parsedParams
                ),
                expressionError = null
            )
        }
        recomputePoisAsync(expr, parsedParams, state.xDomain, state.yDomain)
        state.activeCloudEquationId?.let { cloudId ->
            syncActiveCloudEquation(
                equationId = cloudId,
                expression = expr,
                params = parsedParams,
                debounceMs = 350L
            )
        }
    }
}
