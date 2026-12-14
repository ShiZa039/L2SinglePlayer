# Raid orders harness (ADR-0058, owner quiz 13.12): cancel a clan raid and send it to another boss. The pure rules - the words of a
# live chief or officer in the clan chat (cancel, the lone soft cancel word, another boss with its name, the lines that are no order),
# the phases that allow a cancel or a switch, the next boss of the candidates, the answers to the chief, the GM's raid row on the board
# (the client's HTML rules) - and the wiring by the text of src\aibots (read only; the project root is found upwards from the harness
# classes).
# Compiles the module (src\aibots) and RaidOrdersTest.java with JDK 27 against server\libs into tools\raid_orders_test\build and runs
# it; no game, no database, no KB. Writes nothing outside tools\raid_orders_test\build.
# The last line: "RAID ORDERS TEST ALL OK (N)" or "RAID ORDERS TEST FAILED (K of N)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\raid_orders_test\build'
$classDir = Join-Path $buildDir 'classes'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'RaidOrdersTest.java')

Write-Output ('compile: module + RaidOrdersTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'RAID ORDERS TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- RaidOrdersTest'
# stderr of java (the core's log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.RaidOrdersTest 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('RAID ORDERS TEST FAILED: code ' + $runCode); exit 1 }
exit 0
