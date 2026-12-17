# Manor seed harness (ADR-0058, run 12.12, owner quiz 13.12): the pure rules of the manor loop - the needed seed, the spare ones,
# what the warehouse gives back, what is bought, the Harvester, the Market's price and "the Market or the castle" - the contract of
# AiManor.marketSeeds / seedAsk and the wiring of AiManor / AiBag by the text of src\aibots.
# Compiles the module (src\aibots) and ManorSeedTest.java with JDK 27 against server\libs into tools\manor_seed_test\build and runs
# it; no game, no database, no KB, no manor data. Writes nothing outside tools\manor_seed_test\build.
# The last line: "MANOR SEED TEST ALL OK (N)" or "MANOR SEED TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\manor_seed_test\build'
$classDir = Join-Path $buildDir 'classes'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'ManorSeedTest.java')

Write-Output ('compile: module + ManorSeedTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'MANOR SEED TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- ManorSeedTest'
# stderr of java (the core's log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.ManorSeedTest 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('MANOR SEED TEST FAILED: code ' + $runCode); exit 1 }
exit 0
