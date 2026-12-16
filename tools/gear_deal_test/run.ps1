# Gear deal harness (G1b, owner 14.12: the D and C grade craft too; buy or craft by the prices; the GM shop on / off; the D sets of the
# merchants). Checks without the game: the rule AiGearDeal.decide on numbers (every way, the shop open / closed, affordable or not, "no
# price" -1 is not 0, ties, one way a piece); on the real kb\*.json - a fighter of Lv 25 in No grade and a mage of Lv 45 in D with the GM
# shop open and closed (the GM shop where it is not dearer than the craft; a merchant with a spawn for the D pieces he sells; a craft for
# the rest and for the C pieces), AiCraft.candidates gives D / C goals only for crafted pieces, one way a slot in AiBrain.planTrip, the
# B+ rules unchanged; by the text of the sources - no MIN_GRADE, GRADE_B where B is meant, AiCraftGrade / AiGearDeal import no core, the
# purchase only through AiSocial.buyFromNpc; and spoiled copies of the sources that the text checks must catch.
# Compiles the module (src\aibots) and GearDealTest.java with JDK 27 against server\libs into tools\gear_deal_test\build\classes and runs
# it in tools\gear_deal_test\build\work (copies of kb\*.json in data\aibots\kb). Writes nothing outside tools\gear_deal_test\build.
# The last line: "GEAR DEAL TEST ALL OK (N)" or "GEAR DEAL TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\gear_deal_test\build'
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
$sources += (Join-Path $PSScriptRoot 'GearDealTest.java')

Write-Output ('compile: module + GearDealTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'GEAR DEAL TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- GearDealTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$javaOut = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.GearDealTest `"$projectDir`" 2>&1")
$javaCode = $LASTEXITCODE
$javaOut | ForEach-Object { Write-Output $_ }
$javaOk = @($javaOut | Where-Object { $_ -like '  ok   *' }).Count
$javaBad = @($javaOut | Where-Object { $_ -like '  FAIL *' }).Count
if (($javaCode -eq 0) -and ($javaBad -eq 0) -and ($javaOk -gt 0)) {
	Write-Output ('GEAR DEAL TEST ALL OK (' + $javaOk + ')')
	exit 0
}
Write-Output ('GEAR DEAL TEST FAILED (code ' + $javaCode + ', ' + $javaBad + ' failed, ' + $javaOk + ' ok)')
exit 1
