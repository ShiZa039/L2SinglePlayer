# Gear fix harness (iteration A, owner quiz 14.12 evening). Checks without the game: the enchant ladder AiEnchantLadder on records (the
# weapon +16, the armor and the jewels +10, up to +3 at once, above only with a copy as high, one by one, the spare after a burn, the spare
# kept, the higher copy worn); "gear the bot cannot put on is not counted" on the trip plan's numbers (AiOutfitFit.raiseByBag with and
# without the unwearable Traveler's Staff); the weapon of the level's grade before the saving for a profession earned by quests
# (AiGearDeal.weaponFirst, AiBrain.planTrip) and the enchant spare in the trip's purchases and as a craft goal, on the real kb\*.json; the
# wiring by the text of the sources and spoiled copies of it.
# Compiles the module (src\aibots) and GearFixTest.java with JDK 27 against server\libs into tools\gear_fix_test\build\classes and runs it
# in tools\gear_fix_test\build\work (copies of kb\*.json in data\aibots\kb). Writes nothing outside tools\gear_fix_test\build.
# The last line: "GEAR FIX TEST ALL OK (N)" or "GEAR FIX TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\gear_fix_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy
# The Mammon / priest multisells (AiSignsTrade: the Sealed A / S jewels and their recipes) - read from the server, copied into the run folder.
$multiSrc = Join-Path $projectDir 'server\game\data\multisell'
$multiCopy = Join-Path $workDir 'data\multisell'
New-Item -ItemType Directory -Force $multiCopy | Out-Null
foreach ($multiId in @('311262504', '311262505', '311262506', '311262507', '311262510', '311262511', '311132501', '500')) {
	$multiFile = Join-Path $multiSrc ($multiId + '.xml')
	if (Test-Path $multiFile) { Copy-Item $multiFile $multiCopy }
	else { Write-Output ('note: no ' + $multiFile + ' (the A / S jewel checks need it)') }
}
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'GearFixTest.java')

Write-Output ('compile: module + GearFixTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'GEAR FIX TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- GearFixTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$javaOut = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.GearFixTest `"$projectDir`" 2>&1")
$javaCode = $LASTEXITCODE
$javaOut | ForEach-Object { Write-Output $_ }
$javaOk = @($javaOut | Where-Object { $_ -like '  ok   *' }).Count
$javaBad = @($javaOut | Where-Object { $_ -like '  FAIL *' }).Count
if (($javaCode -eq 0) -and ($javaBad -eq 0) -and ($javaOk -gt 0)) {
	Write-Output ('GEAR FIX TEST ALL OK (' + $javaOk + ')')
	exit 0
}
Write-Output ('GEAR FIX TEST FAILED (code ' + $javaCode + ', ' + $javaBad + ' failed, ' + $javaOk + ' ok)')
exit 1
