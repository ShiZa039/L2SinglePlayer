# Clan academy harness (ADR-0058, owner quiz 13.12): the pure rules of the academy - the rank by the sub-unit, which parts of the
# clan's life a pupil takes (no shares, loans, raids, sieges, wars, votes, officer posts, errands, duties; the chat and the help),
# how a pupil left the academy (graduated at the 2nd profession / expelled / nothing) - and the wiring by the text of src\aibots
# (read only; the project root is found upwards from the harness classes).
# Compiles the module (src\aibots) and ClanAcademyTest.java with JDK 27 against server\libs into tools\clan_academy_test\build and
# runs it; no game, no database, no KB. Writes nothing outside tools\clan_academy_test\build.
# The last line: "CLAN ACADEMY TEST ALL OK (N)" or "CLAN ACADEMY TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\clan_academy_test\build'
$classDir = Join-Path $buildDir 'classes'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'ClanAcademyTest.java')

Write-Output ('compile: module + ClanAcademyTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'CLAN ACADEMY TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- ClanAcademyTest'
# stderr of java (the core's log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.ClanAcademyTest 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -ne 0) { Write-Output ('CLAN ACADEMY TEST FAILED: code ' + $runCode); exit 1 }
exit 0
