# Dynamic bots harness (owner quiz 14.12 evening): //aibot dynamic <total> <max per batch> <hours> <min step minutes> [now] - new bots
# over time by a plan that survives a restart (data\aibots\dynamic.json).
# Checks the pure plan AiDynamic on its own clock (sizes, sum, gaps, window, seed, refusal, dissolving, catch-up, the round of the 31
# callings across batches and a restart, the file, broken files, stop) and the wiring in AiBotManager by the source text, with spoiled
# copies that must fail. No game, no database, no KB.
# Compiles the module (src\aibots) and DynamicTest.java with JDK 27 against server\libs into tools\dynamic_test\build\classes
# and runs it from tools\dynamic_test\build\work (an empty folder). Writes nothing outside tools\dynamic_test\build.
# The last line: "DYNAMIC TEST ALL OK (N)" or "DYNAMIC TEST FAILED: ...".
# Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\dynamic_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'DynamicTest.java')

Write-Output ('compile: module + DynamicTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'DYNAMIC TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- DynamicTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx512m -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.DynamicTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('DYNAMIC TEST FAILED: code ' + $runCode)
exit 1
