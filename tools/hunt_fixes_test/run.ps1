# Hunt fixes harness (ADR-0055, owner report and quiz 12.12): the hands of a cursed weapon holder, the escape to town (no autoplay
# while reading, the reading repeated, where SoE / unstuck lands - on the real datapack kb\source\datapack.zip and kb\travel.json),
# no quarrel over a place below level 12 and in a peace zone, the hunt not in a heap, the consent to a clan's offer.
# Compiles the module (src\aibots) and HuntFixesTest.java with JDK 27 against server\libs into tools\hunt_fixes_test\build and runs
# it; no game, no database, no geodata. Writes nothing outside tools\hunt_fixes_test\build. The project root goes as the argument:
# the wiring is checked by the text of src\aibots. The last line: "HUNT FIXES TEST ALL OK (N)" or "HUNT FIXES TEST FAILED (...)".
# Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\hunt_fixes_test\build'
$classDir = Join-Path $buildDir 'classes'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'HuntFixesTest.java')

Write-Output ('compile: module + HuntFixesTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'HUNT FIXES TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- HuntFixesTest'
# stderr of java (the core's log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.HuntFixesTest `"$projectDir`" 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -eq 0) { exit 0 }
Write-Output ('HUNT FIXES TEST FAILED: code ' + $runCode)
exit 1
