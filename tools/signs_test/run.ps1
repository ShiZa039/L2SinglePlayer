# Seven Signs harness: SignsWindowTest (Core 01.12 / 01.12b - the guide's window, the dungeon by the working level, the spots of a dungeon
# zone, why an outing ends, the buffs before it, a red name's way) and SignsPartyTest (14.12, the architect's note E - a party of bots
# goes into a dungeon together: the choice by the youngest and the oldest member, the refusals, the order on its own clock, the leader's
# end for all, the pause, the rift never chosen, the wiring by the text of the sources and spoiled copies of them). No game, no database,
# no KB, no datapack.
# Compiles the module (src\aibots) and both tests with JDK 27 against server\libs into tools\signs_test\build\classes and runs them from
# tools\signs_test\build\work (an empty folder: the module's relative data paths point there). Writes nothing outside
# tools\signs_test\build. The last line: "SIGNS PARTY TEST ALL OK (N)" (both tests green) or "SIGNS TEST FAILED: ...".
# Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\signs_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'SignsWindowTest.java')
$sources += (Join-Path $PSScriptRoot 'SignsPartyTest.java')

Write-Output ('compile: module + SignsWindowTest + SignsPartyTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'SIGNS TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
$failed = @()
Push-Location $workDir
try
{
	foreach ($testName in @('SignsWindowTest', 'SignsPartyTest'))
	{
		Write-Output ('--- ' + $testName)
		# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
		cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.$testName `"$srcDir`" 2>&1"
		if ($LASTEXITCODE -ne 0) { $failed += $testName }
	}
}
finally
{
	Pop-Location
}
if ($failed.Count -eq 0)
{
	exit 0 # The last line is SignsPartyTest's own: "SIGNS PARTY TEST ALL OK (N)" (SignsWindowTest's "ALL OK, N" above it).
}
Write-Output ('SIGNS TEST FAILED: ' + ($failed -join ', '))
exit 1
