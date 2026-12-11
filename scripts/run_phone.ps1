$ErrorActionPreference = "Stop"

$projectRoot = Split-Path -Parent $PSScriptRoot
$adb = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
$jbr = "C:\Program Files\Android\Android Studio\jbr"

if (Test-Path (Join-Path $jbr "bin\java.exe")) {
    $env:JAVA_HOME = $jbr
    $env:PATH = "$jbr\bin;$env:PATH"
}

Push-Location $projectRoot
try {
    & .\gradlew.bat installDebug
    if ($LASTEXITCODE -ne 0) {
        exit $LASTEXITCODE
    }
} finally {
    Pop-Location
}

& $adb reverse tcp:8000 tcp:8000
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

& $adb shell am start -n com.example.projeto_grupo/.MainActivity
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

Write-Host "App installed, port 8000 forwarded, and MainActivity launched."
