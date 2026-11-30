# Read-only environment check. Changes nothing. Prints no passwords.
function Section($t) { "`n===== $t =====" }
function Try-Run($cmd) { try { Invoke-Expression $cmd 2>&1 | Out-String } catch { "ERROR: $($_.Exception.Message)" } }

Section "OS / disk"
[System.Environment]::OSVersion.VersionString
Get-PSDrive -PSProvider FileSystem | Select-Object Name, @{n='FreeGB';e={[math]::Round($_.Free/1GB,1)}}, @{n='UsedGB';e={[math]::Round($_.Used/1GB,1)}} | Format-Table -AutoSize | Out-String

Section "git"
Try-Run "git --version"
"global user.name : " + (Try-Run "git config --global user.name").Trim()
"global user.email: " + (Try-Run "git config --global user.email").Trim()

Section "java"
Try-Run "java -version"
"JAVA_HOME=$env:JAVA_HOME"
Try-Run "where.exe java"
Get-ChildItem "C:\Program Files\Java","C:\Program Files\Eclipse Adoptium","C:\Program Files\Microsoft\jdk*" -ErrorAction SilentlyContinue | Select-Object FullName | Out-String

Section "ant / winget"
Try-Run "where.exe ant"
Try-Run "winget --version"

Section "mysql / mariadb services"
Get-Service | Where-Object { $_.Name -match 'mysql|maria' -or $_.DisplayName -match 'mysql|maria' } | Select-Object Name, DisplayName, Status, StartType | Format-Table -AutoSize | Out-String
Get-CimInstance Win32_Service | Where-Object { $_.Name -match 'mysql|maria' } | Select-Object Name, PathName | Format-List | Out-String
Try-Run "where.exe mysql"
foreach ($p in 'C:\xampp','C:\Program Files\MySQL','C:\Program Files\MariaDB*','C:\Program Files (x86)\MySQL') {
  Get-ChildItem $p -Directory -ErrorAction SilentlyContinue | Select-Object FullName | Out-String
}

Section "listening ports 3306 / 2106 / 7777 / 8080"
Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue | Where-Object { $_.LocalPort -in 3306,2106,7777,8080 } | Select-Object LocalAddress, LocalPort, OwningProcess | Format-Table -AutoSize | Out-String

Section "eclipse"
Get-ChildItem 'C:\eclipse','C:\Program Files\eclipse',"$env:USERPROFILE\eclipse" -ErrorAction SilentlyContinue | Select-Object FullName | Out-String

Section "GPU"
Get-CimInstance Win32_VideoController | Select-Object Name, @{n='VRAM_MB';e={[math]::Round($_.AdapterRAM/1MB)}} | Format-Table -AutoSize | Out-String

"`nCHECK FINISHED"
