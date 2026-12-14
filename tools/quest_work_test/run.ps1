# Quest work harness (ADR-0056, run 12.12, owner quizzes 12.12): the pure rules of the "fresh world" patch - quest progress and
# timeouts, passes of a step, the crowd, the monsters of the items still missing, spots by spawns, the probe of the script's monsters,
# the pause cap, the fetchers of a dropped cursed sword, arrival by floor, the round-trip teleport, the pet first. ADR-0058 (owner
# quiz 13.12): no quest is closed for everybody - the TROUBLE log line of a stuck step (a pass silences it) and the wiring of
# AiQuest by the text of src\aibots (read only; the project root is found upwards from the harness classes).
# Compiles the module (src\aibots) and QuestWorkTest.java with JDK 27 against server\libs into tools\quest_work_test\build and runs
# it; no game, no database, no KB. ThresholdTest.java reads the server's geodata region 19_21 (the shop threshold in Gludio).
# Writes nothing outside tools\quest_work_test\build.
# The last line: "QUEST WORK TEST ALL OK (N)" or "QUEST WORK TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\quest_work_test\build'
$classDir = Join-Path $buildDir 'classes'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'QuestWorkTest.java')
$sources += (Join-Path $PSScriptRoot 'ThresholdTest.java')

Write-Output ('compile: module + QuestWorkTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'QUEST WORK TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- QuestWorkTest'
# stderr of java (the core's log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.QuestWorkTest 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('QUEST WORK TEST FAILED: code ' + $runCode); exit 1 }

# The one-way threshold of a shop on the real geodata (region 19_21 of the server's geodata; read only). No file - skipped, said aloud.
$geoDir = Join-Path $projectDir 'server\game\data\geodata'
$emptyDir = Join-Path $buildDir 'empty'
New-Item -ItemType Directory -Force $emptyDir | Out-Null
Write-Output '--- ThresholdTest'
cmd /c "`"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.ThresholdTest `"$geoDir`" `"$emptyDir`" 2>&1" | Where-Object { $_ -match 'THRESHOLD|FAILED' }
$geoCode = $LASTEXITCODE
if ($geoCode -eq 0) { exit 0 }
if ($geoCode -eq 2) { Write-Output 'QUEST WORK TEST: rules ok, THRESHOLD TEST NOT RUN (no geodata)'; exit 0 }
Write-Output ('THRESHOLD TEST FAILED: code ' + $geoCode)
exit 1
