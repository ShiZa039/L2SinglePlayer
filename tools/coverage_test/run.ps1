# Coverage of the walkable world by the road graph and check of the graph edges (offline, ADR-0059 decision 5), on the real geodata
# (server\game\data\geodata) and the KB with the road edits (server\game\data\aibots).
# Compiles the module (src\aibots) and tools\coverage_test\*.java with JDK 27 against server\libs into tools\coverage_test\build, runs
# CoverageTest from server\game (java -Xmx5g).
#   -Mode coverage|edges|all   what to run (default all)
#   -Regions "22_22,20_18"     only these map squares (a quick measure); default - every square with geodata
#   -Near 3000                 walk distance (world units) from a road node that counts as covered
#   -Publish                   after a good run copy the reports into server\game\data\aibots\reports (temporary file + move)
#   -SelfTest                  only the self-test on synthetic data (no geodata, no KB, no server check)
# Reports: tools\coverage_test\out\coverage.json, tools\coverage_test\out\edges.json. The last lines: "COVERAGE DONE ..." and / or
# "EDGES DONE ...", self-test: "COVERAGE SELFTEST ALL OK (N)"; an error: "COVERAGE TEST FAILED: why". Exit code 0 = finished, 1 = failed.
# A heavy run is refused while the game server listens on 127.0.0.1:7777 (here and again in Java). Nothing under server\ is written
# except server\game\data\aibots\reports with -Publish; the reports are new files only, so there is nothing to undo besides deleting them.
param(
	[ValidateSet('coverage', 'edges', 'all')][string]$Mode = 'all',
	[string]$Regions = '',
	[int]$Near = 3000,
	[switch]$Publish,
	[switch]$SelfTest
)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\coverage_test\build'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$gameDir = Join-Path $projectDir 'server\game'
$geoDir = Join-Path $gameDir 'data\geodata'
$outDir = Join-Path $projectDir 'tools\coverage_test\out'
$datapackZip = Join-Path $projectDir 'kb\source\datapack.zip'
$areasFile = Join-Path $PSScriptRoot 'areas.json'
$reportsDir = Join-Path $gameDir 'data\aibots\reports'

function Test-L2GamePort
{
	param([int]$Port)
	$client = New-Object System.Net.Sockets.TcpClient
	try
	{
		$pending = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
		if (-not $pending.AsyncWaitHandle.WaitOne(1000)) { return $false }
		$client.EndConnect($pending)
		return $true
	}
	catch
	{
		return $false
	}
	finally
	{
		$client.Close()
	}
}

if (-not $SelfTest)
{
	if (Test-L2GamePort -Port 7777)
	{
		Write-Output 'COVERAGE TEST FAILED: the game server is running (127.0.0.1:7777 listens) - stop it, then run again'
		exit 1
	}
	foreach ($key in ($Regions -split ','))
	{
		$trimmed = $key.Trim()
		if (($trimmed -ne '') -and ($trimmed -notmatch '^\d+_\d+$'))
		{
			Write-Output ('COVERAGE TEST FAILED: -Regions takes map squares like 22_22, got ' + $trimmed)
			exit 1
		}
	}
	foreach ($need in @($geoDir, $datapackZip, $areasFile))
	{
		if (-not (Test-Path $need))
		{
			Write-Output ('COVERAGE TEST FAILED: missing ' + $need)
			exit 1
		}
	}
}

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $buildDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += @(Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName })

Write-Output ('compile: module + coverage harness (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $buildDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'COVERAGE TEST FAILED: does not compile'; exit 1 }

$classPath = "$buildDir;$libs"
if ($SelfTest)
{
	$javaArgs = '--selftest'
	$heap = '-Xmx512m'
}
else
{
	$javaArgs = '--geodata "' + $geoDir + '" --out "' + $outDir + '" --datapack "' + $datapackZip + '" --areas "' + $areasFile + '" --mode ' + $Mode + ' --near ' + $Near
	if ($Regions.Trim() -ne '') { $javaArgs += ' --regions ' + ($Regions -replace '\s', '') }
	if ($Publish) { $javaArgs += ' --publish "' + $reportsDir + '"' }
	$heap = '-Xmx5g'
}
Write-Output ('--- CoverageTest (from ' + $gameDir + ')')
Push-Location $gameDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" $heap -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.CoverageTest $javaArgs 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('COVERAGE TEST FAILED: code ' + $runCode)
exit 1
