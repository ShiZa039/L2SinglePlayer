# Quest journal harness (ADR-0059, plan 12.12e iteration 2): AiQuestLog - counters and lastFail by the events, the ring of the last
# 2 000 events, the file read back as after a restart, the write once a minute, a newer format (file untouched), a broken file
# (moved aside to .bad-<time>), the quest lab's sink; AiQuestPlan.races on the real kb\quest_plan.json (read only); the wiring of
# AiQuest (seven event points, reason codes, the forced quest) and AiGoals by the text of src\aibots (read only).
# Compiles the module (src\aibots) and QuestLogTest.java with JDK 27 against server\libs into tools\quest_log_test\build and runs
# it; no game, no database. Writes nothing outside tools\quest_log_test\build (the journal files go to build\work).
# The last line: "QUEST LOG TEST ALL OK (N)" or "QUEST LOG TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\quest_log_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'QuestLogTest.java')

Write-Output ('compile: module + QuestLogTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'QUEST LOG TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- QuestLogTest'
# stderr of java (the module's log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.QuestLogTest `"$workDir`" `"$projectDir`" 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('QUEST LOG TEST FAILED: code ' + $runCode); exit 1 }
exit 0
