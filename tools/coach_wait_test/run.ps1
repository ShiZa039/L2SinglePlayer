# Coach wait harness (owner quiz 14.12): a model analysis of the deaths refused by a busy chat model waits instead of being lost -
# at most one per bot, retried from the bot's tick not more often than once per 15 s, dropped after 10 min from its last posting.
# Checks the pure step AiCoach.waitStep on its own clock (both sides of every boundary), the replaced report shifting the deadline,
# and by the source text: the old "not queued" line is gone, AiBot.tick() calls _coach.tick(). No game, no database, no KB.
# Compiles the module (src\aibots) and CoachWaitTest.java with JDK 27 against server\libs into tools\coach_wait_test\build\classes
# and runs it from tools\coach_wait_test\build\work (an empty folder). Writes nothing outside tools\coach_wait_test\build.
# The last line: "COACH WAIT TEST ALL OK (N)" or "COACH WAIT TEST FAILED: ...".
# Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\coach_wait_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'CoachWaitTest.java')

Write-Output ('compile: module + CoachWaitTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'COACH WAIT TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- CoachWaitTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx512m -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.CoachWaitTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('COACH WAIT TEST FAILED: code ' + $runCode)
exit 1
