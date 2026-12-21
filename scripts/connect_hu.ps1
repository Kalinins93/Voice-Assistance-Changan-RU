param(
  [string]$Adb = "",
  [string]$Hint = "",
  [switch]$Scan
)

# Находит ГУ и подключает adb. Ничего не меняет на устройстве.
# 1) уже подключённые  2) -Hint <IP>   3) mDNS (_adb._tcp)   4) -Scan: порт 5555 в локальной /24

$ErrorActionPreference = "Continue"
if (-not $Adb) {
  $sdk = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
         elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME }
         else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
  $Adb = Join-Path $sdk "platform-tools\adb.exe"
}
& $Adb start-server 2>&1 | Out-Null

function Try-Connect([string]$target) {
  if ($target -notmatch ":") { $target = "$target`:5555" }
  $r = (& $Adb connect $target 2>&1) -join " "
  if ($r -match "connected to") { return $target }
  return ""
}

function Get-ConnectedSerial {
  foreach ($l in (& $Adb devices 2>&1)) {
    $p = ("$l" -split "\s+")
    if ($p.Count -ge 2 -and $p[1] -eq "device" -and $p[0] -notmatch "^emulator-") { return $p[0] }
  }
  return ""
}

$serial = Get-ConnectedSerial
if ($serial) { Write-Host "Уже подключено: $serial" -ForegroundColor Green; exit 0 }

if ($Hint) {
  $t = Try-Connect $Hint
  if ($t) { Write-Host "Подключено: $t" -ForegroundColor Green; exit 0 }
  Write-Host "Не удалось подключиться к $Hint" -ForegroundColor Yellow
}

$mdns = (& $Adb mdns services 2>&1) -join "`n"
$targets = @()
foreach ($m in [regex]::Matches($mdns, "_adb\._tcp\s+(\d+\.\d+\.\d+\.\d+:\d+)")) {
  $targets += $m.Groups[1].Value
}
$targets = $targets | Select-Object -Unique
foreach ($t in $targets) {
  $ok = Try-Connect $t
  if ($ok) { Write-Host "Найдено по mDNS: $ok" -ForegroundColor Green; exit 0 }
}

if ($Scan) {
  $ips = (Get-NetIPAddress -AddressFamily IPv4 | Where-Object {
      $_.IPAddress -notlike "127.*" -and $_.IPAddress -notlike "169.*" -and $_.IPAddress -notlike "192.168.56.*"
    }).IPAddress
  foreach ($ip in $ips) {
    $prefix = ($ip -split "\.")[0..2] -join "."
    Write-Host "Скан $prefix.0/24 (порт 5555)..." -ForegroundColor Cyan
    foreach ($n in 1..254) {
      $candidate = "$prefix.$n"
      $c = New-Object System.Net.Sockets.TcpClient
      try {
        $a = $c.BeginConnect($candidate, 5555, $null, $null)
        if ($a.AsyncWaitHandle.WaitOne(200)) {
          $c.EndConnect($a)
          $ok = Try-Connect $candidate
          if ($ok) { Write-Host "Найдено сканом: $ok" -ForegroundColor Green; exit 0 }
        }
      } catch {
      } finally {
        $c.Close()
      }
    }
  }
}

Write-Host "ГУ не найдена. Подключите её к той же сети (или USB-ADB) и повторите." -ForegroundColor Yellow
Write-Host "Либо укажите адрес вручную: .\connect_hu.ps1 -Hint 10.0.0.5" -ForegroundColor Yellow
exit 1
