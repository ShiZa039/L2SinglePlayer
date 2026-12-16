# GM shop switch harness (G1a, owner 14.12: life.ini GmShop closes the whole GM shop - for the bots and the live player).
# Checks without the game: the key (default true, true / false / garbage / a missing key, any case), the gates on pure functions with the
# shop closed and open (AiGmShop.open / sellsGear / sellers, AiBrain.isGmShopItem / gmBotPrice, AiMultisell.gmPrice -> -1, the Market cap
# AiBazaar.gmCapped / gmWorth does not cut while closed), the remembered places of the NPC, when a sync is due; by the text of the
# sources - the literal 50100 and the gmShop() calls only in the white list of files, the sync after reading life.ini and in
# //aibot reload, AiGmShop imports no core, the LiveServer script keeps the place before it skips the spawn; and spoiled copies of
# the sources that the text checks must catch.
# Compiles the module (src\aibots) and GmShopTest.java with JDK 27 against server\libs into tools\gm_shop_test\build\classes and runs it
# from tools\gm_shop_test\build\work (an empty folder: life.ini is written there). Writes nothing outside tools\gm_shop_test\build.
# The last line: "GM SHOP TEST ALL OK (N)" or "GM SHOP TEST FAILED: ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\gm_shop_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'GmShopTest.java')

Write-Output ('compile: module + GmShopTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'GM SHOP TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- GmShopTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log lines) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.GmShopTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('GM SHOP TEST FAILED: code ' + $runCode)
exit 1
