param(
  [string]$Serial = "",
  [string]$Adb    = "",
  [string]$Bt     = "",
  [string]$Apk    = "",
  [string]$Dest   = "/system/app/ChanganVoice",
  [string]$ExpectedMd5 = "",
  [switch]$Apply,
  [switch]$NoReboot,
  [switch]$Force,
  [switch]$AllowAnyModel
)

# Установка приложения в /system/app (обход вендорского вайтлиста -118).
# БЕЗ -Apply: только проверки и печать плана, ничего не меняется.
# С -Apply:  бэкап -> remount rw -> push -> права -> remount ro -> ребут -> контроль.

# Continue: native adb.exe writes progress to stderr, which PS5 turns into
# terminating errors under 'Stop'. We check $LASTEXITCODE / outcomes ourselves.
$ErrorActionPreference = "Continue"
trap { Write-Host ""; Write-Host $_.Exception.Message -ForegroundColor Red; exit 1 }
$root     = Split-Path -Parent $PSScriptRoot
$sdk      = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
            elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME }
            else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
if (-not $Adb) { $Adb = Join-Path $sdk "platform-tools\adb.exe" }
if (-not $Bt)  { $Bt  = Join-Path $sdk "build-tools\33.0.2" }
$pkg      = "com.changan.voiceassistant"
$apkName  = "ChanganVoice.apk"
$stamp    = Get-Date -Format "yyyyMMdd_HHmmss"
$backup   = Join-Path $root "backup_$stamp"

if (-not $Apk) { $Apk = Join-Path $root "build\VoiceAssistant-user.apk" }

function Say([string]$s)  { Write-Host $s }
function Ok([string]$s)   { Write-Host "  [ok]   $s"   -ForegroundColor Green }
function Warn([string]$s) { Write-Host "  [warn] $s"   -ForegroundColor Yellow }
function Bad([string]$s)  { Write-Host "  [FAIL] $s"   -ForegroundColor Red }
function Step([string]$s) { Write-Host ""; Write-Host "== $s" -ForegroundColor Cyan }

function Sh([string]$c) {
  $o = & $Adb -s $Serial shell $c 2>&1
  return @($o | ForEach-Object { "$_" })
}
function ShText([string]$c) { return ((Sh $c) -join "`n").Trim() }

function Get-State {
  foreach ($l in (& $Adb devices 2>&1)) {
    $p = ("$l" -split "\s+")
    if ($p.Count -ge 2 -and $p[0] -eq $Serial) { return $p[1] }
  }
  return ""
}

function Connect {
  if ($Serial -match ":") { & $Adb connect $Serial 2>&1 | Out-Null }
}

function Wait-Boot([int]$TimeoutSec = 300) {
  $deadline = (Get-Date).AddSeconds($TimeoutSec)
  while ((Get-Date) -lt $deadline) {
    Connect | Out-Null
    if ((Get-State) -eq "device") {
      $b = ShText "getprop sys.boot_completed"
      if ($b -eq "1") { return $true }
    }
    Start-Sleep -Seconds 3
  }
  return $false
}

function RootIsRw {
  $line = (Sh "cat /proc/mounts | grep ' / '") | Where-Object { $_ -match "\s/\s" } | Select-Object -First 1
  if (-not $line) { return $false }
  $parts = ("$line" -split "\s+")
  if ($parts.Count -lt 4) { return $false }
  return $parts[3].StartsWith("rw")
}

function MountRw {
  if (RootIsRw) { Ok "/ уже rw"; return $true }
  Say "   remount / -> rw"
  Sh "mount -o rw,remount /" | Out-Null
  Start-Sleep -Milliseconds 800
  if (RootIsRw) { Ok "/ теперь rw"; return $true }

  $dev = ShText "test -b /dev/root && readlink -f /dev/root"
  if (-not $dev -or $dev -notmatch "^/dev/") { $dev = ShText "test -b /dev/block/by-name/system && readlink -f /dev/block/by-name/system" }
  if (-not $dev -or $dev -notmatch "^/dev/") { $dev = ShText "test -b /dev/block/mmcblk0p8 && echo /dev/block/mmcblk0p8" }
  if ($dev -match "^/dev/") {
    Say "   blockdev --setrw $dev"
    Sh "blockdev --setrw $dev" | Out-Null
    Sh "mount -o rw,remount /" | Out-Null
    Start-Sleep -Milliseconds 800
    if (RootIsRw) { Ok "/ теперь rw ($dev)"; return $true }
  }
  return $false
}

function MountRo {
  Sh "sync" | Out-Null
  Sh "mount -o ro,remount /" | Out-Null
  Start-Sleep -Milliseconds 800
  if (RootIsRw) { Warn "не удалось вернуть / в ro — проверьте вручную!"; return $false }
  Ok "/ снова ro"
  return $true
}

function Fail([string]$msg) { throw "ОСТАНОВ: $msg" }

# ---------------------------------------------------------------- 0. устройство
Step "0. Устройство"
& $Adb start-server 2>&1 | Out-Null

if (-not $Serial) {
  foreach ($l in (& $Adb devices 2>&1)) {
    $p = ("$l" -split "\s+")
    if ($p.Count -ge 2 -and $p[1] -eq "device" -and $p[0] -notmatch "^emulator-") { $Serial = $p[0]; break }
  }
}
if (-not $Serial) {
  Say "ГУ не найдено. Подключите: adb connect <IP_ГУ>:5555  (или USB в ADB-режиме)"
  Say "Ничего не изменено."
  exit 1
}
Connect | Out-Null
if ((Get-State) -ne "device") { Say "Устройство $Serial не в состоянии 'device' (сейчас: '$(Get-State)'). Ничего не изменено."; exit 1 }
Ok "$Serial на связи"

# ---------------------------------------------------------------- 1. root
Step "1. Проверка root"
& $Adb -s $Serial root 2>&1 | Out-Null
Start-Sleep -Seconds 2
if (-not (Wait-Boot 60)) { Fail "устройство не отвечает после adb root" }
$id = ShText "id"
if ($id -notmatch "uid=0") { Fail "adb shell не root: $id" }
Ok "uid=0 (root)"

# ---------------------------------------------------------------- 2. модель/флаги
Step "2. Модель и флаги загрузки"
$model = ShText "getprop ro.product.model"
$verity = ShText "getprop ro.boot.veritymode"
$vbs = ShText "getprop ro.boot.verifiedbootstate"
Say "   model=$model verity=$verity verifiedbootstate=$vbs"
if ($model -notmatch "S202" -and -not $AllowAnyModel) { Fail "это не S202 ($model) — не тот автомобиль" }
if ($verity -ne "disabled") { Warn "veritymode=$verity (ожидалось disabled)" }
Ok "устройство опознано"

# ---------------------------------------------------------------- 3. APK
Step "3. Проверка APK"
if (-not (Test-Path $Apk)) { Fail "нет файла $Apk" }
$md5 = (Get-FileHash $Apk -Algorithm MD5).Hash.ToLower()
$size = (Get-Item $Apk).Length
Say "   $Apk"
Say "   size=$size md5=$md5"
if ($ExpectedMd5 -and $md5 -ne $ExpectedMd5.ToLower()) { Fail "MD5 не совпадает с ожидаемым $ExpectedMd5" }

$aapt = Join-Path $Bt "aapt.exe"
$badging = (& $aapt dump badging $Apk 2>&1) -join "`n"
if ($badging -notmatch "package: name='$([regex]::Escape($pkg))'") { Fail "в APK неверный package name" }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($Apk)
try { $entries = @($zip.Entries | ForEach-Object { $_.FullName }) } finally { $zip.Dispose() }
$badSep = @($entries | Where-Object { $_ -match '\\' })
if ($badSep.Count -gt 0) { Fail "в APK обратные слэши в путях ZIP: $($badSep -join ', ')" }
$need = @("classes.dex", "lib/arm64-v8a/libvosk.so", "lib/arm64-v8a/libjnidispatch.so")
foreach ($n in $need) {
  if ($entries -notcontains $n) { Fail "в APK нет $n (dex/ или lib/ не на месте)" }
}
$otherAbi = @($entries | Where-Object { $_ -match '^lib/(x86|x86_64|armeabi|mips)' })
if ($otherAbi.Count -gt 0) { Warn "в APK есть и другие ABI: $($otherAbi -join ', ')" }

$xml = (& $aapt dump xmltree $Apk AndroidManifest.xml 2>&1) -join "`n"
if ($xml -match "sharedUserId") { Fail "в APK есть sharedUserId — это системная сборка, не та" }
if ($xml -notmatch "VOICE_SEARCH_HANDS_FREE") { Fail "в APK нет фильтра VOICE_SEARCH_HANDS_FREE (кнопка руля)" }
Ok "APK корректный (arm64, без sharedUserId, с обработчиком кнопки)"

# ---------------------------------------------------------------- 4. место
Step "4. Свободное место и текущее состояние"
$availKb = (Sh "df -k / | tail -1 | awk '{print `$4}'") | Select-Object -First 1
$availKb = "$availKb".Trim()
if ($availKb -match "^\d+$") {
  $availMb = [math]::Round([int64]$availKb / 1024)
  Say "   свободно на /: $availMb МБ"
  if ($availMb -lt 20) { Fail "мало места на / (нужно >= 20 МБ)" }
  Ok "места достаточно"
} else {
  Warn "не удалось прочитать df ($availKb)"
}

$already = ShText "ls -d $Dest 2>/dev/null"
$pkgPath = ShText "pm path $pkg"
$pkgCount = ShText "pm list packages 2>/dev/null | wc -l"
Say "   PMS: пакетов в системе = $pkgCount"
if (-not $pkgCount -or [int]$pkgCount -lt 50) {
  Fail "PackageManager отвечает странно (пакетов: '$pkgCount') — система не в порядке, установку не начинаю"
}
if ($already) {
  Say "   каталог $Dest уже существует"
  if (-not $Force) { Fail "$Dest уже есть (перезапись только с -Force)" }
}
if ($pkgPath) { Say "   пакет уже установлен: $pkgPath" }

$pkSize = ShText "stat -c %s /data/system/packages.xml 2>/dev/null"
Say "   /data/system/packages.xml = $pkSize байт"
if (-not $pkSize -or [int64]$pkSize -lt 10000) {
  Fail "packages.xml отсутствует или повреждён ($pkSize) — сначала лечим систему, установку не начинаю"
}
Ok "состояние прочитано"

# ---------------------------------------------------------------- 5. план
Step "5. План действий"
if (-not $Apply) {
  Say @"
   БУДЕТ СДЕЛАНО (только с ключом -Apply):
   1) бэкап packages.xml, /proc/mounts, списка /system/app -> $backup
   2) remount / в rw (mount -o rw,remount /, при отказе blockdev --setrw)
   3) mkdir -p $Dest && adb push APK -> $Dest/$apkName, .so -> $Dest/lib/arm64/
   4) chmod 644, chown 0:0, restorecon -R $Dest
   5) сверка md5 на устройстве, sync, remount / в ro
   6) перезагрузка ГУ и ожидание sys.boot_completed=1
   7) контроль: pm path, versionName, logcat

   ОТКАТ: uninstall_system.ps1 -Apply

   Сейчас режим ПРОВЕРКИ. Ничего не изменено.
   Для установки запустите тот же скрипт с -Apply.
"@
  exit 0
}

# ---------------------------------------------------------------- 6. бэкап
Step "6. Бэкап (только чтение /data/system, ничего не пишем)"
New-Item -ItemType Directory -Force -Path $backup | Out-Null

# ВАЖНО: /data/system/packages.xml только ЧИТАЕМ. Любая запись в него = риск
# bootloop (уже случалось 16.11.2026). Делаем копию на устройстве в /data/local/tmp
# и тянем копию — так мы не читаем «живой» файл в момент записи PMS.
$pkMd5Before = ShText "md5sum /data/system/packages.xml 2>/dev/null | cut -d' ' -f1"
$pkSizeBefore = ShText "stat -c %s /data/system/packages.xml 2>/dev/null"
Say "   packages.xml до установки: size=$pkSizeBefore md5=$pkMd5Before"
if (-not $pkMd5Before) { Warn "не удалось прочитать md5 packages.xml (не критично)" }
"size=$pkSizeBefore md5=$pkMd5Before" | Set-Content "$backup\packages_xml_before.txt" -Encoding UTF8

Sh "rm -f /data/local/tmp/packages_backup.xml" | Out-Null
Sh "cp /data/system/packages.xml /data/local/tmp/packages_backup.xml" | Out-Null
& $Adb -s $Serial pull /data/local/tmp/packages_backup.xml "$backup\packages.xml" 2>&1 | Out-Null
if ((Test-Path "$backup\packages.xml") -and (Get-Item "$backup\packages.xml").Length -gt 10000) {
  Ok "копия packages.xml сохранена ($((Get-Item "$backup\packages.xml").Length) байт)"
} else {
  Warn "копия packages.xml не выгружена (не критично — мы его не меняем)"
}
Sh "rm -f /data/local/tmp/packages_backup.xml" | Out-Null

(Sh "cat /proc/mounts") | Set-Content "$backup\mounts.txt" -Encoding UTF8
(Sh "ls -la /system/app") | Set-Content "$backup\system_app_listing.txt" -Encoding UTF8
(Sh "getprop") | Set-Content "$backup\getprop.txt" -Encoding UTF8
Copy-Item $Apk "$backup\ChanganVoice.apk" -Force
Ok "бэкап: $backup"

# ---------------------------------------------------------------- 7. remount rw
Step "7. Remount / -> rw"
if (-not (MountRw)) { Fail "не удалось перевести / в rw. Ничего не записано." }

$pushed = $false
$dirExisted = $false
try {
  # ------------------------------------------------------------ 8. push
  Step "8. Копирование APK"
  $dirExisted = [bool](ShText "ls -d $Dest 2>/dev/null")
  Sh "mkdir -p $Dest" | Out-Null
  if (-not (ShText "ls -d $Dest 2>/dev/null")) { Fail "каталог $Dest не создался" }

  & $Adb -s $Serial push $Apk "$Dest/$apkName" 2>&1 | ForEach-Object { Say "   $_" }
  if ($LASTEXITCODE -ne 0) { Fail "adb push завершился с ошибкой" }
  $pushed = $true

  $devMd5 = ShText "md5sum $Dest/$apkName | cut -d' ' -f1"
  if ($devMd5 -ne $md5) { Fail "md5 на устройстве ($devMd5) не совпадает с локальным ($md5)" }
  Ok "APK скопирован, md5 совпадает"

  # Системные приложения на этом ГУ держат .so рядом с APK: lib/arm64/ (см. PrintSpooler, AutoKit).
  $jniDir = Join-Path (Split-Path $Apk -Parent) "jni\arm64-v8a"
  if (-not (Test-Path $jniDir)) { Fail "нет папки нативных библиотек $jniDir" }
  Sh "mkdir -p $Dest/lib/arm64" | Out-Null
  foreach ($so in @("libvosk.so", "libjnidispatch.so")) {
    $srcSo = Join-Path $jniDir $so
    if (-not (Test-Path $srcSo)) { Fail "нет файла $srcSo" }
    & $Adb -s $Serial push $srcSo "$Dest/lib/arm64/$so" 2>&1 | ForEach-Object { Say "   $_" }
    if ($LASTEXITCODE -ne 0) { Fail "adb push $so завершился с ошибкой" }
    $soMd5 = (Get-FileHash $srcSo -Algorithm MD5).Hash.ToLower()
    $devSoMd5 = ShText "md5sum $Dest/lib/arm64/$so | cut -d' ' -f1"
    if ($devSoMd5 -ne $soMd5) { Fail "md5 $so на устройстве ($devSoMd5) не совпадает ($soMd5)" }
  }
  Ok "нативные библиотеки скопированы в lib/arm64"

  # ------------------------------------------------------------ 9. права
  Step "9. Права и SELinux-метки"
  Sh "chmod 644 $Dest/$apkName" | Out-Null
  Sh "chown 0:0 $Dest/$apkName" | Out-Null
  Sh "chmod 644 $Dest/lib/arm64/*.so" | Out-Null
  Sh "chown 0:0 $Dest/lib/arm64/*.so" | Out-Null
  $rc = Sh "restorecon -R $Dest"
  if ($rc) { Say "   restorecon: $($rc -join ' ')" }
  $ls = Sh "ls -lZ $Dest/$apkName" | Select-Object -First 1
  Say "   $ls"
  Ok "права выставлены"

  # ------------------------------------------------------------ 10. ro
  Step "10. Возврат / в ro"
  if (-not (MountRo)) { Warn "раздел остался rw — верните вручную: mount -o ro,remount /" }

  # ------------------------------------------------------------ 11. ребут
  if (-not $NoReboot) {
    Step "11. Перезагрузка"
    & $Adb -s $Serial reboot 2>&1 | Out-Null
    Start-Sleep -Seconds 8
    if (-not (Wait-Boot 360)) { Warn "не дождались загрузки; проверьте ГУ глазами и повторите post_install.ps1" }
    else { Ok "ГУ загрузилось" }
  } else {
    Step "11. Перезагрузка пропущена (-NoReboot)"
  }

  # ------------------------------------------------------------ 12. контроль
  Step "12. Контроль установки"
  $pkMd5After = ShText "md5sum /data/system/packages.xml 2>/dev/null | cut -d' ' -f1"
  $pkSizeAfter = ShText "stat -c %s /data/system/packages.xml 2>/dev/null"
  Say "   packages.xml после: size=$pkSizeAfter md5=$pkMd5After"
  if (-not $pkSizeAfter -or [int64]$pkSizeAfter -lt 10000) {
    Warn "packages.xml подозрительно мал/отсутствует — проверьте ГУ!"
  } elseif ($pkMd5After -eq $pkMd5Before) {
    Say "   packages.xml не изменился (наш пакет мог не прописаться — смотрите logcat)"
  } else {
    Ok "packages.xml обновлён PMS (это нормально: добавился наш пакет)"
  }
  $p = ShText "pm path $pkg"
  if ($p) { Ok "пакет найден: $p" } else { Warn "пакет не виден (проверьте logcat на 'ChanganVoice')" }
  $ver = (Sh "dumpsys package $pkg | grep -E 'versionName|codePath'") -join "; "
  if ($ver) { Say "   $ver" }
  $errs = (Sh "logcat -d -v brief | grep -i 'changanvoice' | tail -20")
  if ($errs) { Say "   logcat:"; $errs | ForEach-Object { Say "     $_" } }

  Say ""
  Say "Готово. Дальше: post_install.ps1 -Apply (разрешения + модель + тест)." -ForegroundColor Green
}
catch {
  Bad "$($_.Exception.Message)"
  if (-not $dirExisted) {
    Say "   аварийная уборка: удаляю созданный каталог $Dest"
    Sh "rm -rf $Dest" | Out-Null
    Sh "sync" | Out-Null
  } elseif ($pushed) {
    Warn "каталог $Dest существовал до запуска — не удаляю, проверьте вручную"
  }
  MountRo | Out-Null
  Say "   Состояние /system возвращено к исходному (раздел ro)."
  Say "   Бэкап: $backup"
  exit 1
}

