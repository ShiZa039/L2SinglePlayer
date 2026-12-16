# Roads to the goals (E10, step 1): the offline generator, checker and self-test of kb\goal_roads.json.
# Compiles the module (src\aibots) and kb\tools\goalroads\GoalRoadGen.java with JDK 27 against server\libs into
# tools\goal_roads_test\build\classes; the goals and anchors come from kb\tools\kb_goal_roads.py (Python 3) on kb\*.json, the core's
# sql\game (raid / grand bosses) and kb\source\datapack.zip (closed doors, water); the geodata is server\game\data\geodata (only read).
#   -Mode selftest   the seam of AiPath (searchNow against request, the cache of "no path within the budget", door shapes), the hop
#                    rule of generated roads, a repeated build, the file format - on one geodata region (copied into build\geo_small).
#                    Last line "GOAL ROADS SELFTEST ALL OK (N)" or "GOAL ROADS SELFTEST FAILED (...)".
#   -Mode build      the goal roads. -Limit N: only the first N goals plus the three acceptance cases (a trial run), the file stays in
#                    tools\goal_roads_test\out\goal_roads.json; without -Limit the checked file also goes to kb\goal_roads.json.
#                    Report: tools\goal_roads_test\out\goal_roads_report.json (-Publish: a copy into server\game\data\aibots\reports).
#                    Last line "GOAL ROADS DONE goals=N road=N none=N (door=N water=N budget=N nogeo=N island=N other=N) roads=N
#                    hops=N badHops=N time=Ns". Refused while the game server listens on 127.0.0.1:7777.
#   -Mode check      checks kb\goal_roads.json (or -File) hop by hop. Last line "GOAL ROADS CHECK ALL OK (N)" or "... FAILED (...)".
#   -Threads N       search threads (default 8, at most 8);  -Cells N  search budget per search (default 8000000 cells);
#   -HeapGb N        java heap (default 3 + 1.5 x Threads: a search of 8000000 cells keeps ~1-1.2 GB per thread).
# Exit code 0 = finished and good, 1 = failed. Writes only under tools\goal_roads_test (build, out), kb\goal_roads.json (full build)
# and with -Publish server\game\data\aibots\reports\goal_roads_report.json; nothing to undo besides deleting those files.
param(
	[ValidateSet('build', 'check', 'selftest')][string]$Mode = 'selftest',
	[int]$Limit = 0,
	[int]$Threads = 8,
	[int]$Cells = 8000000,
	[int]$HeapGb = 0,
	[string]$File = '',
	[switch]$Publish
)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$outDir = Join-Path $PSScriptRoot 'out'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$genSrc = Join-Path $projectDir 'kb\tools\goalroads\GoalRoadGen.java'
$pyTool = Join-Path $projectDir 'kb\tools\kb_goal_roads.py'
$kbDir = Join-Path $projectDir 'kb'
$geoDir = Join-Path $projectDir 'server\game\data\geodata'
$datapackZip = Join-Path $projectDir 'kb\source\datapack.zip'
$sqlDir = Join-Path $projectDir 'L2J_Mobius\L2J_Mobius_CT_0_Interlude\dist\db_installer\sql\game'
$pinFile = Join-Path $projectDir 'setup\01_core_pin.ps1'
$reportsDir = Join-Path $projectDir 'server\game\data\aibots\reports'
$kbFile = Join-Path $kbDir 'goal_roads.json'
$selfRegion = '22_22'
$selfCells = 2000000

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

function Invoke-L2Java
{
	# Runs the generator; stderr (the core's log lines) is merged into stdout inside cmd. Returns the output lines; $LASTEXITCODE stays.
	param([string]$Heap, [string]$JavaArgs)
	$classPath = "$classDir;$libs"
	return @(cmd /c "`"$javaExe`" -Xmx$Heap -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.GoalRoadGen $JavaArgs 2>&1")
}

function Get-L2PartCount
{
	# "PART <name> OK N" -> N; a FAILED part or no part line -> -1.
	param([string[]]$Lines, [string]$Name)
	foreach ($line in $Lines)
	{
		if ($line -match ('^PART ' + $Name + ' OK (\d+)$')) { return [int]$Matches[1] }
	}
	return -1
}

if ($Threads -lt 1) { $Threads = 1 }
if ($Threads -gt 8) { Write-Output 'GOAL ROADS FAILED: -Threads is at most 8'; exit 1 }
if ($HeapGb -le 0) { $HeapGb = [int][Math]::Ceiling(3 + (1.5 * $Threads)) }
$heapArg = [string]$HeapGb + 'g'
if ($Mode -eq 'build')
{
	if (Test-L2GamePort -Port 7777)
	{
		Write-Output 'GOAL ROADS FAILED: the game server is running (127.0.0.1:7777 listens) - stop it, then run again'
		exit 1
	}
}
foreach ($need in @($geoDir, $datapackZip, $sqlDir, $genSrc, $pyTool))
{
	if (-not (Test-Path $need))
	{
		Write-Output ('GOAL ROADS FAILED: missing ' + $need)
		exit 1
	}
}

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $outDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += $genSrc
Write-Output ('compile: module + GoalRoadGen (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'GOAL ROADS FAILED: does not compile'; exit 1 }

if ($Mode -eq 'selftest')
{
	$selfWork = Join-Path $buildDir 'self_work'
	$geoSmall = Join-Path $buildDir 'geo_small'
	New-Item -ItemType Directory -Force $geoSmall | Out-Null
	Copy-Item -LiteralPath (Join-Path $geoDir ($selfRegion + '.l2j')) -Destination $geoSmall
	Write-Output '--- python self-test'
	$pyLines = @(& python $pyTool selftest | ForEach-Object { [string]$_ })
	$pyLines | ForEach-Object { Write-Output $_ }
	Write-Output ('--- small prepare (region ' + $selfRegion + ')')
	& python $pyTool prepare --kb $kbDir --datapack $datapackZip --sql $sqlDir --out $selfWork --regions $selfRegion --limit 10 --no-cases --pin $pinFile
	if ($LASTEXITCODE -ne 0) { Write-Output 'GOAL ROADS SELFTEST FAILED (small prepare)'; exit 1 }
	Write-Output '--- java self-test'
	$javaLines = Invoke-L2Java -Heap '4g' -JavaArgs ('selftest "' + $geoSmall + '" "' + $selfWork + '" ' + $Threads + ' ' + $selfCells)
	$javaLines | ForEach-Object { Write-Output $_ }
	Write-Output '--- assemble and check of the small file'
	$selfFile = Join-Path $selfWork 'goal_roads.json'
	& python $pyTool assemble --work $selfWork --out $selfFile --report (Join-Path $selfWork 'goal_roads_report.json')
	$assembleCode = $LASTEXITCODE
	$checkLines = Invoke-L2Java -Heap '2g' -JavaArgs ('check "' + $geoSmall + '" "' + $selfFile + '" "' + $selfWork + '"')
	$checkLines | ForEach-Object { Write-Output $_ }
	$parts = @((Get-L2PartCount -Lines $pyLines -Name 'python'), (Get-L2PartCount -Lines $javaLines -Name 'java'), (Get-L2PartCount -Lines $checkLines -Name 'check'))
	$failedParts = @($parts | Where-Object { $_ -lt 0 }).Count
	if (($failedParts -eq 0) -and ($assembleCode -eq 0))
	{
		$total = ($parts | Measure-Object -Sum).Sum
		Write-Output ('GOAL ROADS SELFTEST ALL OK (' + $total + ')')
		exit 0
	}
	Write-Output ('GOAL ROADS SELFTEST FAILED (parts python/java/check: ' + ($parts -join '/') + ', assemble code ' + $assembleCode + ')')
	exit 1
}

if ($Mode -eq 'check')
{
	if ($File -eq '') { $targetFile = $kbFile }
	elseif ([System.IO.Path]::IsPathRooted($File)) { $targetFile = $File }
	else { $targetFile = Join-Path $projectDir $File }
	if (-not (Test-Path $targetFile)) { Write-Output ('GOAL ROADS CHECK FAILED (no file ' + $targetFile + ')'); exit 1 }
	$checkWork = Join-Path $buildDir 'check_work'
	& python $pyTool doors --datapack $datapackZip --out $checkWork
	if ($LASTEXITCODE -ne 0) { Write-Output 'GOAL ROADS CHECK FAILED (doors)'; exit 1 }
	$checkLines = Invoke-L2Java -Heap $heapArg -JavaArgs ('check "' + $geoDir + '" "' + $targetFile + '" "' + $checkWork + '"')
	$checkCode = $LASTEXITCODE
	$checkLines | ForEach-Object { Write-Output $_ }
	if ($checkCode -eq 0) { exit 0 }
	exit 1
}

# build
$workDir = Join-Path $outDir 'work'
if (Test-Path $workDir) { Remove-Item -Recurse -Force $workDir }
$outFile = Join-Path $outDir 'goal_roads.json'
$reportFile = Join-Path $outDir 'goal_roads_report.json'
Write-Output ('--- prepare' + $(if ($Limit -gt 0) { ' (first ' + $Limit + ' goals + the acceptance cases)' } else { ' (all goals)' }))
& python $pyTool prepare --kb $kbDir --datapack $datapackZip --sql $sqlDir --out $workDir --limit $Limit --pin $pinFile
if ($LASTEXITCODE -ne 0) { Write-Output 'GOAL ROADS FAILED: prepare'; exit 1 }
Write-Output ('--- GoalRoadGen build (' + $Threads + ' threads, ' + $Cells + ' cells per search, heap ' + $heapArg + ')')
$buildLines = Invoke-L2Java -Heap $heapArg -JavaArgs ('build "' + $geoDir + '" "' + $workDir + '" ' + $Threads + ' ' + $Cells)
$buildCode = $LASTEXITCODE
$buildLines | ForEach-Object { Write-Output $_ }
if ($buildCode -ne 0) { Write-Output ('GOAL ROADS FAILED: build code ' + $buildCode); exit 1 }
Write-Output '--- assemble'
& python $pyTool assemble --work $workDir --out $outFile --report $reportFile
if ($LASTEXITCODE -ne 0) { Write-Output 'GOAL ROADS FAILED: assemble'; exit 1 }
Write-Output '--- check of the assembled file'
$checkLines = Invoke-L2Java -Heap $heapArg -JavaArgs ('check "' + $geoDir + '" "' + $outFile + '" "' + $workDir + '" --done')
$checkCode = $LASTEXITCODE
if ($checkCode -eq 0)
{
	if ($Limit -le 0)
	{
		$tmpFile = $kbFile + '.tmp'
		Copy-Item -LiteralPath $outFile -Destination $tmpFile -Force
		Move-Item -LiteralPath $tmpFile -Destination $kbFile -Force
		Write-Output ('written ' + $kbFile)
	}
	else
	{
		Write-Output ('trial run: kb\goal_roads.json not written; the file is ' + $outFile)
	}
	if ($Publish)
	{
		New-Item -ItemType Directory -Force $reportsDir | Out-Null
		$tmpReport = Join-Path $reportsDir 'goal_roads_report.json.tmp'
		Copy-Item -LiteralPath $reportFile -Destination $tmpReport -Force
		Move-Item -LiteralPath $tmpReport -Destination (Join-Path $reportsDir 'goal_roads_report.json') -Force
		Write-Output ('published ' + (Join-Path $reportsDir 'goal_roads_report.json'))
	}
}
else
{
	Write-Output 'the check failed: kb\goal_roads.json not written'
}
$checkLines | ForEach-Object { Write-Output $_ }
if ($checkCode -eq 0) { exit 0 }
exit 1
