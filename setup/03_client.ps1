# Step 03: point an original (unmodified) Interlude client at the local server.
# Original NA/EU Interlude clients log in to "l2authd.lineage2.com". We map that name to 127.0.0.1 in the
# Windows hosts file, so no client files need patching. Needs admin rights (Windows will ask once).
# Run with -Remove to undo (removes only the lines this script added).
param([switch]$Remove)
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Client  = Join-Path $Root 'client'
$LogFile = Join-Path $PSScriptRoot 'logs\03_client.log'
$Hosts   = "$env:SystemRoot\System32\drivers\etc\hosts"
$Marker  = '# L2_Bot_Build local server'
$Names   = @('l2authd.lineage2.com', 'l2testauthd.lineage2.com')
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "03_client $(Get-Date)" -Encoding UTF8

try {
  # 1. Client check
  Log "`n== 1. Client folder =="
  $exe = Join-Path $Client 'system\l2.exe'
  if (Test-Path $exe) {
    Log "Found $exe ($([math]::Round((Get-Item $exe).Length/1MB,1)) MB)"
    $ver = (Get-Item $exe).VersionInfo
    Log "l2.exe version info: $($ver.FileVersion) $($ver.ProductName)"
    $ini = Join-Path $Client 'system\l2.ini'
    if (Test-Path $ini) {
      $head = [Text.Encoding]::Unicode.GetString([IO.File]::ReadAllBytes($ini)[0..27])
      Log "l2.ini header: $head  (Lineage2Ver... = encrypted, otherwise plain text)"
      if ($head -notmatch 'Lineage2Ver') {
        $addr = Select-String -Path $ini -Pattern '^\s*ServerAddr\s*=' | Select-Object -First 1
        Log "Plain-text l2.ini, ServerAddr line: $($addr.Line)"
      }
    }
  } else {
    Log "Client not found: put the Interlude client so that this file exists: $exe"
  }

  # 2. Hosts file
  Log "`n== 2. Hosts file =="
  $isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
  Log "Running as administrator: $isAdmin"
  $hf = Get-Item $Hosts -Force
  Log "hosts attributes: $($hf.Attributes)"
  if ($hf.Attributes -band [IO.FileAttributes]::ReadOnly) {
    $hf.Attributes = $hf.Attributes -bxor [IO.FileAttributes]::ReadOnly
    Log "Removed ReadOnly attribute from hosts."
  }
  $lines = Get-Content $Hosts -ErrorAction Stop
  $kept  = $lines | Where-Object { $_ -notmatch [regex]::Escape($Marker) }
  if ($Remove) {
    Set-Content -Path $Hosts -Value $kept -Encoding ASCII -ErrorAction Stop
    Log "Removed L2_Bot_Build entries from hosts."
  } else {
    $add = $Names | ForEach-Object { "127.0.0.1 $_ $Marker" }
    Set-Content -Path $Hosts -Value ($kept + $add) -Encoding ASCII -ErrorAction Stop
    Log "Hosts now maps to 127.0.0.1: $($Names -join ', ')"
  }
  ipconfig /flushdns | Out-Null
  $r = Resolve-DnsName 'l2authd.lineage2.com' -ErrorAction SilentlyContinue | Select-Object -First 1
  Log "l2authd.lineage2.com resolves to: $($r.IPAddress)"
  Log "`nSETUP 03 FINISHED"
} catch {
  Log "`nSETUP 03 FAILED: $($_.Exception.Message)"
  Log "If 'Access denied' while running as administrator: antivirus (Windows Defender / other) protects the hosts file. See Claude's instructions."
}
