# Farm harness (F1, owner quiz 14.12: the bots spoil and knock out the recipes, parts and resources of their craft goal - AiFarm).
# Checks without the game: the level rule of the core (AiFarm.gapShare 100 / 82 / 64 / 46 / 28 / 10, a monster older than the bot - 100,
# "fits" at 7 and 8 levels); the verdicts on the real kb\*.json for 1941 Brigandine Temper and 2186 Recipe: Brigandine Tunic at Lv 25 / 40 /
# 47 / 48 / 55 (WAIT, MOBS, ASK as the bot grows), no spoil rows for a bot without Spoil, the ranking and the order of the sources; the
# stock (+25 %, at least 1; a second kit below 100 %; one kit at 100 %; the plan kept with the spare kit); the session on its own clock
# (60 min, the pause of 2 h, the hour of the plain hunt, the early ends, no session in a party); by the text of the sources - the hooks in
# AiHunt, AiFarm imports no core; and spoiled copies of the sources that the text checks must catch.
# Compiles the module (src\aibots) and FarmTest.java with JDK 27 against server\libs into tools\farm_test\build\classes and runs it in
# tools\farm_test\build\work (copies of kb\*.json in data\aibots\kb). Writes nothing outside tools\farm_test\build.
# The last line: "FARM TEST ALL OK (N)" or "FARM TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\farm_test\build'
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
$sources += (Join-Path $PSScriptRoot 'FarmTest.java')

Write-Output ('compile: module + FarmTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'FARM TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- FarmTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$javaOut = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.FarmTest `"$projectDir`" 2>&1")
$javaCode = $LASTEXITCODE
$javaOut | ForEach-Object { Write-Output $_ }
$javaOk = @($javaOut | Where-Object { $_ -like '  ok   *' }).Count
$javaBad = @($javaOut | Where-Object { $_ -like '  FAIL *' }).Count
if (($javaCode -eq 0) -and ($javaBad -eq 0) -and ($javaOk -gt 0)) {
	Write-Output ('FARM TEST ALL OK (' + $javaOk + ')')
	exit 0
}
Write-Output ('FARM TEST FAILED (code ' + $javaCode + ', ' + $javaBad + ' failed, ' + $javaOk + ' ok)')
exit 1
