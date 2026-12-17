# Perf harness (12.12, ADR-0054, owner quiz "only exact fixes"): the CPU fixes change no result.
#  - AiRoutes: the walking fields after the change (the table of edge costs, the fast refusal of far points, the cache of fields)
#    are the same numbers, bit for bit, as the search before it - on the real road graph kb\routes.json with the live road edits
#    and traps (copies of server\game\data\aibots\route_edits.json and learned_routes.json, when they are there; only read);
#    the cache: who gets in, the limit, the stamp after a trap / a reload of the roads / of the KB, readers against a writer.
#  - AiSocial: the cells of the NPC index (an NPC within the range is always in a searched cell).
#  - AiLife: the story turn. The launcher llm\start_llm.bat: the 8B only with llm\use_8b.txt (by text).
# Compiles the module (src\aibots) and PerfTest.java with JDK 27 against server\libs into tools\perf_test\build\classes and runs it
# from tools\perf_test\build\work (a copy of kb\*.json in data\aibots\kb there). Writes nothing outside tools\perf_test\build.
# No game, no database, no datapack. About a minute. Stop the game server first: the compile and the run take the whole CPU.
# The last line: "PERF TEST ALL OK, N" or "PERF TEST FAILED: ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\perf_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbWork = Join-Path $workDir 'data\aibots\kb'
$liveDir = Join-Path $projectDir 'server\game\data\aibots'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $kbWork | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbWork
foreach ($liveName in @('route_edits.json', 'learned_routes.json'))
{
	$liveFile = Join-Path $liveDir $liveName
	if (Test-Path -LiteralPath $liveFile)
	{
		Copy-Item -LiteralPath $liveFile (Join-Path $workDir 'data\aibots')
		Write-Output ('live copy: ' + $liveName)
	}
}
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'PerfTest.java')

Write-Output ('compile: module + PerfTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'PERF TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- PerfTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.PerfTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('PERF TEST FAILED: code ' + $runCode)
exit 1
