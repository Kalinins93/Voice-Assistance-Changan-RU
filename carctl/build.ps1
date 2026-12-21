param(
  [string]$Sdk      = "",
  [string]$JavaHome = ""
)

# Сборка classes.dex для root-демона changan_carctl (arm64/Android 9, API 28).
# Требует: Android SDK (build-tools 33.0.2, platform android-29) и JDK 17.
# Результат: build\classes.dex (классы com.changan.carctl.*).

$ErrorActionPreference = "Stop"

$root = $PSScriptRoot
$build = Join-Path $root "build"

if (-not $Sdk) {
  $Sdk = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
         elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME }
         else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
}
if (-not $JavaHome) {
  # см. scripts\build.ps1: d8 33.0.2 требует JDK 17 (JDK 21 добавляет MethodParameters)
  $jdk17 = "C:\Program Files\Java\jdk-17.0.1"
  $JavaHome = if (Test-Path (Join-Path $jdk17 "bin\javac.exe")) { $jdk17 }
              elseif ($env:JAVA_HOME) { $env:JAVA_HOME }
              else { $jdk17 }
}

$bt         = Join-Path $Sdk "build-tools\33.0.2"
$androidJar = Join-Path $Sdk "platforms\android-29\android.jar"
$javac      = Join-Path $JavaHome "bin\javac.exe"
$java       = Join-Path $JavaHome "bin\java.exe"

foreach ($p in @($bt, $androidJar, $javac, $java)) {
  if (-not (Test-Path $p)) { throw "не найдено: $p" }
}

if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$build\classes", "$build\dex" | Out-Null

$src = Get-ChildItem (Join-Path $root "src") -Recurse -Filter *.java | ForEach-Object { $_.FullName }

Write-Output "=== javac"
& $javac -source 8 -target 8 -encoding UTF-8 -classpath $androidJar -d "$build\classes" $src
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Output "=== d8"
$classes = Get-ChildItem "$build\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
$d8Args = @('-Xmx1536M', '-Xss1m', '-cp', "$bt\lib\d8.jar", 'com.android.tools.r8.D8',
            '--lib', $androidJar, '--min-api', '26', '--output', "$build\dex") + $classes
& $java @d8Args
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

$dex = Get-Item "$build\dex\classes.dex"
$md5 = (Get-FileHash $dex.FullName -Algorithm MD5).Hash.ToLower()
Write-Output "DEX: $($dex.FullName)"
Write-Output "size=$($dex.Length) md5=$md5"
