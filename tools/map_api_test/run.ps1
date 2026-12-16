# Map API harness (ADR-0059, section 8): the paths of the new parts of the map editor (AiMapApi) and their wiring in AiMap - foreign
# paths, POST only for every writing path, the reports by the white list (read as they are, missing, bad names, 32 MB), the bulk delete
# of learned routes and the quest lab command refused before the data, the text of AiMap.java / AiMapApi.java (read only).
# Compiles the module (src\aibots) and MapApiTest.java with JDK 27 against server\libs into tools\map_api_test\build and runs it from
# the empty folder build\work; the reports of the harness are written to build\reports. No game, no database, no KB.
# Writes nothing outside tools\map_api_test\build.
# The last line: "MAP API TEST ALL OK (N)" or "MAP API TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\map_api_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$reportDir = Join-Path $buildDir 'reports'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
New-Item -ItemType Directory -Force $reportDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'MapApiTest.java')

Write-Output ('compile: module + MapApiTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'MAP API TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- MapApiTest'
Push-Location $workDir
try
{
	# stderr of java (the core's log lines) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.MapApiTest `"$srcDir`" `"$reportDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -ne 0) { Write-Output ('MAP API TEST FAILED: code ' + $runCode); exit 1 }
exit 0
