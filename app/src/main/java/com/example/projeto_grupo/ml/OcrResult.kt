package com.example.projeto_grupo.ml

import com.example.projeto_grupo.ui.LatexConversionResult

data class OcrResult(
    val rawLatex: String,
    val conversion: LatexConversionResult
)
