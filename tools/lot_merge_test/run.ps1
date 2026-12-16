# Lot merge harness (ADR-0058, owner quiz 13.12: "only merge the lots" - one lot an item on the Market): the pure core of the merge
# AiBazaar.planMerge on the cases of the run 12.12 (Stem in five lots, a lot with an offer, a mixed lot, crosswise items, a lot that
# empties and one that does not) and the wiring of AiBazaarBot.list / AiBazaar.topUp / AiBazaar.mergeStacks by the text of src\aibots.
# Compiles the module (src\aibots) and LotMergeTest.java with JDK 27 against server\libs into tools\lot_merge_test\build and runs it;
# no game, no database, no KB. Writes nothing outside tools\lot_merge_test\build.
# The last line: "LOT MERGE TEST ALL OK (N)" or "LOT MERGE TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\lot_merge_test\build'
$classDir = Join-Path $buildDir 'classes'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'LotMergeTest.java')

Write-Output ('compile: module + LotMergeTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'LOT MERGE TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- LotMergeTest'
# stderr of java is merged into stdout inside cmd - nothing is swallowed.
cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.LotMergeTest 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('LOT MERGE TEST FAILED: code ' + $runCode); exit 1 }
exit 0
