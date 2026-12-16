# Walls harness (ADR-0059, owner quiz 13.12, answer 5): the walls of the map editor (AiWalls: crossing, touching, parallel and
# collinear moves, the height window, polylines, index cells on the 512 border, negative coordinates, the stamp, no walls - false),
# the new road edits (AiRouteEdits: move, one-way block, cut by walls) on synthetic graphs, AiRoutes.load + applyEdits as a whole on
# a small synthetic graph, and the wiring of AiPath / AiMove / AiRoutes by the text of src\aibots (read only).
# Compiles the module (src\aibots) and WallsTest.java with JDK 27 against server\libs into tools\walls_test\build and runs it in
# tools\walls_test\build\work (route_edits.json is written only there); no game, no database, no KB, no geodata.
# The last line: "WALLS TEST ALL OK (N)" or "WALLS TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\walls_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'WallsTest.java')

Write-Output ('compile: module + WallsTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'WALLS TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- WallsTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.WallsTest 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('WALLS TEST FAILED: code ' + $runCode); exit 1 }
exit 0
