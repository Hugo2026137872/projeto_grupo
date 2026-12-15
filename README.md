# Projeto Grupo — Aplicação Android (Equações 3D em RA)

Aplicação Android em **Kotlin + Jetpack Compose** para visualizar, editar, digitalizar e partilhar superfícies matemáticas 3D ($z = f(x, y)$) em **Realidade Aumentada (ARCore / SceneView)** com deteção de pontos de interesse, comparação visual de alterações, animação de parâmetros e controlo remoto por QR Code.

---

## Funcionalidades Principais

- **Visualizador 3D em Realidade Aumentada (`RA Equação`):**
  - Deteção de planos horizontais com ARCore e reposicionamento automático offline por orientação e altura relativa.
  - Malha 3D suave de dupla face renderizada diretamente em Filament com faixas de cor por altura e eixos graduados ($X$, $Y$, $Z$).
  - Gestos táteis para rodar (trackball 3D) e escalar (pinch-to-zoom) o modelo.
  - Rótulo flutuante com a fórmula formatada (`MathFormulaView`) e valores atuais dos parâmetros.
- **Pontos de Interesse (POIs) e Domínio:**
  - Cálculo assíncrono de **Máximos**, **Mínimos** e **Zeros** em 1D e 2D, com pinos 3D sobre a superfície e rótulos projetados no ecrã.
  - Checkboxes sempre visíveis no HUD (`Máximos`, `Mínimos`, `Zeros`) e painel expansível **Domínio** para ajustar os intervalos de $X$ e $Y$ (`±0.5` a `±10.0`).
- **Comparação de Variáveis (`Comparar` + `Fixar`):**
  - Compara o modelo atual com o anterior (ou com uma referência fixa pelo botão **Fixar**).
  - Zonas idênticas são apresentadas a **cinzento claro** (`#F5F7FA`), enquanto as regiões divergentes surgem a **verde** (`#69F0AE`) no modelo atual e a **vermelho** (`#FF8A80`) no modelo anterior.
- **Animação de Parâmetros (`Animar`):**
  - Permite escolher qualquer variável da fórmula e animá-la automaticamente entre **Início**, **Fim** e velocidade em **Passo/s**, com botão **Play / Pausa**.
- **Edição e Controlo Remoto (`Aba 2: Editar`):**
  - Predefinições rápidas, teclado científico personalizado e edição em tempo real.
  - **QR Code e Link Temporário:** Seleção das variáveis permitidas e prazo de validade (`15 min`, `30 min`, `60 min`) para gerar um token temporário restrito no servidor (sem expor a `api_key` pessoal) pronto a ler por QR Code ou copiar.
- **Digitalização Manuscrita em Nuvem (`Digitalizar`):**
  - Captura por câmara ou galeria, recorte interativo da equação e envio para o serviço **OCR em GPU na nuvem** (`POST /ocr/recognize`) com **router dinâmico em 2 níveis** (4 workers paralelos `Keras DenseNet121 + Transformer` + *fallback* automático para `Qwen2.5-VL-3B + LoRA` em notação universitária), convertendo LaTeX para expressão plotável em RA.
- **Biblioteca e Perfil (`Biblioteca` e `Perfil`):**
  - Gestão de equações guardadas localmente no dispositivo e sincronizadas na nuvem, com pré-visualização 3D em miniatura (`EquationGraphPreview`).
  - Configuração do URL do servidor FastAPI, início de sessão/registo e gestão da `API Key` pessoal.

---

## Tecnologias Utilizadas

- **Linguagem & UI:** Kotlin, Jetpack Compose, Material 3
- **Realidade Aumentada & 3D:** ARCore (`com.google.ar:core`), SceneView (`io.github.sceneview:arsceneview`), Filament
- **Rede & Serialização:** Ktor Client (CIO), `kotlinx.serialization`
- **Machine Learning (OCR):** API Cloud GPU (`Keras DenseNet121 + Transformer` + *fallback* `Qwen2.5-VL-3B + LoRA`)
- **QR Code:** ZXing Core (`com.google.zxing:core`)

---

## Requisitos

- **Android Studio** (com JDK/JBR 11+ — configurado para `compileSdk = 37`, `minSdk = 24`, `targetSdk = 37`)
- Dispositivo físico Android compatível com **ARCore** (ou emulador Android com suporte ARCore)
- Servidor FastAPI do projeto em execução (ver `server/README.md`)

---

## Como Compilar e Executar

### 1. Pelo Android Studio
1. Abra a pasta `C:\Users\hugoa\StudioProjects\projeto_grupo` no Android Studio.
2. Ligue o telemóvel por USB com a **Depuração USB** ativada.
3. Clique em **Run (`Shift+F10`)**.

### 2. Pela linha de comandos / VS Code
```powershell
cd C:\Users\hugoa\StudioProjects\projeto_grupo

# (Opcional) Redirecionar a porta 8000 do PC para o telemóvel via USB
# para poder usar http://localhost:8000 na app
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" reverse tcp:8000 tcp:8000

# Compilar e instalar a versão debug
.\gradlew.bat installDebug

# Iniciar a aplicação no dispositivo
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" shell am start -n com.example.projeto_grupo/.MainActivity
```

> Por padrão, a app liga-se a `https://projetogrupo.duckdns.org` (HTTPS público via Caddy/DuckDNS). Para desenvolvimento local, pode alterar o URL no separador **Perfil** (ex.: `http://10.0.2.2:8000` no Emulador Android ou `http://localhost:8000` com `adb reverse`).

---

## Estrutura do Projeto

```text
app/src/main/java/com/example/projeto_grupo/
├── MainActivity.kt                      # Navegação principal e permissões de câmara
├── data/
│   ├── api/EquationApiService.kt        # Cliente HTTP Ktor para a API FastAPI
│   ├── local/AuthTokenManager.kt        # Sessão JWT, API Key e URL do servidor
│   ├── model/                           # Modelos de equações e DTOs de autenticação
│   └── repository/                      # Repositório local de equações
├── ml/OcrResult.kt                      # Modelo de resultado OCR (LaTeX + conversão)
└── ui/
    ├── EquationViewModel.kt             # Estado global, polling nuvem e animações
    ├── MathExpressionEvaluator.kt       # Parser, avaliador e deteção de POIs
    ├── LatexToExpressionConverter.kt    # Conversão LaTeX -> expressão matemática
    ├── ar/ARSceneScreen.kt              # Cena ARCore/Filament, comparação e HUD
    ├── auth/AuthScreen.kt               # Perfil, configuração do servidor e API Key
    ├── components/
    │   ├── EquationBottomSheet.kt       # Abas de Detalhes/POIs e Edição/QR Code
    │   ├── QrCodeGenerator.kt           # Geração local de QR Codes (ZXing)
    │   ├── ScientificCalculatorKeyboard.kt
    │   └── PlacementEquationDialog.kt
    ├── home/HomeScreen.kt               # Biblioteca local e na nuvem
    └── scan/ScanEquationScreen.kt       # Ecrã de captura e OCR manuscrito
```
