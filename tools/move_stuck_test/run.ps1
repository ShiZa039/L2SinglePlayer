# Move stuck harness (E10 step 3, live walk fixes in AiMove): stalls in a row at one goal and one place are one stuck episode until
# the bot walks farther than the radius or takes another goal (at most MAX_FAILURES stalls in one); the STUCK line tail with the
# check of the current hop; the road point a way round aggressive monsters comes back to (never behind); a danger search with no path
# keeps the road. Checks the pure rules of AiMove on their own clock and coordinates and the wiring by the source text, with damaged
# copies of that text the sentinels must catch. No game, no database, no KB, no geodata.
# Compiles the module (src\aibots) and MoveStuckTest.java with JDK 27 against server\libs into tools\move_stuck_test\build\classes
# and runs it from tools\move_stuck_test\build\work (an empty folder). Writes nothing outside tools\move_stuck_test\build.
# The last line: "MOVE STUCK TEST ALL OK (N)" or "MOVE STUCK TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\move_stuck_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'MoveStuckTest.java')

Write-Output ('compile: module + MoveStuckTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'MOVE STUCK TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- MoveStuckTest'
Push-Location $workDir
try
{
	# stderr of java is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx512m -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.MoveStuckTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('MOVE STUCK TEST FAILED: code ' + $runCode)
exit 1
