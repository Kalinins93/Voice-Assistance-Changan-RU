param(
  [string]$Adb    = "",
  [string]$Serial = "",
  [string]$OutDir = "",
  [string]$Bt     = "",
  [int]$WatchSeconds = 0
)

# READ-ONLY diagnostics for the Changan S202 head unit.
# Installs nothing, deletes nothing, changes no package, no appops, no remount.
# Only: getprop, dumpsys, pm list/path (read), cmd package resolve-activity (query),
#       logcat, df, mount, ls. Everything is a query.
#
# -WatchSeconds N : clears logcat, waits N seconds while you press the
#                   steering wheel voice button, then prints what happened.

$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
$sdk = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
       elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME }
       else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not $Adb)    { $Adb    = Join-Path $sdk 'platform-tools\adb.exe' }
if (-not $Bt)     { $Bt     = Join-Path $sdk 'build-tools\33.0.2' }
if (-not $OutDir) { $OutDir = Join-Path $root 'logs' }
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
$log   = Join-Path $OutDir "hu_diag_$stamp.txt"
$script:lines = New-Object System.Collections.Generic.List[string]

function Say([string]$s) {
  $script:lines.Add($s) | Out-Null
  Write-Host $s
}
function Head([string]$s) {
  Say ""
  Say ("=" * 72)
  Say $s
  Say ("=" * 72)
}
function Sh([string]$cmd) {
  $out = & $Adb -s $Serial shell $cmd 2>&1
  $out | ForEach-Object { "$_" }
}
function Show([string]$title, [string]$cmd) {
  Say "-- $title"
  $out = Sh $cmd
  if ($null -eq $out -or @($out).Count -eq 0) { Say "   (пусто)" }
  else { $out | ForEach-Object { Say "   $_" } }
}
function Pick([string]$title, [string]$cmd, [string]$pattern, [int]$max = 15) {
  Say "-- $title"
  $out = Sh $cmd | Where-Object { $_ -match $pattern } | Select-Object -First $max
  if (-not $out) { Say "   (совпадений нет)" }
  else { $out | ForEach-Object { Say "   $_" } }
}

Head "Голосовой помощник Changan: диагностика ГУ (ТОЛЬКО ЧТЕНИЕ)"
Say ("Время: " + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'))
Say "Ничего не устанавливается и не удаляется. Все запросы к пакетам - чтение."

# ---------- 0. устройство ----------
Head "0. Подключение"
& $Adb start-server 2>&1 | Out-Null
(& $Adb devices -l) 2>&1 | ForEach-Object { Say "   $_" }

if (-not $Serial) {
  $cand = (& $Adb devices) 2>&1 |
    Where-Object { $_ -match "^(\S+)\s+device\b" } |
    ForEach-Object { ($_ -split "\s+")[0] } |
    Where-Object { $_ -notmatch '^emulator-' }
  if ($cand) {
    $Serial = @($cand)[0]
    Say ""
    Say "   Выбрано устройство: $Serial"
  }
}
if (-not $Serial) {
  Say ""
  Say "НЕТ УСТРОЙСТВА. Подключите ГУ и повторите:"
  Say "   adb connect <IP_ГУ>:5555     (ADB по Wi-Fi, порт 5555 включён в прошивке)"
  Say "   либо WT инженерный режим -> USB -> ADB, затем USB-кабель"
  Say "Проверка: adb devices -l  (нужна строка вида 'XXXX  device')"
  $script:lines | Set-Content -Path $log -Encoding UTF8
  Write-Host ""
  Write-Host "Лог сохранён: $log" -ForegroundColor Yellow
  exit 1
}

$model = (Sh "getprop ro.product.model").Trim()
if ($model -and $model -notmatch 'mek_8q|S202|sdk_gphone') {
  Say "   ВНИМАНИЕ: модель '$model' не похожа на ГУ S202."
}

# ---------- 1. идентификация ----------
Head "1. Идентификация устройства"
foreach ($p in @(
  'ro.product.model','ro.product.brand','ro.product.manufacturer','ro.product.device',
  'ro.board.platform','ro.build.version.release','ro.build.version.sdk',
  'ro.build.version.incremental','ro.build.fingerprint','ro.build.type','ro.build.tags',
  'ro.product.cpu.abi','ro.product.cpu.abilist','ro.wt.project.name','ro.wt.platform.version')) {
  Say ("   {0,-38} = {1}" -f $p, (Sh "getprop $p").Trim())
}

# ---------- 2. флаги ----------
Head "2. Флаги загрузки и безопасность"
foreach ($p in @(
  'ro.boot.verifiedbootstate','ro.boot.veritymode','ro.boot.vbmeta.device_state',
  'ro.boot.selinux','ro.debuggable','ro.secure',
  'persist.security.disable_signature_check','persist.sys.disable_rescue',
  'ro.boot.slot_suffix','persist.adb.tcp.port','sys.boot_completed')) {
  Say ("   {0,-38} = {1}" -f $p, (Sh "getprop $p").Trim())
}
Show "кто мы на устройстве" "id"
Show "SELinux" "getenforce"

# ---------- 3. место ----------
Head "3. Разделы"
Show "/system, /data, /data/oem" "df -h /system /data /data/oem 2>/dev/null | head -20"
Show "корень" "mount | grep -E ' / | /system ' | head -5"

# ---------- 4. подпись системных APK ----------
Head "4. Подпись системных APK"
$ourDigest = 'c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8'
Say "   Наш ключ (AOSP platform) SHA-256: $ourDigest"
$shellPath = (Sh "pm path com.android.shell") -replace '^package:', '' | Select-Object -First 1
if ($shellPath) {
  $shellPath = $shellPath.Trim()
  Say "   Эталон: $shellPath"
  $tmp = Join-Path $env:TEMP ("diag_" + $stamp + "_shell.apk")
  & $Adb -s $Serial pull $shellPath $tmp 2>&1 | Out-Null
  if (Test-Path $tmp) {
    $certs = (& "$Bt\apksigner.bat" verify --print-certs $tmp) 2>&1
    $dig = ($certs | Where-Object { $_ -match 'SHA-256 digest' } | Select-Object -First 1)
    if ($dig -and ($dig -match $ourDigest)) { Say "   ИТОГ: ключ совпадает с нашим AOSP platform." }
    else {
      Say "   ИТОГ: ключ прошивки отличается от нашего."
      Say "   (не критично: disable_signature_check=1, а priv-app нам не нужен)"
    }
    Remove-Item $tmp -Force -ErrorAction SilentlyContinue
  } else { Say "   Не удалось вытащить эталонный APK." }
} else { Say "   com.android.shell не найден." }

# ---------- 5. наш пакет ----------
Head "5. Наш пакет на устройстве"
$path = Sh "pm path com.changan.voiceassistant"
if ($path) {
  $path | ForEach-Object { Say "   $_" }
  Pick "сведения" "dumpsys package com.changan.voiceassistant" "versionName|versionCode|codePath|userId=" 8
  Show "appops SYSTEM_ALERT_WINDOW" "appops get com.changan.voiceassistant SYSTEM_ALERT_WINDOW"
} else {
  Say "   Пакет НЕ установлен (ожидаемо, тест ещё не начинали)."
}

# ---------- 6. КТО ОБРАБАТЫВАЕТ КНОПКУ РУЛЯ ----------
Head "6. Кнопка руля: com.wt.dual и текущий обработчик"
Show "пакет com.wt.dual" "pm path com.wt.dual"
Pick "com.wt.dual: uid / версия / путь" "dumpsys package com.wt.dual" "userId=|versionName|codePath|sharedUser" 8
Show "Google-приложение (прежний обработчик) установлено?" "pm path com.google.android.googlequicksearchbox"
Show "ДРУГИЕ обработчики VOICE_SEARCH_HANDS_FREE (кто победит при нажатии)" `
  "cmd package query-activities --brief -a android.speech.action.VOICE_SEARCH_HANDS_FREE -c android.intent.category.DEFAULT"
Show "резолв VOICE_SEARCH_HANDS_FREE (кто выбран сейчас)" `
  "cmd package resolve-activity --brief -a android.speech.action.VOICE_SEARCH_HANDS_FREE -c android.intent.category.DEFAULT"
Show "резолв VOICE_COMMAND" `
  "cmd package resolve-activity --brief -a android.intent.action.VOICE_COMMAND -c android.intent.category.DEFAULT"
Show "резолв ASSIST" `
  "cmd package resolve-activity --brief -a android.intent.action.ASSIST -c android.intent.category.DEFAULT"

# ---------- 7. цели команд ----------
Head "7. Приложения управления (цели команд)"
foreach ($p in @('com.wt.music','com.wt.media','com.wt.airconditioner','com.wt.vehiclesetting',
                 'com.wt.carcamera','com.autopai.carcenter','com.autopai.system.settings',
                 'com.autopai.car.dialer','com.changan.fmradio','com.wt.dual')) {
  $pp = (Sh "pm path $p").Trim()
  if ($pp) { Say ("   {0,-30} ЕСТЬ" -f $p) } else { Say ("   {0,-30} нет" -f $p) }
}

# ---------- 8. микрофон ----------
Head "8. Аудиовход"
Pick "audio policy: input / source" "dumpsys media.audio_policy" "input|source|MIC" 10

# ---------- 9. запись нажатия кнопки ----------
if ($WatchSeconds -gt 0) {
  Head "9. ЗАПИСЬ: нажмите кнопку голоса на руле"
  & $Adb -s $Serial logcat -c 2>&1 | Out-Null
  Say "   logcat очищен. Нажмите кнопку на руле (можно 2-3 раза)."
  Say "   Ждём $WatchSeconds секунд..."
  Start-Sleep -Seconds $WatchSeconds
  Say ""
  Say "-- цепочка нажатия"
  $hits = Sh "logcat -d -v time" | Where-Object {
    $_ -match 'Dual_CarInputService|DefaultInputService|KEYCODE_VOICE_ASSIST|VOICE_SEARCH_HANDS_FREE|ActivityManager: START|startActivityAsUser|wecarspeech|WECARSPEECH'
  } | Select-Object -First 60
  if (-not $hits) { Say "   (ничего не поймано — кнопка не нажималась или лог не пишется)" }
  else { $hits | ForEach-Object { Say "   $_" } }
} else {
  Head "9. Цепочка кнопки в текущем logcat (без записи)"
  $hits = Sh "logcat -d -t 3000" | Where-Object {
    $_ -match 'Dual_CarInputService|VOICE_SEARCH_HANDS_FREE|KEYCODE_VOICE_ASSIST'
  } | Select-Object -First 20
  if (-not $hits) { Say "   (в буфере нет; запустите с -WatchSeconds 30 и нажмите кнопку)" }
  else { $hits | ForEach-Object { Say "   $_" } }
}

Head "Готово"
Say ("Лог сохранён: " + $log)
$script:lines | Set-Content -Path $log -Encoding UTF8
Write-Host ""
Write-Host "Лог: $log" -ForegroundColor Green
