# The bots ordered from the launcher (ADR-2015, owner quizzes 29.12): src\aibots\AiPopulation.java and AiDynamic.within. Checks without
# the game: every order in every state of the world, the bounds of the numbers, broken files, "only with a live player", no second plan
# after a break at any place, the stop, population.json letter by letter, the waves on all paces, the wiring by the text of the sources
# with spoiled copies. Then spoiled copies of AiPopulation.java are compiled and run: each must fail.
# Compiles the module (src\aibots) and PopulationTest.java into <build>\classes and runs it in <build>\work.
# -DepsRoot: the folder with tools\jdk-27* and server\libs (a worktree has none) - the project by default.
# -BuildDir: an absent or empty folder, or the one of an earlier run - tools\population_test\build by default.
# -Table: writes tools\population_test\waves_table.txt anew instead of the checks (a line: "<rest> <wave> <waves>"; the launcher checks its
#         own copy of the formula by the same file). A plain run compares the file with the module.
# The last line: "POPULATION TEST ALL OK (N)" or "POPULATION TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '', [string]$BuildDir = '', [switch]$Table)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
if (-not $BuildDir) { $BuildDir = Join-Path $PSScriptRoot 'build' }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('POPULATION TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('POPULATION TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$classDir = Join-Path $BuildDir 'classes'
$workDir = Join-Path $BuildDir 'work'
$srcDir = Join-Path $BuildDir 'src' # A copy taken at the start: the sources may change during the run.
$tableFile = Join-Path $PSScriptRoot 'waves_table.txt'

foreach ($ownDir in $classDir, $workDir, $srcDir)
{
	if (Test-Path $ownDir) { Remove-Item -Recurse -Force $ownDir }
	New-Item -ItemType Directory -Force $ownDir | Out-Null
}
Copy-Item (Join-Path $projectDir 'src\aibots\*.java') $srcDir

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'PopulationTest.java')
$sourceList = Join-Path $BuildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + PopulationTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'POPULATION TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$classPath = "$classDir;$libs"
$tableWord = if ($Table) { 'table' } else { 'check' }
$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.PopulationTest `"$srcDir`" `"$tableFile`" $tableWord 2>&1")
$runCode = $LASTEXITCODE
if ($Table)
{
	$lines | ForEach-Object { Write-Output $_ }
	exit $runCode
}
$lines | Where-Object { ($_ -like '  ok   *') -or ($_ -like '  FAIL *') -or ($_ -like '--- *') -or ($_ -match 'Exception in|^\s+at .*PopulationTest') } | ForEach-Object { Write-Output $_ }

Write-Output '--- spoiled copies of AiPopulation.java'
$moduleText = [System.IO.File]::ReadAllText((Join-Path $srcDir 'AiPopulation.java')).Replace("`r`n", "`n")
$mutants = @(
	@('the same id is taken again', 'else if (!id.equals(_seen))', 'else'),
	@('a refused order is not seen', '_seen = id.isEmpty() ? _seen : id;', ''),
	@('begins without a live player', '(!arrived && (SOURCE.live() <= 0))', 'false'),
	@('the login of a bot counts', 'if (!bot)', 'if (true)'),
	@('bots that came do not end the waiting', 'else if (_ready && (_bots > 0))', 'else if (false)'),
	@('an order over bots', "else if (_bots > 0)`n", "else if (false)`n"),
	@('bots counted before ready()', "if (_ready)`n", "if (true)`n"),
	@('a plan of its own not known after a break', 'if (_waiting.madeOf(plan))', 'if (false)'),
	@('waiting outlives the plan', "WHY_GM);`n`t`t`t}`n`t`t`t_waiting = null;", "WHY_GM);`n`t`t`t}"),
	@('begins from a state that is not on the disk', ' || !write())', ')'),
	@('a cancel stops the plan of a GM', "else if (mine(plan))`n", "else if (true)`n"),
	@('written on every tick', 'if (there && text.equals(_written))', 'if (false)'),
	@('a broken state takes the order again', '? null : AiData.getString(order, "id", null);', '? null : null;'),
	@('a busy state is taken for none', 'if (!_recalled)', 'if (!_recalled && (_recalled = true))'),
	@('a stop beside a broken state is seen', 'whole(order, "bots", 0, 0) == 0 ? null : ', ''),
	@('the order beside a broken state is not waited for', 'json(text(ORDER))', 'json(orderText())'),
	@('a stop that failed is taken', 'if (!cancel(id, plan))', 'if (!cancel(id, plan) && false)'),
	@('a plan that is not on the disk is not told', '!begun.written()', 'false'),
	@('told for ever', '_ours.unwritten() && planWritten(_ours.startMs())', '_ours.unwritten() && false'),
	@('any dynamic.json is the plan', '"startMs") == startMs;', '"startMs") > 0;'),
	@('501 bots', 'MAX_BOTS = 500;', 'MAX_BOTS = 501;'),
	@('a wave of 0', '"wave", 1, MAX_WAVE', '"wave", 0, MAX_WAVE'),
	@('all bots at once', 'Math.min(first, bots - 1)', 'Math.min(first, bots)'),
	@('a refusal outlives the next order', "_seen = id;`n`t`t_refused = null;", "_seen = id;")
)
foreach ($mutant in $mutants)
{
	$mutantDir = Join-Path $BuildDir 'mutant'
	if (Test-Path $mutantDir) { Remove-Item -Recurse -Force $mutantDir }
	New-Item -ItemType Directory -Force $mutantDir | Out-Null
	$found = $moduleText.Split([string[]]@($mutant[1]), 'None').Count - 1
	$mutantBad = 0
	if ($found -eq 1)
	{
		$mutantFile = Join-Path $mutantDir 'AiPopulation.java'
		[System.IO.File]::WriteAllText($mutantFile, $moduleText.Replace($mutant[1], $mutant[2]))
		& $javacExe -proc:none -nowarn -encoding UTF-8 -d $mutantDir -cp $classPath $mutantFile
		if ($LASTEXITCODE -eq 0)
		{
			$mutantBad = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$mutantDir;$classPath`" org.l2jmobius.gameserver.aibots.PopulationTest `"$srcDir`" `"$tableFile`" states 2>&1" | Where-Object { $_ -like '  FAIL *' }).Count
		}
	}
	$word = if ($mutantBad -gt 0) { '  ok  ' } else { '  FAIL' }
	$verdictLine = "$word spoiled ($($mutant[0])): its place found $found time(s), $mutantBad checks fail"
	Write-Output $verdictLine
	$lines += $verdictLine
}
$okCount = @($lines | Where-Object { $_ -like '  ok   *' }).Count
$badCount = @($lines | Where-Object { $_ -like '  FAIL *' }).Count
if (($runCode -eq 0) -and ($badCount -eq 0) -and ($okCount -gt 0)) { Write-Output ('POPULATION TEST ALL OK (' + $okCount + ')'); exit 0 }
Write-Output ('POPULATION TEST FAILED (code ' + $runCode + ', ' + $badCount + ' failed, ' + $okCount + ' ok)')
exit 1
