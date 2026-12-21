param(
  [string]$Serial = "",
  [string]$Adb    = "",
  [string]$Dest   = "/system/app/ChanganVoice",
  [switch]$Apply,
  [switch]$NoReboot,
  [switch]$RemoveData,
  [switch]$AllowAnyModel
)

# Откат установки: убирает каталог из /system/app и возвращает / в ro.
# БЕЗ -Apply — только проверки.

# Continue: native adb.exe writes progress to stderr, which PS5 turns into
# terminating errors under 'Stop'. We check $LASTEXITCODE / outcomes ourselves.
$ErrorActionPreference = "Continue"
trap { Write-Host ""; Write-Host $_.Exception.Message -ForegroundColor Red; exit 1 }
$root = Split-Path -Parent $PSScriptRoot
$sdk  = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
        elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME }
        else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
if (-not $Adb) { $Adb = Join-Path $sdk "platform-tools\adb.exe" }
$pkg  = "com.changan.voiceassistant"
$stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$backup = Join-Path $root "backup_uninstall_$stamp"

function Say([string]$s)  { Write-Host $s }
function Ok([string]$s)   { Write-Host "  [ok]   $s" -ForegroundColor Green }
function Warn([string]$s) { Write-Host "  [warn] $s" -ForegroundColor Yellow }
function Fail([string]$m) { throw "ОСТАНОВ: $m" }
function Step([string]$s) { Write-Host ""; Write-Host "== $s" -ForegroundColor Cyan }

function Sh([string]$c) { return @(& $Adb -s $Serial shell $c 2>&1 | ForEach-Object { "$_" }) }
function ShText([string]$c) { return ((Sh $c) -join "`n").Trim() }

function Get-State {
  foreach ($l in (& $Adb devices 2>&1)) {
    $p = ("$l" -split "\s+")
    if ($p.Count -ge 2 -and $p[0] -eq $Serial) { return $p[1] }
  }
  return ""
}
function Connect { if ($Serial -match ":") { & $Adb connect $Serial 2>&1 | Out-Null } }
function Wait-Boot([int]$TimeoutSec = 300) {
  $deadline = (Get-Date).AddSeconds($TimeoutSec)
  while ((Get-Date) -lt $deadline) {
    Connect | Out-Null
    if ((Get-State) -eq "device" -and (ShText "getprop sys.boot_completed") -eq "1") { return $true }
    Start-Sleep -Seconds 3
  }
  return $false
}
function RootIsRw {
  $line = (Sh "cat /proc/mounts | grep ' / '") | Where-Object { $_ -match "\s/\s" } | Select-Object -First 1
  if (-not $line) { return $false }
  $parts = ("$line" -split "\s+")
  return ($parts.Count -ge 4 -and $parts[3].StartsWith("rw"))
}
function MountRw {
  if (RootIsRw) { Ok "/ уже rw"; return $true }
  Sh "mount -o rw,remount /" | Out-Null
  Start-Sleep -Milliseconds 800
  if (RootIsRw) { Ok "/ теперь rw"; return $true }
  $dev = ShText "test -b /dev/root && readlink -f /dev/root"
  if (-not $dev -or $dev -notmatch "^/dev/") { $dev = ShText "test -b /dev/block/by-name/system && readlink -f /dev/block/by-name/system" }
  if (-not $dev -or $dev -notmatch "^/dev/") { $dev = ShText "test -b /dev/block/mmcblk0p8 && echo /dev/block/mmcblk0p8" }
  if ($dev -match "^/dev/") {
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
  if (RootIsRw) { Warn "раздел остался rw — верните вручную: mount -o ro,remount /"; return $false }
  Ok "/ снова ro"
  return $true
}

Step "0. Устройство"
& $Adb start-server 2>&1 | Out-Null
if (-not $Serial) {
  foreach ($l in (& $Adb devices 2>&1)) {
    $p = ("$l" -split "\s+")
    if ($p.Count -ge 2 -and $p[1] -eq "device" -and $p[0] -notmatch "^emulator-") { $Serial = $p[0]; break }
  }
}
if (-not $Serial) { Say "ГУ не найдено. Ничего не изменено."; exit 1 }
Connect | Out-Null
if ((Get-State) -ne "device") { Say "Устройство не в состоянии 'device'. Ничего не изменено."; exit 1 }
& $Adb -s $Serial root 2>&1 | Out-Null
Start-Sleep -Seconds 2
if (-not (Wait-Boot 60)) { Fail "устройство не отвечает после adb root" }
if ((ShText "id") -notmatch "uid=0") { Fail "adb shell не root" }
Ok "$Serial, root"

Step "1. Что удаляем"
$model = ShText "getprop ro.product.model"
if ($model -notmatch "S202" -and -not $AllowAnyModel) { Fail "это не S202 ($model)" }
$exists = ShText "ls -d $Dest 2>/dev/null"
$pkgPath = ShText "pm path $pkg"
if ($exists) { Ok "каталог $Dest найден" } else { Warn "каталога $Dest нет" }
if ($pkgPath) { Ok "пакет: $pkgPath" } else { Warn "pm path пуст" }

if (-not $exists -and -not $pkgPath) {
  Say "Удалять нечего. Ничего не изменено."
  exit 0
}

Step "2. План"
if (-not $Apply) {
  $dataLine = if ($RemoveData) {
    "7) ОПЦИЯ: будет удалён и /data/data/$pkg (RemoveData)"
  } else {
    "7) данные приложения (/data/data/$pkg) сохраняются"
  }
  Say @"
   БУДЕТ СДЕЛАНО (только с -Apply):
   1) бэкап списка каталога -> $backup
   2) remount / в rw
   3) rm -rf $Dest
   4) sync, remount / в ro
   5) перезагрузка
   6) контроль: pm path пуст
   $dataLine

   Сейчас режим ПРОВЕРКИ. Ничего не изменено.
"@
  exit 0
}

Step "3. Бэкап"
New-Item -ItemType Directory -Force -Path $backup | Out-Null
(Sh "ls -la $Dest 2>/dev/null") | Set-Content "$backup\removed_listing.txt" -Encoding UTF8
$apkOnDev = "$Dest\ChanganVoice.apk"
if (ShText "ls $apkOnDev 2>/dev/null") {
  & $Adb -s $Serial pull $apkOnDev "$backup\ChanganVoice.apk" 2>&1 | Out-Null
}
Ok "бэкап: $backup"

Step "4. Remount / -> rw"
if (-not (MountRw)) { Fail "не удалось перевести / в rw. Ничего не удалено." }

Step "5. Удаление каталога"
Sh "rm -rf $Dest" | Out-Null
if (ShText "ls -d $Dest 2>/dev/null") {
  Sh "rm -rf $Dest" | Out-Null
  if (ShText "ls -d $Dest 2>/dev/null") { Fail "каталог не удаляется" }
}
Ok "$Dest удалён"

if ($RemoveData) {
  Step "5б. Удаление данных приложения"
  Sh "rm -rf /data/data/$pkg" | Out-Null
  if (ShText "ls -d /data/data/$pkg 2>/dev/null") { Warn "каталог данных остался" } else { Ok "данные удалены" }
}

Step "6. Возврат / в ro"
MountRo | Out-Null

if (-not $NoReboot) {
  Step "7. Перезагрузка"
  & $Adb -s $Serial reboot 2>&1 | Out-Null
  Start-Sleep -Seconds 8
  if (-not (Wait-Boot 360)) { Warn "не дождались загрузки, проверьте ГУ" } else { Ok "ГУ загрузилось" }
}

Step "8. Контроль"
$p = ShText "pm path $pkg"
if (-not $p) { Ok "пакет больше не установлен" } else { Warn "pm path всё ещё: $p" }
Say ""
Say "Готово. ГУ вернулось к исходному состоянию." -ForegroundColor Green
