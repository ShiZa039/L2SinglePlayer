# Hot spot harness (ADR-0059, owner quiz 13.12): learned routes without a cap (deferred write, potential junk SHORT / ON_GRAPH / WALL,
# bulk delete, wayTo past a wall) and the hot spots of walking (cells, one case per bot and cell in 60 s, the limit, hotspots.json:
# format first, format 2 left alone, a broken file renamed, no case in a sick world) and the jitter detector on synthetic tracks.
# Compiles the module (src\aibots) and HotspotTest.java with JDK 27 against server\libs into tools\hotspot_test\build and runs it in
# tools\hotspot_test\build\work (learned_routes.json and hotspots.json are written only there); no game, no database, no KB, no geodata.
# The last line: "HOTSPOT TEST ALL OK (N)" or "HOTSPOT TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\hotspot_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'HotspotTest.java')

Write-Output ('compile: module + HotspotTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'HOTSPOT TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- HotspotTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.HotspotTest 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('HOTSPOT TEST FAILED: code ' + $runCode); exit 1 }
exit 0
