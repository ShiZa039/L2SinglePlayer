# Checks two functions of the setup scripts on temporary files - without running the steps themselves:
#   Read-L2Text        (setup\00_wizard.ps1) - reads a file another program is writing; $null when it cannot be read at all;
#   Update-L2HostsFile (setup\03_client.ps1) - rewrites a hosts file: adds / removes the project's lines, keeps the other bytes;
#   Get-L2DbUrl        (setup\05_admin.ps1)  - host, port and database of the URL line of Database.ini (made-up text, no real file);
#   Sync-L2BotSources  (setup\09_build_bots.ps1) - mirrors the bot sources into the Mobius tree: copies them, removes a stale .java,
#                      keeps other files, an empty src removes nothing (temporary folders, not the real tree).
# 02.12 (installer fixes, package I1 - an honest end of a step):
#   parsed - every catch of setup\NN*.ps1 that writes FAILED ends with exit 1 (or sets a flag the script ends with "if ($flag) { exit 1 }");
#            steps 14 / 15 have the four end lines (FINISHED, FAILED, UNDO FINISHED, UNDO FAILED), step 16 two; step 01 checks the Ant
#            exit code and the build zip; every .bat that starts a numbered step says FAILED by "if errorlevel 1" (FINISHED only in its
#            else, no ( ) and no %~dp0 in an echo inside a block);
#   run    - copies of step 06 (no geodata_src, only .l2d, only L2OFF, one .l2j) and step 12 (a stand-in kb\tools\l2db_import.py that
#            exits 1 / 0; skipped without Python 3) in temporary project folders: the exit code and the last end line of the log.
# The functions are taken from the scripts as they are (parsed, the body turned into a script block) - the steps are not started,
# the real hosts file and the Mobius tree are not touched. Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\SetupFilesTest.ps1
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$Work = Join-Path $env:TEMP ("l2setuptest_" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$script:Checks = 0
$script:Failed = 0
$script:LogLines = @()
function Log($m) { $script:LogLines += "$m" }
function Check($title, [bool]$ok) {
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}
# The body of a function of a script file as a script block (the function must declare its parameters with param()).
function Get-Body($scriptFile, $functionName) {
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }
  $fn = $ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1
  if (-not $fn) { throw "No function $functionName in $scriptFile" }
  return $fn.Body.GetScriptBlock()
}
function Same($left, $right) {
  if ($left.Length -ne $right.Length) { return $false }
  for ($i = 0; $i -lt $left.Length; $i++) { if ($left[$i] -ne $right[$i]) { return $false } }
  return $true
}
# The parsed tree of a script file (a script that does not parse stops the harness).
function Get-Tree($scriptFile) {
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }
  return $ast
}
# A catch ends the process with code 1: its last statement is exit 1, or (steps 22, 23 dispose a lock first) it sets a flag to $true
# and the script ends with if ($flag) { exit 1 } after it.
function Test-ExitOne($catchNode, $tree) {
  $last = @($catchNode.Body.Statements) | Select-Object -Last 1
  if (($last -is [System.Management.Automation.Language.ExitStatementAst]) -and $last.Pipeline -and ($last.Pipeline.Extent.Text -eq '1')) { return $true }
  foreach ($assign in @($catchNode.Body.Statements | Where-Object { ($_ -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($_.Left -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($_.Right.Extent.Text -eq '$true') })) {
    $flagName = '$' + $assign.Left.VariablePath.UserPath
    $tail = @($tree.EndBlock.Statements | Where-Object { ($_ -is [System.Management.Automation.Language.IfStatementAst]) -and ($_.Extent.StartOffset -gt $catchNode.Extent.EndOffset) -and ($_.Clauses.Count -eq 1) -and ($_.Clauses[0].Item1.Extent.Text -eq $flagName) -and ($_.Clauses[0].Item2.Extent.Text -match '^\{\s*exit 1\s*\}$') })
    if ($tail.Count -gt 0) { return $true }
  }
  return $false
}
# The ( ... ) block of every line of a .bat: '' outside, 'errorlevel' inside "if errorlevel 1 (", 'else-errorlevel' in its ") else (",
# 'other' / 'else-other' in any other block. A line that opens or closes a block gets the block around it.
function Get-BatBlocks($batRows) {
  $stack = New-Object 'System.Collections.Generic.List[string]'
  $kinds = New-Object 'System.Collections.Generic.List[string]'
  foreach ($batRow in $batRows) {
    $line = $batRow.Trim()
    $current = if ($stack.Count -gt 0) { $stack[$stack.Count - 1] } else { '' }
    $kinds.Add($current)
    if ($line -match '^\)\s*else\s*\($') {
      if ($stack.Count -gt 0) { $stack.RemoveAt($stack.Count - 1) }
      $stack.Add('else-' + $(if ($current) { $current } else { 'other' }))
    } elseif ($line -match '^\)') {
      if ($stack.Count -gt 0) { $stack.RemoveAt($stack.Count - 1) }
    } elseif (($line -notmatch '^(?i)echo[ .]') -and ($line -match '\($')) {
      $stack.Add($(if ($line -match '^(?i)if errorlevel 1 \($') { 'errorlevel' } else { 'other' }))
    }
  }
  return ,$kinds.ToArray()
}
# A copy of a step in <projectRoot>\setup (the step finds its project from $PSScriptRoot), with setup\logs as the .bat makes it.
function New-StepCopy($projectRoot, $stepFileName) {
  New-Item -ItemType Directory -Force -Path (Join-Path $projectRoot 'setup\logs') | Out-Null
  $copyPath = Join-Path $projectRoot "setup\$stepFileName"
  Copy-Item -LiteralPath (Join-Path $Root "setup\$stepFileName") -Destination $copyPath -Force
  return $copyPath
}
# Runs a step copy the way its .bat does; the exit code, the last end line of its log (as the wizard reads it) and the log text.
function Invoke-StepCopy($stepPath, $stepLog) {
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $null = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $stepPath 2>&1 | Out-String
  $stepCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  $logText = if (Test-Path -LiteralPath $stepLog) { [IO.File]::ReadAllText($stepLog) } else { '' }
  $ends = [regex]::Matches($logText, 'SETUP \d+\w*(?: UNDO)? (?:FINISHED|FAILED)[^\r\n]*')
  $lastEnd = if ($ends.Count -gt 0) { $ends[$ends.Count - 1].Value } else { '' }
  return @{ Code = $stepCode; End = $lastEnd; Text = $logText }
}

try {
  $readText = Get-Body (Join-Path $Root 'setup\00_wizard.ps1') 'Read-L2Text'
  $editHosts = Get-Body (Join-Path $Root 'setup\03_client.ps1') 'Update-L2HostsFile'
  $ascii = [Text.Encoding]::ASCII
  $marker = '# L2_Bot_Build local server'
  $names = @('l2authd.lineage2.com', 'l2testauthd.lineage2.com')

  "== Read-L2Text"
  $busy = Join-Path $Work 'step.log'
  [IO.File]::WriteAllText($busy, "line one`r`nSETUP 01 FINISHED`r`n")
  # A writer the way cmd.exe redirection holds a log: write access, others may only read.
  $writer = New-Object IO.FileStream($busy, [IO.FileMode]::Open, [IO.FileAccess]::Write, [IO.FileShare]::Read)
  $plainFails = $false
  try { [void][IO.File]::ReadAllText($busy) } catch { $plainFails = $true }
  Check 'a log held by a writer: the old ReadAllText fails (the bug is reproduced)' $plainFails
  $text = & $readText $busy
  Check 'a log held by a writer: Read-L2Text returns its text' ("$text".Contains('SETUP 01 FINISHED'))
  $writer.Dispose()
  $locked = New-Object IO.FileStream($busy, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  $text = & $readText $busy
  Check 'a file held exclusively: $null, no exception' ($null -eq $text)
  $locked.Dispose()
  Check 'a missing file: $null' ($null -eq (& $readText (Join-Path $Work 'none.log')))
  Check 'an empty path: $null' ($null -eq (& $readText ''))
  $utf = Join-Path $Work 'utf.log'
  [IO.File]::WriteAllText($utf, ([string][char]0x0428 + [char]0x0430 + [char]0x0433), (New-Object Text.UTF8Encoding($false)))
  Check 'UTF-8 text is read as UTF-8' ((& $readText $utf) -eq ([string][char]0x0428 + [char]0x0430 + [char]0x0433))

  "== Update-L2HostsFile"
  $hosts = Join-Path $Work 'hosts'
  # A hosts file with bytes above 127 in a comment (a Cyrillic comment in cp1251) and no line end at the end.
  $original = [byte[]]($ascii.GetBytes("# Copyright (c) 1993-2009 Microsoft Corp.`r`n# ") + [byte[]](0xEF, 0xF0, 0xE8, 0xEC, 0xE5, 0xF0) + $ascii.GetBytes("`r`n127.0.0.1 localhost"))
  [IO.File]::WriteAllBytes($hosts, $original)
  & $editHosts $hosts $names $marker $false $Work
  $after = [IO.File]::ReadAllBytes($hosts)
  $afterText = [Text.Encoding]::GetEncoding(28591).GetString($after)
  Check 'add: both names are mapped to 127.0.0.1' (($afterText -split "`r?`n" | Where-Object { $_ -match '^127\.0\.0\.1 l2(test)?authd\.lineage2\.com # L2_Bot_Build' }).Count -eq 2)
  Check 'add: the bytes of the other lines are kept (comment above 127 too)' (Same ([byte[]]$after[0..($original.Length - 1)]) $original)
  Check 'add: the file ends with a line end' ($afterText.EndsWith("`r`n"))
  $backup = Get-ChildItem $Work -Filter 'hosts_before_*.txt' | Select-Object -First 1
  Check 'add: a copy of the file as it was is saved' ([bool]$backup -and (Same ([IO.File]::ReadAllBytes($backup.FullName)) $original))
  & $editHosts $hosts $names $marker $false $Work
  $twice = [Text.Encoding]::GetEncoding(28591).GetString([IO.File]::ReadAllBytes($hosts))
  Check 'add twice: still two lines of the project' (([regex]::Matches($twice, [regex]::Escape($marker))).Count -eq 2)
  & $editHosts $hosts $names $marker $true $Work
  $removed = [IO.File]::ReadAllBytes($hosts)
  Check 'remove: the file is the original plus a line end' (Same $removed ([byte[]]($original + [byte[]](13, 10))))

  $bom = Join-Path $Work 'hosts_bom'
  [IO.File]::WriteAllBytes($bom, [byte[]]([byte[]](0xEF, 0xBB, 0xBF) + $ascii.GetBytes("127.0.0.1 localhost`r`n`r`n`r`n")))
  & $editHosts $bom $names $marker $false $Work
  $bomAfter = [IO.File]::ReadAllBytes($bom)
  Check 'a UTF-8 mark at the start is dropped, empty lines at the end too' ($ascii.GetString($bomAfter).StartsWith("127.0.0.1 localhost`r`n127.0.0.1 l2authd"))

  $empty = Join-Path $Work 'hosts_empty'
  [IO.File]::WriteAllBytes($empty, (New-Object byte[] 0))
  & $editHosts $empty $names $marker $false $Work
  Check 'an empty hosts file: two lines of the project' (($ascii.GetString([IO.File]::ReadAllBytes($empty)) -split "`r`n" | Where-Object { $_ }).Count -eq 2)

  # Held by another program for two seconds - the write waits and passes (the second PC, 01.12: passed on the next run).
  $held = Join-Path $Work 'hosts_held'
  [IO.File]::WriteAllBytes($held, $ascii.GetBytes("127.0.0.1 localhost`r`n"))
  $flag = Join-Path $Work 'held.flag'
  $holder = Start-Job -ArgumentList $held, $flag -ScriptBlock { param($path, $ready) $s = New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read); [IO.File]::WriteAllText($ready, 'held'); Start-Sleep -Milliseconds 2500; $s.Dispose() }
  for ($wait = 0; ($wait -lt 150) -and (-not (Test-Path -LiteralPath $flag)); $wait++) { Start-Sleep -Milliseconds 100 }
  $script:LogLines = @()
  & $editHosts $held $names $marker $false $Work
  Check 'held for a moment: written after waiting' (([regex]::Matches($ascii.GetString([IO.File]::ReadAllBytes($held)), [regex]::Escape($marker))).Count -eq 2)
  Check 'held for a moment: the log says the file was busy' ([bool]($script:LogLines | Where-Object { $_ -match 'hosts is busy \(attempt 1 of 5: IOException\)' }))
  Remove-Job $holder -Force

  # Held all the time - an error that names the stage and the kind, the file stays as it was.
  $stuck = Join-Path $Work 'hosts_stuck'
  $stuckBytes = $ascii.GetBytes("127.0.0.1 localhost`r`n")
  [IO.File]::WriteAllBytes($stuck, $stuckBytes)
  $keep = New-Object IO.FileStream($stuck, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
  $message = ''
  try { & $editHosts $stuck $names $marker $false $Work } catch { $message = "$($_.Exception.Message)" }
  $keep.Dispose()
  Check 'held all the time: the error names the stage and IOException' ($message -match "^hosts file, stage 'write hosts': IOException - ")
  Check 'held all the time: the file is untouched' (Same ([IO.File]::ReadAllBytes($stuck)) $stuckBytes)

  $message = ''
  try { & $editHosts (Join-Path $Work 'no_such_hosts') $names $marker $false $Work } catch { $message = "$($_.Exception.Message)" }
  Check 'no hosts file: the error names the stage read hosts' ($message -match "^hosts file, stage 'read hosts': FileNotFoundException - ")

  "== Get-L2DbUrl"
  $dbUrl = Get-Body (Join-Path $Root 'setup\05_admin.ps1') 'Get-L2DbUrl'
  # A made-up config like the second PC's (01.12): an address without a port in a comment above the URL line on 3307.
  $ini = "# Database URL`r`n# Example: jdbc:mariadb://localhost/l2jmobiusinterlude?useUnicode=true`r`nURL = jdbc:mariadb://localhost:3307/l2jmobiusinterlude?useUnicode=true&characterEncoding=utf-8`r`nLogin = test`r`n"
  $old = [regex]::Match($ini, 'jdbc:(?:mysql|mariadb)://([^/:\s]+)(?::(\d+))?/([A-Za-z0-9_]+)')
  Check 'a comment with an address above the URL line: the old match takes the comment, no port (the bug is reproduced)' ($old.Success -and (-not $old.Groups[2].Success))
  $got = & $dbUrl $ini
  Check 'a comment with an address above the URL line: port 3307, localhost, l2jmobiusinterlude' (($got.Port -eq 3307) -and ($got.Server -eq 'localhost') -and ($got.Database -eq 'l2jmobiusinterlude'))
  $got = & $dbUrl "URL = jdbc:mysql://localhost/l2jmobiusinterlude?useUnicode=true`r`n"
  Check 'no port in the URL line: 3306' (($got.Port -eq 3306) -and ($got.Server -eq 'localhost'))
  $got = & $dbUrl "Login = test`r`nURL=jdbc:mysql://127.0.0.1:3310/l2test`nPassword = x`n"
  Check 'no spaces, LF line ends: 127.0.0.1, 3310, l2test' (($got.Port -eq 3310) -and ($got.Server -eq '127.0.0.1') -and ($got.Database -eq 'l2test'))
  Check 'only a comment with an address, no URL line: $null' ($null -eq (& $dbUrl "# jdbc:mariadb://localhost/l2jmobiusinterlude`r`n"))

  "== Sync-L2BotSources"
  $sync = Get-Body (Join-Path $Root 'setup\09_build_bots.ps1') 'Sync-L2BotSources'
  $utf8 = New-Object Text.UTF8Encoding($false)
  $syncSrc = Join-Path $Work 'sync_src'
  $syncDst = Join-Path $Work 'sync_dst'
  New-Item -ItemType Directory -Force -Path $syncSrc, $syncDst | Out-Null
  # The second PC (02.12): the tree keeps AiConflict.java and AiNames.java of an older install, src\aibots no longer has them.
  [IO.File]::WriteAllText((Join-Path $syncSrc 'AiBot.java'), 'class AiBot { int v = 2; }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncSrc 'AiNew.java'), 'class AiNew { }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncSrc 'AiFoo.java'), 'class AiFoo { int v = 2; }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncDst 'AiBot.java'), 'class AiBot { int v = 1; }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncDst 'AiConflict.java'), 'class AiConflict { }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncDst 'AiNames.java'), 'class AiNames { }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncDst 'aifoo.java'), 'class AiFoo { int v = 1; }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncDst 'notes.txt'), 'keep me', $utf8)
  $script:LogLines = @()
  & $sync $syncSrc $syncDst
  Check 'stale files of an older install: AiConflict.java and AiNames.java are removed' ((-not (Test-Path -LiteralPath (Join-Path $syncDst 'AiConflict.java'))) -and (-not (Test-Path -LiteralPath (Join-Path $syncDst 'AiNames.java'))))
  Check 'stale files: the log says removed stale AiConflict.java' ([bool]($script:LogLines | Where-Object { $_ -eq '  removed stale AiConflict.java' }))
  Check 'stale files: the log says removed stale AiNames.java' ([bool]($script:LogLines | Where-Object { $_ -eq '  removed stale AiNames.java' }))
  Check 'a file in both: the tree gets the content of src' ([IO.File]::ReadAllText((Join-Path $syncDst 'AiBot.java')) -eq 'class AiBot { int v = 2; }')
  Check 'a new file of src: it appears in the tree' ([IO.File]::ReadAllText((Join-Path $syncDst 'AiNew.java')) -eq 'class AiNew { }')
  Check 'a file that is not .java (notes.txt) is kept' ([IO.File]::ReadAllText((Join-Path $syncDst 'notes.txt')) -eq 'keep me')
  $fooLeft = @(Get-ChildItem -LiteralPath $syncDst -File | Where-Object { $_.Name -ieq 'AiFoo.java' })
  Check 'case: aifoo.java in the tree is replaced by AiFoo.java (one file, the exact name of src, its content)' (($fooLeft.Count -eq 1) -and ($fooLeft[0].Name -ceq 'AiFoo.java') -and ([IO.File]::ReadAllText($fooLeft[0].FullName) -eq 'class AiFoo { int v = 2; }'))
  Check 'case: the log says removed stale aifoo.java' ([bool]($script:LogLines | Where-Object { $_ -ceq '  removed stale aifoo.java' }))
  $bytes = (Get-Item -LiteralPath (Join-Path $syncSrc 'AiBot.java')).Length
  Check 'the copy line of the log keeps its format "  <name> (<N> bytes)"' ([bool]($script:LogLines | Where-Object { $_ -eq "  AiBot.java ($bytes bytes)" }))
  Check 'every source has a copy line' ((@($script:LogLines | Where-Object { $_ -match '^  Ai[A-Za-z]+\.java \(\d+ bytes\)$' })).Count -eq 3)
  Check 'the tree has exactly the three sources and notes.txt' ((@(Get-ChildItem -LiteralPath $syncDst -File)).Count -eq 4)

  # An empty src\aibots: an exception, and nothing is removed from the tree.
  $emptySrc = Join-Path $Work 'sync_empty_src'
  New-Item -ItemType Directory -Force -Path $emptySrc | Out-Null
  [IO.File]::WriteAllText((Join-Path $emptySrc 'readme.txt'), 'not a source', $utf8)
  $before = @(Get-ChildItem -LiteralPath $syncDst -File | ForEach-Object { $_.Name } | Sort-Object)
  $script:LogLines = @()
  $message = ''
  try { & $sync $emptySrc $syncDst } catch { $message = "$($_.Exception.Message)" }
  Check 'empty src: the error No sources in src\aibots' ($message -eq 'No sources in src\aibots')
  $afterNames = @(Get-ChildItem -LiteralPath $syncDst -File | ForEach-Object { $_.Name } | Sort-Object)
  Check 'empty src: nothing in the tree is removed' (($before -join '|') -eq ($afterNames -join '|'))
  Check 'empty src: no removed stale line in the log' (-not ($script:LogLines | Where-Object { $_ -match 'removed stale' }))
  $message = ''
  try { & $sync (Join-Path $Work 'sync_no_src') $syncDst } catch { $message = "$($_.Exception.Message)" }
  Check 'missing src folder: the error No sources in src\aibots, the tree untouched' (($message -eq 'No sources in src\aibots') -and ((@(Get-ChildItem -LiteralPath $syncDst -File | ForEach-Object { $_.Name } | Sort-Object) -join '|') -eq ($before -join '|')))

  # The tree folder does not exist yet: it is created and filled.
  $newDst = Join-Path $Work 'sync_new\java\aibots'
  $script:LogLines = @()
  & $sync $syncSrc $newDst
  $newNames = @(Get-ChildItem -LiteralPath $newDst -File -ErrorAction SilentlyContinue | ForEach-Object { $_.Name } | Sort-Object)
  Check 'a missing tree folder: created with the three sources' (($newNames -join '|') -eq 'AiBot.java|AiFoo.java|AiNew.java')
  Check 'a missing tree folder: no removed stale line' (-not ($script:LogLines | Where-Object { $_ -match 'removed stale' }))

  # A copy that fails (the tree file is held exclusively): the step stops, and the log has no copy line for that file.
  $lockDst = Join-Path $Work 'sync_lock'
  New-Item -ItemType Directory -Force -Path $lockDst | Out-Null
  [IO.File]::WriteAllText((Join-Path $lockDst 'AiBot.java'), 'class AiBot { int v = 1; }', $utf8)
  $held = New-Object IO.FileStream((Join-Path $lockDst 'AiBot.java'), [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  $script:LogLines = @()
  $message = ''
  try { & $sync $syncSrc $lockDst } catch { $message = "$($_.Exception.Message)" } finally { $held.Dispose() }
  Check 'a failed copy: the error Cannot copy AiBot.java' ($message -like 'Cannot copy AiBot.java to *')
  Check 'a failed copy: no copy line for AiBot.java in the log' (-not ($script:LogLines | Where-Object { $_ -like '  AiBot.java (*' }))

  "== The end of a step: exit code 1 with FAILED (parsed)"
  $setupDir = Join-Path $Root 'setup'
  $stepScripts = @(Get-ChildItem -LiteralPath $setupDir -Filter '*.ps1' -File | Where-Object { $_.Name -match '^\d' } | Sort-Object Name)
  $catchCount = 0
  $catchBad = @()
  foreach ($stepScript in $stepScripts) {
    $tree = Get-Tree $stepScript.FullName
    foreach ($catchNode in @($tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.CatchClauseAst] }, $true))) {
      if (-not $catchNode.Body.Extent.Text.Contains('FAILED')) { continue }
      $catchCount++
      if (-not (Test-ExitOne $catchNode $tree)) { $catchBad += "$($stepScript.Name):$($catchNode.Extent.StartLineNumber)" }
    }
  }
  Check "every catch that writes FAILED ends with exit 1 ($catchCount catch blocks in $($stepScripts.Count) scripts$(if ($catchBad) { '; without: ' + ($catchBad -join ', ') }))" (($catchCount -gt 0) -and ($catchBad.Count -eq 0))
  # The other way round (review 02.12): a catch that ends the step with code 1 writes the end line too - the code and the log agree.
  $exitCount = 0
  $exitBad = @()
  foreach ($stepScript in $stepScripts) {
    $tree = Get-Tree $stepScript.FullName
    foreach ($catchNode in @($tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.CatchClauseAst] }, $true))) {
      if (-not (Test-ExitOne $catchNode $tree)) { continue }
      $exitCount++
      $bodyText = $catchNode.Body.Extent.Text
      $okLine = $bodyText -match 'SETUP \d+\w*(?: UNDO)? FAILED'
      # Step 23 writes "$Tag FAILED: ..." - the variable counts only when the script sets it to a 'SETUP NN ...' text.
      if ((-not $okLine) -and ($bodyText -match '\$(\w+) FAILED')) {
        $tagName = $Matches[1]
        $okLine = ([IO.File]::ReadAllText($stepScript.FullName) -match ('\$' + $tagName + "\s*=.*'SETUP \d+"))
      }
      if (-not $okLine) { $exitBad += "$($stepScript.Name):$($catchNode.Extent.StartLineNumber)" }
    }
  }
  Check "every catch that exits with code 1 writes SETUP NN FAILED ($exitCount catch blocks$(if ($exitBad) { '; without: ' + ($exitBad -join ', ') }))" (($exitCount -gt 0) -and ($exitBad.Count -eq 0))

  foreach ($stepNo in '14', '15') {
    $stepText = [IO.File]::ReadAllText((Get-ChildItem -LiteralPath $setupDir -Filter "${stepNo}_*.ps1" -File | Select-Object -First 1).FullName)
    $missing = @("SETUP $stepNo FINISHED", "SETUP $stepNo FAILED: ", "SETUP $stepNo UNDO FINISHED", "SETUP $stepNo UNDO FAILED: " | Where-Object { -not $stepText.Contains($_) })
    Check "step ${stepNo}: the four end lines FINISHED / FAILED / UNDO FINISHED / UNDO FAILED$(if ($missing) { '; missing: ' + ($missing -join ', ') })" ($missing.Count -eq 0)
  }
  $text14 = [IO.File]::ReadAllText((Join-Path $setupDir '14_craftlab_rates.ps1'))
  Check 'step 14: the old line "Done. Start the server" is kept (RulesKeepTest reads it)' ($text14.Contains('"Done. Start the server'))
  $text16 = [IO.File]::ReadAllText((Join-Path $setupDir '16_rates.ps1'))
  Check 'step 16: the end lines SETUP 16 FINISHED / SETUP 16 FAILED: (no undo)' ($text16.Contains('SETUP 16 FINISHED') -and $text16.Contains('SETUP 16 FAILED: ') -and (-not $text16.Contains('SETUP 16 UNDO')))

  $tree01 = Get-Tree (Join-Path $setupDir '01_setup.ps1')
  $antCall = $tree01.Find({ param($node) ($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -and ($node.Value -eq 'ant -f build.xml') }, $true)
  $finished01 = $tree01.Find({ param($node) (($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or ($node -is [System.Management.Automation.Language.ExpandableStringExpressionAst])) -and $node.Value.Contains('SETUP 01 FINISHED') }, $true)
  $ifs01 = @($tree01.FindAll({ param($node) $node -is [System.Management.Automation.Language.IfStatementAst] }, $true) | Where-Object { $antCall -and $finished01 -and ($_.Extent.StartOffset -gt $antCall.Extent.EndOffset) -and ($_.Extent.EndOffset -lt $finished01.Extent.StartOffset) })
  $rcCheck = @($ifs01 | Where-Object { ($_.Clauses[0].Item1.Extent.Text -eq '$rc -ne 0') -and $_.Clauses[0].Item2.Find({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) })
  $zipCheck = @($ifs01 | Where-Object { ($_.Clauses[0].Item1.Extent.Text -match 'Test-Path') -and $_.Clauses[0].Item2.Find({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) })
  $zipName = $tree01.Find({ param($node) ($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -and ($node.Value -eq 'build\L2J_Mobius_CT_0_Interlude.zip') -and $antCall -and ($node.Extent.StartOffset -gt $antCall.Extent.EndOffset) }, $true)
  Check 'step 01: after "ant -f build.xml" and before FINISHED - if ($rc -ne 0) { throw }' ($rcCheck.Count -eq 1)
  Check 'step 01: after the build - build\L2J_Mobius_CT_0_Interlude.zip is there (Test-Path, else throw), as in step 09' (($zipCheck.Count -eq 1) -and [bool]$zipName)

  "== The .bat files of the steps: FAILED by the exit code (parsed)"
  $batCount = 0
  foreach ($batFile in @(Get-ChildItem -LiteralPath $setupDir -Filter '*.bat' -File | Sort-Object Name)) {
    $raw = [IO.File]::ReadAllText($batFile.FullName)
    $rows = @($raw -split "`r`n")
    $calls = @(for ($i = 0; $i -lt $rows.Count; $i++) { if ($rows[$i] -match '^\s*powershell .*-File "%~dp0((\d\d)[a-z]?_[A-Za-z0-9_]+)\.ps1"') { if ($Matches[2] -ne '00') { @{ Row = $i; Step = $Matches[1] } } } })
    if ($calls.Count -eq 0) { continue }
    $batCount++
    $batName = $batFile.Name
    Check "${batName}: ASCII only, CRLF line ends only" ((-not ([IO.File]::ReadAllBytes($batFile.FullName) | Where-Object { $_ -gt 127 } | Select-Object -First 1)) -and (($raw -replace "`r`n", '') -notmatch "[`r`n]"))
    $blocks = Get-BatBlocks $rows
    foreach ($call in $calls) {
      $stepPs1 = Join-Path $setupDir "$($call.Step).ps1"
      $logName = $null
      $logMatch = [regex]::Match([IO.File]::ReadAllText($stepPs1), "\`$LogFile\s*=\s*Join-Path \`$PSScriptRoot 'logs\\([^']+)'")
      if ($logMatch.Success) { $logName = $logMatch.Groups[1].Value }
      elseif ($rows[$call.Row] -match '> "logs\\([^"]+)"') { $logName = $Matches[1] }
      $next = $call.Row + 1
      while (($next -lt $rows.Count) -and ($rows[$next].Trim() -eq '')) { $next++ }
      Check "${batName}: right after $($call.Step).ps1 - if errorlevel 1 (" (($next -lt $rows.Count) -and ($rows[$next].Trim() -eq 'if errorlevel 1 ('))
      $failRows = @(for ($i = $call.Row + 1; $i -lt $rows.Count; $i++) { if (($rows[$i] -match '^\s*echo .*FAILED') -and ($blocks[$i] -eq 'errorlevel')) { $rows[$i].Trim() } })
      $failWhere = if ($logName) { "setup\logs\$logName" } else { 'above in this window' }
      Check "${batName}: FAILED inside if errorlevel 1, the reason - $failWhere" (($failRows.Count -ge 1) -and (@($failRows | Where-Object { $_.Contains($failWhere) }).Count -ge 1))
      $loose = @(for ($i = $call.Row + 1; $i -lt $rows.Count; $i++) { if (($rows[$i] -match '^\s*echo .*FINISHED') -and ($blocks[$i] -ne 'else-errorlevel')) { $i + 1 } })
      $okRows = @(for ($i = $call.Row + 1; $i -lt $rows.Count; $i++) { if (($rows[$i] -match '^\s*echo .*FINISHED') -and ($blocks[$i] -eq 'else-errorlevel')) { $i } })
      Check "${batName}: FINISHED only in the else of if errorlevel 1, never unconditionally$(if ($loose) { '; line ' + ($loose -join ', ') })" (($loose.Count -eq 0) -and ($okRows.Count -ge 1))
    }
    $parenEcho = @(for ($i = 0; $i -lt $rows.Count; $i++) { if (($blocks[$i] -ne '') -and ($rows[$i] -match '^\s*echo[ .](.*)$') -and ($Matches[1] -match '[()]|%~dp0')) { $i + 1 } })
    Check "${batName}: no ( ) and no %~dp0 in echo inside a ( ... ) block$(if ($parenEcho) { '; line ' + ($parenEcho -join ', ') })" ($parenEcho.Count -eq 0)
  }
  Check "the .bat files that start a step: $batCount (00_wizard.bat and 00_check.bat start no numbered step)" ($batCount -gt 0)

  "== Step 06 on a temporary project (a copy of the step)"
  $geoRoot = Join-Path $Work 'geo'
  $geoStep = New-StepCopy $geoRoot '06_geodata.ps1'
  $geoSrc = Join-Path $geoRoot 'geodata_src'
  $run = Invoke-StepCopy $geoStep (Join-Path $geoRoot 'setup\logs\06_geodata.log')
  Check "06, no geodata_src: exit code 1, SETUP 06 FAILED (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 06 FAILED: *'))
  [IO.File]::WriteAllBytes((Join-Path $geoSrc '20_20.l2d'), [byte[]](1, 2, 3))
  $run = Invoke-StepCopy $geoStep (Join-Path $geoRoot 'setup\logs\06_geodata.log')
  Check "06, only .l2d: exit code 1, SETUP 06 FAILED, the reason names 06b (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 06 FAILED: *') -and $run.End.Contains('06b_convert_l2d.bat'))
  Remove-Item -LiteralPath (Join-Path $geoSrc '20_20.l2d') -Force
  [IO.File]::WriteAllBytes((Join-Path $geoSrc '20_20_conv.dat'), [byte[]](1, 2, 3))
  $run = Invoke-StepCopy $geoStep (Join-Path $geoRoot 'setup\logs\06_geodata.log')
  Check "06, only L2OFF _conv.dat: exit code 1, SETUP 06 FAILED, no 06b advice (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 06 FAILED: *') -and (-not $run.End.Contains('06b')))
  Check '06: the old text "a converter will be prepared" is gone' (-not $run.Text.Contains('converter will be prepared'))
  [IO.File]::WriteAllBytes((Join-Path $geoSrc '20_20.l2j'), [byte[]](7, 8, 9))
  $run = Invoke-StepCopy $geoStep (Join-Path $geoRoot 'setup\logs\06_geodata.log')
  $geoDst = Join-Path $geoRoot 'server\game\data\geodata\20_20.l2j'
  Check "06, one .l2j in the region range: exit code 0, SETUP 06 FINISHED, the file copied (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 06 FINISHED*') -and (Test-Path -LiteralPath $geoDst) -and (Same ([IO.File]::ReadAllBytes($geoDst)) ([byte[]](7, 8, 9))))

  "== Step 12 on a temporary project (a copy of the step, a stand-in l2db_import.py)"
  $pyFound = $null
  foreach ($pyTry in @('py -3', 'python', (Join-Path $env:USERPROFILE '.venv\Scripts\python.exe'))) {
    $pyExe = $pyTry.Split(' ')[0]
    if ((Get-Command $pyExe -ErrorAction SilentlyContinue) -or (Test-Path $pyExe)) {
      $pyVer = & cmd /c "$pyTry --version 2>&1"
      if ($pyVer -match 'Python 3') { $pyFound = $pyTry; break }
    }
  }
  if (-not $pyFound) {
    "  SKIPPED (no Python 3) - step 12 is not checked on a temporary project"
  } else {
    $dbRoot = Join-Path $Work 'l2db'
    $dbStep = New-StepCopy $dbRoot '12_l2db_import.ps1'
    $dbTools = Join-Path $dbRoot 'kb\tools'
    $dbServerKb = Join-Path $dbRoot 'server\game\data\aibots\kb'
    New-Item -ItemType Directory -Force -Path $dbTools, $dbServerKb | Out-Null
    foreach ($pyCase in @(@{ Code = 1; Want = 'FAILED' }, @{ Code = 0; Want = 'FINISHED' })) {
      $stand = "import argparse, os, sys`nap = argparse.ArgumentParser()`nap.add_argument('--kb')`nap.add_argument('--delay')`nargs = ap.parse_args()`nwith open(os.path.join(args.kb, 'l2db_quests.json'), 'w') as out:`n    out.write('{""exit"": $($pyCase.Code)}')`nprint('stand-in: exit $($pyCase.Code)')`nsys.exit($($pyCase.Code))`n"
      [IO.File]::WriteAllText((Join-Path $dbTools 'l2db_import.py'), $stand, $ascii)
      Remove-Item -LiteralPath (Join-Path $dbServerKb 'l2db_quests.json') -Force -ErrorAction SilentlyContinue
      $run = Invoke-StepCopy $dbStep (Join-Path $dbRoot 'setup\logs\12_l2db_import.log')
      $copiedJson = Join-Path $dbServerKb 'l2db_quests.json'
      $jsonOk = (Test-Path -LiteralPath $copiedJson) -and ([IO.File]::ReadAllText($copiedJson) -eq ('{"exit": ' + $pyCase.Code + '}'))
      if ($pyCase.Code -eq 1) {
        Check "12, the import exits 1: exit code 1, SETUP 12 FAILED ... run this step again, the json copied anyway (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 12 FAILED: *') -and $run.End.Contains('run this step again') -and $jsonOk)
      } else {
        Check "12, the import exits 0: exit code 0, SETUP 12 FINISHED, the json copied (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 12 FINISHED*') -and $jsonOk)
      }
    }
    # Review 02.12: the import breaks before writing - the json of an earlier run stays in kb\ and must not go to the server.
    $oldJson = Join-Path $dbRoot 'kb\l2db_quests.json'
    [IO.File]::WriteAllText($oldJson, '{"old": 1}', $ascii)
    (Get-Item -LiteralPath $oldJson).LastWriteTime = (Get-Date).AddHours(-1)
    $broken = "import sys`nprint('stand-in: broke before writing')`nsys.exit(2)`n"
    [IO.File]::WriteAllText((Join-Path $dbTools 'l2db_import.py'), $broken, $ascii)
    Remove-Item -LiteralPath (Join-Path $dbServerKb 'l2db_quests.json') -Force -ErrorAction SilentlyContinue
    $run = Invoke-StepCopy $dbStep (Join-Path $dbRoot 'setup\logs\12_l2db_import.log')
    $oldCopied = Test-Path -LiteralPath (Join-Path $dbServerKb 'l2db_quests.json')
    Check "12, the import breaks before writing: exit code 1, SETUP 12 FAILED with the code, the old json not copied (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 12 FAILED: *code 2*') -and (-not $oldCopied))
  }
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -eq 0) { "ALL OK, $($script:Checks)" } else { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
