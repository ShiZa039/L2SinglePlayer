# Checks two functions of the setup scripts on temporary files - without running the steps themselves:
#   Read-L2Text        (setup\00_wizard.ps1) - reads a file another program is writing; $null when it cannot be read at all;
#   Update-L2HostsFile (setup\03_client.ps1) - rewrites a hosts file: adds / removes the project's lines, keeps the other bytes;
#   Get-L2DbUrl        (setup\05_admin.ps1)  - host, port and database of the URL line of Database.ini (made-up text, no real file);
#   Sync-L2BotSources  (setup\09_build_bots.ps1) - mirrors the bot sources into the Mobius tree: copies them, removes a stale .java,
#                      keeps other files, an empty src removes nothing (temporary folders, not the real tree).
# 03.12 (step 02 guards, quiz K3 / K4 / K5 and -Reimport; review round 2 and the mark "schema incomplete"): Get-L2TableState,
#   Read-L2Count, Get-L2ReimportDecision, Select-L2ServerProcess, Get-L2DroppedTables, Format-L2FailList, Test-L2DbIni, Save-L2SchemaMark
#   of setup\02_database.ps1 on made-up data and temporary files (no database, no real Database.ini); the order of the step parsed
#   (the server check with -ErrorAction Stop before the first Read-Host, the ini check and the state before CREATE USER, Database.ini
#   after the password change and before the import, throw on failed / no files / no tables with the mark left, the mark removed on
#   success and taken by the gate, no import for an unknown state, no secret in Log / throw / Write-Host, every .cnf in $tmpFiles),
#   each order check also run on a spoiled copy of the text in memory - it must say no. Round 4: the wiring of the decisions and the
#   counts, Database.ini writable for real (a writer handle, a deny-write ACL; the good file unchanged), the root password file never
#   on disk during a later Read-Host and gone right after the SQL of step 5, a failed login removes its file, both schema parts
#   checked in step 4 (the foreach of the step run on temporary folders), the way out of the mark, more secret variables and writers.
# 04.12 (owner's quiz, ADR-0026: the root password of step 02, the l2bot way of a re-run): Read-L2DbLogin on made-up ini files (the
#   password never in the output), Get-L2DbMode (every condition broken alone gives root), Get-L2ForeignDbs, Get-L2RootOffer,
#   Get-L2RootClearSql on made-up data; parsed - the empty root password tried before the first password Read-Host, no line of that
#   try matches the wizard hint of a wrong password, the password Read-Host and the SQL of step 5 on the root way only, the wiring of
#   the mode, the offer to remove the password (after the launchers, no root file during the question, the file of Y removed after
#   the SQL, a WARNING on failure); step 6 run on temporary folders in both ways. Each with a spoil of its own. Changed old checks:
#   Find-StringNode skips function bodies (the ALTER USER of Get-L2RootClearSql stands at the top but runs at the end), Test-Db02RootGone
#   lets the root file of the answer Y be made after step 5, the swap spoil of step 5 is a regex (step 5 is indented in the root way).
#   Review 04.12 after the probe on MariaDB 12.3.4: Get-L2LoginProbe on the real lines of the probe (a login without a password
#   starts with a client WARNING line) and made-up ones (marked), the table state and the port statements on such an output; parsed -
#   after the ALTER a login without a password decides the line, the removal of the root file is not silent, nothing after Y reaches
#   the catch of the step, the ADR-0013 rule holds for the inner catches. Changed old checks: Test-Db02EmptyFirst (the decision by
#   $emptyProbe = Get-L2LoginProbe, the empty file after Y not counted), Test-Db02ModeWiring (the l2bot probe judged the same way),
#   Test-Db02ClearAsk (the removal in a try of its own; the line after the ALTER - Test-Db02ClearTruth); their spoils re-pointed.
#   Owner's quiz 04.12 (evening): the question to remove the root password moved from the end of the step to the end of step 4 -
#   Test-Db02ClearAsk checks the new order (after the list of databases, the REIMPORT block and the last "nothing was changed"
#   throw, before step 5; the root file gone during the question and made again after it; the answer kept in $clearWanted; the
#   removal at the end under if ($clearWanted); no Read-Host after the question), Test-Db02RootAsk checks every remade root file
#   of step 4 is made from $rootSec; Get-L2TableState / Read-L2Count take the first line that is not the client WARNING as the
#   error (real MariaDB lines); the lines after the check login (denied / no answer) differ and never match the wizard hint.
#   Review 04.12 (round 4): the removal moved after step 7 (before the launchers) - Test-Db02ClearPlace (place, $clearTried right
#   before its SQL), Test-Db02NotRemoved (the catch of the step says "not removed" before FAILED, exit 1 last); Test-Db02ClearAsk
#   checks that the file of the SQL is New-Cnf 'root' $offerPlain of $rootSec (I13); the hand copies of the step 3 lines are replaced
#   by Test-Db02StepLines (the lines evaluated from the step); every hint pattern of the wizard is read from 00_wizard_steps.ps1.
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

# ---- 03.12: step 02 guards (K3 / K4 / K5, -Reimport) - order checks on the parsed text of the step, each takes a parsed tree
# ($null - the text does not parse - is a failed check). The harness also runs them on spoiled copies of the text in memory.
function Get-TextTree($scriptText) {
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseInput($scriptText, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { return $null }
  return $ast
}
function Find-FirstNode($ast02, $predicate) {
  return (@($ast02.FindAll($predicate, $true)) | Sort-Object { $_.Extent.StartOffset } | Select-Object -First 1)
}
function Find-CommandNodes($ast02, $commandName) {
  return @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq $commandName) }, $true))
}
# 04.12: a node inside a function definition - its text runs where the function is called, not where it stands.
function Test-InFunction($node) {
  for ($up = $node.Parent; $up; $up = $up.Parent) { if ($up -is [System.Management.Automation.Language.FunctionDefinitionAst]) { return $true } }
  return $false
}
# The first string of the step body (not of a function above it: 04.12 Get-L2RootClearSql holds ALTER USER, it runs at the end).
function Find-StringNode($ast02, $pattern) {
  return (Find-FirstNode $ast02 { param($node) (($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or ($node -is [System.Management.Automation.Language.ExpandableStringExpressionAst])) -and ($node.Value -cmatch $pattern) -and (-not (Test-InFunction $node)) })
}
# The outer import loop: foreach whose body runs Invoke-Sql $botCnf $f.FullName $DbName.
function Find-ImportLoop($ast02) {
  return (Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and $node.Body.Extent.Text.Contains('Invoke-Sql $botCnf $f.FullName $DbName') })
}
# K4: Get-CimInstance into Select-L2ServerProcess, then throw "Server is running", inside the try, before the first Read-Host.
function Test-Db02ServerFirst($ast02) {
  if (-not $ast02) { return $false }
  # The try of the script itself (top level), not a try inside a function above it.
  $tryNode = @($ast02.EndBlock.Statements | Where-Object { $_ -is [System.Management.Automation.Language.TryStatementAst] }) | Select-Object -First 1
  $cim =Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Get-CimInstance') }
  $pick = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -match '^\$running = @\(Select-L2ServerProcess \$javaList\)') }
  $refusal = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -and $node.Extent.Text.Contains('Server is running') }
  $reads = @(Find-CommandNodes $ast02 'Read-Host' | ForEach-Object { $_.Extent.StartOffset } | Sort-Object)
  if (-not ($tryNode -and $cim -and $pick -and $refusal -and ($reads.Count -gt 0))) { return $false }
  $inTry = ($refusal.Extent.StartOffset -gt $tryNode.Body.Extent.StartOffset) -and ($refusal.Extent.EndOffset -lt $tryNode.Body.Extent.EndOffset)
  return ($inTry -and ($cim.Extent.EndOffset -lt $pick.Extent.StartOffset) -and ($pick.Extent.EndOffset -lt $refusal.Extent.StartOffset) -and ($refusal.Extent.EndOffset -lt $reads[0]))
}
# Review 03.12: Get-CimInstance with -ErrorAction Stop inside a try whose catch throws (a list not read is a refusal).
function Test-Db02CimStop($ast02) {
  if (-not $ast02) { return $false }
  $cims = @(Find-CommandNodes $ast02 'Get-CimInstance')
  if ($cims.Count -eq 0) { return $false }
  foreach ($cim in $cims) {
    $parts = @($cim.CommandElements | ForEach-Object { $_.Extent.Text })
    $at = [array]::IndexOf($parts, '-ErrorAction')
    if (($at -lt 0) -or ($at + 1 -ge $parts.Count) -or ($parts[$at + 1] -ne 'Stop')) { return $false }
    $guarded = $false
    for ($up = $cim.Parent; $up; $up = $up.Parent) {
      if (($up -is [System.Management.Automation.Language.TryStatementAst]) -and ($cim.Extent.StartOffset -lt $up.Body.Extent.EndOffset)) {
        foreach ($catchNode in $up.CatchClauses) { if ($catchNode.Body.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true)) { $guarded = $true } }
        break
      }
    }
    if (-not $guarded) { return $false }
  }
  return $true
}
# Review 03.12: both Database.ini are checked (Test-L2DbIni, if ($iniProblem) { throw }) before the first Read-Host and CREATE USER.
function Test-Db02IniCheck($ast02) {
  if (-not $ast02) { return $false }
  $create = Find-StringNode $ast02 'CREATE USER'
  $reads = @(Find-CommandNodes $ast02 'Read-Host' | ForEach-Object { $_.Extent.StartOffset } | Sort-Object)
  $loop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and $node.Body.Extent.Text.Contains('Test-L2DbIni $ini') }
  if (-not ($create -and $loop -and ($reads.Count -gt 0))) { return $false }
  $both = $loop.Condition.Extent.Text.Contains("'login\config\Database.ini'") -and $loop.Condition.Extent.Text.Contains("'game\config\Database.ini'")
  $stop = $loop.Body.Find({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$iniProblem') -and $node.Clauses[0].Item2.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) }, $true)
  return ($both -and [bool]$stop -and ($loop.Extent.EndOffset -lt $reads[0]) -and ($loop.Extent.EndOffset -lt $create.Extent.StartOffset))
}
# K3: Get-L2TableState and if (unknown) { throw } before the first CREATE USER; before that throw Invoke-Sql runs only the probe,
# the port and the table count; both "-Reimport refused" throws are before CREATE USER too.
function Test-Db02StateFirst($ast02) {
  if (-not $ast02) { return $false }
  $create = Find-StringNode $ast02 'CREATE USER'
  $stateCall = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Get-L2TableState') }
  $unknownIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "`$dbState.State -eq 'unknown'") -and $node.Clauses[0].Item2.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) }
  $refused = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -and $node.Extent.Text.Contains(' refused - nothing was changed') }, $true))
  if (-not ($create -and $stateCall -and $unknownIf) -or ($refused.Count -lt 2)) { return $false }
  $early = @(Find-CommandNodes $ast02 'Invoke-Sql' | Where-Object { $_.Extent.StartOffset -lt $unknownIf.Extent.StartOffset })
  $earlyBad = @($early | Where-Object { ($_.CommandElements.Count -lt 3) -or (@('$probe', '$portSql', '$tables') -notcontains $_.CommandElements[2].Extent.Text) })
  $firstDdl = Find-StringNode $ast02 '\b(CREATE|ALTER|DROP|GRANT)\s+(DATABASE|USER|TABLE|ALL)\b'
  return (($stateCall.Extent.EndOffset -lt $create.Extent.StartOffset) -and ($unknownIf.Extent.EndOffset -lt $create.Extent.StartOffset) -and
          ($earlyBad.Count -eq 0) -and ($firstDdl.Extent.StartOffset -gt $unknownIf.Extent.EndOffset) -and
          (@($refused | Where-Object { $_.Extent.EndOffset -gt $create.Extent.StartOffset }).Count -eq 0))
}
# K5 order: both Database.ini are written after the password change (the SQL with CREATE USER / ALTER USER) and before the import loop.
function Test-Db02IniFirst($ast02) {
  if (-not $ast02) { return $false }
  $write = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.InvokeMemberExpressionAst]) -and $node.Extent.Text.StartsWith('[IO.File]::WriteAllText($ini') }
  $userSql = Find-StringNode $ast02 'ALTER USER'
  $create = Find-StringNode $ast02 'CREATE USER'
  $loop = Find-ImportLoop $ast02
  if (-not ($write -and $userSql -and $create -and $loop)) { return $false }
  return (($write.Extent.StartOffset -gt $userSql.Extent.EndOffset) -and ($write.Extent.StartOffset -gt $create.Extent.EndOffset) -and ($write.Extent.EndOffset -lt $loop.Extent.StartOffset))
}
# The then-block of the if ($importSchema) that holds the import loop - the import branch (step 4 has an if ($importSchema) too).
function Find-ImportBranch($ast02) {
  $gateIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$importSchema') -and $node.Clauses[0].Item2.Extent.Text.Contains('Invoke-Sql $botCnf $f.FullName') }
  if (-not $gateIf) { return $null }
  return $gateIf.Clauses[0].Item2
}
function Test-UnderCatch($node) {
  for ($up = $node.Parent; $up; $up = $up.Parent) { if ($up -is [System.Management.Automation.Language.CatchClauseAst]) { return $true } }
  return $false
}
# The statement of a block (StatementBlockAst / NamedBlockAst) that holds a node, and its index there: @{ Block; At } or $null.
function Get-OwnStatement($node) {
  for ($stmt = $node; $stmt -and $stmt.Parent; $stmt = $stmt.Parent) {
    $holder = $stmt.Parent
    if ((($holder -is [System.Management.Automation.Language.StatementBlockAst]) -or ($holder -is [System.Management.Automation.Language.NamedBlockAst])) -and $holder.Statements) {
      $list = @($holder.Statements)
      $at = [array]::IndexOf($list, $stmt)
      if ($at -ge 0) { return @{ Block = $list; At = $at } }
    }
  }
  return $null
}
# The mark of the start of the import: an if right in the import branch whose condition is -not (Save-L2SchemaMark ...) and whose
# then-block throws.
function Get-StartMarkIf($branch) {
  foreach ($stmt in @($branch.Statements)) {
    if (-not ($stmt -is [System.Management.Automation.Language.IfStatementAst])) { continue }
    $cond = $stmt.Clauses[0].Item1
    $saveInCond = $cond.Find({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Save-L2SchemaMark') }, $true)
    $throwInBody = $stmt.Clauses[0].Item2.Find({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true)
    if ($saveInCond -and $throwInBody -and $cond.Extent.Text.StartsWith('-not')) { return $stmt }
  }
  return $null
}
# Owner's quiz 03.12 (round 3): the mark is written as soon as the import starts - Get-StartMarkIf in the import branch before the first
# Invoke-Sql of the import loop; its throw says the schema was not imported, nothing dropped.
function Test-Db02MarkStart($ast02) {
  if (-not $ast02) { return $false }
  $branch = Find-ImportBranch $ast02
  $loop = Find-ImportLoop $ast02
  if (-not ($branch -and $loop)) { return $false }
  $startIf = Get-StartMarkIf $branch
  if (-not $startIf) { return $false }
  $firstSql = Find-FirstNode $loop { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Invoke-Sql') }
  $throwText = $startIf.Clauses[0].Item2.Find({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true).Extent.Text
  return ([bool]$firstSql -and ($startIf.Extent.EndOffset -lt $firstSql.Extent.StartOffset) -and ($throwText -match 'not imported, nothing dropped'))
}
# Owner's quiz 03.12: every throw of the import branch (but the one of the start mark and the one in the catch of the mark removal)
# comes right after Save-L2SchemaMark $SchemaMark ... in its block (at least three: no files, failed files, no tables);
# Save-L2SchemaMark is called only in the branch, and each call but the start mark is followed right away by a throw; the mark is
# removed (Remove-Item -LiteralPath $SchemaMark - once in the step) in the branch after the last of those throws.
function Test-Db02MarkPaths($ast02) {
  if (-not $ast02) { return $false }
  $branch = Find-ImportBranch $ast02
  if (-not $branch) { return $false }
  $startIf = Get-StartMarkIf $branch
  $inStart = { param($node) $startIf -and ($node.Extent.StartOffset -ge $startIf.Extent.StartOffset) -and ($node.Extent.EndOffset -le $startIf.Extent.EndOffset) }
  $throws = @($branch.FindAll({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) | Where-Object { (-not (Test-UnderCatch $_)) -and (-not (& $inStart $_)) })
  if ($throws.Count -lt 2) { return $false }
  foreach ($throwNode in $throws) {
    $own = Get-OwnStatement $throwNode
    if ((-not $own) -or ($own.At -lt 1)) { return $false }
    if ($own.Block[$own.At - 1].Extent.Text -notmatch '^(\$null = )?Save-L2SchemaMark \$SchemaMark ') { return $false }
  }
  $saves = @(Find-CommandNodes $ast02 'Save-L2SchemaMark')
  if (@($saves | Where-Object { ($_.Extent.StartOffset -lt $branch.Extent.StartOffset) -or ($_.Extent.EndOffset -gt $branch.Extent.EndOffset) }).Count -gt 0) { return $false }
  # ... and each Save-L2SchemaMark but the start mark is followed right away by a throw (a mark on a path that goes on would stay after a success).
  foreach ($save in $saves) {
    if (& $inStart $save) { continue }
    $own = Get-OwnStatement $save
    if ((-not $own) -or ($own.At + 1 -ge $own.Block.Count) -or (-not ($own.Block[$own.At + 1] -is [System.Management.Automation.Language.ThrowStatementAst]))) { return $false }
  }
  $removes = @(Find-CommandNodes $ast02 'Remove-Item' | Where-Object { $_.Extent.Text.Contains('$SchemaMark') })
  if ($removes.Count -ne 1) { return $false }
  $lastThrow = ($throws | ForEach-Object { $_.Extent.EndOffset } | Sort-Object | Select-Object -Last 1)
  return (($removes[0].Extent.StartOffset -gt $lastThrow) -and ($removes[0].Extent.EndOffset -lt $branch.Extent.EndOffset))
}
# Owner's quiz 03.12 (round 3): who asked for the re-import is named - $reimportSource is '-Reimport' with the key, else a text about
# the mark (evaluated); the refusals and the lines "on a database with characters" / "no characters" of the confirmation block use it,
# none says "-Reimport refused" as a fixed text.
function Test-Db02SourceNamed($ast02) {
  if (-not $ast02) { return $false }
  $sources = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$reimportSource') }, $true))
  if ($sources.Count -ne 1) { return $false }
  $source = [ScriptBlock]::Create('param($Reimport) ' + $sources[0].Right.Extent.Text)
  $withKey = "$(& $source $true)"
  $byMark = "$(& $source $false)"
  if (($withKey -ne '-Reimport') -or ($byMark -notmatch 'mark') -or $byMark.Contains('-Reimport')) { return $false }
  $confirmIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "(`$dbState.State -eq 'installed') -and `$wantReimport") }
  if (-not $confirmIf) { return $false }
  $body = $confirmIf.Clauses[0].Item2
  $named = { param($node) [bool]$node.Find({ param($inner) ($inner -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($inner.VariablePath.UserPath -eq 'reimportSource') }, $true) }
  $refusals = @($body.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -and $node.Extent.Text.Contains('refused') }, $true))
  $lines = @($body.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and (($node.Extent.Text -match 'on a database with characters') -or ($node.Extent.Text -match 'no characters in the database')) }, $true))
  if (($refusals.Count -lt 2) -or ($lines.Count -lt 2)) { return $false }
  foreach ($said in @($refusals + $lines)) {
    if ((-not (& $named $said)) -or $said.Extent.Text.Contains('-Reimport refused')) { return $false }
  }
  return $true
}
# Owner's quiz 03.12: $schemaMarked = Test-Path -LiteralPath $SchemaMark; $wantReimport = -Reimport or the mark (evaluated); the
# confirmation block (both Get-L2ReimportDecision calls) runs under ($dbState.State -eq 'installed') -and $wantReimport.
function Test-Db02MarkGate($ast02) {
  if (-not $ast02) { return $false }
  $markRead = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$schemaMarked') }, $true))
  if (($markRead.Count -ne 1) -or ($markRead[0].Right.Extent.Text -ne 'Test-Path -LiteralPath $SchemaMark')) { return $false }
  $wants = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$wantReimport') }, $true))
  if ($wants.Count -ne 1) { return $false }
  $want = [ScriptBlock]::Create('param($Reimport, $schemaMarked) ' + $wants[0].Right.Extent.Text)
  foreach ($case in @(@($false, $false, $false), @($true, $false, $true), @($false, $true, $true), @($true, $true, $true))) {
    if ([bool](& $want $case[0] $case[1]) -ne $case[2]) { return $false }
  }
  $decisions = @(Find-CommandNodes $ast02 'Get-L2ReimportDecision')
  if ($decisions.Count -lt 2) { return $false }
  $confirmIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "(`$dbState.State -eq 'installed') -and `$wantReimport") }
  if (-not $confirmIf) { return $false }
  $body = $confirmIf.Clauses[0].Item2.Extent
  return (@($decisions | Where-Object { ($_.Extent.StartOffset -lt $body.StartOffset) -or ($_.Extent.EndOffset -gt $body.EndOffset) }).Count -eq 0)
}
# Review 03.12: after the import loop the table count as l2bot: $afterOut = Invoke-Sql $botCnf $tables, then
# if ($afterState.State -ne 'installed') { throw }.
function Test-Db02AfterChecks($ast02) {
  if (-not $ast02) { return $false }
  $loop = Find-ImportLoop $ast02
  $branch = Find-ImportBranch $ast02
  if (-not ($loop -and $branch)) { return $false }
  $noTables = $branch.Find({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "`$afterState.State -ne 'installed'") -and $node.Clauses[0].Item2.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) -and ($node.Extent.StartOffset -gt $loop.Extent.EndOffset) }, $true)
  $count = $branch.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$afterOut = Invoke-Sql $botCnf $tables') -and ($node.Extent.StartOffset -gt $loop.Extent.EndOffset) }, $true)
  return ([bool]$noTables -and [bool]$count -and ($count.Extent.EndOffset -lt $noTables.Extent.StartOffset))
}
# Review 03.12 (round 4): no Log / Write-Host / Write-Output / Add-Content / throw carries a secret variable ($botPass, $plain,
# $typed, $sec, $rootSec, $t - the text of Database.ini with the l2bot password).
function Test-Db02NoSecrets($ast02) {
  if (-not $ast02) { return $false }
  $speakers = @($ast02.FindAll({ param($node) (($node -is [System.Management.Automation.Language.CommandAst]) -and (@('Log', 'Write-Host', 'Write-Output', 'Add-Content') -contains $node.GetCommandName())) -or ($node -is [System.Management.Automation.Language.ThrowStatementAst]) }, $true))
  if ($speakers.Count -eq 0) { return $false }
  foreach ($speaker in $speakers) {
    $secretVars = @($speaker.FindAll({ param($node) ($node -is [System.Management.Automation.Language.VariableExpressionAst]) -and (@('botPass', 'plain', 'typed', 'sec', 'rootSec', 't', 'loginIni', 'gameIni', 'offerPlain') -contains $node.VariablePath.UserPath) }, $true))
    if ($secretVars.Count -gt 0) { return $false }
  }
  return $true
}
# The statement right before / after a node in its block ($null when there is none).
function Get-NextStatement($node, $step) {
  $own = Get-OwnStatement $node
  if (-not $own) { return $null }
  $at = $own.At + $step
  if (($at -lt 0) -or ($at -ge $own.Block.Count)) { return $null }
  return $own.Block[$at]
}
function Test-IfThrow($stmt, $condText) {
  return (($stmt -is [System.Management.Automation.Language.IfStatementAst]) -and ($stmt.Clauses[0].Item1.Extent.Text -eq $condText) -and [bool]$stmt.Clauses[0].Item2.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true))
}
# Review 03.12 (round 4, A): the wiring of the decisions - the first Get-L2ReimportDecision with $null, right after it
# if ($decision -eq 'refuse') { throw }; the second with "$typed" from the Read-Host right above it, right after it
# if ($decision -ne 'go') { throw }; both get $players, $dbCounts['bots'], $dbCounts['accounts']; $dbCounts[$countKey] = $countRead.Count;
# $players = [math]::Max(0, total - bots) of $dbCounts; K4 - if ($running.Count -gt 0) { throw }.
function Test-Db02Wiring($ast02) {
  if (-not $ast02) { return $false }
  $decisions = @(Find-CommandNodes $ast02 'Get-L2ReimportDecision' | Sort-Object { $_.Extent.StartOffset })
  if ($decisions.Count -ne 2) { return $false }
  foreach ($call in $decisions) {
    $parts = @($call.CommandElements | ForEach-Object { $_.Extent.Text })
    if (($parts.Count -ne 5) -or ($parts[1] -ne '$players') -or ($parts[2] -ne "`$dbCounts['bots']") -or ($parts[3] -ne "`$dbCounts['accounts']")) { return $false }
  }
  if (@($decisions[0].CommandElements)[4].Extent.Text -ne '$null') { return $false }
  if (-not (Test-IfThrow (Get-NextStatement $decisions[0] 1) "`$decision -eq 'refuse'")) { return $false }
  if (@($decisions[1].CommandElements)[4].Extent.Text -ne '"$typed"') { return $false }
  $asked = Get-NextStatement $decisions[1] -1
  if ((-not $asked) -or ($asked.Extent.Text -notmatch '^\$typed = Read-Host ')) { return $false }
  if (-not (Test-IfThrow (Get-NextStatement $decisions[1] 1) "`$decision -ne 'go'")) { return $false }
  $countSet = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$dbCounts[$countKey] = $countRead.Count') }
  $playerSet = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$players') -and ($node.Right.Extent.Text -eq "[math]::Max(0, `$dbCounts['total'] - `$dbCounts['bots'])") }
  $serverIf = Find-FirstNode $ast02 { param($node) Test-IfThrow $node '$running.Count -gt 0' }
  return ([bool]$countSet -and [bool]$playerSet -and [bool]$serverIf -and ($countSet.Extent.EndOffset -lt $decisions[0].Extent.StartOffset) -and ($playerSet.Extent.EndOffset -lt $decisions[0].Extent.StartOffset))
}
# Review 03.12 (round 4, D): in step 4 - after $importSchema, before CREATE USER - $schemaFiles[$part] for login and game, a part with
# 0 files throws; the import loop takes $schemaFiles[$part]. Also run: the foreach of the step on temporary folders
# ($script:PartsRoot\one_empty: login empty - throws; \both: one file in each - no throw, two lists).
function Test-Db02PartsFirst($ast02) {
  if (-not $ast02) { return $false }
  $create = Find-StringNode $ast02 'CREATE USER'
  $gate = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$importSchema') }
  $partsLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and $node.Body.Extent.Text.Contains('$schemaFiles[$part] = @(Get-ChildItem') }
  $importLoop = Find-ImportLoop $ast02
  if (-not ($create -and $gate -and $partsLoop -and $importLoop)) { return $false }
  if (-not (($partsLoop.Extent.StartOffset -gt $gate.Extent.EndOffset) -and ($partsLoop.Extent.EndOffset -lt $create.Extent.StartOffset))) { return $false }
  if (-not ($partsLoop.Condition.Extent.Text.Contains("'login'") -and $partsLoop.Condition.Extent.Text.Contains("'game'"))) { return $false }
  $inner = $importLoop.Find({ param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and ($node.Condition.Extent.Text -eq '$schemaFiles[$part]') }, $true)
  if (-not $inner) { return $false }
  $run = [ScriptBlock]::Create('param($sqlRoot, $Build) $schemaFiles = @{}; ' + $partsLoop.Extent.Text + '; return $schemaFiles')
  $emptyThrew = $false
  try { $null = & $run (Join-Path $script:PartsRoot 'one_empty') 'zip' } catch { $emptyThrew = "$($_.Exception.Message)".Contains('nothing was changed') -and "$($_.Exception.Message)".Contains('login') }
  $fullThrew = $false; $lists = $null
  try { $lists = & $run (Join-Path $script:PartsRoot 'both') 'zip' } catch { $fullThrew = $true }
  return ($emptyThrew -and (-not $fullThrew) -and $lists -and ($lists['login'].Count -eq 1) -and ($lists['game'].Count -eq 1))
}
# Review 03.12 (round 4, C): the root password file. After the login loop no Read-Host runs while the file of root is on disk (the last
# New-Cnf 'root' / Remove-Item -LiteralPath $rootCnf before each later Read-Host is a Remove-Item); the second file is made from $rootSec.
function Test-Db02RootAsk($ast02) {
  if (-not $ast02) { return $false }
  $loginLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForStatementAst]) -and $node.Body.Extent.Text.Contains("New-Cnf 'root'") }
  if (-not $loginLoop) { return $false }
  $after = $loginLoop.Extent.EndOffset
  $events = @()
  foreach ($made in @(Find-CommandNodes $ast02 'New-Cnf' | Where-Object { ($_.Extent.StartOffset -gt $after) -and (@($_.CommandElements)[1].Extent.Text -eq "'root'") })) { $events += @{ At = $made.Extent.StartOffset; Kind = 'made' } }
  foreach ($gone in @(Find-CommandNodes $ast02 'Remove-Item' | Where-Object { ($_.Extent.StartOffset -gt $after) -and $_.Extent.Text.Contains('-LiteralPath $rootCnf') })) { $events += @{ At = $gone.Extent.StartOffset; Kind = 'gone' } }
  $asks = @(Find-CommandNodes $ast02 'Read-Host' | Where-Object { $_.Extent.StartOffset -gt $after })
  if ($asks.Count -eq 0) { return $false }
  foreach ($ask in $asks) {
    $before = @($events | Where-Object { $_.At -lt $ask.Extent.StartOffset } | Sort-Object { $_.At })
    if (($before.Count -eq 0) -or ($before[$before.Count - 1].Kind -ne 'gone')) { return $false }
  }
  # 04.12 (evening): two questions may remake the file (REIMPORT, the root password) - every $plain taken from a SecureString after
  # the login loop comes from $rootSec (the typed password that logged in), and there is at least one.
  $remade = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$plain') -and ($node.Extent.StartOffset -gt $after) -and $node.Right.Extent.Text.Contains('SecureStringToBSTR') }, $true))
  return (($remade.Count -gt 0) -and (@($remade | Where-Object { -not $_.Right.Extent.Text.Contains('SecureStringToBSTR($rootSec)') }).Count -eq 0))
}
# Review 03.12 (round 4, C): the root file is removed right after the SQL of step 5 ($out = Invoke-Sql $rootCnf $setup) and before
# if ($setupRc -ne 0); no Invoke-Sql / New-Cnf 'root' after it; Database.ini written after it.
function Test-Db02RootGone($ast02) {
  if (-not $ast02) { return $false }
  $setupSql = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$out = Invoke-Sql $rootCnf $setup') }
  $rcIf = Find-FirstNode $ast02 { param($node) Test-IfThrow $node '$setupRc -ne 0' }
  $write = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.InvokeMemberExpressionAst]) -and $node.Extent.Text.StartsWith('[IO.File]::WriteAllText($ini') }
  if (-not ($setupSql -and $rcIf -and $write)) { return $false }
  $gone = @(Find-CommandNodes $ast02 'Remove-Item' | Where-Object { $_.Extent.Text.Contains('-LiteralPath $rootCnf') -and ($_.Extent.StartOffset -gt $setupSql.Extent.EndOffset) -and ($_.Extent.EndOffset -lt $rcIf.Extent.StartOffset) })
  if ($gone.Count -ne 1) { return $false }
  $lateUse = @(Find-CommandNodes $ast02 'Invoke-Sql' | Where-Object { ($_.Extent.StartOffset -gt $gone[0].Extent.EndOffset) -and $_.Extent.Text.Contains('$rootCnf') })
  # 04.12: the one root file made after it is the one of the answer Y to the offer to remove the root password (Test-Db02ClearAsk).
  $lateMade = @(Find-CommandNodes $ast02 'New-Cnf' | Where-Object { ($_.Extent.StartOffset -gt $gone[0].Extent.EndOffset) -and (@($_.CommandElements)[1].Extent.Text -eq "'root'") -and (-not (Test-InClause $_ '$clearWanted')) })
  return (($lateUse.Count -eq 0) -and ($lateMade.Count -eq 0) -and ($write.Extent.StartOffset -gt $gone[0].Extent.EndOffset))
}
# Review 03.12 (round 4, C): a failed login attempt removes its own file - the else of if ($rc -eq 0) in the login loop has
# Remove-Item -LiteralPath $cnf.
function Test-Db02RootFailed($ast02) {
  if (-not $ast02) { return $false }
  $loginLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForStatementAst]) -and $node.Body.Extent.Text.Contains("New-Cnf 'root'") }
  if (-not $loginLoop) { return $false }
  $probeIf = $loginLoop.Body.Find({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$rc -eq 0') }, $true)
  if ((-not $probeIf) -or (-not $probeIf.ElseClause)) { return $false }
  return [bool]$probeIf.ElseClause.Find({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Remove-Item') -and $node.Extent.Text.Contains('-LiteralPath $cnf') }, $true)
}
# Review 03.12 (round 4, E / F): "no characters" names the accounts; the found-mark line and the refusals by the mark say how to leave
# the mark by hand ($markHint: '' with -Reimport, the advice with the path otherwise - evaluated).
function Test-Db02MarkExit($ast02) {
  if (-not $ast02) { return $false }
  $noChars = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('no characters in the database') }
  if ((-not $noChars) -or (-not $noChars.Extent.Text.Contains("(accounts `$(`$dbCounts['accounts']))"))) { return $false }
  $found = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('Found the mark') }
  if ((-not $found) -or (-not $found.Extent.Text.Contains('delete the mark by hand: $SchemaMark'))) { return $false }
  $hints = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$markHint') }, $true))
  if ($hints.Count -ne 1) { return $false }
  $hint = [ScriptBlock]::Create('param($Reimport, $SchemaMark) ' + $hints[0].Right.Extent.Text)
  if (("$(& $hint $true 'X:\m.txt')" -ne '') -or (-not "$(& $hint $false 'X:\m.txt')".Contains('delete the mark by hand: X:\m.txt'))) { return $false }
  $refusals = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -and $node.Extent.Text.Contains(' refused - nothing was changed') }, $true))
  if ($refusals.Count -lt 2) { return $false }
  return (@($refusals | Where-Object { -not $_.Extent.Text.Contains('$markHint') }).Count -eq 0)
}
# Review 03.12: the result of every New-Cnf call goes into $tmpFiles in the same statement or the next one of its block.
function Test-Db02CnfCleanup($ast02) {
  if (-not $ast02) { return $false }
  $calls = @(Find-CommandNodes $ast02 'New-Cnf')
  if ($calls.Count -eq 0) { return $false }
  foreach ($call in $calls) {
    $assign = $call.Parent
    while ($assign -and -not ($assign -is [System.Management.Automation.Language.AssignmentStatementAst])) { $assign = $assign.Parent }
    if (-not $assign) { return $false }
    if ($assign.Left.Extent.Text -eq '$tmpFiles') { continue }
    $block = @($assign.Parent.Statements)
    $at = [array]::IndexOf($block, $assign)
    if (($at -lt 0) -or ($at + 1 -ge $block.Count)) { return $false }
    if ($block[$at + 1].Extent.Text -ne ('$tmpFiles += ' + $assign.Left.Extent.Text)) { return $false }
  }
  return $true
}
# K5: after the import loop and before SETUP 02 FINISHED - if ($fail -gt 0) { throw ... -Reimport }.
function Test-Db02FailThrow($ast02) {
  if (-not $ast02) { return $false }
  $loop = Find-ImportLoop $ast02
  $finished = Find-StringNode $ast02 'SETUP 02 FINISHED'
  if (-not ($loop -and $finished)) { return $false }
  $failIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$fail -gt 0') -and ($node.Extent.StartOffset -gt $loop.Extent.EndOffset) -and ($node.Extent.EndOffset -lt $finished.Extent.StartOffset) }
  if (-not $failIf) { return $false }
  $failThrow = $failIf.Clauses[0].Item2.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true)
  return ([bool]$failThrow -and $failThrow.Extent.Text.Contains('02_database.bat -Reimport') -and $failThrow.Extent.Text.Contains('Format-L2FailList'))
}
# K3: every import loop is in the then-block of if ($importSchema); $importSchema (one assignment) is true only for empty, or
# installed with -Reimport - evaluated on the four states, unknown never imports.
function Test-Db02ImportGate($ast02) {
  if (-not $ast02) { return $false }
  $loops = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and $node.Body.Extent.Text.Contains('$f.FullName') -and $node.Body.Extent.Text.Contains('Invoke-Sql') }, $true))
  if ($loops.Count -eq 0) { return $false }
  foreach ($loop in $loops) {
    $gated = $false
    for ($up = $loop.Parent; $up; $up = $up.Parent) {
      if ($up -is [System.Management.Automation.Language.IfStatementAst]) {
        foreach ($clause in $up.Clauses) {
          if (($clause.Item1.Extent.Text -eq '$importSchema') -and ($loop.Extent.StartOffset -ge $clause.Item2.Extent.StartOffset) -and ($loop.Extent.EndOffset -le $clause.Item2.Extent.EndOffset)) { $gated = $true }
        }
      }
    }
    if (-not $gated) { return $false }
  }
  $assigns = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$importSchema') }, $true))
  if ($assigns.Count -ne 1) { return $false }
  $gate = [ScriptBlock]::Create('param($dbState, $wantReimport) ' + $assigns[0].Right.Extent.Text)
  $want = @(@('unknown', $false, $false), @('unknown', $true, $false), @('empty', $false, $true), @('empty', $true, $true), @('installed', $false, $false), @('installed', $true, $true))
  foreach ($case in $want) {
    if ([bool](& $gate @{ State = $case[0]; Count = $null } $case[1]) -ne $case[2]) { return $false }
  }
  return $true
}
# Rule of the project (CLAUDE.md 6.5): no two variable names of a script differ only by case.
function Test-NoCaseTwins($ast02) {
  if (-not $ast02) { return $false }
  $spellings = @{}
  foreach ($var in @($ast02.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true))) {
    $varName = $var.VariablePath.UserPath
    $key = $varName.ToLowerInvariant()
    if (-not $spellings.ContainsKey($key)) { $spellings[$key] = @() }
    if ($spellings[$key] -cnotcontains $varName) { $spellings[$key] += $varName }
  }
  return (@($spellings.Values | Where-Object { @($_).Count -gt 1 }).Count -eq 0)
}

# ---- 04.12 (owner's quiz, ADR-0026): the root password of step 02 and the l2bot way of a re-run.
# A node is in the then-block of an if clause whose condition text is $condText (any if around it).
function Test-InClause($node, $condText) {
  for ($up = $node.Parent; $up; $up = $up.Parent) {
    if ($up -is [System.Management.Automation.Language.IfStatementAst]) {
      foreach ($clause in $up.Clauses) {
        if (($clause.Item1.Extent.Text -eq $condText) -and ($node.Extent.StartOffset -ge $clause.Item2.Extent.StartOffset) -and ($node.Extent.EndOffset -le $clause.Item2.Extent.EndOffset)) { return $true }
      }
    }
  }
  return $false
}
# A node runs only on the root way: in the then-block of if ($dbMode -eq 'root'), or in the else of if ($dbMode -eq 'l2bot').
function Test-InRootBranch($node) {
  for ($up = $node.Parent; $up; $up = $up.Parent) {
    if (-not ($up -is [System.Management.Automation.Language.IfStatementAst])) { continue }
    foreach ($clause in $up.Clauses) {
      if (($clause.Item1.Extent.Text -eq "`$dbMode -eq 'root'") -and ($node.Extent.StartOffset -ge $clause.Item2.Extent.StartOffset) -and ($node.Extent.EndOffset -le $clause.Item2.Extent.EndOffset)) { return $true }
    }
    if ($up.ElseClause -and ($up.Clauses.Count -eq 1) -and ($up.Clauses[0].Item1.Extent.Text -eq "`$dbMode -eq 'l2bot'") -and ($node.Extent.StartOffset -ge $up.ElseClause.Extent.StartOffset) -and ($node.Extent.EndOffset -le $up.ElseClause.Extent.EndOffset)) { return $true }
  }
  return $false
}
# The body of a function of a script text as a script block ($null when the text does not parse or has no such function).
function Get-TextBody($scriptText, $functionName) {
  if (-not $scriptText) { return $null }
  $textAst = Get-TextTree $scriptText
  if (-not $textAst) { return $null }
  $fn = $textAst.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1
  if (-not $fn) { return $null }
  return $fn.Body.GetScriptBlock()
}
# Cases of a function: each an @{ T = title; Ok = bool }. A spoiled function is caught when one of its cases says no.
function Test-CasesCaught($cases) {
  return (@($cases).Count -gt 0) -and (@($cases | Where-Object { -not $_.Ok }).Count -gt 0)
}
# Get-L2DbMode: all conditions hold - l2bot; each one broken alone - root.
function Get-ModeCases($modeFn) {
  if (-not $modeFn) { return @() }
  $good = @{ Login = 'l2bot'; Password = 'Pw7x' }
  $table = @(
    @('all hold - l2bot', $good, $good, $false, $false, $true, 'installed', 'l2bot'),
    @('login ini not read ($null) - root', $null, $good, $false, $false, $true, 'installed', 'root'),
    @('game ini not read ($null) - root', $good, $null, $false, $false, $true, 'installed', 'root'),
    @('no Login in the login ini - root', @{ Login = $null; Password = 'Pw7x' }, $good, $false, $false, $true, 'installed', 'root'),
    @('no Password in the login ini - root', @{ Login = 'l2bot'; Password = $null }, $good, $false, $false, $true, 'installed', 'root'),
    @('no Login in the game ini - root', $good, @{ Login = $null; Password = 'Pw7x' }, $false, $false, $true, 'installed', 'root'),
    @('no Password in the game ini - root', $good, @{ Login = 'l2bot'; Password = $null }, $false, $false, $true, 'installed', 'root'),
    @('Logins differ between the files - root', $good, @{ Login = 'l2bot2'; Password = 'Pw7x' }, $false, $false, $true, 'installed', 'root'),
    @('Passwords differ only by case - root', $good, @{ Login = 'l2bot'; Password = 'pw7x' }, $false, $false, $true, 'installed', 'root'),
    @('Login root in both files (not the step user) - root', @{ Login = 'root'; Password = 'Pw7x' }, @{ Login = 'root'; Password = 'Pw7x' }, $false, $false, $true, 'installed', 'root'),
    @('-Reimport - root', $good, $good, $true, $false, $true, 'installed', 'root'),
    @('the mark of an incomplete import - root', $good, $good, $false, $true, $true, 'installed', 'root'),
    @('l2bot login failed - root', $good, $good, $false, $false, $false, 'installed', 'root'),
    @('l2bot login not tried ($null) - root', $good, $good, $false, $false, $null, 'installed', 'root'),
    @('tables empty - root', $good, $good, $false, $false, $true, 'empty', 'root'),
    @('tables unknown - root', $good, $good, $false, $false, $true, 'unknown', 'root'),
    @('tables not counted ($null) - root', $good, $good, $false, $false, $true, $null, 'root'))
  $out = @()
  foreach ($row in $table) {
    $got = & $modeFn $row[1] $row[2] 'l2bot' $row[3] $row[4] $row[5] $row[6]
    $out += @{ T = "mode: $($row[0]) (got $got)"; Ok = ($got -eq $row[7]) }
  }
  return $out
}
# Get-L2ForeignDbs: the answer of the list query in batch mode (header db_name / table_count, then name<TAB>tables).
function Get-ForeignCases($foreignFn) {
  if (-not $foreignFn) { return @() }
  $head = "db_name`ttable_count"
  $sys = @("information_schema`t79", "l2jmobiusinterlude`t150", "mysql`t31", "performance_schema`t52", "sys`t101")
  $out = @()
  $got = & $foreignFn (@($head) + $sys) 0 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: only the system ones and the game database - read, none'; Ok = ($got.Ok -and (@($got.Names).Count -eq 0)) }
  $got = & $foreignFn (@($head) + $sys + @("test`t0")) 0 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: an empty test - read, none'; Ok = ($got.Ok -and (@($got.Names).Count -eq 0)) }
  $got = & $foreignFn (@($head) + $sys + @("test`t3")) 0 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: test with 3 tables - read, test'; Ok = ($got.Ok -and ((@($got.Names) -join ',') -eq 'test')) }
  $got = & $foreignFn (@($head) + $sys + @("shop`t12", "wiki`t0")) 0 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: shop (12 tables) and an empty wiki - read, both foreign'; Ok = ($got.Ok -and ((@($got.Names) -join ',') -eq 'shop,wiki')) }
  $got = & $foreignFn (@($head) + ($sys | ForEach-Object { "$_`r" })) 0 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: lines with a CR at the end - read, none'; Ok = ($got.Ok -and (@($got.Names).Count -eq 0)) }
  $got = & $foreignFn @("ERROR 1045 (28000): Access denied for user 'root'@'localhost' (using password: YES)") 1 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: exit code 1 - not read, the reason kept'; Ok = ((-not $got.Ok) -and $got.Error.Contains('exit code 1') -and $got.Error.Contains('Access denied')) }
  $got = & $foreignFn (@($head) + $sys) $null 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: no exit code - not read'; Ok = (-not $got.Ok) }
  $got = & $foreignFn @() 0 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: no output - not read'; Ok = (-not $got.Ok) }
  $got = & $foreignFn $sys 0 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: no header (-N output) - not read'; Ok = (-not $got.Ok) }
  $got = & $foreignFn (@($head) + $sys + @('Warning: something odd')) 0 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: a line that is not name<TAB>number - not read'; Ok = ((-not $got.Ok) -and $got.Error.StartsWith('not a line of the list')) }
  $got = & $foreignFn @($head, "mysql`t31", "sys`t101") 0 'l2jmobiusinterlude'
  $out += @{ T = 'foreign: no information_schema in the list - not read'; Ok = (-not $got.Ok) }
  return $out
}
# Get-L2RootOffer: typed password, the list, the answer ($null - not asked yet).
function Get-OfferCases($offerFn) {
  if (-not $offerFn) { return @() }
  $none = @{ Ok = $true; Names = @(); Error = '' }
  $other = @{ Ok = $true; Names = @('shop'); Error = '' }
  $unread = @{ Ok = $false; Names = @(); Error = 'exit code 1' }
  $table = @(
    @('no typed password (root without one, or l2bot) - none', $false, $none, $null, 'none'),
    @('no typed password, answer Y - none', $false, $none, 'Y', 'none'),
    @('typed, the list not read - unread', $true, $unread, $null, 'unread'),
    @('typed, no list at all ($null) - unread', $true, $null, $null, 'unread'),
    @('typed, other databases - foreign', $true, $other, $null, 'foreign'),
    @('typed, other databases, answer Y - foreign', $true, $other, 'Y', 'foreign'),
    @('typed, no other databases - ask', $true, $none, $null, 'ask'),
    @('answer Y - clear', $true, $none, 'Y', 'clear'),
    @('answer y - clear', $true, $none, 'y', 'clear'),
    @('answer " Y " - clear', $true, $none, ' Y ', 'clear'),
    @('answer yes - keep', $true, $none, 'yes', 'keep'),
    @('answer empty - keep', $true, $none, '', 'keep'),
    @('answer N - keep', $true, $none, 'N', 'keep'),
    @('answer YY - keep', $true, $none, 'YY', 'keep'))
  $out = @()
  foreach ($row in $table) {
    $got = & $offerFn $row[1] $row[2] $row[3]
    $out += @{ T = "offer: $($row[0]) (got $got)"; Ok = ($got -eq $row[4]) }
  }
  return $out
}
# Get-L2RootClearSql: one ALTER USER IF EXISTS for root@localhost / 127.0.0.1 / ::1 with IDENTIFIED BY '', then FLUSH PRIVILEGES.
function Get-ClearSqlCases($clearFn) {
  if (-not $clearFn) { return @() }
  $sql = "$(& $clearFn)"
  $pairs = @([regex]::Matches($sql, "'([^']*)'@'([^']*)'") | ForEach-Object { @{ User = $_.Groups[1].Value; Host = $_.Groups[2].Value } })
  $statements = @($sql -split ';' | ForEach-Object { $_.Trim() } | Where-Object { $_ })
  $out = @()
  $out += @{ T = 'clear SQL: two statements - ALTER USER IF EXISTS ..., FLUSH PRIVILEGES'; Ok = (($statements.Count -eq 2) -and $statements[0].StartsWith('ALTER USER IF EXISTS ') -and ($statements[1] -eq 'FLUSH PRIVILEGES')) }
  $hostList = @($pairs | ForEach-Object { $_.Host })
  $hostsExact = ($hostList.Count -eq 3) -and (@($hostList | Select-Object -Unique).Count -eq 3) -and (@('localhost', '127.0.0.1', '::1' | Where-Object { $hostList -cnotcontains $_ }).Count -eq 0)
  $out += @{ T = "clear SQL: the hosts are exactly localhost, 127.0.0.1, ::1 (got $($hostList -join ', '))"; Ok = $hostsExact }
  $out += @{ T = 'clear SQL: only the user root'; Ok = (($pairs.Count -gt 0) -and (@($pairs | Where-Object { $_.User -cne 'root' }).Count -eq 0)) }
  $out += @{ T = "clear SQL: no '%'"; Ok = (-not $sql.Contains('%')) }
  $out += @{ T = "clear SQL: each user IDENTIFIED BY '' (three), no other password"; Ok = (([regex]::Matches($sql, "IDENTIFIED BY ''").Count -eq 3) -and ([regex]::Matches($sql, 'IDENTIFIED BY').Count -eq 3)) }
  $out += @{ T = 'clear SQL: ASCII'; Ok = (-not ($sql.ToCharArray() | Where-Object { [int]$_ -gt 127 } | Select-Object -First 1)) }
  return $out
}
# Read-L2DbLogin: made-up ini files in $script:LoginDir (never the real Database.ini).
function Get-LoginCases($loginFn, $secretWord) {
  if (-not $loginFn) { return @() }
  $dir = $script:LoginDir
  $plainAscii = New-Object System.Text.ASCIIEncoding
  $files = [ordered]@{
    good    = "# Database`r`nURL = jdbc:mariadb://localhost:3307/l2jmobiusinterlude?useUnicode=true`r`nLogin = l2bot`r`nPassword = $secretWord`r`n"
    lf      = "URL = jdbc:mariadb://localhost/l2jmobiusinterlude`nLogin=l2bot`nPassword=$secretWord`n"
    other   = "Login = l2bot`r`n# Password = $secretWord`r`npassword = $secretWord`r`nPassword2 = $secretWord`r`n"
    empty   = "Login = l2bot`r`nPassword = `r`n"
    twice   = "Login = l2bot`r`nPassword = $secretWord`r`nPassword = other1`r`n"
    tail    = "Login = l2bot`r`nPassword = $secretWord `r`n"
    slash   = "Login = l2bot`r`nPassword = ab\cd`r`n"
  }
  foreach ($name in @($files.Keys)) { [IO.File]::WriteAllText((Join-Path $dir "$name.ini"), $files[$name], $plainAscii) }
  $out = @()
  $script:LogLines = @()
  $said = @(& $loginFn (Join-Path $dir 'good.ini') *>&1)
  $got = @($said | Where-Object { $_ -is [hashtable] }) | Select-Object -First 1
  $out += @{ T = 'login read: a good file - Login l2bot and the password'; Ok = ($got -and ($got.Login -ceq 'l2bot') -and ($got.Password -ceq $secretWord)) }
  $out += @{ T = 'login read: prints nothing - one value (a hashtable), no Log line'; Ok = (($said.Count -eq 1) -and ($said[0] -is [hashtable]) -and ($script:LogLines.Count -eq 0)) }
  $got = & $loginFn (Join-Path $dir 'lf.ini')
  $out += @{ T = 'login read: LF line ends, no spaces around = - read'; Ok = (($got.Login -ceq 'l2bot') -and ($got.Password -ceq $secretWord)) }
  $got = & $loginFn (Join-Path $dir 'other.ini')
  $out += @{ T = 'login read: Password only commented / lower case / Password2 - no password, Login read'; Ok = (($null -eq $got.Password) -and ($got.Login -ceq 'l2bot')) }
  $got = & $loginFn (Join-Path $dir 'empty.ini')
  $out += @{ T = 'login read: an empty Password - not read'; Ok = ($null -eq $got.Password) }
  $got = & $loginFn (Join-Path $dir 'twice.ini')
  $out += @{ T = 'login read: two Password lines - not read'; Ok = ($null -eq $got.Password) }
  $got = & $loginFn (Join-Path $dir 'tail.ini')
  $out += @{ T = 'login read: a space at the end of the password - not read'; Ok = ($null -eq $got.Password) }
  $got = & $loginFn (Join-Path $dir 'slash.ini')
  $out += @{ T = 'login read: a backslash in the password - not read'; Ok = ($null -eq $got.Password) }
  $message = ''
  $got = $null
  try { $got = & $loginFn (Join-Path $dir 'none.ini') } catch { $message = "$($_.Exception.Message)" }
  $out += @{ T = 'login read: no file - both $null, no exception'; Ok = (($message -eq '') -and $got -and ($null -eq $got.Login) -and ($null -eq $got.Password)) }
  $heldPath = Join-Path $dir 'good.ini'
  $held = New-Object IO.FileStream($heldPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  try { $got = & $loginFn $heldPath } finally { $held.Dispose() }
  $out += @{ T = 'login read: held exclusively - both $null'; Ok = (($null -eq $got.Login) -and ($null -eq $got.Password)) }
  return $out
}
# Step 6 run on temporary server folders ($script:IniRunRoot): the foreach of the step (the one that writes $ini) on two made-up
# Database.ini - on the l2bot way Login / Password stay and the port changes; on the root way the password changes. Also parsed:
# the Login / Password replacements are on the root way only.
function Test-Db02IniLoop($ast02) {
  if (-not $ast02) { return $false }
  $loop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and $node.Body.Extent.Text.Contains('[IO.File]::WriteAllText($ini') }
  if (-not $loop) { return $false }
  $replaces = @($loop.FindAll({ param($node) ($node -is [System.Management.Automation.Language.InvokeMemberExpressionAst]) -and ($node.Extent.Text -match "^\[regex\]::Replace\(\`$t, '\(\?m\)\^(Login|Password)") }, $true))
  if (($replaces.Count -ne 2) -or (@($replaces | Where-Object { -not (Test-InRootBranch $_) }).Count -gt 0)) { return $false }
  $run = [ScriptBlock]::Create('param($Server, $DbUser, $botPass, $DbPort, $dbMode) $Utf8NoBom = New-Object System.Text.UTF8Encoding($false); ' + $loop.Extent.Text)
  $script:IniRuns++
  $base = Join-Path $script:IniRunRoot "run$($script:IniRuns)"
  $iniText = "# Database`r`nURL = jdbc:mariadb://localhost:3306/l2jmobiusinterlude?useUnicode=true`r`nLogin = l2bot`r`nPassword = OldPw42x`r`n"
  foreach ($way in 'l2bot', 'root') {
    foreach ($part in 'login', 'game') {
      New-Item -ItemType Directory -Force -Path (Join-Path $base "$way\$part\config") | Out-Null
      [IO.File]::WriteAllText((Join-Path $base "$way\$part\config\Database.ini"), $iniText, (New-Object System.Text.ASCIIEncoding))
    }
  }
  $script:LogLines = @()
  try {
    & $run (Join-Path $base 'l2bot') 'l2bot' $null 3307 'l2bot'
    & $run (Join-Path $base 'root') 'l2bot' 'NewPw77y' 3307 'root'
  } catch { return $false }
  foreach ($part in 'login', 'game') {
    $botText = [IO.File]::ReadAllText((Join-Path $base "l2bot\$part\config\Database.ini"))
    $rootText = [IO.File]::ReadAllText((Join-Path $base "root\$part\config\Database.ini"))
    if (-not ($botText.Contains("Login = l2bot`r`n") -and $botText.Contains("Password = OldPw42x`r`n") -and $botText.Contains('localhost:3307/'))) { return $false }
    if (-not ($rootText.Contains('Password = NewPw77y') -and (-not $rootText.Contains('OldPw42x')) -and $rootText.Contains('localhost:3307/'))) { return $false }
  }
  return (-not ($script:LogLines | Where-Object { $_.Contains('OldPw42x') -or $_.Contains('NewPw77y') }))
}
# The root login only on the root way: the password Read-Host, the root files of step 3 (before the table state check), the SQL of
# step 5 and its CREATE / ALTER USER / GRANT strings.
function Test-Db02RootOnly($ast02) {
  if (-not $ast02) { return $false }
  $unknownIf = Find-FirstNode $ast02 { param($node) Test-IfThrow $node "`$dbState.State -eq 'unknown'" }
  $asks = @(Find-CommandNodes $ast02 'Read-Host' | Where-Object { $_.Extent.Text.Contains('-AsSecureString') })
  $setupSql = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$out = Invoke-Sql $rootCnf $setup') }
  if (-not ($unknownIf -and $setupSql) -or ($asks.Count -eq 0)) { return $false }
  $rootFiles = @(Find-CommandNodes $ast02 'New-Cnf' | Where-Object { (@($_.CommandElements)[1].Extent.Text -eq "'root'") -and ($_.Extent.StartOffset -lt $unknownIf.Extent.StartOffset) })
  if ($rootFiles.Count -lt 2) { return $false }
  $ddl = @($ast02.FindAll({ param($node) (($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or ($node -is [System.Management.Automation.Language.ExpandableStringExpressionAst])) -and ($node.Value -cmatch '\b(CREATE|ALTER) USER\b|\bGRANT\b') -and (-not (Test-InFunction $node)) }, $true))
  if ($ddl.Count -eq 0) { return $false }
  foreach ($node in @($asks + $rootFiles + $ddl + @($setupSql))) { if (-not (Test-InRootBranch $node)) { return $false } }
  return $true
}
# Root without a password first: one New-Cnf 'root' '' before the first password Read-Host (the one of the check login after Y not
# counted); Invoke-Sql $cnf $probe of that file, $emptyProbe = Get-L2LoginProbe of it, then if ($emptyProbe.State -eq 'in')
# { $rootCnf = $cnf ... } before the login loop; the loop runs only while -not $rootCnf; the password Read-Host is in the loop.
function Test-Db02EmptyFirst($ast02) {
  if (-not $ast02) { return $false }
  $empties = @(Find-CommandNodes $ast02 'New-Cnf' | Where-Object { (@($_.CommandElements).Count -eq 3) -and (@($_.CommandElements)[1].Extent.Text -eq "'root'") -and (@($_.CommandElements)[2].Extent.Text -eq "''") -and (-not (Test-InClause $_ '$clearWanted')) })
  $loginLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForStatementAst]) -and $node.Body.Extent.Text.Contains("New-Cnf 'root'") }
  $asks = @(Find-CommandNodes $ast02 'Read-Host' | Where-Object { $_.Extent.Text.Contains('-AsSecureString') } | Sort-Object { $_.Extent.StartOffset })
  if (($empties.Count -ne 1) -or (-not $loginLoop) -or ($asks.Count -eq 0)) { return $false }
  $empty = $empties[0]
  if (-not ($empty.Extent.EndOffset -lt $asks[0].Extent.StartOffset)) { return $false }
  if (@($asks | Where-Object { ($_.Extent.StartOffset -lt $loginLoop.Body.Extent.StartOffset) -or ($_.Extent.EndOffset -gt $loginLoop.Body.Extent.EndOffset) }).Count -gt 0) { return $false }
  $tried = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Invoke-Sql') -and ($node.Extent.Text -eq 'Invoke-Sql $cnf $probe') -and ($node.Extent.StartOffset -gt $empty.Extent.EndOffset) }
  $judged = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$emptyProbe = Get-L2LoginProbe $out $rc') }
  $okIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "`$emptyProbe.State -eq 'in'") -and $node.Clauses[0].Item2.Extent.Text.Contains('$rootCnf = $cnf') -and ($node.Extent.StartOffset -gt $empty.Extent.EndOffset) }
  if (-not ($tried -and $judged -and $okIf)) { return $false }
  return (($tried.Extent.EndOffset -lt $judged.Extent.StartOffset) -and ($judged.Extent.EndOffset -lt $okIf.Extent.StartOffset) -and ($okIf.Extent.EndOffset -lt $loginLoop.Extent.StartOffset) -and $loginLoop.Condition.Extent.Text.Contains('-not $rootCnf'))
}
# The lines of step 3 but the ones of the password loop never look like a failed root login to the wizard: no Log between the
# headers 3 and 4 outside the login loop matches $hintPattern (taken from setup\00_wizard_steps.ps1); the loop's own line does.
function Test-Db02ProbeLines($ast02) {
  $hintPattern = $script:HintPattern
  if ((-not $ast02) -or (-not $hintPattern)) { return $false }
  $head3 = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('== 3. ') }
  $head4 = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('== 4. ') }
  $loginLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForStatementAst]) -and $node.Body.Extent.Text.Contains("New-Cnf 'root'") }
  if (-not ($head3 -and $head4 -and $loginLoop)) { return $false }
  $lines = @(Find-CommandNodes $ast02 'Log' | Where-Object { ($_.Extent.StartOffset -gt $head3.Extent.EndOffset) -and ($_.Extent.EndOffset -lt $head4.Extent.StartOffset) })
  $outside = @($lines | Where-Object { ($_.Extent.StartOffset -lt $loginLoop.Extent.StartOffset) -or ($_.Extent.EndOffset -gt $loginLoop.Extent.EndOffset) })
  $inside = @($lines | Where-Object { ($_.Extent.StartOffset -gt $loginLoop.Extent.StartOffset) -and ($_.Extent.EndOffset -lt $loginLoop.Extent.EndOffset) })
  if (($outside.Count -lt 4) -or (@($inside | Where-Object { $_.Extent.Text -match $hintPattern }).Count -eq 0)) { return $false }
  return (@($outside | Where-Object { $_.Extent.Text -match $hintPattern }).Count -eq 0)
}
# The wiring of the l2bot way: $schemaMarked and both ini read before the one $dbMode = Get-L2DbMode ... $botLoginOk $botTableState;
# right after the l2bot probe $botProbe = Get-L2LoginProbe of it, then $botLoginOk = ($botProbe.State -eq 'in'); the probe only under
# the pre-check with $true 'installed'; $dbMode before its first use.
function Test-Db02ModeWiring($ast02) {
  if (-not $ast02) { return $false }
  $modes = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$dbMode') }, $true))
  if (($modes.Count -ne 1) -or ($modes[0].Right.Extent.Text -ne 'Get-L2DbMode $loginIni $gameIni $DbUser ([bool]$Reimport) $schemaMarked $botLoginOk $botTableState')) { return $false }
  $mode = $modes[0]
  $marked = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$schemaMarked') }
  $reads = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and (@('$loginIni', '$gameIni') -contains $node.Left.Extent.Text) -and $node.Right.Extent.Text.StartsWith('Read-L2DbLogin (Join-Path $Server ') }, $true))
  $bothRead = (@($reads | Where-Object { $_.Right.Extent.Text.Contains("'login\config\Database.ini'") }).Count -eq 1) -and (@($reads | Where-Object { $_.Right.Extent.Text.Contains("'game\config\Database.ini'") }).Count -eq 1)
  if (-not ($marked -and $bothRead -and ($marked.Extent.EndOffset -lt $mode.Extent.StartOffset) -and (@($reads | Where-Object { $_.Extent.EndOffset -gt $mode.Extent.StartOffset }).Count -eq 0))) { return $false }
  $probe = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$botProbeOut = Invoke-Sql $botCnf $probe') }
  if (-not $probe) { return $false }
  $after = Get-NextStatement $probe 1
  $after2 = Get-NextStatement $probe 2
  if ((-not $after) -or ($after.Extent.Text -ne '$botProbe = Get-L2LoginProbe $botProbeOut $rc') -or (-not $after2) -or ($after2.Extent.Text -ne "`$botLoginOk = (`$botProbe.State -eq 'in')")) { return $false }
  if (-not (Test-InClause $probe "(Get-L2DbMode `$loginIni `$gameIni `$DbUser ([bool]`$Reimport) `$schemaMarked `$true 'installed') -eq 'l2bot'")) { return $false }
  $uses = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($node.VariablePath.UserPath -eq 'dbMode') -and ($node.Extent.StartOffset -lt $mode.Extent.StartOffset) -and (-not (Test-InFunction $node)) }, $true))
  return (($uses.Count -eq 0) -and ($probe.Extent.EndOffset -lt $mode.Extent.StartOffset))
}
# Owner's quiz 04.12 (evening): the question to remove the root password comes right after the password, before anything is changed,
# the removal at the end. The question ($clearTyped = Read-Host, one) - after $foreignDbs = Get-L2ForeignDbs (one), after the
# REIMPORT block, after every throw "nothing was changed", before the header of step 5 and CREATE USER; no Read-Host after it. The
# first Get-L2RootOffer ([bool]$rootSec) $foreignDbs $null before it; it is in the then-block of if ($rootOffer -eq 'ask'), the root
# file not on disk then (the last root file event before it - a removal of $rootCnf right before it), the next one after it a
# $rootCnf = New-Cnf 'root' $plain in the same block, $plain from $rootSec. Right after it the second offer with "$clearTyped", then
# $clearWanted = ($rootOffer -eq 'clear'); $clearWanted set only to $false (before the first offer) or there; the lines for
# 'unread' / 'foreign' and both answers logged before step 5. The removal (review 04.12): if ($clearWanted) after the import
# if / else of step 7 (the last change of the database), before the header of step 8, holding $clearCnf = New-Cnf 'root' $offerPlain
# right after $offerPlain from SecureStringToBSTR($rootSec) (the one $clearCnf made by New-Cnf), the SQL, the file removed within two
# statements after the SQL, no throw; Get-L2RootClearSql called only there; $rootSec set only to $null or by the password loop.
function Test-Db02ClearAsk($ast02) {
  if (-not $ast02) { return $false }
  $head8 = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('== 8. ') }
  $importBranch = Find-ImportBranch $ast02
  $head5 = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('== 5. ') }
  $create = Find-StringNode $ast02 'CREATE USER'
  $foreignReads = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$foreignDbs') -and $node.Right.Extent.Text.StartsWith('Get-L2ForeignDbs ') }, $true))
  $confirmIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "(`$dbState.State -eq 'installed') -and `$wantReimport") }
  $unchanged = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -and $node.Extent.Text.Contains('nothing was changed') }, $true))
  $asks = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$clearTyped') -and $node.Right.Extent.Text.StartsWith('Read-Host ') }, $true))
  $offers = @(Find-CommandNodes $ast02 'Get-L2RootOffer' | Sort-Object { $_.Extent.StartOffset })
  if (-not ($head8 -and $importBranch -and $head5 -and $create -and $confirmIf) -or ($foreignReads.Count -ne 1) -or ($unchanged.Count -eq 0) -or ($asks.Count -ne 1) -or ($offers.Count -ne 2)) { return $false }
  $ask = $asks[0]
  # The place: after the list, the REIMPORT block and every "nothing was changed"; before step 5; no other question after it.
  if (-not (($ask.Extent.StartOffset -gt $foreignReads[0].Extent.EndOffset) -and ($ask.Extent.StartOffset -gt $confirmIf.Extent.EndOffset))) { return $false }
  if (@($unchanged | Where-Object { $_.Extent.EndOffset -gt $ask.Extent.StartOffset }).Count -gt 0) { return $false }
  if (-not (($ask.Extent.EndOffset -lt $head5.Extent.StartOffset) -and ($ask.Extent.EndOffset -lt $create.Extent.StartOffset))) { return $false }
  if (@(Find-CommandNodes $ast02 'Read-Host' | Where-Object { $_.Extent.StartOffset -gt $ask.Extent.EndOffset }).Count -gt 0) { return $false }
  $first = @($offers[0].CommandElements | ForEach-Object { $_.Extent.Text })
  if ((($first -join ' ') -ne 'Get-L2RootOffer ([bool]$rootSec) $foreignDbs $null') -or ($offers[0].Extent.EndOffset -gt $ask.Extent.StartOffset) -or ($offers[0].Extent.StartOffset -lt $foreignReads[0].Extent.EndOffset)) { return $false }
  if (-not (Test-InClause $ask "`$rootOffer -eq 'ask'")) { return $false }
  $second = @($offers[1].CommandElements | ForEach-Object { $_.Extent.Text })
  if (($second -join ' ') -ne 'Get-L2RootOffer ([bool]$rootSec) $foreignDbs "$clearTyped"') { return $false }
  $beforeSecond = Get-NextStatement $offers[1] -1
  if ((-not $beforeSecond) -or ($beforeSecond.Extent.Text -ne $ask.Extent.Text)) { return $false }
  $kept = Get-NextStatement $offers[1] 1
  if ((-not $kept) -or ($kept.Extent.Text -ne "`$clearWanted = (`$rootOffer -eq 'clear')")) { return $false }
  $wantSets = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$clearWanted') }, $true))
  foreach ($wantSet in $wantSets) {
    if ($wantSet.Extent.StartOffset -eq $kept.Extent.StartOffset) { continue }
    if (($wantSet.Right.Extent.Text -ne '$false') -or ($wantSet.Extent.EndOffset -gt $offers[0].Extent.StartOffset)) { return $false }
  }
  # The lines of the question are written at once - before step 5: 'unread', 'foreign', Y and not Y.
  $saidNow = @(Find-CommandNodes $ast02 'Log' | Where-Object { $_.Extent.EndOffset -lt $head5.Extent.StartOffset })
  $unreadLine = @($saidNow | Where-Object { (Test-InClause $_ "`$rootOffer -eq 'unread'") -and $_.Extent.Text.Contains('is not offered') })
  $foreignLine = @($saidNow | Where-Object { (Test-InClause $_ "`$rootOffer -eq 'foreign'") -and $_.Extent.Text.Contains('the root password stays') })
  $yesLine = @($saidNow | Where-Object { ($_.Extent.StartOffset -gt $kept.Extent.EndOffset) -and $_.Extent.Text.Contains('removed after the work with the database') })
  $noLine = @($saidNow | Where-Object { ($_.Extent.StartOffset -gt $kept.Extent.EndOffset) -and $_.Extent.Text.Contains('The root password stays (Y was not typed).') })
  if (($unreadLine.Count -ne 1) -or ($foreignLine.Count -ne 1) -or ($yesLine.Count -ne 1) -or ($noLine.Count -ne 1)) { return $false }
  # The root file events: New-Cnf 'root' (made), Remove-Item -LiteralPath $rootCnf / $clearCnf (gone). Before the question a removal,
  # right before it; the next event after it the file made again in the same block ($rootCnf = New-Cnf 'root' $plain).
  $events = @()
  foreach ($made in @(Find-CommandNodes $ast02 'New-Cnf' | Where-Object { @($_.CommandElements)[1].Extent.Text -eq "'root'" })) { $events += @{ At = $made.Extent.StartOffset; Kind = 'made'; Node = $made } }
  foreach ($gone in @(Find-CommandNodes $ast02 'Remove-Item' | Where-Object { $_.Extent.Text.Contains('-LiteralPath $rootCnf') -or $_.Extent.Text.Contains('-LiteralPath $clearCnf') })) { $events += @{ At = $gone.Extent.StartOffset; Kind = 'gone'; Node = $gone } }
  $before = @($events | Where-Object { $_.At -lt $ask.Extent.StartOffset } | Sort-Object { $_.At })
  if (($before.Count -eq 0) -or ($before[$before.Count - 1].Kind -ne 'gone')) { return $false }
  $goneNow = Get-NextStatement $ask -1
  if ((-not $goneNow) -or ($goneNow.Extent.Text -ne 'Remove-Item -LiteralPath $rootCnf -Force -ErrorAction Stop')) { return $false }
  $afterAsk = @($events | Where-Object { $_.At -gt $ask.Extent.EndOffset } | Sort-Object { $_.At })
  if (($afterAsk.Count -eq 0) -or ($afterAsk[0].Kind -ne 'made') -or (-not (Test-InClause $afterAsk[0].Node "`$rootOffer -eq 'ask'"))) { return $false }
  $remadeAt = Get-OwnStatement $afterAsk[0].Node
  if ((-not $remadeAt) -or ($remadeAt.Block[$remadeAt.At].Extent.Text -ne "`$rootCnf = New-Cnf 'root' `$plain") -or ($remadeAt.At -lt 1) -or (-not $remadeAt.Block[$remadeAt.At - 1].Extent.Text.StartsWith('$plain = ')) -or (-not $remadeAt.Block[$remadeAt.At - 1].Extent.Text.Contains('SecureStringToBSTR($rootSec)'))) { return $false }
  # The removal after the work with the database (after the import if / else of step 7, before step 8), by the kept answer.
  $clearIfs = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$clearWanted') }, $true))
  if ($clearIfs.Count -ne 1) { return $false }
  $clearIf = $clearIfs[0]
  if (-not (($clearIf.Extent.StartOffset -gt $importBranch.Parent.Extent.EndOffset) -and ($clearIf.Extent.EndOffset -lt $head8.Extent.StartOffset))) { return $false }
  $clearBlock = $clearIf.Clauses[0].Item2
  # Review 04.12 (I13): the file of the SQL is the one of the typed password - $clearCnf = New-Cnf 'root' $offerPlain (the only
  # New-Cnf into $clearCnf), right after $offerPlain = ...SecureStringToBSTR($rootSec)...; the check login file ('') is not it.
  $clearMades = @($clearBlock.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$clearCnf') -and $node.Right.Extent.Text.StartsWith('New-Cnf ') }, $true))
  if (($clearMades.Count -ne 1) -or ($clearMades[0].Right.Extent.Text -ne "New-Cnf 'root' `$offerPlain")) { return $false }
  $fromSec = Get-NextStatement $clearMades[0] -1
  if ((-not $fromSec) -or (-not $fromSec.Extent.Text.StartsWith('$offerPlain = ')) -or (-not $fromSec.Extent.Text.Contains('SecureStringToBSTR($rootSec)'))) { return $false }
  $sqlRun = $clearBlock.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$clearOut = Invoke-Sql $clearCnf $clearSql') }, $true)
  if ((-not $sqlRun) -or ($sqlRun.Extent.StartOffset -lt $clearMades[0].Extent.EndOffset)) { return $false }
  # Review 04.12: the file is removed within two statements after the SQL, and not silently - a try whose body removes it with
  # -ErrorAction Stop and whose catch logs a WARNING with the path and "delete it by hand".
  $removedSoon = $false
  foreach ($step in 1, 2) {
    $next = Get-NextStatement $sqlRun $step
    if (-not ($next -is [System.Management.Automation.Language.TryStatementAst])) { continue }
    $removes = $next.Body.Find({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Remove-Item') -and $node.Extent.Text.Contains('-LiteralPath $clearCnf') -and $node.Extent.Text.Contains('-ErrorAction Stop') }, $true)
    $told = @($next.CatchClauses | Where-Object { $_.Body.Extent.Text.Contains('WARNING') -and $_.Body.Extent.Text.Contains('delete it by hand') -and $_.Body.Extent.Text.Contains('$clearCnf') })
    if ($removes -and ($told.Count -gt 0)) { $removedSoon = $true }
  }
  if (-not $removedSoon) { return $false }
  if ($clearBlock.Find({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true)) { return $false }
  $sqlCalls = @(Find-CommandNodes $ast02 'Get-L2RootClearSql')
  if (($sqlCalls.Count -ne 1) -or (-not (Test-InClause $sqlCalls[0] '$clearWanted'))) { return $false }
  $loginLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForStatementAst]) -and $node.Body.Extent.Text.Contains("New-Cnf 'root'") }
  if (-not $loginLoop) { return $false }
  $secSets = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$rootSec') }, $true))
  foreach ($secSet in $secSets) {
    $inLoop = ($secSet.Extent.StartOffset -gt $loginLoop.Body.Extent.StartOffset) -and ($secSet.Extent.EndOffset -lt $loginLoop.Body.Extent.EndOffset)
    if (($secSet.Right.Extent.Text -ne '$null') -and -not ($inLoop -and ($secSet.Right.Extent.Text -eq '$sec'))) { return $false }
  }
  return $true
}
# The then-block of if ($clearWanted) - the removal at the end of the step ($null when there is none).
function Find-ClearBlock($ast02) {
  $clearIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$clearWanted') }
  if (-not $clearIf) { return $null }
  return $clearIf.Clauses[0].Item2
}
# Review 04.12: after the SQL that removes the password, a login of root without a password decides the line - $checkCnf = New-Cnf
# 'root' '', Invoke-Sql $checkCnf $probe, $rootCheck = Get-L2LoginProbe of it, if ($rootCheck.State -eq 'in') { the line "without a
# password now" } elseif ($rootCheck.State -eq 'denied') { WARNING "still asks" } else { WARNING "got no answer ... not known" }
# (owner's quiz 04.12 evening: no answer is not "still asks"); no other line of the block says "without a password", and none hangs
# on $clearRc but a WARNING about the code.
function Test-Db02ClearTruth($ast02) {
  if (-not $ast02) { return $false }
  $clearBlock = Find-ClearBlock $ast02
  if (-not $clearBlock) { return $false }
  $sqlRun = $clearBlock.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$clearOut = Invoke-Sql $clearCnf $clearSql') }, $true)
  $made = $clearBlock.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq "`$checkCnf = New-Cnf 'root' ''") }, $true)
  $tried = $clearBlock.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$checkOut = Invoke-Sql $checkCnf $probe') }, $true)
  $judged = $clearBlock.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$rootCheck = Get-L2LoginProbe $checkOut $rc') }, $true)
  $saidIf = $clearBlock.Find({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "`$rootCheck.State -eq 'in'") }, $true)
  if (-not ($sqlRun -and $made -and $tried -and $judged -and $saidIf -and $saidIf.ElseClause)) { return $false }
  if (-not (($sqlRun.Extent.EndOffset -lt $made.Extent.StartOffset) -and ($made.Extent.EndOffset -lt $tried.Extent.StartOffset) -and ($tried.Extent.EndOffset -lt $judged.Extent.StartOffset) -and ($judged.Extent.EndOffset -lt $saidIf.Extent.StartOffset))) { return $false }
  if (($saidIf.Clauses.Count -ne 2) -or ($saidIf.Clauses[1].Item1.Extent.Text -ne "`$rootCheck.State -eq 'denied'")) { return $false }
  $deniedText = $saidIf.Clauses[1].Item2.Extent.Text
  $noAnswerText = $saidIf.ElseClause.Extent.Text
  if (-not ($saidIf.Clauses[0].Item2.Extent.Text.Contains('without a password now') -and $deniedText.Contains('WARNING') -and $deniedText.Contains('still asks'))) { return $false }
  if (-not ($noAnswerText.Contains('WARNING') -and $noAnswerText.Contains('got no answer') -and $noAnswerText.Contains('not known') -and (-not $noAnswerText.Contains('still asks')))) { return $false }
  $claims = @($clearBlock.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('without a password') }, $true))
  if (@($claims | Where-Object { -not (Test-InClause $_ "`$rootCheck.State -eq 'in'") }).Count -gt 0) { return $false }
  $codeIfs = @($clearBlock.FindAll({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and $node.Clauses[0].Item1.Extent.Text.Contains('$clearRc') }, $true))
  foreach ($codeIf in $codeIfs) {
    if (($codeIf.Clauses[0].Item1.Extent.Text -ne '$clearRc -ne 0') -or $codeIf.ElseClause -or (-not $codeIf.Clauses[0].Item2.Extent.Text.Contains('WARNING'))) { return $false }
  }
  return $true
}
# Review 04.12: nothing after Y reaches the catch of the step - the block is $clearCnf = $null and one try (a catch for any
# exception) that holds every other statement; no catch inside the block throws, exits or says FAILED (ADR-0013 counts a catch
# with FAILED as an end of the step), each catch logs a WARNING.
function Test-Db02ClearGuard($ast02) {
  if (-not $ast02) { return $false }
  $clearBlock = Find-ClearBlock $ast02
  if (-not $clearBlock) { return $false }
  $statements = @($clearBlock.Statements)
  $tries = @($statements | Where-Object { $_ -is [System.Management.Automation.Language.TryStatementAst] })
  $others = @($statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.TryStatementAst]) })
  if (($tries.Count -ne 1) -or (@($others | Where-Object { $_.Extent.Text -ne '$clearCnf = $null' }).Count -gt 0)) { return $false }
  $guard = $tries[0]
  if (@($guard.CatchClauses | Where-Object { $_.CatchTypes.Count -eq 0 }).Count -eq 0) { return $false }
  if (-not $guard.Body.Extent.Text.Contains('Invoke-Sql $clearCnf $clearSql')) { return $false }
  foreach ($catchNode in @($clearBlock.FindAll({ param($node) $node -is [System.Management.Automation.Language.CatchClauseAst] }, $true))) {
    $bad = $catchNode.Body.Find({ param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -or ($node -is [System.Management.Automation.Language.ExitStatementAst]) }, $true)
    if ($bad -or $catchNode.Body.Extent.Text.Contains('FAILED') -or (-not $catchNode.Body.Extent.Text.Contains('WARNING'))) { return $false }
  }
  return $true
}
# Review 04.12: the port statements of step 3 run on an output with the client WARNING first ($seenPort = ... | Select-Object -Last 1
# and the if after it) - Invoke-Sql and Log stood in for; the port taken is the one of the last line.
function Test-Db02PortLast($ast02) {
  if (-not $ast02) { return $false }
  $seen = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$seenPort') }
  if (-not $seen) { return $false }
  $portIf = Get-NextStatement $seen 1
  if (-not ($portIf -is [System.Management.Automation.Language.IfStatementAst])) { return $false }
  $runText = 'param($warnLine) function Invoke-Sql { param($cnfArg, $fileArg) return @($warnLine, "@@port", "3399") }; function Log($m) { }; $portCnf = "x"; $portSql = "y"; $DbPort = 3306; ' + $seen.Extent.Text + "`r`n" + $portIf.Extent.Text + "`r`nreturn `$DbPort"
  try { $got = & ([ScriptBlock]::Create($runText)) 'WARNING: option --ssl-verify-server-cert is disabled, because of an insecure passwordless login.' } catch { return $false }
  return ("$got" -eq '3399')
}
# Get-L2LoginProbe: lines of the probe of 04.12 (MariaDB 12.3.4, report of the lead) and made-up ones (marked).
function Get-ProbeCases($probeFn) {
  if (-not $probeFn) { return @() }
  $warn = 'WARNING: option --ssl-verify-server-cert is disabled, because of an insecure passwordless login.'
  $denied = "ERROR 1045 (28000): Access denied for user 'root'@'localhost' (using password: NO)"
  $out = @()
  $got = & $probeFn @($warn, $denied) 1
  $out += @{ T = 'probe (real, A1): WARNING + ERROR 1045 (using password: NO), exit 1 - denied, the last line the error'; Ok = (($got.State -eq 'denied') -and ($got.Last -eq $denied)) }
  $got = & $probeFn @($warn, 'VERSION()', '12.3.4-MariaDB') 0
  $out += @{ T = 'probe (real, A17): WARNING + VERSION() + 12.3.4-MariaDB, exit 0 - in, the last line the version'; Ok = (($got.State -eq 'in') -and ($got.Last -eq '12.3.4-MariaDB')) }
  $got = & $probeFn @($warn, "VERSION()`tCURRENT_USER()", "12.3.4-MariaDB`troot@localhost") 0
  $out += @{ T = 'probe (real, C1): WARNING + two columns, exit 0 - in'; Ok = (($got.State -eq 'in') -and ($got.Last -eq "12.3.4-MariaDB`troot@localhost")) }
  $got = & $probeFn @('VERSION()', '12.3.4-MariaDB') 0
  $out += @{ T = 'probe (real, A2): with a password, no WARNING - in'; Ok = (($got.State -eq 'in') -and ($got.Last -eq '12.3.4-MariaDB')) }
  $l2botDenied = "ERROR 1045 (28000): Access denied for user 'l2bot'@'localhost' (using password: YES)"
  $got = & $probeFn @($l2botDenied) 1
  $out += @{ T = 'probe (made up after A1): l2bot denied (using password: YES) - denied'; Ok = (($got.State -eq 'denied') -and ($got.Last -eq $l2botDenied)) }
  $noServer = "ERROR 2002 (HY000): Can't connect to server on '127.0.0.1' (10061)"
  $got = & $probeFn @($warn, $noServer) 1
  $out += @{ T = 'probe (made up): WARNING + ERROR 2002 Cannot connect - error, the last line the error'; Ok = (($got.State -eq 'error') -and ($got.Last -eq $noServer)) }
  $got = & $probeFn @("ERROR 2003 (HY000): Can't connect to MySQL server on '127.0.0.1:3399' (10061)") 1
  $out += @{ T = 'probe (made up): ERROR 2003 - error'; Ok = ($got.State -eq 'error') }
  $got = & $probeFn @() 1
  $out += @{ T = 'probe: no output, exit 1 - error, "no output"'; Ok = (($got.State -eq 'error') -and ($got.Last -eq 'no output')) }
  $got = & $probeFn @('12.3.4-MariaDB') $null
  $out += @{ T = 'probe: no exit code - not in'; Ok = ($got.State -ne 'in') }
  $got = & $probeFn @(('ERROR 2013 ' + ('x' * 400))) 1
  $out += @{ T = 'probe: a long error - cut to 200 characters'; Ok = ($got.Last.Length -eq 200) }
  return $out
}
# Owner's quiz 04.12 (evening): the error text of Get-L2TableState / Read-L2Count on the real lines of MariaDB 12.3.4 - a login
# without a password starts with the client WARNING; the error is the first other line, the WARNING only when it is alone.
$script:WarnLine = 'WARNING: option --ssl-verify-server-cert is disabled, because of an insecure passwordless login.'
$script:Denied1045 = "ERROR 1045 (28000): Access denied for user 'root'@'localhost' (using password: NO)"
$script:NoServer2002 = "ERROR 2002 (HY000): Can't connect to server on '127.0.0.1' (10061)"
function Get-StateErrCases($stateFn) {
  if (-not $stateFn) { return @() }
  $warn = $script:WarnLine
  $out = @()
  $got = & $stateFn @($warn, $script:Denied1045) 1
  $out += @{ T = "table state error: WARNING + ERROR 1045, exit 1 - the error line, not the WARNING (got: $($got.Error))"; Ok = (($got.State -eq 'unknown') -and ($got.Error -eq "exit code 1: $($script:Denied1045)")) }
  $got = & $stateFn @($warn, $script:NoServer2002) 1
  $out += @{ T = "table state error: WARNING + ERROR 2002, exit 1 - the error line (got: $($got.Error))"; Ok = (($got.State -eq 'unknown') -and ($got.Error -eq "exit code 1: $($script:NoServer2002)")) }
  $got = & $stateFn @($warn) 1
  $out += @{ T = "table state error: only the WARNING, exit 1 - the WARNING as before (got: $($got.Error))"; Ok = (($got.State -eq 'unknown') -and ($got.Error -eq "exit code 1: $warn")) }
  $got = & $stateFn @() 1
  $out += @{ T = "table state error: no output, exit 1 - as before (got: $($got.Error))"; Ok = (($got.State -eq 'unknown') -and ($got.Error -eq 'exit code 1, no output')) }
  return $out
}
function Get-CountErrCases($countFn) {
  if (-not $countFn) { return @() }
  $warn = $script:WarnLine
  $out = @()
  $got = & $countFn @($warn, $script:Denied1045) 1
  $out += @{ T = "count error: WARNING + ERROR 1045, exit 1 - not read, the error line, not the WARNING (got: $($got.Error))"; Ok = ((-not $got.Ok) -and ($got.Error -eq "exit code 1: $($script:Denied1045)")) }
  $got = & $countFn @($warn, $script:NoServer2002) 1
  $out += @{ T = "count error: WARNING + ERROR 2002, exit 1 - not read, the error line (got: $($got.Error))"; Ok = ((-not $got.Ok) -and ($got.Error -eq "exit code 1: $($script:NoServer2002)")) }
  $got = & $countFn @($warn) 1
  $out += @{ T = "count error: only the WARNING, exit 1 - not read, the WARNING as before (got: $($got.Error))"; Ok = ((-not $got.Ok) -and ($got.Error -eq "exit code 1: $warn")) }
  $got = & $countFn @() 1
  $out += @{ T = "count error: no output, exit 1 - not read, as before (got: $($got.Error))"; Ok = ((-not $got.Ok) -and ($got.Error -eq 'exit code 1: no output')) }
  $got = & $countFn @($warn, "ERROR 1146 (42S02) at line 1: Table 'l2jmobiusinterlude.accounts' doesn't exist") 1
  $out += @{ T = 'count error: WARNING + ERROR 1146, exit 1 - read, 0 (as without the WARNING)'; Ok = ($got.Ok -and ($got.Count -eq 0)) }
  return $out
}
# Owner's quiz 04.12 (evening): the lines after the check login of root (the end block) for 'denied' and for no answer ('error'),
# evaluated with real last lines - they differ for the same last line, and none matches a hint pattern of the wizard (review 04.12:
# every pattern of 00_wizard_steps.ps1, the wrong root password one among them).
function Test-Db02CheckLines($ast02) {
  $patterns = @($script:WizardPatterns)
  if ((-not $ast02) -or ($patterns.Count -eq 0)) { return $false }
  $clearBlock = Find-ClearBlock $ast02
  if (-not $clearBlock) { return $false }
  $saidIf = $clearBlock.Find({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "`$rootCheck.State -eq 'in'") }, $true)
  if ((-not $saidIf) -or ($saidIf.Clauses.Count -ne 2) -or (-not $saidIf.ElseClause) -or ($saidIf.Clauses[1].Item1.Extent.Text -ne "`$rootCheck.State -eq 'denied'")) { return $false }
  $lineOf = {
    param($block)
    $logs = @($block.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') }, $true))
    if (($logs.Count -ne 1) -or (@($logs[0].CommandElements).Count -ne 2)) { return $null }
    return [ScriptBlock]::Create('param($rootCheck) ' + @($logs[0].CommandElements)[1].Extent.Text)
  }
  $deniedSays = & $lineOf $saidIf.Clauses[1].Item2
  $errorSays = & $lineOf $saidIf.ElseClause
  if (-not ($deniedSays -and $errorSays)) { return $false }
  foreach ($last in @($script:Denied1045, $script:NoServer2002, 'no output')) {
    $deniedText = "$(& $deniedSays @{ State = 'denied'; Last = $last })"
    $errorText = "$(& $errorSays @{ State = 'error'; Last = $last })"
    if ((-not $deniedText) -or (-not $errorText) -or ($deniedText -eq $errorText)) { return $false }
    if (Test-HintHit @($deniedText, $errorText) $patterns) { return $false }
  }
  return $true
}
# Any of the texts matches any of the patterns (as the wizard reads a log: -match, case-insensitive).
function Test-HintHit($texts, $patterns) {
  foreach ($said in @($texts)) { foreach ($pattern in @($patterns)) { if ("$said" -match $pattern) { return $true } } }
  return $false
}
# Review 04.12 (round 4): the removal reaches its SQL - $clearTried is set twice only: $false in step 4 (before step 5, with
# $clearWanted = $false) and $true in the removal block right before $clearOut = Invoke-Sql $clearCnf $clearSql; the block stands
# after the import if / else of step 7 and before the header of step 8 (a failure of the launchers cannot skip it).
function Test-Db02ClearPlace($ast02) {
  if (-not $ast02) { return $false }
  $clearBlock = Find-ClearBlock $ast02
  $importBranch = Find-ImportBranch $ast02
  $head5 = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('== 5. ') }
  $head8 = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('== 8. ') }
  if (-not ($clearBlock -and $importBranch -and $head5 -and $head8)) { return $false }
  $clearIf = $clearBlock.Parent
  if (-not (($clearIf.Extent.StartOffset -gt $importBranch.Parent.Extent.EndOffset) -and ($clearIf.Extent.EndOffset -lt $head8.Extent.StartOffset))) { return $false }
  # Review 04.12 (round 5): right after the import if / else - nothing in between (a statement there could fail and skip the removal).
  if (-not [object]::ReferenceEquals((Get-NextStatement $clearIf -1), $importBranch.Parent)) { return $false }
  $triedSets =@($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$clearTried') }, $true))
  if ($triedSets.Count -ne 2) { return $false }
  $early = @($triedSets | Where-Object { $_.Right.Extent.Text -eq '$false' })
  $late = @($triedSets | Where-Object { $_.Right.Extent.Text -eq '$true' })
  if (($early.Count -ne 1) -or ($late.Count -ne 1)) { return $false }
  $wantFalse = Get-NextStatement $early[0] -1
  if ((-not $wantFalse) -or ($wantFalse.Extent.Text -ne '$clearWanted = $false') -or ($early[0].Extent.EndOffset -gt $head5.Extent.StartOffset)) { return $false }
  $sqlNext = Get-NextStatement $late[0] 1
  if ((-not $sqlNext) -or ($sqlNext.Extent.Text -ne '$clearOut = Invoke-Sql $clearCnf $clearSql')) { return $false }
  return (($late[0].Extent.StartOffset -gt $clearBlock.Extent.StartOffset) -and ($late[0].Extent.EndOffset -lt $clearBlock.Extent.EndOffset))
}
# Review 04.12 (round 4): the catch of the step says the root password was not removed - if ($clearWanted -and (-not $clearTried))
# { Log "...was not removed..." } right in the catch, before the Log with SETUP 02 FAILED; the catch still ends with exit 1; the line
# (evaluated) matches no hint pattern of the wizard.
function Test-Db02NotRemoved($ast02) {
  $patterns = @($script:WizardPatterns)
  if ((-not $ast02) -or ($patterns.Count -eq 0)) { return $false }
  $tryNode = @($ast02.EndBlock.Statements | Where-Object { $_ -is [System.Management.Automation.Language.TryStatementAst] }) | Select-Object -First 1
  if ((-not $tryNode) -or ($tryNode.CatchClauses.Count -ne 1)) { return $false }
  $catchNode = $tryNode.CatchClauses[0]
  $body = @($catchNode.Body.Statements)
  $notIf = @($body | Where-Object { ($_ -is [System.Management.Automation.Language.IfStatementAst]) -and $_.Extent.Text.Contains('was not removed') })
  $failedAt = -1
  for ($at = 0; $at -lt $body.Count; $at++) { if ($body[$at].Extent.Text -match '^Log .*SETUP 02 FAILED') { $failedAt = $at; break } }
  if (($notIf.Count -ne 1) -or ($failedAt -lt 0) -or (-not (Test-ExitOne $catchNode $ast02))) { return $false }
  $guard = $notIf[0]
  if (($guard.Clauses.Count -ne 1) -or $guard.ElseClause -or ($guard.Clauses[0].Item1.Extent.Text -ne '$clearWanted -and (-not $clearTried)')) { return $false }
  if ([array]::IndexOf($body, $guard) -ge $failedAt) { return $false }
  $logs = @($guard.Clauses[0].Item2.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') }, $true))
  if (($logs.Count -ne 1) -or (@($logs[0].CommandElements).Count -ne 2)) { return $false }
  $said = "$(& ([ScriptBlock]::Create(@($logs[0].CommandElements)[1].Extent.Text)))"
  return ($said.Contains('was not removed') -and (-not $said.StartsWith('WARNING')) -and (-not (Test-HintHit @($said) $patterns)))
}
# Review 04.12 (round 4, instead of hand copies of the lines): every Log of step 3 outside the password loop, evaluated with real
# last lines of MariaDB and both l2bot outcomes, matches no hint pattern of the wizard (the loop's own line is the wrong root
# password hint on purpose - Test-Db02ProbeLines).
function Test-Db02StepLines($ast02) {
  $patterns = @($script:WizardPatterns)
  if ((-not $ast02) -or ($patterns.Count -eq 0)) { return $false }
  $head3 = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('== 3. ') }
  $head4 = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('== 4. ') }
  $loginLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForStatementAst]) -and $node.Body.Extent.Text.Contains("New-Cnf 'root'") }
  if (-not ($head3 -and $head4 -and $loginLoop)) { return $false }
  $lines = @(Find-CommandNodes $ast02 'Log' | Where-Object { ($_.Extent.StartOffset -gt $head3.Extent.EndOffset) -and ($_.Extent.EndOffset -lt $head4.Extent.StartOffset) -and (($_.Extent.EndOffset -lt $loginLoop.Extent.StartOffset) -or ($_.Extent.StartOffset -gt $loginLoop.Extent.EndOffset)) })
  if ($lines.Count -lt 6) { return $false }
  $lasts = @($script:Denied1045, "ERROR 1045 (28000): Access denied for user 'l2bot'@'localhost' (using password: YES)", $script:NoServer2002, '12.3.4-MariaDB', 'no output')
  $said = @()
  foreach ($line in $lines) {
    if (@($line.CommandElements).Count -ne 2) { return $false }
    # $Matches: the port line of step 3 reads it after its own -match (review 04.12, round 5 - not the harness's last match).
    $say = [ScriptBlock]::Create('param($emptyProbe, $botProbe, $botLoginOk, $botState, $botTableState, $DbName, $DbPort, $Matches) ' + @($line.CommandElements)[1].Extent.Text)
    foreach ($last in $lasts) {
      foreach ($loginOk in $true, $false) {
        try { $said += "$(& $say @{ State = 'denied'; Last = $last } @{ State = 'denied'; Last = $last } $loginOk @{ Count = 150 } 'installed' 'l2jmobiusinterlude' 3307 @{ 0 = 'port 3307'; 1 = '3307' })" } catch { return $false }
      }
    }
  }
  return (($said.Count -ge 60) -and (-not (Test-HintHit $said $patterns)))
}
# A copy of a text with the first $old replaced by $new; $null when $old is not there (the spoil did not apply).
function Edit-Spoil($source, $old, $new) {
  $at = $source.IndexOf($old)
  if ($at -lt 0) { return $null }
  return $source.Substring(0, $at) + $new + $source.Substring($at + $old.Length)
}
# The same, but the first $old after the first $anchor; $null when either is not there.
function Edit-SpoilAfter($source, $anchor, $old, $new) {
  $from = $source.IndexOf($anchor)
  if ($from -lt 0) { return $null }
  $at = $source.IndexOf($old, $from)
  if ($at -lt 0) { return $null }
  return $source.Substring(0, $at) + $new + $source.Substring($at + $old.Length)
}
# A spoiled copy is caught: it applied, still parses, and the check says no.
function Test-Caught($spoiled, $checkName) {
  if (-not $spoiled) { return $false }
  $spoiledTree = Get-TextTree $spoiled
  if (-not $spoiledTree) { return $false }
  return (-not (& $checkName $spoiledTree))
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

  "== Step 02: guards K3 / K4 / K5 and -Reimport (functions parsed, made-up data, no database)"
  $step02 = Join-Path $Root 'setup\02_database.ps1'
  $tableState = Get-Body $step02 'Get-L2TableState'
  $readCount = Get-Body $step02 'Read-L2Count'
  $reimportDecision = Get-Body $step02 'Get-L2ReimportDecision'
  $serverPick = Get-Body $step02 'Select-L2ServerProcess'
  $droppedTables = Get-Body $step02 'Get-L2DroppedTables'
  $failList = Get-Body $step02 'Format-L2FailList'

  # Get-L2TableState: the answer of mysql in batch mode is the header COUNT(*) and the number.
  $got = & $tableState @('COUNT(*)', '0') 0
  Check 'table state: 0 tables, exit 0 - empty, 0' (($got.State -eq 'empty') -and ($got.Count -eq 0))
  $got = & $tableState @('COUNT(*)', '5') 0
  Check 'table state: 5 tables, exit 0 - installed, 5' (($got.State -eq 'installed') -and ($got.Count -eq 5))
  $got = & $tableState @('COUNT(*)', "  12`t ", '') 0
  Check 'table state: a number with spaces and an empty last line - installed, 12' (($got.State -eq 'installed') -and ($got.Count -eq 12))
  $got = & $tableState @() 0
  Check 'table state: no output, exit 0 - unknown (the old code took it for 0)' (($got.State -eq 'unknown') -and ($null -eq $got.Count) -and ($got.Error -eq 'no output'))
  $got = & $tableState $null 0
  Check 'table state: $null output - unknown' ($got.State -eq 'unknown')
  $got = & $tableState @("ERROR 1045 (28000): Access denied for user 'root'@'localhost' (using password: YES)") 1
  Check 'table state: an error text, exit 1 - unknown, the error is kept short' (($got.State -eq 'unknown') -and $got.Error.Contains('Access denied') -and ($got.Error.Length -le 200))
  $got = & $tableState @('COUNT(*)', '5') 1
  Check 'table state: a number but exit code 1 - unknown' ($got.State -eq 'unknown')
  $got = & $tableState @('COUNT(*)', 'ERROR 2013 (HY000): Lost connection') 0
  Check 'table state: exit 0 but the last line is not a number - unknown' (($got.State -eq 'unknown') -and $got.Error.StartsWith('not a number'))
  $got = & $tableState @('COUNT(*)', '5') $null
  Check 'table state: no exit code - unknown' ($got.State -eq 'unknown')
  $got = & $tableState @(('ERROR ' + ('x' * 500))) 1
  Check 'table state: a long error - cut to 200 characters' (($got.State -eq 'unknown') -and ($got.Error.Length -eq 200))

  # Read-L2Count: a number; a missing table (1146) is 0; any other error - not read.
  $got = & $readCount @('COUNT(*)', '7') 0
  Check 'count: 7, exit 0 - read, 7' ($got.Ok -and ($got.Count -eq 7))
  $got = & $readCount @('COUNT(*)', ' 0 ') 0
  Check 'count: 0 with spaces - read, 0' ($got.Ok -and ($got.Count -eq 0))
  $got = & $readCount @("ERROR 1146 (42S02) at line 1: Table 'l2jmobiusinterlude.accounts' doesn't exist") 1
  Check 'count: error 1146 (the table does not exist) - read, 0' ($got.Ok -and ($got.Count -eq 0))
  $got = & $readCount @("ERROR (42S02) at line 1: Table 'x.characters' doesn't exist") 1
  Check "count: ""doesn't exist"" without the number - read, 0" ($got.Ok -and ($got.Count -eq 0))
  $got = & $readCount @('ERROR 2013 (HY000): Lost connection to server during query') 1
  Check 'count: another error - not read, no number' ((-not $got.Ok) -and ($null -eq $got.Count) -and $got.Error.Contains('Lost connection'))
  $got = & $readCount @() 0
  Check 'count: no output, exit 0 - not read' (-not $got.Ok)
  $got = & $readCount @("Table 'x' doesn't exist") 0
  Check "count: ""doesn't exist"" with exit 0 and no number - not read" (-not $got.Ok)
  $got = & $readCount @('COUNT(*)', '7') 1
  Check 'count: a number with exit code 1 - not read' (-not $got.Ok)

  # Get-L2ReimportDecision: players, bots, accounts, the typed word ($null - not asked yet).
  Check 'reimport: 0 players, 0 bots - go without a question' ((& $reimportDecision 0 0 3 $null) -eq 'go')
  Check 'reimport: 0 players, 0 bots, 0 accounts - go' ((& $reimportDecision 0 0 0 $null) -eq 'go')
  Check 'reimport: 2 players - ask' ((& $reimportDecision 2 0 1 $null) -eq 'ask')
  Check 'reimport: only bots (0 players, 5 bots) - ask' ((& $reimportDecision 0 5 5 $null) -eq 'ask')
  Check 'reimport: characters + REIMPORT - go' ((& $reimportDecision 2 5 6 'REIMPORT') -eq 'go')
  Check 'reimport: characters + " REIMPORT " (Trim) - go' ((& $reimportDecision 2 5 6 ' REIMPORT ') -eq 'go')
  Check 'reimport: characters + reimport (lower case) - refuse' ((& $reimportDecision 2 5 6 'reimport') -eq 'refuse')
  Check 'reimport: characters + empty input - refuse' ((& $reimportDecision 2 5 6 '') -eq 'refuse')
  Check 'reimport: characters + yes - refuse' ((& $reimportDecision 2 5 6 'yes') -eq 'refuse')
  Check 'reimport: characters + REIMPORT2 - refuse' ((& $reimportDecision 2 5 6 'REIMPORT2') -eq 'refuse')
  Check 'reimport: players not read - refuse, even with REIMPORT' (((& $reimportDecision $null 5 6 $null) -eq 'refuse') -and ((& $reimportDecision $null 5 6 'REIMPORT') -eq 'refuse'))
  Check 'reimport: bots not read - refuse' ((& $reimportDecision 2 $null 6 'REIMPORT') -eq 'refuse')
  Check 'reimport: accounts not read, no characters - refuse (no number, no import)' ((& $reimportDecision 0 0 $null $null) -eq 'refuse')

  # Select-L2ServerProcess: made-up processes with CommandLine (as Get-CimInstance Win32_Process gives them).
  $procs = @(
    [pscustomobject]@{ ProcessId = 11; CommandLine = '"D:\L2\tools\jdk-27\bin\java.exe" -Xmx4g -jar ..\libs\GameServer.jar' },
    [pscustomobject]@{ ProcessId = 12; CommandLine = 'java.exe -jar ..\libs\LoginServer.jar' },
    [pscustomobject]@{ ProcessId = 13; CommandLine = 'java.exe -jar ide.jar' },
    [pscustomobject]@{ ProcessId = 14; CommandLine = $null },
    [pscustomobject]@{ ProcessId = 15; CommandLine = 'java.exe -jar GameServerXjar' })
  $picked = @(& $serverPick $procs)
  Check 'server processes: GameServer.jar and LoginServer.jar are picked, other java and an empty CommandLine are not' ((($picked | ForEach-Object { $_.ProcessId }) -join ',') -eq '11,12')
  Check 'server processes: none given - none picked' ((@(& $serverPick $null)).Count -eq 0)
  Check 'server processes: one Game server - one picked' ((@(& $serverPick @($procs[0]))).Count -eq 1)
  # 04.12: the spoils below look for CRLF text (git on Windows with core.autocrlf gives CRLF; with .gitattributes eol=crlf, ADR-0024,
  # every checkout and the ZIP too); a working tree with LF is read as CRLF as well, so the checks do not depend on the line endings.
  $text09 = [IO.File]::ReadAllText((Join-Path $Root 'setup\09_build_bots.ps1')) -replace '\r?\n', "`r`n"
  $text02 = [IO.File]::ReadAllText($step02) -replace '\r?\n', "`r`n"
  Check 'server processes: the same pattern as step 09 (GameServer\.jar|LoginServer\.jar, java.exe by Get-CimInstance)' ($text09.Contains("-match 'GameServer\.jar|LoginServer\.jar'") -and $text02.Contains("-match 'GameServer\.jar|LoginServer\.jar'") -and $text02.Contains("Get-CimInstance Win32_Process -Filter `"Name='java.exe'`""))

  # Get-L2DroppedTables: temporary sql\login and sql\game with the forms of the real files.
  $sqlTest = Join-Path $Work 'sql02'
  New-Item -ItemType Directory -Force -Path (Join-Path $sqlTest 'login'), (Join-Path $sqlTest 'game') | Out-Null
  [IO.File]::WriteAllText((Join-Path $sqlTest 'login\accounts.sql'), "DROP TABLE IF EXISTS ``accounts``;`r`nCREATE TABLE IF NOT EXISTS ``accounts`` (login VARCHAR(45));`r`n", $ascii)
  [IO.File]::WriteAllText((Join-Path $sqlTest 'game\character_offline_play.sql'), "DROP TABLE IF EXISTS character_offline_play;`nCREATE TABLE character_offline_play (x INT);`n", $ascii)
  [IO.File]::WriteAllText((Join-Path $sqlTest 'game\herb_droplist_groups.sql'), (("-- line`r`n" * 16) + "DROP TABLE IF EXISTS ``herb_droplist_groups``;`r`n"), $ascii)
  [IO.File]::WriteAllText((Join-Path $sqlTest 'game\characters.sql'), "CREATE TABLE IF NOT EXISTS ``characters`` (account_name VARCHAR(45));`r`n-- DROP TABLE characters is not run`r`n", $ascii)
  [IO.File]::WriteAllText((Join-Path $sqlTest 'game\notes.txt'), "DROP TABLE IF EXISTS ``notes``;`r`n", $ascii)
  $dropList = @(& $droppedTables $sqlTest)
  Check "dropped tables: accounts, character_offline_play, herb_droplist_groups (line 17); not characters, not a comment, not a .txt (got: $($dropList -join ', '))" (($dropList -join ',') -eq 'accounts,character_offline_play,herb_droplist_groups')
  Check 'dropped tables: no sql folder - an empty list' ((@(& $droppedTables (Join-Path $Work 'no_sql'))).Count -eq 0)

  # Format-L2FailList: at most 10 names, then "and N more".
  Check 'fail list: 3 names - all three' ((& $failList @('login\a.sql', 'game\b.sql', 'game\c.sql')) -eq 'login\a.sql, game\b.sql, game\c.sql')
  $tenNames = @(1..10 | ForEach-Object { "game\f$_.sql" })
  Check 'fail list: 10 names - all ten, no "more"' ((& $failList $tenNames) -eq ($tenNames -join ', '))
  $twelveNames = @(1..12 | ForEach-Object { "game\f$_.sql" })
  Check 'fail list: 12 names - the first 10 and "and 2 more"' ((& $failList $twelveNames) -eq ((@($twelveNames[0..9]) -join ', ') + ' and 2 more'))
  Check 'fail list: one name' ((& $failList @('game\x.sql')) -eq 'game\x.sql')

  # Test-L2DbIni (review 03.12): made-up ini files in a temporary folder - never the real Database.ini.
  $iniCheck = Get-Body $step02 'Test-L2DbIni'
  $iniDir = Join-Path $Work 'ini02'
  New-Item -ItemType Directory -Force -Path $iniDir | Out-Null
  $secretWord = 'S3cretValue42'
  $goodIni = "# Database`r`nURL = jdbc:mariadb://localhost:3307/l2jmobiusinterlude?useUnicode=true`r`nLogin = l2bot`r`nPassword = $secretWord`r`n"
  $iniGood = Join-Path $iniDir 'good.ini'
  [IO.File]::WriteAllText($iniGood, $goodIni, $ascii)
  $iniResults = @()
  $got = & $iniCheck $iniGood; $iniResults += $got
  Check 'ini check: Login, Password, URL there, writable - no problem' ($got -eq '')
  $got = & $iniCheck (Join-Path $iniDir 'none.ini'); $iniResults += $got
  Check 'ini check: no file - "is missing"' ("$got".EndsWith('none.ini is missing'))
  $iniRo = Join-Path $iniDir 'readonly.ini'
  [IO.File]::WriteAllText($iniRo, $goodIni, $ascii)
  (Get-Item -LiteralPath $iniRo).IsReadOnly = $true
  $got = & $iniCheck $iniRo; $iniResults += $got
  (Get-Item -LiteralPath $iniRo).IsReadOnly = $false
  Check 'ini check: read-only - "is read-only"' ("$got".EndsWith('readonly.ini is read-only'))
  $iniNoPass = Join-Path $iniDir 'nopass.ini'
  [IO.File]::WriteAllText($iniNoPass, "URL = jdbc:mysql://localhost/l2jmobiusinterlude`r`nLogin = l2bot`r`n# Password = $secretWord`r`npassword = $secretWord`r`nPassword2 = $secretWord`r`n", $ascii)
  $got = & $iniCheck $iniNoPass; $iniResults += $got
  Check "ini check: Password only commented / lower case / Password2 - no line 'Password =' (got: $got)" ("$got".EndsWith("nopass.ini has no line 'Password ='"))
  $iniNoTwo = Join-Path $iniDir 'notwo.ini'
  [IO.File]::WriteAllText($iniNoTwo, "Password = $secretWord`r`n", $ascii)
  $got = & $iniCheck $iniNoTwo; $iniResults += $got
  Check "ini check: no Login and no URL - both named (got: $got)" ("$got".EndsWith("notwo.ini has no line 'Login =', 'URL ='"))
  $iniHeld = Join-Path $iniDir 'held.ini'
  [IO.File]::WriteAllText($iniHeld, $goodIni, $ascii)
  $iniLock = New-Object IO.FileStream($iniHeld, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  try { $got = & $iniCheck $iniHeld; $iniResults += $got } finally { $iniLock.Dispose() }
  Check "ini check: held exclusively - cannot be read, the kind of error only (got: $got)" ("$got" -match 'held\.ini cannot be read \(IOException\)$')
  # Round 4 (B): writable for real - another handle holding it for writing, a deny-write ACL; the check itself changes nothing.
  $iniWriter = Join-Path $iniDir 'writer.ini'
  [IO.File]::WriteAllText($iniWriter, $goodIni, $ascii)
  $writerLock = New-Object IO.FileStream($iniWriter, [IO.FileMode]::Open, [IO.FileAccess]::Write, [IO.FileShare]::Read)
  try { $got = & $iniCheck $iniWriter; $iniResults += $got } finally { $writerLock.Dispose() }
  Check "ini check: held by another program for writing (FileShare.Read) - cannot be written, the kind of error only (got: $got)" ("$got" -match 'writer\.ini cannot be written \(IOException\)$')
  $iniAcl = Join-Path $iniDir 'acl.ini'
  [IO.File]::WriteAllText($iniAcl, $goodIni, $ascii)
  $me = [System.Security.Principal.WindowsIdentity]::GetCurrent().User
  $denyWrite = New-Object System.Security.AccessControl.FileSystemAccessRule($me, [System.Security.AccessControl.FileSystemRights]::WriteData, [System.Security.AccessControl.AccessControlType]::Deny)
  $aclSet = $false
  try { $acl = Get-Acl -LiteralPath $iniAcl; $acl.AddAccessRule($denyWrite); Set-Acl -LiteralPath $iniAcl -AclObject $acl; $aclSet = $true } catch { "  SKIPPED ini check with a deny-write ACL: the ACL could not be set without admin rights ($($_.Exception.GetType().Name))" }
  if ($aclSet) {
    $got = & $iniCheck $iniAcl; $iniResults += $got
    try { $acl = Get-Acl -LiteralPath $iniAcl; [void]$acl.RemoveAccessRule($denyWrite); Set-Acl -LiteralPath $iniAcl -AclObject $acl } catch { "  note: the deny-write rule of $iniAcl could not be removed - the temporary folder may stay" }
    Check "ini check: a deny-write ACL (NTFS rights) - cannot be written, the kind of error only (got: $got)" ("$got" -match 'acl\.ini cannot be written \(UnauthorizedAccessException\)$')
  }
  $hashBefore = (Get-FileHash -LiteralPath $iniGood -Algorithm SHA256).Hash
  (Get-Item -LiteralPath $iniGood).LastWriteTimeUtc = [datetime]::new(2020, 1, 2, 3, 4, 5, [DateTimeKind]::Utc)
  $timeBefore = (Get-Item -LiteralPath $iniGood).LastWriteTimeUtc
  $got = & $iniCheck $iniGood
  Check 'ini check: a good file after the check - no problem, the same hash and the same last write time' (($got -eq '') -and ((Get-FileHash -LiteralPath $iniGood -Algorithm SHA256).Hash -eq $hashBefore) -and ((Get-Item -LiteralPath $iniGood).LastWriteTimeUtc -eq $timeBefore))
  Check 'ini check: no answer carries the content of the file (the password word)' (-not ($iniResults | Where-Object { "$_".Contains($secretWord) -or "$_".Contains('l2bot') -or "$_".Contains('jdbc') }))

  # Save-L2SchemaMark (owner's quiz 03.12): the mark in a folder that does not exist yet; a mark that cannot be written - WARNING, no exception.
  $markSave = Get-Body $step02 'Save-L2SchemaMark'
  $markPath = Join-Path $Work 'mark02\server\setup_state\db_schema_incomplete.txt'
  $script:LogLines = @()
  $markSaved = & $markSave $markPath 3 '3 of 10 SQL files failed'
  Check 'mark: written - returns $true (one value, a boolean)' (($markSaved -is [bool]) -and ($markSaved -eq $true))
  $markRows = if (Test-Path -LiteralPath $markPath) { @([IO.File]::ReadAllText($markPath) -split "`r`n") } else { @() }
  Check "mark: written into a new setup_state folder - name line, date, failed files 3, reason (got: $($markRows -join ' | '))" (($markRows.Count -ge 4) -and ($markRows[0] -eq 'db_schema_incomplete') -and ($markRows[1] -match "^date`t\d{4}-\d\d-\d\d \d\d:\d\d:\d\d$") -and ($markRows[2] -eq "failed_files`t3") -and ($markRows[3] -eq "reason`t3 of 10 SQL files failed"))
  Check 'mark: the log says Mark left' ([bool]($script:LogLines | Where-Object { $_ -like "Mark left: $markPath*" }))
  $markBlocker = Join-Path $Work 'mark02\a_file.txt'
  [IO.File]::WriteAllText($markBlocker, 'x', $ascii)
  $script:LogLines = @()
  $message = ''
  $markSaved = $null
  try { $markSaved = & $markSave (Join-Path $markBlocker 'setup_state\db_schema_incomplete.txt') 1 'x' } catch { $message = "$($_.Exception.Message)" }
  Check 'mark: cannot be written (its folder is a file) - no exception, a WARNING line' (($message -eq '') -and [bool]($script:LogLines | Where-Object { $_ -like 'WARNING: the mark *could not be written*' }))
  Check 'mark: cannot be written - returns $false (one value, a boolean)' (($markSaved -is [bool]) -and ($markSaved -eq $false))

  # The order of the step (parsed) - and each order check catches a spoiled copy of the text.
  $tree02 = Get-TextTree $text02
  Check 'step 02 parses' ([bool]$tree02)
  Check 'step 02: ASCII only' (-not ([IO.File]::ReadAllBytes($step02) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  $heads = @([regex]::Matches($text02, 'Log "`n== (\d+)\. ') | ForEach-Object { $_.Groups[1].Value })
  Check "step 02: step headers of the log are 1..8 in order (got $($heads -join ','))" (($heads -join ',') -eq '1,2,3,4,5,6,7,8')
  Check 'step 02: the end lines SETUP 02 FINISHED / SETUP 02 FAILED: (the wizard reads FINISHED)' ($text02.Contains('Log "`nSETUP 02 FINISHED"') -and $text02.Contains('SETUP 02 FAILED: '))
  Check 'step 02: the old guess "else { 0 }" of the table count is gone' ((-not $text02.Contains('$hadTables')) -and (-not $text02.Contains('else { 0 }')))
  Check 'K4: the server check is in the try, before the first Read-Host' (Test-Db02ServerFirst $tree02)
  Check 'K4 caught: the refusal turned into a log line' (Test-Caught (Edit-Spoil $text02 'throw "Server is running' 'Log "Server is running') 'Test-Db02ServerFirst')
  Check 'K4 caught: a Read-Host before the server check' (Test-Caught ([regex]::new('(?m)^try \{').Replace($text02, "try {`r`n  `$early = Read-Host 'x'", 1)) 'Test-Db02ServerFirst')
  Check 'K3: the state is read and unknown throws before CREATE USER; only probe / port / count run before; -Reimport refusals before CREATE USER' (Test-Db02StateFirst $tree02)
  Check 'K3 caught: unknown only logged' (Test-Caught (Edit-Spoil $text02 "if (`$dbState.State -eq 'unknown') { throw" "if (`$dbState.State -eq 'unknown') { Log") 'Test-Db02StateFirst')
  Check 'K3 caught: the user SQL run before the state is read' (Test-Caught (Edit-Spoil $text02 '  $stateOut = Invoke-Sql $rootCnf $tables' ("  `$out = Invoke-Sql `$rootCnf `$setup`r`n" + '  $stateOut = Invoke-Sql $rootCnf $tables')) 'Test-Db02StateFirst')
  Check 'K3 caught: a -Reimport refusal turned into a log line' (Test-Caught (Edit-Spoil $text02 'throw "$reimportSource refused - nothing was changed (' 'Log "$reimportSource refused - nothing was changed (') 'Test-Db02StateFirst')
  Check 'K3: the import runs only under if ($importSchema), true only for empty or installed + $wantReimport' (Test-Db02ImportGate $tree02)
  Check 'K3 caught: $importSchema true for unknown' (Test-Caught (Edit-Spoil $text02 "`$importSchema = (`$dbState.State -eq 'empty')" "`$importSchema = (`$dbState.State -ne 'installed')") 'Test-Db02ImportGate')
  Check 'K3 caught: the import under if ($true)' (Test-Caught (Edit-Spoil $text02 "  if (`$importSchema) {`r`n    # 03.12 (owner's quiz): the mark goes down" "  if (`$true) {`r`n    # 03.12 (owner's quiz): the mark goes down") 'Test-Db02ImportGate')
  # Swaps of whole sections "  # ---------- N." .. "  # ---------- N+1.".
  $at5 = $text02.IndexOf('  # ---------- 5.'); $at6 = $text02.IndexOf('  # ---------- 6.'); $at7 = $text02.IndexOf('  # ---------- 7.'); $at8 = $text02.IndexOf('  # ---------- 8.')
  $swapped = if (($at6 -ge 0) -and ($at7 -gt $at6) -and ($at8 -gt $at7)) { $text02.Substring(0, $at6) + $text02.Substring($at7, $at8 - $at7) + $text02.Substring($at6, $at7 - $at6) + $text02.Substring($at8) } else { $null }
  $iniEarly = if (($at5 -ge 0) -and ($at6 -gt $at5) -and ($at7 -gt $at6)) { $text02.Substring(0, $at5) + $text02.Substring($at6, $at7 - $at6) + $text02.Substring($at5, $at6 - $at5) + $text02.Substring($at7) } else { $null }
  Check 'K5 order: both Database.ini are written after CREATE USER / ALTER USER and before the import loop' (Test-Db02IniFirst $tree02)
  Check 'K5 order caught: the Database.ini section moved after the import' (Test-Caught $swapped 'Test-Db02IniFirst')
  Check 'K5 order caught: the Database.ini section moved before the password change' (Test-Caught $iniEarly 'Test-Db02IniFirst')
  Check 'K5: after the import loop - if ($fail -gt 0) { throw ... names ... 02_database.bat -Reimport }' (Test-Db02FailThrow $tree02)
  Check 'K5 caught: the failed import only logged' (Test-Caught (Edit-Spoil $text02 'throw "$fail of' 'Log "$fail of') 'Test-Db02FailThrow')
  $failBlock = [regex]::Match($text02, '(?ms)^    if \(\$fail -gt 0\) \{.*?^    \}\r?\n')
  $failMoved = if ($failBlock.Success) { Edit-Spoil ($text02.Remove($failBlock.Index, $failBlock.Length)) "    foreach (`$part in 'login','game') {" ($failBlock.Value + "    foreach (`$part in 'login','game') {") } else { $null }
  Check 'K5 caught: the fail check moved before the import loop' (Test-Caught $failMoved 'Test-Db02FailThrow')
  Check 'step 02: no two variable names differ only by case' (Test-NoCaseTwins $tree02)
  Check 'case twins caught: $Rc next to $rc' (Test-Caught ($text02 + "`r`n`$Rc = 1`r`n") 'Test-NoCaseTwins')

  # Review 03.12 and the mark "schema incomplete" (owner's quiz 03.12).
  Check 'K4: Get-CimInstance -ErrorAction Stop inside a try whose catch throws' (Test-Db02CimStop $tree02)
  Check 'K4 caught: the CIM call without -ErrorAction Stop' (Test-Caught (Edit-Spoil $text02 "-Filter `"Name='java.exe'`" -ErrorAction Stop" "-Filter `"Name='java.exe'`" -ErrorAction SilentlyContinue") 'Test-Db02CimStop')
  Check 'K4 caught: the catch of the CIM call only logs' (Test-Caught (Edit-Spoil $text02 'catch { throw "Could not read the list of processes' 'catch { Log "Could not read the list of processes') 'Test-Db02CimStop')
  Check 'ini: both Database.ini checked (Test-L2DbIni, throw) before the first Read-Host and CREATE USER' (Test-Db02IniCheck $tree02)
  Check 'ini caught: a bad ini only logged' (Test-Caught (Edit-Spoil $text02 'if ($iniProblem) { throw' 'if ($iniProblem) { Log') 'Test-Db02IniCheck')
  Check 'ini caught: only the game ini checked' (Test-Caught (Edit-Spoil $text02 "foreach (`$ini in (Join-Path `$Server 'login\config\Database.ini'), (Join-Path `$Server 'game\config\Database.ini')) {`r`n    `$iniProblem" "foreach (`$ini in (Join-Path `$Server 'game\config\Database.ini')) {`r`n    `$iniProblem") 'Test-Db02IniCheck')
  Check 'mark: each throw of the import branch right after Save-L2SchemaMark (no files, failed files, no tables); removed once, after them' (Test-Db02MarkPaths $tree02)
  Check 'mark caught: no mark before the failed-files throw' (Test-Caught ([regex]::new("(?m)^[ \t]*\`$null = Save-L2SchemaMark \`$SchemaMark \`$fail [^\r\n]*\r?\n").Replace($text02, '', 1)) 'Test-Db02MarkPaths')
  Check 'mark caught: the mark not removed on success' (Test-Caught (Edit-Spoil $text02 'Remove-Item -LiteralPath $SchemaMark' 'Remove-Item -LiteralPath $LogFile') 'Test-Db02MarkPaths')
  Check 'mark caught: the mark left on success too' (Test-Caught (Edit-Spoil $text02 '    Log "Tables in ${DbName}: $($afterState.Count)"' ("    Save-L2SchemaMark `$SchemaMark 0 'x'`r`n" + '    Log "Tables in ${DbName}: $($afterState.Count)"')) 'Test-Db02MarkPaths')
  # Round 3 (owner's quiz 03.12): the mark goes down as soon as the import starts; the re-import names who asked for it.
  Check 'mark start: -not (Save-L2SchemaMark) -> throw, in the import branch before the first Invoke-Sql of the import loop' (Test-Db02MarkStart $tree02)
  $startLine = [regex]::Match($text02, '(?m)^    if \(-not \(Save-L2SchemaMark [^\r\n]*\r?\n')
  $okLine = [regex]::Match($text02, '(?m)^    Log "Imported OK: \$ok, failed: \$fail"\r?\n')
  $startMoved = $null
  if ($startLine.Success -and $okLine.Success -and ($startLine.Index -lt $okLine.Index)) {
    $startMoved = $text02.Substring(0, $startLine.Index) + $text02.Substring($startLine.Index + $startLine.Length, $okLine.Index + $okLine.Length - $startLine.Index - $startLine.Length) + $startLine.Value + $text02.Substring($okLine.Index + $okLine.Length)
  }
  Check 'mark start caught: the start mark moved after the import loop' (Test-Caught $startMoved 'Test-Db02MarkStart')
  Check 'mark start caught: a start mark that cannot be written only logged' (Test-Caught (Edit-Spoil $text02 "'import started')) { throw `"Could not write the mark" "'import started')) { Log `"Could not write the mark") 'Test-Db02MarkStart')
  Check 'mark paths: a start mark followed by Log (not inside if -not ... throw) is a Save without a throw - caught' (Test-Caught (Edit-Spoil $text02 "    if (-not (Save-L2SchemaMark `$SchemaMark 0 'import started')) {" "    `$null = Save-L2SchemaMark `$SchemaMark 0 'import started'`r`n    Log 'x'`r`n    if (`$false) {") 'Test-Db02MarkPaths')
  Check 're-import source: $reimportSource is -Reimport or the mark; the refusals and the lines of the confirmation block name it' (Test-Db02SourceNamed $tree02)
  Check 're-import source caught: a refusal says "-Reimport refused" as a fixed text' (Test-Caught (Edit-Spoil $text02 'throw "$reimportSource refused - nothing was changed (' 'throw "-Reimport refused - nothing was changed (') 'Test-Db02SourceNamed')
  Check 're-import source caught: the "no characters" line without the source' (Test-Caught (Edit-Spoil $text02 'Log "${reimportSource}: no characters' 'Log "-Reimport: no characters') 'Test-Db02SourceNamed')
  Check 're-import source caught: the source always -Reimport' (Test-Caught (Edit-Spoil $text02 "else { 'Re-import by the mark of an incomplete import' }" "else { '-Reimport' }") 'Test-Db02SourceNamed')
  Check 'mark: read by Test-Path; $wantReimport = -Reimport or the mark; the confirmation runs under installed -and $wantReimport' (Test-Db02MarkGate $tree02)
  Check 'mark caught: $wantReimport without the mark' (Test-Caught (Edit-Spoil $text02 '$wantReimport = $Reimport -or $schemaMarked' '$wantReimport = [bool]$Reimport') 'Test-Db02MarkGate')
  Check 'mark caught: the confirmation only for -Reimport (the mark imports without it)' (Test-Caught (Edit-Spoil $text02 "if ((`$dbState.State -eq 'installed') -and `$wantReimport) {" "if ((`$dbState.State -eq 'installed') -and `$Reimport) {") 'Test-Db02MarkGate')
  Check 'import: the tables counted as l2bot after the import - throw when not installed' (Test-Db02AfterChecks $tree02)
  Check 'import caught: the table check after the import removed' (Test-Caught (Edit-Spoil $text02 "if (`$afterState.State -ne 'installed') {" "if (`$afterState.State -eq 'none') {") 'Test-Db02AfterChecks')
  Check 'secrets: no Log / Write-Host / throw carries $botPass, $plain, $typed, $sec' (Test-Db02NoSecrets $tree02)
  Check 'secrets caught: Log with $botPass' (Test-Caught ($text02 + "`r`nLog `"pass `$botPass`"`r`n") 'Test-Db02NoSecrets')
  Check 'secrets caught: throw with $typed' (Test-Caught (Edit-Spoil $text02 '(the word REIMPORT was not typed).' '(typed: $typed).') 'Test-Db02NoSecrets')
  Check 'secrets caught: Write-Host $plain' (Test-Caught ($text02 + "`r`nWrite-Host `$plain`r`n") 'Test-Db02NoSecrets')
  Check 'secrets caught: Log $sec' (Test-Caught ($text02 + "`r`nLog `$sec`r`n") 'Test-Db02NoSecrets')
  Check 'secrets caught: Log "Updated $ini $t" (the ini text with the l2bot password)' (Test-Caught (Edit-Spoil $text02 'Log "Updated $ini (password not shown; database port $DbPort)"' 'Log "Updated $ini $t"') 'Test-Db02NoSecrets')
  Check 'secrets caught: Write-Output $rootSec' (Test-Caught ($text02 + "`r`nWrite-Output `$rootSec`r`n") 'Test-Db02NoSecrets')
  Check 'secrets caught: Add-Content with $botPass' (Test-Caught ($text02 + "`r`nAdd-Content -Path `$LogFile -Value `$botPass`r`n") 'Test-Db02NoSecrets')

  # Round 4 (acceptance review 03.12).
  Check 'A: decisions wired - $null then refuse -> throw; "$typed" from the Read-Host above, then -ne go -> throw; counts, players, K4 -gt 0' (Test-Db02Wiring $tree02)
  Check 'A caught: "$typed" replaced by REIMPORT' (Test-Caught (Edit-Spoil $text02 "`$dbCounts['accounts'] `"`$typed`"" "`$dbCounts['accounts'] 'REIMPORT'") 'Test-Db02Wiring')
  Check 'A caught: $dbCounts[$countKey] = 0' (Test-Caught (Edit-Spoil $text02 '$dbCounts[$countKey] = $countRead.Count' '$dbCounts[$countKey] = 0') 'Test-Db02Wiring')
  Check "A caught: -ne 'go' turned into -eq 'refuse'" (Test-Caught (Edit-Spoil $text02 "if (`$decision -ne 'go') { throw" "if (`$decision -eq 'refuse') { throw") 'Test-Db02Wiring')
  Check 'A caught: the refuse check after the first decision removed' (Test-Caught ([regex]::new("(?m)^[ \t]*if \(\`$decision -eq 'refuse'\) \{ throw [^\r\n]*\r?\n").Replace($text02, '', 1)) 'Test-Db02Wiring')
  Check 'A caught: K4 $running.Count -gt 99' (Test-Caught (Edit-Spoil $text02 'if ($running.Count -gt 0) { throw' 'if ($running.Count -gt 99) { throw') 'Test-Db02Wiring')
  Check 'A caught: $players without the bots taken off' (Test-Caught (Edit-Spoil $text02 "[math]::Max(0, `$dbCounts['total'] - `$dbCounts['bots'])" "[math]::Max(0, `$dbCounts['total'])") 'Test-Db02Wiring')
  $script:PartsRoot = Join-Path $Work 'parts02'
  New-Item -ItemType Directory -Force -Path (Join-Path $script:PartsRoot 'one_empty\login'), (Join-Path $script:PartsRoot 'one_empty\game'), (Join-Path $script:PartsRoot 'both\login'), (Join-Path $script:PartsRoot 'both\game') | Out-Null
  [IO.File]::WriteAllText((Join-Path $script:PartsRoot 'one_empty\game\a.sql'), 'SELECT 1;', $ascii)
  [IO.File]::WriteAllText((Join-Path $script:PartsRoot 'one_empty\login\notes.txt'), 'not sql', $ascii)
  [IO.File]::WriteAllText((Join-Path $script:PartsRoot 'both\login\accounts.sql'), 'SELECT 1;', $ascii)
  [IO.File]::WriteAllText((Join-Path $script:PartsRoot 'both\game\characters.sql'), 'SELECT 1;', $ascii)
  Check 'D: file lists of login and game taken in step 4 (after $importSchema, before CREATE USER), a part with 0 files throws (run on temporary folders), the loop imports the lists' (Test-Db02PartsFirst $tree02)
  Check 'D caught: an empty part only logged - the step goes on to the import' (Test-Caught (Edit-Spoil $text02 'if ($schemaFiles[$part].Count -eq 0) { throw' 'if ($schemaFiles[$part].Count -eq 0) { Log') 'Test-Db02PartsFirst')
  Check 'D caught: an empty part never noticed (-lt 0)' (Test-Caught (Edit-Spoil $text02 'if ($schemaFiles[$part].Count -eq 0) {' 'if ($schemaFiles[$part].Count -lt 0) {') 'Test-Db02PartsFirst')
  Check 'D caught: the loop takes the folder again instead of the lists' (Test-Caught (Edit-Spoil $text02 'foreach ($f in $schemaFiles[$part]) {' 'foreach ($f in (Get-ChildItem (Join-Path $sqlRoot $part) -Filter *.sql)) {') 'Test-Db02PartsFirst')
  Check 'C: no Read-Host after the root login while the root file is on disk; the second file made from $rootSec' (Test-Db02RootAsk $tree02)
  Check 'C caught: the root file kept during the REIMPORT question' (Test-Caught ([regex]::new("(?m)^[ \t]*Remove-Item -LiteralPath \`$rootCnf -Force -ErrorAction Stop\r?\n[ \t]*\`$typed = Read-Host").Replace($text02, '      $typed = Read-Host', 1)) 'Test-Db02RootAsk')
  Check 'C caught: the second file made from $sec instead of $rootSec' (Test-Caught (Edit-Spoil $text02 'SecureStringToBSTR($rootSec))' 'SecureStringToBSTR($sec))') 'Test-Db02RootAsk')
  Check 'C: the root file removed right after the SQL of step 5, before if ($setupRc -ne 0), before Database.ini; no root SQL after it' (Test-Db02RootGone $tree02)
  # 04.12: step 5 moved into if ($dbMode -eq 'root') - the swap is found by a regex with any indent (the same two lines swapped).
  $goneSwapped = [regex]::new("(?m)^([ \t]*)Remove-Item -LiteralPath \`$rootCnf -Force -ErrorAction Stop\r?\n([ \t]*)(if \(\`$setupRc -ne 0\) \{ throw [^\r\n]*)").Replace($text02, ('$1$3' + "`r`n" + '$2Remove-Item -LiteralPath $$rootCnf -Force -ErrorAction Stop'), 1)
  Check 'C caught: the root file removed only after the rc check (a failed SQL keeps it)' (Test-Caught $(if ($goneSwapped -ne $text02) { $goneSwapped } else { $null }) 'Test-Db02RootGone')
  Check 'C caught: a root file made again in step 6 (outside the answer Y)' (Test-Caught (Edit-Spoil $text02 '  # ---------- 6. Point server configs at l2bot' ("  `$rootCnf = New-Cnf 'root' 'x'; `$tmpFiles += `$rootCnf`r`n" + '  # ---------- 6. Point server configs at l2bot')) 'Test-Db02RootGone')
  Check 'C caught: a root SQL after the removal' (Test-Caught (Edit-Spoil $text02 '  $botCnf = New-Cnf $DbUser $botPass; $tmpFiles += $botCnf' ("  `$null = Invoke-Sql `$rootCnf `$tables`r`n" + '  $botCnf = New-Cnf $DbUser $botPass; $tmpFiles += $botCnf')) 'Test-Db02RootGone')
  Check 'C: a failed login attempt removes its own file (else of if ($rc -eq 0))' (Test-Db02RootFailed $tree02)
  Check 'C caught: the failed attempt keeps its file' (Test-Caught (Edit-Spoil $text02 'else { Remove-Item -LiteralPath $cnf -Force -ErrorAction Stop; Log "Root login failed' 'else { Log "Root login failed') 'Test-Db02RootFailed')
  Check 'E / F: "no characters" names the accounts; the found-mark line and the refusals by the mark say how to delete the mark by hand' (Test-Db02MarkExit $tree02)
  Check 'E caught: "no characters" without the accounts' (Test-Caught (Edit-Spoil $text02 " (accounts `$(`$dbCounts['accounts']))" '') 'Test-Db02MarkExit')
  Check 'F caught: a refusal without $markHint' (Test-Caught (Edit-Spoil $text02 '(the word REIMPORT was not typed).$markHint"' '(the word REIMPORT was not typed)."') 'Test-Db02MarkExit')
  Check 'F caught: the found-mark line without the way out' (Test-Caught (Edit-Spoil $text02 ' If the database is complete (restored from a copy, for example), delete the mark by hand: $SchemaMark" }' '" }') 'Test-Db02MarkExit')
  Check '.cnf files: every New-Cnf result goes into $tmpFiles in the same or the next statement' (Test-Db02CnfCleanup $tree02)
  Check '.cnf caught: the l2bot .cnf not put into $tmpFiles' (Test-Caught (Edit-Spoil $text02 '$botCnf = New-Cnf $DbUser $botPass; $tmpFiles += $botCnf' '$botCnf = New-Cnf $DbUser $botPass') 'Test-Db02CnfCleanup')
  Check '.cnf caught: the root .cnf put into $tmpFiles a statement too late' (Test-Caught (Edit-Spoil $text02 "`$cnf = New-Cnf 'root' `$plain; `$tmpFiles += `$cnf" "`$cnf = New-Cnf 'root' `$plain; `$plain = `$null; `$tmpFiles += `$cnf") 'Test-Db02CnfCleanup')
  Check 'secrets caught: Log with $loginIni.Password (04.12)' (Test-Caught ($text02 + "`r`nLog `"ini `$(`$loginIni.Password)`"`r`n") 'Test-Db02NoSecrets')

  "== Step 02: the root password and the l2bot way of a re-run (owner's quiz 04.12, ADR-0026)"
  # The functions on made-up data and temporary files; each also spoiled in a copy of the text - one of its cases must say no.
  $script:LoginDir = Join-Path $Work 'login02'
  New-Item -ItemType Directory -Force -Path $script:LoginDir | Out-Null
  $loginSecret = 'Lg9SecretQ'
  $loginCases = @(Get-LoginCases (Get-Body $step02 'Read-L2DbLogin') $loginSecret)
  foreach ($case in $loginCases) { Check $case.T $case.Ok }
  Check 'login read caught: two Password lines read (the one-line rule removed)' (Test-CasesCaught (Get-LoginCases (Get-TextBody (Edit-Spoil $text02 'if ($keyHits.Count -ne 1) { continue }' 'if ($keyHits.Count -eq 0) { continue }') 'Read-L2DbLogin') $loginSecret))
  Check 'login read caught: a value with a space at its end read' (Test-CasesCaught (Get-LoginCases (Get-TextBody (Edit-Spoil $text02 '($keyValue -ne $keyValue.TrimEnd()) -or ' '') 'Read-L2DbLogin') $loginSecret))
  $modeCases = @(Get-ModeCases (Get-Body $step02 'Get-L2DbMode'))
  foreach ($case in $modeCases) { Check $case.T $case.Ok }
  Check 'mode caught: the passwords of the two files not compared' (Test-CasesCaught (Get-ModeCases (Get-TextBody (Edit-Spoil $text02 ' -or ($loginIni.Password -cne $gameIni.Password)' '') 'Get-L2DbMode')))
  Check 'mode caught: the table count not looked at' (Test-CasesCaught (Get-ModeCases (Get-TextBody (Edit-Spoil $text02 "if (`$botTables -ne 'installed') { return 'root' }" '') 'Get-L2DbMode')))
  Check 'mode caught: the mark not looked at' (Test-CasesCaught (Get-ModeCases (Get-TextBody (Edit-Spoil $text02 'if ($reimportAsked -or $marked) {' 'if ($reimportAsked) {') 'Get-L2DbMode')))
  $foreignCases = @(Get-ForeignCases (Get-Body $step02 'Get-L2ForeignDbs'))
  foreach ($case in $foreignCases) { Check $case.T $case.Ok }
  Check 'foreign caught: test never foreign (with tables too)' (Test-CasesCaught (Get-ForeignCases (Get-TextBody (Edit-Spoil $text02 "if ((`$schemaName -eq 'test') -and (`$schemaTables -eq 0)) { continue }" "if (`$schemaName -eq 'test') { continue }") 'Get-L2ForeignDbs')))
  Check 'foreign caught: an odd line skipped instead of "not read"' (Test-CasesCaught (Get-ForeignCases (Get-TextBody ([regex]::new("(?ms)^    if \(\`$rows\[\`$rowAt\] -notmatch '([^']*)'\) \{.*?^    \}").Replace($text02, "    if (`$`$rows[`$`$rowAt] -notmatch '`$1') { continue }", 1)) 'Get-L2ForeignDbs')))
  $offerCases = @(Get-OfferCases (Get-Body $step02 'Get-L2RootOffer'))
  foreach ($case in $offerCases) { Check $case.T $case.Ok }
  Check 'offer caught: offered without a typed password' (Test-CasesCaught (Get-OfferCases (Get-TextBody (Edit-Spoil $text02 "if (`$passwordTyped -ne `$true) { return 'none' }" '') 'Get-L2RootOffer')))
  Check 'offer caught: offered with other databases' (Test-CasesCaught (Get-OfferCases (Get-TextBody (Edit-Spoil $text02 "if (@(`$foreignDbs.Names).Count -gt 0) { return 'foreign' }" '') 'Get-L2RootOffer')))
  Check 'offer caught: "yes" taken for Y' (Test-CasesCaught (Get-OfferCases (Get-TextBody (Edit-Spoil $text02 "if (`"`$typed`".Trim() -eq 'Y') { return 'clear' }" "if (`"`$typed`".Trim() -match '^y') { return 'clear' }") 'Get-L2RootOffer')))
  $clearCases = @(Get-ClearSqlCases (Get-Body $step02 'Get-L2RootClearSql'))
  foreach ($case in $clearCases) { Check $case.T $case.Ok }
  Check "clear SQL caught: root@'%' added" (Test-CasesCaught (Get-ClearSqlCases (Get-TextBody (Edit-Spoil $text02 "'root'@'::1' IDENTIFIED BY '';" "'root'@'::1' IDENTIFIED BY '', 'root'@'%' IDENTIFIED BY '';") 'Get-L2RootClearSql')))
  Check 'clear SQL caught: another user instead of root' (Test-CasesCaught (Get-ClearSqlCases (Get-TextBody (Edit-Spoil $text02 "IF EXISTS 'root'@'localhost'" "IF EXISTS 'admin'@'localhost'") 'Get-L2RootClearSql')))
  Check 'clear SQL caught: a host left out' (Test-CasesCaught (Get-ClearSqlCases (Get-TextBody (Edit-Spoil $text02 ", 'root'@'127.0.0.1' IDENTIFIED BY ''" '') 'Get-L2RootClearSql')))

  # Parsed: the order and the branches of the step.
  Check 'empty password first: New-Cnf root with an empty password, its probe, $emptyProbe and if ($emptyProbe.State -eq ''in'') before the login loop; the loop only while -not $rootCnf; the password Read-Host only in the loop' (Test-Db02EmptyFirst $tree02)
  Check 'empty password caught: the probe made with a password' (Test-Caught (Edit-Spoil $text02 "`$cnf = New-Cnf 'root' ''" "`$cnf = New-Cnf 'root' 'x'") 'Test-Db02EmptyFirst')
  Check 'empty password caught: the loop asks even when the empty password logged in' (Test-Caught (Edit-Spoil $text02 'for ($i = 1; $i -le 3 -and -not $rootCnf; $i++)' 'for ($i = 1; $i -le 3; $i++)') 'Test-Db02EmptyFirst')
  Check 'empty password caught: a password Read-Host before the empty probe' (Test-Caught (Edit-Spoil $text02 "    `$cnf = New-Cnf 'root' ''" ("    `$sec = Read-Host 'x' -AsSecureString`r`n" + "    `$cnf = New-Cnf 'root' ''")) 'Test-Db02EmptyFirst')
  $wizardSteps = [IO.File]::ReadAllText((Join-Path $Root 'setup\00_wizard_steps.ps1'))
  $hintHit = [regex]::Match($wizardSteps, "\`$content -match '([^']+)'\) \{ \`$hints \+= \(T 'h_root'\)")
  $script:HintPattern = if ($hintHit.Success) { $hintHit.Groups[1].Value } else { $null }
  # Review 04.12 (round 4): every hint pattern of the wizard - the quoted ones of $content -match and the keys of its tables.
  $script:WizardPatterns = @(@([regex]::Matches($wizardSteps, "\`$content -match '([^']+)'\)") | ForEach-Object { $_.Groups[1].Value }) + @([regex]::Matches($wizardSteps, '\$content -match "([^"]+)"\)') | ForEach-Object { $_.Groups[1].Value }) + @([regex]::Matches($wizardSteps, "'([^']+)' ?= ?'h_") | ForEach-Object { $_.Groups[1].Value }))
  Check "wizard hint patterns found in 00_wizard_steps.ps1 ($($script:WizardPatterns.Count)), the wrong root password and the running server among them" (($script:WizardPatterns.Count -ge 20) -and ($script:WizardPatterns -contains $script:HintPattern) -and ($script:WizardPatterns -contains 'Server is running'))
  Check "probe lines: the wizard hint of a wrong root password is found in 00_wizard_steps.ps1 (got: $($script:HintPattern))" ([bool]$script:HintPattern)
  Check 'probe lines: no line of step 3 outside the password loop matches the wizard hint; the loop line does' (Test-Db02ProbeLines $tree02)
  Check 'probe lines caught: the empty-password line says Root login failed' (Test-Caught (Edit-Spoil $text02 'Log "root has a password - asking for it."' 'Log "Root login failed: root has a password - asking for it."') 'Test-Db02ProbeLines')
  Check 'probe lines caught: the l2bot line says Could not log in as root' (Test-Caught (Edit-Spoil $text02 '"failed ($($botProbe.Last))"' '"failed - could not log in as root either"') 'Test-Db02ProbeLines')
  Check 'root way only: the password Read-Host, the root files of step 3, the SQL of step 5 and its CREATE / ALTER USER / GRANT' (Test-Db02RootOnly $tree02)
  Check 'root way caught: step 5 under if ($true)' (Test-Caught ([regex]::new("(?m)^  if \(\`$dbMode -eq 'root'\) \{(\r?\n    \`$chars = )").Replace($text02, '  if ($$true) {$1', 1)) 'Test-Db02RootOnly')
  Check 'root way caught: the root login not in the else of the l2bot way' (Test-Caught (Edit-Spoil $text02 "  if (`$dbMode -eq 'l2bot') {`r`n    Log `"The database is installed" "  if (`$dbMode -eq 'none') {`r`n    Log `"The database is installed") 'Test-Db02RootOnly')
  $script:IniRunRoot = Join-Path $Work 'iniruns02'
  $script:IniRuns = 0
  Check 'step 6 run (temporary folders): the l2bot way keeps Login / Password and writes the port, the root way writes the new password; the replacements parsed on the root way only' (Test-Db02IniLoop $tree02)
  Check 'step 6 caught: the Login / Password replacements on both ways' (Test-Caught ([regex]::new("(?m)^    if \(\`$dbMode -eq 'root'\) \{(\r?\n      \`$t = \[regex\]::Replace)").Replace($text02, '    if ($$true) {$1', 1)) 'Test-Db02IniLoop')
  Check 'mode wiring: $schemaMarked and both ini read before the one $dbMode = Get-L2DbMode ... $botLoginOk $botTableState; $botLoginOk from the l2bot probe under the pre-check' (Test-Db02ModeWiring $tree02)
  Check 'mode wiring caught: the l2bot login taken as good' (Test-Caught (Edit-Spoil $text02 '$schemaMarked $botLoginOk $botTableState' '$schemaMarked $true $botTableState') 'Test-Db02ModeWiring')
  Check 'mode wiring caught: $botLoginOk not from the probe' (Test-Caught (Edit-Spoil $text02 "`$botLoginOk = (`$botProbe.State -eq 'in')" '$botLoginOk = ($true)') 'Test-Db02ModeWiring')
  Check 'offer to remove (quiz 04.12 evening): asked at the end of step 4 - after the list of databases, the REIMPORT block and the last "nothing was changed", before step 5; no root file during the question, made again from $rootSec after it; the answer kept in $clearWanted and logged at once; the removal after step 7 under if ($clearWanted), the file of the SQL from $offerPlain of $rootSec, removed right after the SQL; no Read-Host after the question' (Test-Db02ClearAsk $tree02)
  Check 'offer caught: the first offer with $true instead of the typed password' (Test-Caught (Edit-Spoil $text02 'Get-L2RootOffer ([bool]$rootSec) $foreignDbs $null' 'Get-L2RootOffer $true $foreignDbs $null') 'Test-Db02ClearAsk')
  # Review 04.12: the removal sits in a try of its own now - the spoil takes the Remove-Item out of that try.
  Check 'offer caught: the root file of the answer not removed after the SQL' (Test-Caught (Edit-Spoil $text02 'try { Remove-Item -LiteralPath $clearCnf -Force -ErrorAction Stop; $clearCnf = $null }' 'try { $clearCnf = $null }') 'Test-Db02ClearAsk')
  Check 'offer caught: the removal of the root file silent (an empty catch)' (Test-Caught (Edit-Spoil $text02 'catch { Log "WARNING: the temporary file with the root password could not be deleted: $clearCnf ($($_.Exception.GetType().Name)) - delete it by hand." }' 'catch { }') 'Test-Db02ClearAsk')
  Check 'offer caught: the removal of the root file with -ErrorAction SilentlyContinue' (Test-Caught (Edit-Spoil $text02 'try { Remove-Item -LiteralPath $clearCnf -Force -ErrorAction Stop; $clearCnf = $null }' 'try { Remove-Item -LiteralPath $clearCnf -Force -ErrorAction SilentlyContinue; $clearCnf = $null }') 'Test-Db02ClearAsk')
  Check 'offer caught: a root file on disk during the question' (Test-Caught (Edit-Spoil $text02 '    $clearTyped = Read-Host' ("    `$clearCnf = New-Cnf 'root' 'x'; `$tmpFiles += `$clearCnf`r`n" + '    $clearTyped = Read-Host')) 'Test-Db02ClearAsk')
  Check 'offer caught: a failed ALTER throws (the step would fail)' (Test-Caught (Edit-Spoil $text02 'if ($clearRc -ne 0) { Log "WARNING: the SQL that removes the root password' 'if ($clearRc -ne 0) { throw "WARNING: the SQL that removes the root password') 'Test-Db02ClearAsk')
  Check 'offer caught: root without a password taken for a typed one ($rootSec set by the empty probe)' (Test-Caught (Edit-Spoil $text02 '$rootCnf = $cnf; Log "root logs in without a password' '$rootCnf = $cnf; $rootSec = $cnf; Log "root logs in without a password') 'Test-Db02ClearAsk')
  Check 'offer caught: the clear SQL run before the question' (Test-Caught (Edit-Spoil $text02 '    $clearTyped = Read-Host' ("    `$null = Get-L2RootClearSql`r`n" + '    $clearTyped = Read-Host')) 'Test-Db02ClearAsk')
  # Owner's quiz 04.12 (evening): the question at the end of step 4 - spoils that move it or break its root file / answer.
  $askBlock = [regex]::Match($text02, "(?ms)^  # 04\.12 \(owner's quiz\): a typed root password - the question.*?(?=^  # ---------- 5\.)")
  $withoutAsk = if ($askBlock.Success) { $text02.Remove($askBlock.Index, $askBlock.Length) } else { $null }
  $askAtEnd = if ($withoutAsk) { Edit-Spoil $withoutAsk '  if ($clearWanted) {' ($askBlock.Value + '  if ($clearWanted) {') } else { $null }
  Check 'offer caught: the question moved to the removal (after step 7)' (Test-Caught $askAtEnd 'Test-Db02ClearAsk')
  $askBeforeReimport = if ($withoutAsk) { Edit-Spoil $withoutAsk "  if ((`$dbState.State -eq 'installed') -and `$wantReimport) {" ($askBlock.Value + "  if ((`$dbState.State -eq 'installed') -and `$wantReimport) {") } else { $null }
  Check 'offer caught: the question before the REIMPORT block' (Test-Caught $askBeforeReimport 'Test-Db02ClearAsk')
  $askBeforeParts = if ($withoutAsk) { Edit-Spoil $withoutAsk '  # 03.12 (review, K5): the schema is two parts' ($askBlock.Value + '  # 03.12 (review, K5): the schema is two parts') } else { $null }
  Check 'offer caught: the question before the check of the schema files (a later "nothing was changed")' (Test-Caught $askBeforeParts 'Test-Db02ClearAsk')
  $foreignBlock = [regex]::Match($text02, '(?ms)^  \$foreignDbs = \$null\r?\n  if \(\$rootSec\) \{.*?^  \}\r?\n')
  $foreignLate = if ($foreignBlock.Success) { Edit-Spoil ($text02.Remove($foreignBlock.Index, $foreignBlock.Length)) '  # ---------- 5.' ($foreignBlock.Value + '  # ---------- 5.') } else { $null }
  Check 'offer caught: the list of databases read after the question' (Test-Caught $foreignLate 'Test-Db02ClearAsk')
  Check 'offer caught: the question after the header of step 5' (Test-Caught $(if ($askBlock.Success) { Edit-Spoil $withoutAsk '  $botPass = $null' ('  $botPass = $null' + "`r`n" + $askBlock.Value) } else { $null }) 'Test-Db02ClearAsk')
  Check 'offer caught: the root file kept on disk during the question (no removal right before it)' (Test-Caught ([regex]::new("(?m)^[ \t]*Remove-Item -LiteralPath \`$rootCnf -Force -ErrorAction Stop\r?\n([ \t]*\`$clearTyped = Read-Host)").Replace($text02, '$1', 1)) 'Test-Db02ClearAsk')
  $askAt = $text02.IndexOf('$clearTyped = Read-Host')
  $remadeLine = "    `$rootCnf = New-Cnf 'root' `$plain; `$tmpFiles += `$rootCnf`r`n"
  $remadeAt = if ($askAt -ge 0) { $text02.IndexOf($remadeLine, $askAt) } else { -1 }
  Check 'offer caught: the root file not made again after the question' (Test-Caught $(if ($remadeAt -ge 0) { $text02.Remove($remadeAt, $remadeLine.Length) } else { $null }) 'Test-Db02ClearAsk')
  Check 'offer caught: the answer not kept ($clearWanted = $true)' (Test-Caught (Edit-Spoil $text02 "    `$clearWanted = (`$rootOffer -eq 'clear')" '    $clearWanted = $true') 'Test-Db02ClearAsk')
  Check 'offer caught: the removal not under the kept answer (if ($true))' (Test-Caught (Edit-Spoil $text02 '  if ($clearWanted) {' '  if ($true) {') 'Test-Db02ClearAsk')
  Check 'offer caught: a second Read-Host at the end of the step' (Test-Caught (Edit-Spoil $text02 '  Log "`nSETUP 02 FINISHED"' ("  `$again = Read-Host 'x'`r`n" + '  Log "`nSETUP 02 FINISHED"')) 'Test-Db02ClearAsk')
  Check 'offer caught: the answer logged only at the end (the Y line gone from step 4)' (Test-Caught (Edit-Spoil $text02 'Log "Y typed - the root password is removed after the work with the database (after step 7)."' '$null = 0') 'Test-Db02ClearAsk')
  Check 'secrets caught: Log $plain at the question' (Test-Caught (Edit-SpoilAfter $text02 '$clearTyped = Read-Host' "`r`n    `$plain = `$null" ("`r`n    Log `"x `$plain`"`r`n    `$plain = `$null")) 'Test-Db02NoSecrets')
  Check 'C caught: the root file of the question made from $sec' (Test-Caught (Edit-SpoilAfter $text02 '$clearTyped = Read-Host' 'SecureStringToBSTR($rootSec)' 'SecureStringToBSTR($sec)') 'Test-Db02RootAsk')
  # Review 04.12 (round 4): the removal after step 7, before the launchers; the catch of the step says when it did not run.
  Check 'removal place: if ($clearWanted) after the import if / else of step 7, before step 8; $clearTried $false in step 4 and $true right before the SQL of the removal' (Test-Db02ClearPlace $tree02)
  $clearBlockText = [regex]::Match($text02, "(?ms)^  # 04\.12 \(owner's quiz, review\): Y to the question of step 4.*?(?=^  # ---------- 8\.)")
  $clearAtEnd = if ($clearBlockText.Success) { Edit-Spoil ($text02.Remove($clearBlockText.Index, $clearBlockText.Length)) '  Log "`nSETUP 02 FINISHED"' ($clearBlockText.Value + '  Log "`nSETUP 02 FINISHED"') } else { $null }
  Check 'removal place caught: the removal back at the end, after the launchers (ClearPlace)' (Test-Caught $clearAtEnd 'Test-Db02ClearPlace')
  Check 'removal place caught: the removal back at the end, after the launchers (ClearAsk)' (Test-Caught $clearAtEnd 'Test-Db02ClearAsk')
  Check 'removal place caught: a statement between the import if / else of step 7 and the removal' (Test-Caught (Edit-Spoil $text02 '  if ($clearWanted) {' "  Log 'x'`r`n  if (`$clearWanted) {") 'Test-Db02ClearPlace')
  Check 'removal place caught: $clearTried never set before the SQL' (Test-Caught ([regex]::new("(?m)^[ \t]*\`$clearTried = \`$true\r?\n").Replace($text02, '', 1)) 'Test-Db02ClearPlace')
  Check 'offer caught (I13): the file of the SQL made with an empty password' (Test-Caught (Edit-Spoil $text02 "`$clearCnf = New-Cnf 'root' `$offerPlain" "`$clearCnf = New-Cnf 'root' ''") 'Test-Db02ClearAsk')
  Check 'offer caught (I13): the file of the SQL not made (its line removed)' (Test-Caught ([regex]::new("(?m)^[ \t]*\`$clearCnf = New-Cnf 'root' \`$offerPlain; \`$tmpFiles \+= \`$clearCnf\r?\n").Replace($text02, '', 1)) 'Test-Db02ClearAsk')
  Check 'not removed: the catch of the step says it under if ($clearWanted -and (-not $clearTried)), before SETUP 02 FAILED, no WARNING, no wizard hint; exit 1 last' (Test-Db02NotRemoved $tree02)
  Check 'not removed caught: the line removed' (Test-Caught ([regex]::new("(?m)^[ \t]*if \(\`$clearWanted -and \(-not \`$clearTried\)\) \{[^\r\n]*\r?\n").Replace($text02, '', 1)) 'Test-Db02NotRemoved')
  Check 'not removed caught: the condition $true' (Test-Caught (Edit-Spoil $text02 'if ($clearWanted -and (-not $clearTried)) {' 'if ($true) {') 'Test-Db02NotRemoved')
  $notLine = [regex]::Match($text02, "(?m)^  if \(\`$clearWanted -and \(-not \`$clearTried\)\) \{[^\r\n]*\r?\n")
  $notAfter = if ($notLine.Success) { Edit-Spoil ($text02.Remove($notLine.Index, $notLine.Length)) '  exit 1' ($notLine.Value + '  exit 1') } else { $null }
  Check 'not removed caught: the line after SETUP 02 FAILED' (Test-Caught $notAfter 'Test-Db02NotRemoved')
  Check 'not removed caught: the line says Server is running' (Test-Caught (Edit-Spoil $text02 'The root password was not removed (Y typed in step 4, its SQL did not run)' 'The root password was not removed (Server is running?)') 'Test-Db02NotRemoved')

  "== Step 02: review 04.12 after the probe on MariaDB 12.3.4 (a login without a password, the truth after the ALTER, WARNING after Y)"
  $warnLine = 'WARNING: option --ssl-verify-server-cert is disabled, because of an insecure passwordless login.'
  $probeCases = @(Get-ProbeCases (Get-Body $step02 'Get-L2LoginProbe'))
  foreach ($case in $probeCases) { Check $case.T $case.Ok }
  Check 'probe caught: error 1045 not told from no answer' (Test-CasesCaught (Get-ProbeCases (Get-TextBody (Edit-Spoil $text02 "  if ((`$rows -join ' ') -match '\bERROR 1045\b|Access denied for user ') { return @{ State = 'denied'; Last = `$last } }" '') 'Get-L2LoginProbe')))
  Check 'probe caught: the first line taken (the client WARNING) instead of the last' (Test-CasesCaught (Get-ProbeCases (Get-TextBody (Edit-Spoil $text02 "`$last = if (`$rows.Count -gt 0) { `$rows[`$rows.Count - 1] } else { 'no output' }" "`$last = if (`$rows.Count -gt 0) { `$rows[0] } else { 'no output' }") 'Get-L2LoginProbe')))
  # Review 04.12 (round 4): no hand copies of the lines - the lines of step 3 are evaluated from the step itself.
  Check 'step 3 lines (evaluated with real last lines, both l2bot outcomes): none matches a hint pattern of the wizard' (Test-Db02StepLines $tree02)
  Check 'step 3 lines caught: the l2bot line made to say Root login failed only when evaluated' (Test-Caught (Edit-Spoil $text02 '"failed ($($botProbe.Last))"' "`"failed (`$(`$botProbe.Last -replace 'Access denied', ('Root lo' + 'gin failed')))`"") 'Test-Db02StepLines')
  Check 'step 3 lines caught: a line that says Server is running' (Test-Caught (Edit-Spoil $text02 'Log "root has a password - asking for it."' 'Log "root has a password - asking for it (Server is running?)."') 'Test-Db02StepLines')
  $got = & $tableState @($warnLine, 'COUNT(*)', '5') 0
  Check 'table state: the client WARNING first (root without a password), then COUNT(*) and 5 - installed, 5' (($got.State -eq 'installed') -and ($got.Count -eq 5))
  $stateFirstRow = Get-TextBody (Edit-Spoil $text02 "`$last = if (`$rows.Count -gt 0) { `$rows[`$rows.Count - 1] } else { '' }" "`$last = if (`$rows.Count -gt 0) { `$rows[1] } else { '' }") 'Get-L2TableState'
  Check 'table state caught: the second line taken (COUNT(*) after the WARNING) - not installed' ($stateFirstRow -and ((& $stateFirstRow @($warnLine, 'COUNT(*)', '5') 0).State -ne 'installed'))
  Check 'port: the statements of step 3 on an output with the WARNING first take the last line (3399)' (Test-Db02PortLast $tree02)
  Check 'port caught: the first line taken' (Test-Caught (Edit-Spoil $text02 '$seenPort = Invoke-Sql $portCnf $portSql | Select-Object -Last 1' '$seenPort = Invoke-Sql $portCnf $portSql | Select-Object -First 1') 'Test-Db02PortLast')
  Check 'after the ALTER: a login of root without a password decides the line (in - "without a password now", denied - WARNING "still asks", else - WARNING "got no answer", not known); $clearRc only a WARNING' (Test-Db02ClearTruth $tree02)
  Check 'after the ALTER caught: the line by the exit code of the ALTER' (Test-Caught (Edit-Spoil $text02 "if (`$rootCheck.State -eq 'in') {" "if (`$clearRc -eq 0) {") 'Test-Db02ClearTruth')
  Check 'after the ALTER caught: "without a password" said right after the ALTER, before the login try' (Test-Caught (Edit-Spoil $text02 '      $clearRc = $rc' ("      `$clearRc = `$rc`r`n" + "      Log 'root logs in from this PC without a password now'")) 'Test-Db02ClearTruth')
  Check 'after the ALTER caught: a success line on $clearRc -eq 0' (Test-Caught (Edit-Spoil $text02 '      if ($clearRc -ne 0) {' '      if ($clearRc -eq 0) { Log "removed" } elseif ($clearRc -ne 0) {') 'Test-Db02ClearTruth')
  Check 'after the ALTER caught: no answer said as "still asks" (the denied clause gone)' (Test-Caught (Edit-Spoil $text02 "      elseif (`$rootCheck.State -eq 'denied') { Log" "      elseif (`$false) { Log") 'Test-Db02ClearTruth')
  # Owner's quiz 04.12 (evening): the lines for 'denied' and no answer differ and never match the wizard hint of a wrong root password.
  Check 'check login lines: denied and no answer evaluated with real last lines - different, none matches the wizard hint' (Test-Db02CheckLines $tree02)
  Check 'check login lines caught: no answer said with the denied text' (Test-Caught (Edit-Spoil $text02 'Log "WARNING: the check login of root with an empty password got no answer ($($rootCheck.Last)) - whether the root password is removed is not known; the work with the database is done."' 'Log "WARNING: root still asks for its password ($($rootCheck.Last)) - the work with the database is done."') 'Test-Db02CheckLines')
  Check 'check login lines caught: the denied line says Root login failed' (Test-Caught (Edit-Spoil $text02 'Log "WARNING: root still asks for its password ($($rootCheck.Last))' 'Log "WARNING: Root login failed ($($rootCheck.Last))') 'Test-Db02CheckLines')
  Check 'check login lines caught: the no-answer line says Could not log in as root' (Test-Caught (Edit-Spoil $text02 'Log "WARNING: the check login of root with an empty password got no answer' 'Log "WARNING: Could not log in as root - got no answer') 'Test-Db02CheckLines')
  # Owner's quiz 04.12 (evening): the error of the table count / the counts is the first line that is not the client WARNING.
  $stateErrCases = @(Get-StateErrCases $tableState)
  foreach ($case in $stateErrCases) { Check $case.T $case.Ok }
  Check 'table state error caught: the first line taken (the WARNING)' (Test-CasesCaught (Get-StateErrCases (Get-TextBody (Edit-Spoil $text02 "': ' + `$errLine" "': ' + `$rows[0]") 'Get-L2TableState')))
  Check 'table state error caught: the WARNING alone dropped (empty error)' (Test-CasesCaught (Get-StateErrCases (Get-TextBody (Edit-Spoil $text02 "`$errLine = if (`$errRows.Count -gt 0) { `$errRows[0] } elseif (`$rows.Count -gt 0) { `$rows[0] } else { '' }" "`$errLine = if (`$errRows.Count -gt 0) { `$errRows[0] } else { '' }") 'Get-L2TableState')))
  $countErrCases = @(Get-CountErrCases $readCount)
  foreach ($case in $countErrCases) { Check $case.T $case.Ok }
  Check 'count error caught: the first line taken (the WARNING)' (Test-CasesCaught (Get-CountErrCases (Get-TextBody (Edit-Spoil $text02 "`$why = if (`$errRows.Count -gt 0) { `$errRows[0] } elseif (`$rows.Count -gt 0) { `$rows[0] } else { 'no output' }" "`$why = if (`$rows.Count -gt 0) { `$rows[0] } else { 'no output' }") 'Read-L2Count')))
  Check 'count error caught: the ERROR lines filtered out with the WARNING' (Test-CasesCaught (Get-CountErrCases (Get-TextBody (Edit-SpoilAfter $text02 'function Read-L2Count' "-not `$_.StartsWith('WARNING: option --ssl-verify-server-cert is disabled')" "`$_ -notmatch 'ERROR|WARNING'") 'Read-L2Count')))
  Check 'after Y: one try with a catch for any exception holds everything; no catch in the block throws, exits or says FAILED; each logs a WARNING' (Test-Db02ClearGuard $tree02)
  Check 'after Y caught: the catch throws (the step would end in FAILED)' (Test-Caught (Edit-Spoil $text02 'Log "WARNING: removing the root password stopped' 'throw "WARNING: removing the root password stopped') 'Test-Db02ClearGuard')
  Check 'after Y caught: the catch takes only IOException' (Test-Caught (Edit-Spoil $text02 "    } catch {`r`n      Log `"WARNING: removing the root password stopped" "    } catch [System.IO.IOException] {`r`n      Log `"WARNING: removing the root password stopped") 'Test-Db02ClearGuard')
  Check 'after Y caught: a SQL outside the try' (Test-Caught (Edit-Spoil $text02 "    `$clearCnf = `$null`r`n    try {" ("    `$clearCnf = `$null`r`n    `$null = Invoke-Sql `$checkCnf `$probe`r`n    try {")) 'Test-Db02ClearGuard')
  Check 'after Y caught: an inner catch says FAILED' (Test-Caught (Edit-Spoil $text02 'catch { Log "WARNING: the temporary file with the root password could not be deleted' 'catch { Log "FAILED: the temporary file with the root password could not be deleted') 'Test-Db02ClearGuard')
  # ADR-0013 stays honest for the inner catches of step 02: the rule of the section below (a catch with FAILED ends with exit 1, a
  # catch with exit 1 writes SETUP NN FAILED) holds for the step, and an inner catch that said FAILED would break it.
  $honest = {
    param($catchTree)
    foreach ($catchNode in @($catchTree.FindAll({ param($node) $node -is [System.Management.Automation.Language.CatchClauseAst] }, $true))) {
      $saysFailed = $catchNode.Body.Extent.Text.Contains('FAILED')
      $exits = Test-ExitOne $catchNode $catchTree
      if ($saysFailed -and (-not $exits)) { return $false }
      if ($exits -and ($catchNode.Body.Extent.Text -notmatch 'SETUP \d+\w*(?: UNDO)? FAILED')) { return $false }
    }
    return $true
  }
  Check 'ADR-0013 rule on step 02 with its inner catches (WARNING, no exit) - holds' (& $honest $tree02)
  $innerFailed = Get-TextTree (Edit-Spoil $text02 'catch { Log "WARNING: the temporary file with the root password could not be deleted' 'catch { Log "SETUP 02 FAILED: the temporary file with the root password could not be deleted')
  Check 'ADR-0013 rule caught: an inner catch that writes SETUP 02 FAILED without exit 1' ($innerFailed -and (-not (& $honest $innerFailed)))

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
