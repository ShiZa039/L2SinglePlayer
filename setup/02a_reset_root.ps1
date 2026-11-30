# Step 02a: reset a forgotten MariaDB root password. Data in all databases stays untouched.
# Flow: stop MariaDB service -> start mysqld once with --skip-grant-tables (local only)
#       -> set the NEW root password typed by the user -> graceful shutdown -> start service again.
# The new password is typed into this window, never logged, temp files are deleted at the end.
$ErrorActionPreference = 'Continue'
$Bin     = 'C:\Program Files\MariaDB 12.0\bin'
$MyIni   = 'C:\Program Files\MariaDB 12.0\data\my.ini'
$Service = 'MariaDB'
$LogFile = Join-Path $PSScriptRoot 'logs\02a_reset_root.log'
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "02a_reset_root $(Get-Date)" -Encoding UTF8
$tmp = @(); $proc = $null

try {
  # 1. New password (typed twice)
  Log "`n== 1. New root password =="
  do {
    $a = Read-Host "Type NEW MariaDB root password (write it down!)" -AsSecureString
    $b = Read-Host "Repeat NEW password" -AsSecureString
    $pa = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($a))
    $pb = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($b))
    $okPass = ($pa -eq $pb) -and ($pa.Length -ge 6) -and ($pa -notmatch "['\\]")
    if (-not $okPass) { Write-Host "Passwords differ, shorter than 6 chars, or contain ' or \ - try again." }
  } until ($okPass)
  $pb = $null
  Log "Password accepted (not logged)."

  # 2. Stop service
  Log "`n== 2. Stop service $Service =="
  Stop-Service $Service -Force -ErrorAction Stop
  Log "Service stopped."

  # 3. Start mysqld without grant tables, local only
  Log "`n== 3. Start mysqld --skip-grant-tables (127.0.0.1 only) =="
  $proc = Start-Process -FilePath "$Bin\mysqld.exe" -ArgumentList "--defaults-file=`"$MyIni`"", '--skip-grant-tables', '--bind-address=127.0.0.1', '--console' -PassThru -WindowStyle Hidden
  $ready = $false
  for ($i = 0; $i -lt 30 -and -not $ready; $i++) {
    Start-Sleep -Seconds 1
    cmd /c "`"$Bin\mysqladmin.exe`" --protocol=tcp -h 127.0.0.1 -u root ping 2>&1" | Out-Null
    $ready = ($LASTEXITCODE -eq 0)
  }
  if (-not $ready) { throw "mysqld did not start in 30 seconds." }
  Log "mysqld is up (pid $($proc.Id))."

  # 4. Set new password for every root account that exists
  Log "`n== 4. Set new root password =="
  $sql = Join-Path $env:TEMP ("l2reset_" + [guid]::NewGuid().ToString('N') + '.sql'); $tmp += $sql
  @"
FLUSH PRIVILEGES;
ALTER USER IF EXISTS 'root'@'localhost' IDENTIFIED BY '$pa';
ALTER USER IF EXISTS 'root'@'127.0.0.1' IDENTIFIED BY '$pa';
ALTER USER IF EXISTS 'root'@'::1' IDENTIFIED BY '$pa';
ALTER USER IF EXISTS 'root'@'%' IDENTIFIED BY '$pa';
FLUSH PRIVILEGES;
"@ | Set-Content $sql -Encoding ASCII
  $out = cmd /c "`"$Bin\mysql.exe`" --protocol=tcp -h 127.0.0.1 -u root < `"$sql`" 2>&1"
  $rc = $LASTEXITCODE
  Remove-Item $sql -Force
  if ($rc -ne 0) { throw "ALTER USER failed: $($out -join ' ')" }
  Log "Root password changed."

  # 5. Graceful shutdown with the new password
  Log "`n== 5. Shutdown temporary mysqld =="
  $cnf = Join-Path $env:TEMP ("l2cnf_" + [guid]::NewGuid().ToString('N') + '.cnf'); $tmp += $cnf
  [IO.File]::WriteAllText($cnf, "[client]`r`nuser=root`r`npassword=`"$pa`"`r`n", $Utf8NoBom)
  $pa = $null
  cmd /c "`"$Bin\mysqladmin.exe`" --defaults-extra-file=`"$cnf`" --protocol=tcp -h 127.0.0.1 shutdown 2>&1" | Out-Null
  if (-not $proc.WaitForExit(30000)) { Log "Graceful shutdown timed out, killing process."; $proc.Kill() }
  $proc = $null
  Log "Temporary mysqld stopped."

  Log "`nSETUP 02a FINISHED - now run 02_database.bat and enter the NEW root password."
} catch {
  Log "`nSETUP 02a FAILED: $($_.Exception.Message)"
  if ($proc -and -not $proc.HasExited) { $proc.Kill() }
} finally {
  foreach ($f in $tmp) { Remove-Item $f -Force -ErrorAction SilentlyContinue }
  # 6. Always bring the normal service back
  Start-Service $Service -ErrorAction SilentlyContinue
  Log "Service $Service status: $((Get-Service $Service).Status)"
}
