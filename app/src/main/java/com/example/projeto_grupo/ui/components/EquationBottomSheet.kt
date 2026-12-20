package com.example.projeto_grupo.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.projeto_grupo.data.model.PointOfInterest
import com.example.projeto_grupo.data.model.PointType
import com.example.projeto_grupo.ui.components.CalculatorInputField
import com.example.projeto_grupo.ui.components.ScientificCalculatorKeyboard
import com.example.projeto_grupo.ui.components.backspaceAtSelection
import com.example.projeto_grupo.ui.components.generateQrCodeBitmap
import com.example.projeto_grupo.ui.components.insertTokenAtSelection
import com.example.projeto_grupo.ui.components.moveSelectionCursor

private const val SHEET_EXPR_FIELD_KEY = "__EXPR__"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EquationBottomSheet(
    viewModel: EquationViewModel
) {
    val uiState by viewModel.uiState.collectAsState()

    if (!uiState.isBottomSheetVisible) return

    ModalBottomSheet(
        onDismissRequest = { viewModel.setBottomSheetVisible(false) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.68f),
        tonalElevation = 0.dp,
        scrimColor = Color.Transparent
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            TabRow(
                selectedTabIndex = uiState.selectedTab,
                containerColor = Color.Transparent
            ) {
                Tab(
                    selected = uiState.selectedTab == 0,
                    onClick = { viewModel.setSelectedTab(0) },
                    text = { Text("Aba 1: Detalhes & POIs") }
                )
                Tab(
                    selected = uiState.selectedTab == 1,
                    onClick = { viewModel.setSelectedTab(1) },
                    text = { Text("Aba 2: Editar") }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            when (uiState.selectedTab) {
                0 -> DetailsAndPoisTab(uiState = uiState)
                1 -> EditEquationTab(
                    uiState = uiState,
                    onSelectPreset = viewModel::applyPreset,
                    onExpressionChange = viewModel::updateExpressionInput,
                    onParamChange = viewModel::updateParamInput,
                    onApply = viewModel::updateEquationFromInputs,
                    onGenerateShareToken = viewModel::generateShareToken
                )
            }
        }
    }
}

@Composable
private fun DetailsAndPoisTab(
    uiState: EquationUiState
) {
    val pois = uiState.equation.pointsOfInterest
    val usedNames = remember(uiState.equation.expression) {
        MathExpressionEvaluator.extractParameters(uiState.equation.expression)
    }
    val effectiveParams = uiState.equation.getEffectiveParams()

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 560.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Equação Ativa",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                MathFormulaView(
                    expression = uiState.equation.expression,
                    prefix = if (uiState.activePdeSolution != null || MathExpressionEvaluator.isPdeExpression(uiState.equation.expression)) "EDP: " else "z = f(x, y) = ",
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (usedNames.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        usedNames.forEach { param ->
                            val displayVal = uiState.paramsInput[param]?.ifBlank { null }
                                ?: (effectiveParams[param]?.toString() ?: "1.0")
                            MathFormulaView(
                                expression = displayVal,
                                prefix = "$param = ",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        item {
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            Text(
                text = "Pontos de Interesse Detetados (X: [-${uiState.xDomain}, ${uiState.xDomain}], Y: [-${uiState.yDomain}, ${uiState.yDomain}])",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        if (pois.isEmpty()) {
            item {
                Text(
                    text = "Nenhum ponto detetado no domínio atual.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        } else {
            items(pois, key = { it.id }) { poi ->
                PoiItemCard(poi = poi)
            }
        }
    }
}

@Composable
private fun PoiItemCard(poi: PointOfInterest) {
    val badgeColor = when (poi.type) {
        PointType.MAXIMA -> Color(0xFFFFD600)
        PointType.MINIMA -> Color(0xFF00E676)
        PointType.ZERO -> Color(0xFFFF5252)
        PointType.INFLECTION -> Color.White
    }

    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(badgeColor)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = poi.label,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditEquationTab(
    uiState: EquationUiState,
    onSelectPreset: (EquationPreset) -> Unit,
    onExpressionChange: (String) -> Unit,
    onParamChange: (String, String) -> Unit,
    onApply: () -> Unit,
    onGenerateShareToken: suspend (equationId: String, allowedVars: List<String>, expiresInMinutes: Int) -> Result<com.example.projeto_grupo.data.model.ShareTokenResponse>
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var activeCalcField by remember { mutableStateOf<String?>(null) }

    var exprFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = uiState.expressionInput,
                selection = TextRange(uiState.expressionInput.length)
            )
        )
    }
    LaunchedEffect(uiState.expressionInput) {
        if (uiState.expressionInput != exprFieldValue.text) {
            exprFieldValue = TextFieldValue(
                text = uiState.expressionInput,
                selection = TextRange(uiState.expressionInput.length)
            )
        }
    }

    val detectedParams = remember(uiState.expressionInput) {
        MathExpressionEvaluator.extractParameters(uiState.expressionInput)
    }

    var paramFieldValues by remember {
        mutableStateOf(
            uiState.paramsInput.mapValues { (_, v) -> TextFieldValue(v, TextRange(v.length)) }
        )
    }
    LaunchedEffect(uiState.paramsInput, detectedParams, uiState.expressionInput) {
        val pdeDefaults = if (MathExpressionEvaluator.isPdeExpression(uiState.expressionInput)) {
            MathExpressionEvaluator.extractPdeDefaultParams(uiState.expressionInput)
        } else {
            emptyMap()
        }
        val synced = mutableMapOf<String, TextFieldValue>()
        detectedParams.forEach { param ->
            val str = uiState.paramsInput[param]
                ?: (pdeDefaults[param]?.toString() ?: if (param == "c") "0.0" else "1.0")
            val existing = paramFieldValues[param]
            synced[param] = if (existing != null && existing.text == str) {
                existing
            } else {
                TextFieldValue(str, TextRange(str.length))
            }
        }
        paramFieldValues = synced
        if (activeCalcField != null && activeCalcField != SHEET_EXPR_FIELD_KEY && activeCalcField !in detectedParams) {
            activeCalcField = SHEET_EXPR_FIELD_KEY
        }
    }

    LaunchedEffect(activeCalcField) {
        if (activeCalcField != null) {
            keyboardController?.hide()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Predefinições Rápidas",
            style = MaterialTheme.typography.labelMedium
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            uiState.presets.forEach { preset ->
                FilterChip(
                    selected = uiState.equation.expression == preset.expression,
                    onClick = { onSelectPreset(preset) },
                    label = { Text(preset.name) }
                )
            }
        }

        CalculatorInputField(
            value = exprFieldValue,
            onValueChange = { updated ->
                exprFieldValue = updated
                if (updated.text != uiState.expressionInput) {
                    onExpressionChange(updated.text)
                }
            },
            onActivateCalculator = { activeCalcField = SHEET_EXPR_FIELD_KEY },
            label = { Text("Expressão z = f(x, y)") },
            trailingIcon = {
                IconButton(onClick = { activeCalcField = SHEET_EXPR_FIELD_KEY }) {
                    Icon(
                        imageVector = Icons.Default.Calculate,
                        contentDescription = "Abrir teclado científico"
                    )
                }
            },
            isError = uiState.expressionError != null,
            supportingText = uiState.expressionError?.let { err -> { Text(err) } },
            modifier = Modifier.fillMaxWidth()
        )

        if (detectedParams.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                detectedParams.forEach { param ->
                    val currVal = paramFieldValues[param]
                        ?: TextFieldValue(uiState.paramsInput[param] ?: "1.0")
                    CalculatorInputField(
                        value = currVal,
                        onValueChange = { updated ->
                            paramFieldValues = paramFieldValues.toMutableMap().apply {
                                put(param, updated)
                            }
                            if (updated.text != uiState.paramsInput[param]) {
                                onParamChange(param, updated.text)
                            }
                        },
                        onActivateCalculator = { activeCalcField = param },
                        label = { Text(param) },
                        modifier = Modifier.width(96.dp)
                    )
                }
            }
        }

        activeCalcField?.let { targetField ->
            val isExpr = targetField == SHEET_EXPR_FIELD_KEY
            ScientificCalculatorKeyboard(
                targetLabel = if (isExpr) "Expressão z = f(x, y)" else "Parâmetro '$targetField'",
                isNumericOnly = !isExpr,
                onInsert = { token ->
                    if (isExpr) {
                        val updated = insertTokenAtSelection(exprFieldValue, token)
                        exprFieldValue = updated
                        onExpressionChange(updated.text)
                    } else {
                        val curr = paramFieldValues[targetField] ?: TextFieldValue("")
                        val updated = insertTokenAtSelection(curr, token)
                        paramFieldValues = paramFieldValues.toMutableMap().apply {
                            put(targetField, updated)
                        }
                        onParamChange(targetField, updated.text)
                    }
                },
                onBackspace = {
                    if (isExpr) {
                        val updated = backspaceAtSelection(exprFieldValue)
                        exprFieldValue = updated
                        onExpressionChange(updated.text)
                    } else {
                        val curr = paramFieldValues[targetField] ?: TextFieldValue("")
                        val updated = backspaceAtSelection(curr)
                        paramFieldValues = paramFieldValues.toMutableMap().apply {
                            put(targetField, updated)
                        }
                        onParamChange(targetField, updated.text)
                    }
                },
                onClear = {
                    if (isExpr) {
                        exprFieldValue = TextFieldValue("")
                        onExpressionChange("")
                    } else {
                        paramFieldValues = paramFieldValues.toMutableMap().apply {
                            put(targetField, TextFieldValue(""))
                        }
                        onParamChange(targetField, "")
                    }
                },
                onMoveCursor = { delta ->
                    if (isExpr) {
                        exprFieldValue = moveSelectionCursor(exprFieldValue, delta)
                    } else {
                        val curr = paramFieldValues[targetField] ?: TextFieldValue("")
                        paramFieldValues = paramFieldValues.toMutableMap().apply {
                            put(targetField, moveSelectionCursor(curr, delta))
                        }
                    }
                },
                onDismiss = { activeCalcField = null }
            )
        }

        Button(
            onClick = {
                activeCalcField = null
                onApply()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Aplicar no Modelo 3D")
        }

        uiState.activeCloudEquationId?.let { cloudId ->
            val usedNames = remember(uiState.equation.expression) {
                MathExpressionEvaluator.extractParameters(uiState.equation.expression)
            }
            val eqName = uiState.equation.title.takeIf { it.isNotBlank() }
            val basePath = "${uiState.baseUrlInput}/equations/$cloudId"

            var selectedRemoteVars by remember(cloudId, usedNames) {
                mutableStateOf(usedNames.toSet())
            }
            var expiresMinutes by remember(cloudId) { mutableIntStateOf(30) }
            var shareToken by remember(cloudId) { mutableStateOf<String?>(null) }
            var isGeneratingToken by remember(cloudId) { mutableStateOf(false) }
            var shareError by remember(cloudId) { mutableStateOf<String?>(null) }

            LaunchedEffect(cloudId, selectedRemoteVars, expiresMinutes, uiState.isLoggedIn, uiState.baseUrlInput) {
                if (!uiState.isLoggedIn) {
                    shareToken = null
                    isGeneratingToken = false
                    shareError = "Inicie sessão no separador Perfil para gerar um link temporário."
                    return@LaunchedEffect
                }
                if (usedNames.isNotEmpty() && selectedRemoteVars.isEmpty()) {
                    shareToken = null
                    isGeneratingToken = false
                    shareError = "Selecione pelo menos uma variável."
                    return@LaunchedEffect
                }
                isGeneratingToken = true
                shareError = null
                val chosenVars = usedNames.filter { it in selectedRemoteVars }
                val res = onGenerateShareToken(cloudId, chosenVars, expiresMinutes)
                res.fold(
                    onSuccess = { resp ->
                        shareToken = resp.token
                        isGeneratingToken = false
                    },
                    onFailure = { err ->
                        shareToken = null
                        shareError = err.message ?: "Erro ao gerar token temporário."
                        isGeneratingToken = false
                    }
                )
            }

            val controlUrl = remember(basePath, shareToken) {
                shareToken?.let { "$basePath/control?token=${Uri.encode(it)}" }
            }
            val qrBitmap = remember(controlUrl) {
                controlUrl?.let { generateQrCodeBitmap(it, 512) }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCode2,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Controlo Remoto (${eqName ?: cloudId})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (usedNames.isNotEmpty()) {
                        Text(
                            text = "Variáveis permitidas:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            usedNames.forEach { param ->
                                val isSelected = param in selectedRemoteVars
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        selectedRemoteVars = if (isSelected) {
                                            selectedRemoteVars - param
                                        } else {
                                            selectedRemoteVars + param
                                        }
                                    },
                                    label = { Text(param) }
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Validade:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        listOf(15, 30, 60).forEach { mins ->
                            FilterChip(
                                selected = expiresMinutes == mins,
                                onClick = { expiresMinutes = mins },
                                label = { Text("$mins min") }
                            )
                        }
                    }

                    if (isGeneratingToken) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        }
                    } else if (shareError != null) {
                        Text(
                            text = shareError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (controlUrl != null) {
                        if (qrBitmap != null) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color.White,
                                    tonalElevation = 0.dp
                                ) {
                                    Image(
                                        bitmap = qrBitmap.asImageBitmap(),
                                        contentDescription = "QR Code de controlo remoto",
                                        modifier = Modifier
                                            .size(180.dp)
                                            .padding(10.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = controlUrl,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            FilledTonalButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Controlo Remoto", controlUrl))
                                    Toast.makeText(context, "Link copiado!", Toast.LENGTH_SHORT).show()
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Copiar")
                            }
                        }

                        Text(
                            text = "Token temporário ($expiresMinutes min) — não expõe a tua API Key.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
