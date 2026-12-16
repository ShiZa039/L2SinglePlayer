# Shots' kit harness (S, owner quiz 14.12: the GM shop closed - the shots D - S nobody sells are crafted at the Supply Crafter of Giran
# from ore and crystals; the goal's crystals at the Luxury Shop). Checks without the game: the 15 recipes of the shots found by name in
# kb\crafting.json (crafts, shots over, the bag's and the junk's crystals, the fee, the price of a shot by craft, the ticks of CRYSTALLIZE),
# the GM shop open - no kit, closed - the kit and AiCraftChain.leafPrice at the Luxury price, AiBrain.planTrip / tripNeed of a fighter 45
# with a C weapon, the inserts in AiTrip / AiBrain / AiCraftChain by the text of the sources, AiShotKit imports and calls no core, and
# spoiled copies of the sources that the text rules must catch.
# Compiles the module (src\aibots) and ShotKitTest.java with JDK 27 against server\libs into tools\shot_kit_test\build\classes and runs it
# from tools\shot_kit_test\build\work (a fresh folder: data\aibots\kb is a copy of kb\*.json; life.ini and traders.json are written
# there). Writes nothing outside tools\shot_kit_test\build.
# The last line: "SHOT KIT TEST ALL OK (N)" or "SHOT KIT TEST FAILED: ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\shot_kit_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item -Path (Join-Path $projectDir 'kb\*.json') -Destination $kbCopy
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'ShotKitTest.java')

Write-Output ('compile: module + ShotKitTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'SHOT KIT TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- ShotKitTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log lines) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.ShotKitTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('SHOT KIT TEST FAILED: code ' + $runCode)
exit 1
