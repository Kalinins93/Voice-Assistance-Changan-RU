param(
  [string]$Serial = "",
  [string]$Adb    = "",
  [string]$ModelDir = "",
  [switch]$Apply,
  [switch]$SkipModel,
  [switch]$SkipTest
)

# После установки: разрешения, модель распознавания, проверка обработчика кнопки.
# БЕЗ -Apply — только отчёт и план.

# Continue: native adb.exe writes progress to stderr, which PS5 turns into
# terminating errors under 'Stop'. We check $LASTEXITCODE / outcomes ourselves.
$ErrorActionPreference = "Continue"
trap { Write-Host ""; Write-Host $_.Exception.Message -ForegroundColor Red; exit 1 }
$root = Split-Path -Parent $PSScriptRoot
$sdk  = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
        elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME }
        else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
if (-not $Adb) { $Adb = Join-Path $sdk "platform-tools\adb.exe" }
if (-not $ModelDir) { $ModelDir = Join-Path $root "model\vosk-model-small-ru-0.22" }
$pkg = "com.changan.voiceassistant"
$modelOnDevice = "/sdcard/vosk-model-small-ru-0.22"

function Say([string]$s)  { Write-Host $s }
function Ok([string]$s)   { Write-Host "  [ok]   $s" -ForegroundColor Green }
function Warn([string]$s) { Write-Host "  [warn] $s" -ForegroundColor Yellow }
function Fail([string]$m) { throw "ОСТАНОВ: $m" }
function Step([string]$s) { Write-Host ""; Write-Host "== $s" -ForegroundColor Cyan }
function Sh([string]$c) { return @(& $Adb -s $Serial shell $c 2>&1 | ForEach-Object { "$_" }) }
function ShText([string]$c) { return ((Sh $c) -join "`n").Trim() }

Step "0. Устройство"
& $Adb start-server 2>&1 | Out-Null
if (-not $Serial) {
  foreach ($l in (& $Adb devices 2>&1)) {
    $p = ("$l" -split "\s+")
    if ($p.Count -ge 2 -and $p[1] -eq "device" -and $p[0] -notmatch "^emulator-") { $Serial = $p[0]; break }
  }
}
if (-not $Serial) { Say "ГУ не найдено. Ничего не изменено."; exit 1 }
if ($Serial -match ":") { & $Adb connect $Serial 2>&1 | Out-Null }
Ok "$Serial"

Step "1. Пакет"
$path = ShText "pm path $pkg"
if (-not $path) { Fail "пакет $pkg не установлен — сначала install_system.ps1 -Apply" }
Ok $path
(Sh "dumpsys package $pkg | grep -E 'versionName|userId='") | ForEach-Object { Say "   $_" }

Step "2. Разрешения"
$grant = @(
  "android.permission.RECORD_AUDIO",
  "android.permission.READ_EXTERNAL_STORAGE",
  "android.permission.WRITE_EXTERNAL_STORAGE"
)
foreach ($p in $grant) {
  $state = ShText "dumpsys package $pkg | grep '$($p.Split('.')[-1]): granted'"
  if ($state -match "granted=true") { Ok "$($p.Split('.')[-1]) уже выдан" }
  elseif ($Apply) {
    $r = Sh "pm grant $pkg $p"
    if ($r) { Warn "grant $p : $($r -join ' ')" } else { Ok "grant $($p.Split('.')[-1])" }
  } else { Say "   [план] pm grant $pkg $p" }
}

$op = ShText "appops get $pkg SYSTEM_ALERT_WINDOW"
if ($op -match "allow") { Ok "SYSTEM_ALERT_WINDOW: allow" }
elseif ($Apply) {
  Sh "appops set $pkg SYSTEM_ALERT_WINDOW allow" | Out-Null
  $op = ShText "appops get $pkg SYSTEM_ALERT_WINDOW"
  if ($op -match "allow") { Ok "SYSTEM_ALERT_WINDOW: allow" } else { Warn "appops: $op" }
} else { Say "   [план] appops set $pkg SYSTEM_ALERT_WINDOW allow" }

$ttsSvc = ShText "cmd package query-services -a android.intent.action.TTS_SERVICE"
if ($ttsSvc -match "No services found" -or -not $ttsSvc) {
  Warn "TTS-движка на ГУ нет — озвучки не будет, только текст в окошке (это ожидаемо)"
} else {
  Ok "TTS-сервис найден"
}

Step "3. Модель распознавания"
$hasModel = ShText "ls -d $modelOnDevice 2>/dev/null"
if ($hasModel) {
  $cnt = ShText "find $modelOnDevice -type f | wc -l"
  $sz = ShText "du -sh $modelOnDevice | cut -f1"
  Ok "модель уже на месте ($cnt файлов, $sz)"
} elseif ($SkipModel) {
  Warn "модели нет, заливка пропущена (-SkipModel)"
} elseif (-not (Test-Path $ModelDir)) {
  Fail "нет локальной папки модели: $ModelDir"
} else {
  if ($Apply) {
    Say "   заливаю $ModelDir -> /sdcard/ (91 МБ, может занять пару минут)"
    & $Adb -s $Serial push $ModelDir /sdcard/ 2>&1 | ForEach-Object { Say "   $_" }
    if ($LASTEXITCODE -ne 0) { Fail "adb push модели завершился с ошибкой" }
    if (-not (ShText "ls -d $modelOnDevice 2>/dev/null")) { Fail "после push папка $modelOnDevice не появилась" }
    Ok "модель залита"
  } else {
    Say "   [план] adb push $ModelDir /sdcard/"
  }
}

Step "4. Обработчики кнопки руля (VOICE_SEARCH_HANDS_FREE)"
$q = (Sh "cmd package query-activities --brief -a android.speech.action.VOICE_SEARCH_HANDS_FREE -c android.intent.category.DEFAULT")
$q | ForEach-Object { Say "   $_" }
$count = @($q | Where-Object { $_ -match "/" }).Count
if ($count -ge 2) {
  Ok "обработчиков: $count — на первом нажатии появится диалог выбора"
} elseif ($count -eq 1) {
  if (($q -join " ") -match [regex]::Escape($pkg)) { Ok "обработчик один — мы" }
  else { Warn "обработчик один — Google; после установки нас не видно" }
} else {
  Warn "обработчиков не найдено"
}

Step "5. Тестовый запуск"
if ($SkipTest) {
  Say "   пропущено (-SkipTest)"
} elseif ($Apply) {
  Sh "logcat -c" | Out-Null
  Sh "am start -n $pkg/.VoiceEntryActivity -a android.speech.action.VOICE_SEARCH_HANDS_FREE" | ForEach-Object { Say "   $_" }
  Say "   ждём 8 с (загрузка модели ~4-6 с)..."
  Start-Sleep -Seconds 8
  $log = Sh "logcat -d -v time | grep -i changanvoice | tail -25"
  if ($log) { $log | ForEach-Object { Say "   $_" } } else { Warn "в logcat ничего по тегу ChanganVoice" }
  $win = Sh "dumpsys window windows | grep changan"
  if ($win) { Ok "окно присутствует: $($win[0].Trim())" } else { Warn "окна не видно" }
  $resumed = ShText "dumpsys activity activities | grep topResumedActivity"
  Say "   $resumed"
} else {
  Say "   [план] am start -n $pkg/.VoiceEntryActivity -a android.speech.action.VOICE_SEARCH_HANDS_FREE"
}

Step "6. Что дальше"
Say @"
   1) Нажать и отпустить кнопку голоса на руле.
   2) Если появится диалог выбора — выбрать «Changan»/наше приложение и «Всегда».
   3) Произнести: «открой настройки», «кондиционер 22», «закрой окна».
   4) После ответа или ошибки окошко должно исчезнуть сразу.
   5) Запись цепочки: hu_diag.ps1 -WatchSeconds 30

   Откат: uninstall_system.ps1 -Apply
"@
