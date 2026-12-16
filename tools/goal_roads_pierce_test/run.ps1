# Goal roads pierce harness (E10, step 5): the server pierces a road to a goal the bots do not reach - on a synthetic road graph with
# the search replaced (no geodata): goal keys, merged requests, the anchors of the offline tool, pause x3, found -> proved, three
# different bots -> failed (one bot three times - not), the next anchor, the counters of a KB road, the found file (write, restart, a
# failed write keeps the flag, KB hides found, failed kept but not used), lab bots, a sick world, life.ini GoalRoads = false, the
# walking costs dropped at most once a minute; the wiring of AiMove / AiGoalRoadsPierce / AiGoalRoadsFile by the text of src\aibots
# (read only) with corruptions of copies that must be caught.
# Compiles the module (src\aibots) and GoalRoadsPierceTest.java with JDK 27 against server\libs into tools\goal_roads_pierce_test\build
# and runs it in tools\goal_roads_pierce_test\build\work (life.ini, the test files and found.json are written only there); no game, no
# database, no KB, no geodata. The last line: "GOAL ROADS PIERCE TEST ALL OK (N)" or "GOAL ROADS PIERCE TEST FAILED (...)".
# Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\goal_roads_pierce_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'GoalRoadsPierceTest.java')

Write-Output ('compile: module + GoalRoadsPierceTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'GOAL ROADS PIERCE TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- GoalRoadsPierceTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.GoalRoadsPierceTest `"$projectDir`" 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('GOAL ROADS PIERCE TEST FAILED: code ' + $runCode); exit 1 }
exit 0
