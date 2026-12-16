# Goal roads plan harness (E10, step 2 part 2 and step 4): how the bots use a goal road on a synthetic road graph - the cost through the
# anchor (cost to the node + the road's length, no OFFROAD), no blind exit while the goal has a road, the cost and the plan without a
# road / with life.ini GoalRoads = false as before, the plan ending with the road's points at the goal, the journey exits, one raid
# gathering point, the walking costs of AiRoutes dropped when the goal roads change; the wiring of AiRoutes / AiJourney / AiQuest /
# AiHunt / AiRaid by the text of src\aibots (read only) with corruptions of copies that must be caught.
# Compiles the module (src\aibots) and GoalRoadsPlanTest.java with JDK 27 against server\libs into tools\goal_roads_plan_test\build and
# runs it in tools\goal_roads_plan_test\build\work (life.ini and the test file are written only there); no game, no database, no KB,
# no geodata. The last line: "GOAL ROADS PLAN TEST ALL OK (N)" or "GOAL ROADS PLAN TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\goal_roads_plan_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'GoalRoadsPlanTest.java')

Write-Output ('compile: module + GoalRoadsPlanTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'GOAL ROADS PLAN TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- GoalRoadsPlanTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.GoalRoadsPlanTest `"$projectDir`" 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('GOAL ROADS PLAN TEST FAILED: code ' + $runCode); exit 1 }
exit 0
