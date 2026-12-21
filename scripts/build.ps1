param(
  [string]$Manifest = "",
  [string]$OutName  = "VoiceAssistant-user.apk",
  [string]$BuildDir = "build",
  [string]$Sdk      = "",
  [string]$JavaHome = "",
  [string]$Key      = "",
  [string]$Cert     = ""
)

# Сборка APK голосового помощника (arm64-v8a, Android 9 / API 28).
# Требования:
#   - Android SDK: build-tools 33.0.2, platform android-29
#   - JDK 17
#   - app\libs\vosk-android-0.3.47.aar и app\libs\jna-5.13.0.aar (см. app\libs\README.md)
#   - ключ и сертификат платформы (platform.pk8 / platform.x509.pem) — для установки в /system/app
#     (на S202 проверка подписи вендорского PMS ослаблена; подойдёт любой ключ, но
#      штатный AOSP platform key — самый совместимый вариант)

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
  # d8 из build-tools 33.0.2 не переваривает MethodParameters, которые JDK 21
  # добавляет в синтетические конструкторы (NPE в D8). Поэтому по умолчанию
  # берём JDK 17 и только при его отсутствии — JAVA_HOME.
  $jdk17 = "C:\Program Files\Java\jdk-17.0.1"
  $JavaHome = if (Test-Path (Join-Path $jdk17 "bin\javac.exe")) { $jdk17 }
              elseif ($env:JAVA_HOME) { $env:JAVA_HOME }
              else { $jdk17 }
}
if (-not $Key)  { $Key  = Join-Path $root "keys\platform.pk8" }
if (-not $Cert) { $Cert = Join-Path $root "keys\platform.x509.pem" }
if (-not $Manifest) { $Manifest = Join-Path $app "AndroidManifest.xml" }
if (-not (Test-Path $Manifest)) { $Manifest = Join-Path $app "AndroidManifest.user.xml" }

$bt = Join-Path $Sdk "build-tools\33.0.2"
$androidJar = Join-Path $Sdk "platforms\android-29\android.jar"
$javac = Join-Path $JavaHome "bin\javac.exe"
$java  = Join-Path $JavaHome "bin\java.exe"

foreach ($p in @($bt, $androidJar, $javac, $java, $Key, $Cert)) {
  if (-not (Test-Path $p)) { throw "не найдено: $p" }
}

if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$build\classes", "$build\dex", "$build\jni\arm64-v8a" | Out-Null

# --- распаковка нативных библиотек и classes.jar из AAR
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

$voskAar = Join-Path $libs "vosk-android-0.3.47.aar"
$jnaAar  = Join-Path $libs "jna-5.13.0.aar"
$jniDir  = "$build\jni\arm64-v8a"
Extract-Entry $voskAar "jni/arm64-v8a/libvosk.so" "$jniDir\libvosk.so"
Extract-Entry $jnaAar  "jni/arm64-v8a/libjnidispatch.so" "$jniDir\libjnidispatch.so"
Extract-Entry $voskAar "classes.jar" "$build\vosk-classes.jar"
Extract-Entry $jnaAar  "classes.jar" "$build\jna-classes.jar"

$cp = @($androidJar, "$build\vosk-classes.jar", "$build\jna-classes.jar") -join ';'

Write-Output "=== aapt package"
& "$bt\aapt.exe" package -f -M "$Manifest" -S "$app\res" -I $androidJar -F "$build\app-unsigned.apk"
if ($LASTEXITCODE -ne 0) { throw "aapt package failed" }

Write-Output "=== javac"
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

Write-Output "=== сборка APK: dex в корень, .so в lib/arm64-v8a/"
Copy-Item "$build\app-unsigned.apk" "$build\app-base.apk" -Force
$stage = "$build\stage"
New-Item -ItemType Directory -Force -Path "$stage\lib\arm64-v8a" | Out-Null
# classes.dex обязан лежать в КОРНЕ APK, иначе ART его не найдёт.
Copy-Item "$build\dex\classes.dex" "$stage\classes.dex" -Force
# Нативные библиотеки — строго в lib/<abi>/, иначе PackageManager не извлечёт.
Copy-Item "$build\jni\arm64-v8a\libvosk.so"        "$stage\lib\arm64-v8a\libvosk.so" -Force
Copy-Item "$build\jni\arm64-v8a\libjnidispatch.so" "$stage\lib\arm64-v8a\libjnidispatch.so" -Force
Push-Location $stage
& "$bt\aapt.exe" add "$build\app-base.apk" "classes.dex" "lib/arm64-v8a/libvosk.so" "lib/arm64-v8a/libjnidispatch.so" | Out-Null
$addExit = $LASTEXITCODE
Pop-Location
if ($addExit -ne 0) { throw "aapt add (dex+libs) failed" }

Write-Output "=== zipalign + sign"
& "$bt\zipalign.exe" -p -f 4 "$build\app-base.apk" "$build\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }
& "$bt\apksigner.bat" sign --key $Key --cert $Cert `
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled false `
    --out "$build\$OutName" "$build\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

Write-Output "=== verify"
& "$bt\apksigner.bat" verify --print-certs "$build\$OutName" | Select-Object -First 8
$apk = Get-Item "$build\$OutName"
$md5 = (Get-FileHash $apk.FullName -Algorithm MD5).Hash.ToLower()
Write-Output "APK: $($apk.FullName)"
Write-Output "size=$($apk.Length) md5=$md5"
