# Quest lab harness (ADR-0059, owner quiz 13.12): the cast of a test character on every plan of the real kb\quest_plan.json, the matrix
# on its own clock (batch of 10, PASS / FAIL with the code / timeout at minute 40 / SKIP NOT_IN_PLAN, stop, end, clear), questlab.json
# (restart, format 2, a broken file), the lab's names and the refusal to delete a foreign one, hook H12 and the craft lab's speed = 1 for
# the quest lab's bots, the wiring by the text of src\aibots (read only).
# Compiles the module (src\aibots) and QuestLabTest.java with JDK 27 against server\libs into tools\quest_lab_test\build and runs it; no
# game, no database. Reads kb\quest_plan.json; writes nothing outside tools\quest_lab_test\build.
# The last line: "QUEST LAB TEST ALL OK (N)" or "QUEST LAB TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\quest_lab_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'QuestLabTest.java')

Write-Output ('compile: module + QuestLabTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'QUEST LAB TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- QuestLabTest'
# Run from the work folder (the module's relative paths land there); stderr of java is merged into stdout inside cmd.
Push-Location $workDir
try
{
	cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.QuestLabTest `"$projectDir`" `"$workDir\tmp`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -ne 0) { Write-Output ('QUEST LAB TEST FAILED: code ' + $runCode); exit 1 }
exit 0
