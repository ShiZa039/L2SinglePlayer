# Luxury Shop goods harness (T1 / T3, owner quiz 14.12: Mana Potion, Greater CP Potion and the crystals D - S in the Luxury Shop of
# Giran while the GM shop is closed; auto price = the reference price x 1.5 x sqrt(the adena rate), up to three significant figures).
# Checks without the game: the defaults of data\aibots\traders.json, the auto price at the adena rates 0.5 / 1 / 5 / 25 / 100, the
# thresholds and refusals, the file there and back, a broken file not written over, the counter of the bots with the GM shop open and
# closed, the Market cap at the Luxury price, readers against a writer; by the text of the sources - the script LuxuryGoods buys only by
# AiTraders.buy, AiTraders calls no core, AiMultisell.gmPrice goes to AiTraders.price while closed, the overlay 30098.htm is the stock
# file plus one link; and spoiled copies of the sources that the text rules must catch.
# Compiles the module (src\aibots), the datapack script LuxuryGoods and TradersTest.java with JDK 27 against server\libs into
# tools\traders_test\build\classes and runs it from tools\traders_test\build\work (a fresh folder: data\aibots\kb is a copy of kb\*.json,
# life.ini and traders.json are written there). Reads server\game\data\html\merchant\30098.htm (the stock window) only. Writes nothing
# outside tools\traders_test\build.
# The last line: "TRADERS TEST ALL OK (N)" or "TRADERS TEST FAILED: ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\traders_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$scriptFile = Join-Path $projectDir 'src\datapack\scripts\custom\LuxuryGoods\LuxuryGoods.java'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item -Path (Join-Path $projectDir 'kb\*.json') -Destination $kbCopy
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += $scriptFile
$sources += (Join-Path $PSScriptRoot 'TradersTest.java')

Write-Output ('compile: module + LuxuryGoods + TradersTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'TRADERS TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- TradersTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log lines) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.TradersTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('TRADERS TEST FAILED: code ' + $runCode)
exit 1
