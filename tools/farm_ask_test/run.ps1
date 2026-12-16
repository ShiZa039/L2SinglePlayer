# Request harness (F2, owner quiz 14.12: an outgrown item - a paid request to a bot of a fitting level, with a haggle - AiFarmAsk).
# Checks without the game: the choice of the executor (verdict MOBS / QUEST; a session, a request held, a party, a lab bot, a serving
# companion, not free, its own goal - no); the lot of a request (a bot's per-unit WTB lot; a live player's lot never); the haggle (the price a
# piece rounded up, the floor of AiBazaarBot.fill); the book on its own clock (one executor a request, one request an executor, the pin, the
# orders for AiFarm, the term of 6 h, a delivery restarts it, a gone lot); the example 1941 Brigandine Temper on the real kb\*.json; by the
# text of the sources - the hooks in AiBazaarBot and AiFarm, AiFarmAsk imports no core beyond Player; spoiled copies that the text checks
# must catch.
# Compiles the module (src\aibots) and FarmAskTest.java with JDK 27 against server\libs into tools\farm_ask_test\build\classes and runs it in
# tools\farm_ask_test\build\work (copies of kb\*.json in data\aibots\kb). Writes nothing outside tools\farm_ask_test\build.
# The last line: "FARM ASK TEST ALL OK (N)" or "FARM ASK TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\farm_ask_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'FarmAskTest.java')

Write-Output ('compile: module + FarmAskTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'FARM ASK TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- FarmAskTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$javaOut = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.FarmAskTest `"$projectDir`" 2>&1")
$javaCode = $LASTEXITCODE
$javaOut | ForEach-Object { Write-Output $_ }
$javaOk = @($javaOut | Where-Object { $_ -like '  ok   *' }).Count
$javaBad = @($javaOut | Where-Object { $_ -like '  FAIL *' }).Count
if (($javaCode -eq 0) -and ($javaBad -eq 0) -and ($javaOk -gt 0)) {
	Write-Output ('FARM ASK TEST ALL OK (' + $javaOk + ')')
	exit 0
}
Write-Output ('FARM ASK TEST FAILED (code ' + $javaCode + ', ' + $javaBad + ' failed, ' + $javaOk + ' ok)')
exit 1
