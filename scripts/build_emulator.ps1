param(
  [string]$BuildDir = "build_emu",
  [string]$OutName  = "VoiceAssistant-emu-ui.apk",
  [string]$Abi      = "x86_64",
  [string]$Sdk      = "",
  [string]$JavaHome = "",
  [string]$Key      = "",
  [string]$Cert     = ""
)

# Сборка эмуляторного варианта (для проверки UI на AVD x86_64, не для ГУ).
# Отличия от обычной сборки: манифест app\AndroidManifest.emulator.xml
# (foregroundServiceType=microphone, aapt из platforms\android-33).
# Требует: Python (py) для упаковки dex+libs, build-tools 33.0.2, android-29 + android-33.

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$app  = Join-Path $root "app"
$libs = Join-Path $app  "libs"
$build = Join-Path $root $BuildDir

if (-not $Sdk) {
  $Sdk = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
         elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME }
         else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
}
if (-not $JavaHome) {
  # см. build.ps1: d8 33.0.2 требует JDK 17 (JDK 21 добавляет MethodParameters)
  $jdk17 = "C:\Program Files\Java\jdk-17.0.1"
  $JavaHome = if (Test-Path (Join-Path $jdk17 "bin\javac.exe")) { $jdk17 }
              elseif ($env:JAVA_HOME) { $env:JAVA_HOME }
              else { $jdk17 }
}
if (-not $Key)  { $Key  = Join-Path $root "keys\platform.pk8" }
if (-not $Cert) { $Cert = Join-Path $root "keys\platform.x509.pem" }

$bt         = Join-Path $Sdk "build-tools\33.0.2"
$androidJar = Join-Path $Sdk "platforms\android-29\android.jar"
$aaptJar    = Join-Path $Sdk "platforms\android-33\android.jar"
$javac      = Join-Path $JavaHome "bin\javac.exe"
$java       = Join-Path $JavaHome "bin\java.exe"

foreach ($p in @($bt, $androidJar, $aaptJar, $javac, $java, $Key, $Cert)) {
  if (-not (Test-Path $p)) { throw "не найдено: $p" }
}

New-Item -ItemType Directory -Force -Path $build, "$build\jni\$Abi" | Out-Null

# aapt требует, чтобы файл назывался ровно AndroidManifest.xml
Copy-Item "$app\AndroidManifest.emulator.xml" "$build\AndroidManifest.xml" -Force

Remove-Item "$build\classes", "$build\dex" -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$build\classes", "$build\dex" | Out-Null

Add-Type -AssemblyName System.IO.Compression.FileSystem
function Extract-Entry($zipPath, $entryName, $dest) {
  if (-not (Test-Path $zipPath)) { throw "нет файла $zipPath (см. app\libs\README.md)" }
  $z = [System.IO.Compression.ZipFile]::OpenRead($zipPath)
  try {
    $e = $z.GetEntry($entryName)
    if ($null -eq $e) { throw "в $zipPath нет $entryName" }
    $s = $e.Open()
    $fs = [System.IO.File]::Open($dest, [System.IO.FileMode]::Create)
    try { $s.CopyTo($fs) } finally { $fs.Close(); $s.Close() }
  } finally { $z.Dispose() }
}

Extract-Entry "$libs\vosk-android-0.3.47.aar" "jni/$Abi/libvosk.so"       "$build\jni\$Abi\libvosk.so"
Extract-Entry "$libs\jna-5.13.0.aar"         "jni/$Abi/libjnidispatch.so" "$build\jni\$Abi\libjnidispatch.so"
Extract-Entry "$libs\vosk-android-0.3.47.aar" "classes.jar" "$build\vosk-classes.jar"
Extract-Entry "$libs\jna-5.13.0.aar"          "classes.jar" "$build\jna-classes.jar"

Write-Output "=== aapt package"
& "$bt\aapt.exe" package -f -M "$build\AndroidManifest.xml" -S "$app\res" -I $aaptJar -F "$build\app-unsigned.apk"
if ($LASTEXITCODE -ne 0) { throw "aapt package failed" }

Write-Output "=== javac"
$cp = @($androidJar, "$build\vosk-classes.jar", "$build\jna-classes.jar") -join ';'
$sources = Get-ChildItem "$app\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& $javac -source 8 -target 8 -encoding UTF-8 -classpath $cp -d "$build\classes" $sources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Output "=== d8"
$classes = Get-ChildItem "$build\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
$d8Args = @('-Xmx1536M', '-Xss1m', '-cp', "$bt\lib\d8.jar", 'com.android.tools.r8.D8',
            '--lib', $androidJar, '--min-api', '26', '--output', "$build\dex",
            "$build\vosk-classes.jar", "$build\jna-classes.jar")
$d8Args += $classes
& $java @d8Args
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Output "=== pack dex + $Abi libs"
$payload = "$build\app-withpayload-$Abi.apk"
Copy-Item "$build\app-unsigned.apk" $payload -Force
@'
import zipfile, sys
apk, dex, vosk, jna, abi = sys.argv[1:6]
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_STORED) as z:
    z.write(dex, 'classes.dex')
    z.write(vosk, 'lib/%s/libvosk.so' % abi)
    z.write(jna, 'lib/%s/libjnidispatch.so' % abi)
print('ZIP_OK')
'@ | Set-Content -Path "$env:TEMP\_pack_emu.py" -Encoding UTF8
& py "$env:TEMP\_pack_emu.py" $payload "$build\dex\classes.dex" "$build\jni\$Abi\libvosk.so" "$build\jni\$Abi\libjnidispatch.so" $Abi
if ($LASTEXITCODE -ne 0) { throw "pack failed" }

Write-Output "=== zipalign + sign"
& "$bt\zipalign.exe" -p -f 4 $payload "$build\app-aligned-$Abi.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }
& "$bt\apksigner.bat" sign --key $Key --cert $Cert `
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled false `
    --out "$build\$OutName" "$build\app-aligned-$Abi.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

Get-Item "$build\$OutName" | Select-Object FullName, Length
