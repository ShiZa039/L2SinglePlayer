# Goal roads loader harness (E10, step 2, part 1): AiGoalRoads + AiGoalRoadsFile on a synthetic road graph and synthetic files -
# format / unknown format / broken JSON / no file, two goals one above the other (150 in plan, 200 in height), exits (anchor -> road
# node, length without a factor), a KB road hides a found one, "failed" not used, a road through a wall off and back with the wall
# stamp, the raid gathering point, life.ini GoalRoads = false, anchors found again after the graph is reloaded; the wiring of AiData /
# AiLife / AiConsole by the text of src\aibots (read only) with corruptions of copies that must be caught.
# Compiles the module (src\aibots) and GoalRoadsLoadTest.java with JDK 27 against server\libs into tools\goal_roads_load_test\build and
# runs it in tools\goal_roads_load_test\build\work (life.ini and the test files are written only there); no game, no database, no KB,
# no geodata. The last line: "GOAL ROADS LOAD TEST ALL OK (N)" or "GOAL ROADS LOAD TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\goal_roads_load_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'GoalRoadsLoadTest.java')

Write-Output ('compile: module + GoalRoadsLoadTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'GOAL ROADS LOAD TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- GoalRoadsLoadTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.GoalRoadsLoadTest `"$projectDir`" 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('GOAL ROADS LOAD TEST FAILED: code ' + $runCode); exit 1 }
exit 0
