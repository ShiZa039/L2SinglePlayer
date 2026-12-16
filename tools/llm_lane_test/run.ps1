# LLM lane harness (Core 28.11; owner quiz 14.12 evening - the second slot of the chat model): the background jobs of life.ini
# ChatLaneJobs on the chat model against tools\llm_lane_test\fake_llm.py started here on two free ports of our own (never 8080 / 8081 -
# the owner's models) and stopped by its own PID. ChatLaneJobsTest checks: with 1 slot (GET /props total_slots), with ParallelJobs
# false or a failed /props - the old way (a job waits for a free and quiet chat lane, a player's line aborts it); with 2 slots and
# ParallelJobs true - it runs at once beside the chat, is not aborted, one at a time, ChatJobsPerMinute; the pure rules of AiLlmSlots;
# the text of llm\run_4b.bat (-np %SLOTS4%, --kv-unified, slots_4b.txt) and llm\start_llm.bat. No game, no database, no KB.
# Compiles the module (src\aibots) and ChatLaneJobsTest.java with JDK 27 against server\libs into tools\llm_lane_test\build\classes
# and runs it from tools\llm_lane_test\build\work (writes data\aibots\life.ini there). Writes nothing outside tools\llm_lane_test\build.
# The last line: "LLM LANE TEST ALL OK (N)" or "LLM LANE TEST FAILED: ..." / "LLM LANE TEST NOT EVALUATED: ...".
# Exit code 0 = all ok, 1 = a failure, 2 = not evaluated (no python, no free port, the fake did not start).
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\llm_lane_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'ChatLaneJobsTest.java')

Write-Output ('compile: module + ChatLaneJobsTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'LLM LANE TEST FAILED: does not compile'; exit 1 }

$pyExe = $null
$pyCmd = Get-Command python -ErrorAction SilentlyContinue
if ($pyCmd)
{
	try
	{
		$pyOut = & $pyCmd.Source -c "print(1)"
		if (($LASTEXITCODE -eq 0) -and ("$pyOut".Trim() -eq '1')) { $pyExe = $pyCmd.Source }
	}
	catch
	{
		$pyExe = $null
	}
}
if ($null -eq $pyExe) { Write-Output 'LLM LANE TEST NOT EVALUATED: python not found'; exit 2 }

$chatPort = 0
$lifePort = 0
try
{
	$listenChat = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback, 0)
	$listenLife = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback, 0)
	$listenChat.Start()
	$listenLife.Start()
	$chatPort = $listenChat.LocalEndpoint.Port
	$lifePort = $listenLife.LocalEndpoint.Port
	$listenChat.Stop()
	$listenLife.Stop()
}
catch
{
	$chatPort = 0
}
if (($chatPort -le 0) -or ($lifePort -le 0) -or (@(8080, 8081) -contains $chatPort) -or (@(8080, 8081) -contains $lifePort))
{
	Write-Output ('LLM LANE TEST NOT EVALUATED: no free ports of our own (' + $chatPort + ', ' + $lifePort + ')')
	exit 2
}

$fakeScript = Join-Path $PSScriptRoot 'fake_llm.py'
$fakeOut = Join-Path $buildDir 'fake_llm_out.log'
$fakeErr = Join-Path $buildDir 'fake_llm_err.log'
$fakeProc = $null
$runCode = 2
$javaOut = $null
try
{
	$fakeProc = Start-Process -FilePath $pyExe -ArgumentList @("`"$fakeScript`"", $chatPort, $lifePort) -PassThru -NoNewWindow -RedirectStandardOutput $fakeOut -RedirectStandardError $fakeErr
	$fakeUp = $false
	for ($i = 0; ($i -lt 50) -and (-not $fakeUp) -and (-not $fakeProc.HasExited); $i++)
	{
		Start-Sleep -Milliseconds 200
		try
		{
			$health = Invoke-WebRequest -UseBasicParsing -Uri ('http://127.0.0.1:' + $chatPort + '/health') -TimeoutSec 2
			$fakeUp = $health.StatusCode -eq 200
		}
		catch
		{
			$fakeUp = $false
		}
	}
	if (-not $fakeUp)
	{
		Write-Output ('LLM LANE TEST NOT EVALUATED: the fake llama-server did not start (' + $fakeErr + ')')
	}
	else
	{
		Write-Output ('fake llama-server pid ' + $fakeProc.Id + ' on ' + $chatPort + ' / ' + $lifePort)
		# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
		$classPath = "$classDir;$libs"
		$javaLog = Join-Path $buildDir 'java_stderr.log'
		Write-Output '--- ChatLaneJobsTest'
		Push-Location $workDir
		try
		{
			# stderr of java (the module's log lines) goes to a file - shown by its path on a failure. The output is printed after the
			# fake is stopped, so the verdict stays the last line.
			$javaOut = @(cmd /c "`"$javaExe`" -Xmx512m -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.ChatLaneJobsTest $chatPort $lifePort `"$projectDir`" 2>`"$javaLog`"")
			$runCode = $LASTEXITCODE
		}
		finally
		{
			Pop-Location
		}
		if ($runCode -ne 0) { Write-Output ('stderr of ChatLaneJobsTest: ' + $javaLog) }
	}
}
finally
{
	if (($null -ne $fakeProc) -and (-not $fakeProc.HasExited))
	{
		Stop-Process -Id $fakeProc.Id -Force
		Write-Output ('fake llama-server pid ' + $fakeProc.Id + ' stopped')
	}
}
if ($null -ne $javaOut) { $javaOut | ForEach-Object { Write-Output $_ } }
if ($runCode -eq 0) { exit 0 }
if ($runCode -eq 2) { exit 2 }
Write-Output ('LLM LANE TEST FAILED: code ' + $runCode)
exit 1
