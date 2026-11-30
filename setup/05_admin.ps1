# Step 05: give a character admin rights (accesslevel 100 = "Master" in server\game\config\AccessLevels.xml).
# DB credentials are read locally from server\game\config\Database.ini and never printed.
# The character must be OFFLINE (log out to character select or close the client) - the level is loaded on login.
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Ini     = Join-Path $Root 'server\game\config\Database.ini'
$Mysql   = 'C:\Program Files\MariaDB 12.0\bin\mysql.exe'
$LogFile = Join-Path $PSScriptRoot 'logs\05_admin.log'
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "05_admin $(Get-Date)" -Encoding UTF8
$tmp = @()
try {
  $t = [IO.File]::ReadAllText($Ini)
  $user = ([regex]::Match($t, '(?m)^Login\s*=\s*(.*?)\s*$')).Groups[1].Value
  $pass = ([regex]::Match($t, '(?m)^Password\s*=\s*(.*?)\s*$')).Groups[1].Value
  $db   = ([regex]::Match($t, 'jdbc:mysql://[^/]+/([A-Za-z0-9_]+)')).Groups[1].Value
  Log "DB: $db, user: $user (password not shown)"
  $cnf = Join-Path $env:TEMP ("l2cnf_" + [guid]::NewGuid().ToString('N') + '.cnf'); $tmp += $cnf
  [IO.File]::WriteAllText($cnf, "[client]`r`nuser=$user`r`npassword=`"$pass`"`r`n", $Utf8NoBom)
  $pass = $null
  function Q($sql) {
    $f = Join-Path $env:TEMP ("l2q_" + [guid]::NewGuid().ToString('N') + '.sql'); $script:tmp += $f
    [IO.File]::WriteAllText($f, $sql, $Utf8NoBom)
    $o = cmd /c "`"$Mysql`" --defaults-extra-file=`"$cnf`" --default-character-set=utf8mb4 -N -B $db < `"$f`" 2>&1"
    $script:rc = $LASTEXITCODE; return $o
  }
  Log "`nCharacters in DB (name | account | level | accesslevel | online):"
  Q "SELECT char_name, account_name, level, accesslevel, online FROM characters ORDER BY lastAccess DESC;" | ForEach-Object { Log "  $_" }
  $name = Read-Host "`nCharacter name to make ADMIN"
  if ($name -notmatch '^[A-Za-z0-9]{1,35}$') { throw "Invalid character name: letters and digits only." }
  $online = Q "SELECT online FROM characters WHERE char_name='$name';"
  if (-not $online) { throw "Character '$name' not found." }
  if ("$online".Trim() -eq '1') { throw "Character '$name' is ONLINE. Log out to character select (or close the client) and run again." }
  Q "UPDATE characters SET accesslevel=100 WHERE char_name='$name';" | Out-Null
  if ($rc -ne 0) { throw "UPDATE failed." }
  Log ("Now: " + (Q "SELECT char_name, accesslevel FROM characters WHERE char_name='$name';"))
  Log "`nSETUP 05 FINISHED - log in with '$name' and type //admin in chat."
} catch {
  Log "`nSETUP 05 FAILED: $($_.Exception.Message)"
} finally {
  foreach ($f in $tmp) { Remove-Item $f -Force -ErrorAction SilentlyContinue }
}
