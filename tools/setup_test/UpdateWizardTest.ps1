# Checks the wizard side of step 23 (setup\00_wizard.ps1, its texts setup\00_wizard_text.json) and the .bat files of the wizard and of
# step 23 - without the window and without the real main repository:
#  - the functions of step 8 "Update" (parsed out of the wizard): the tips of a bare "main repository" in a temporary folder, the state
#    of a folder (branch, SHA, newer / up to date, a ZIP install, a broken .git - finding 13), the record of the last update;
#  - the locks of steps 23 / 09 on real file handles: Get-L2HeldLocks, Test-L2ClickBlocked (a running step blocks the server button
#    too - finding 14), the last end line of a log (Test-L2LogEnd), the wizard's name after an update (Get-L2WizardName);
#  - the copies: Invoke-L2Git of the engine and of the wizard, Enter-L2StepLock / Test-L2StepLock of 23, 09 and the wizard - equal
#    character by character (line ends aside); every function of the wizard declares its parameters with param() (finding 16);
#  - the texts: "ru" and "en" have the same keys, every key the wizard asks for is there, the undo hints never advise to commit;
#  - the .bat files (00_wizard, 23_update, 23_update_undo): ASCII, CRLF, the powershell call inside the last ( ... ) block that ends with
#    exit /b; no setup\20_wizard.* is left and no setup file calls it.
# The hints of the log view on the real logs of step 23: tools\setup_test\UpdateTest.ps1.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\UpdateWizardTest.ps1
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$Work = Join-Path $env:TEMP ("l2wizardtest_" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$script:Checks = 0
$script:Failed = 0
function Check {
  param($title, [bool]$ok)
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}
function Get-FunctionAst {
  param($scriptFile, $functionName)
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }
  $fn = $ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1
  if (-not $fn) { throw "No function $functionName in $scriptFile" }
  return $fn
}
# A function of the wizard: the window (00_wizard.ps1) or the steps (00_wizard_steps.ps1) - round 6 split them.
function Find-WizardFile { param($functionName) foreach ($file in $Wizard, $Steps) { $errs = $null; $tokens = $null; $ast = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$tokens, [ref]$errs); if ($ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1) { return $file } }; throw "No function $functionName in the wizard" }
function Get-Body { param($scriptFile, $functionName) return (Get-FunctionAst $scriptFile $functionName).Body.GetScriptBlock() }
# PowerShell names are case-blind: $pendingFile IS $PendingFile. Files dot-sourced together share the script scope, so a script-scope
# name ($x outside any function, or $script:x) must have one spelling in all of them; inside one function, one spelling per name.
function Get-NameClashes {
  param([string[]]$Files)
  $automatic = @('_', 'args', 'this', 'null', 'true', 'false', 'matches', 'lastexitcode', 'psscriptroot', 'myinvocation', 'erroractionpreference', 'input', 'psboundparameters', 'host', 'pid', 'home', 'error', 'foreach', 'switch', 'sender', 'eventargs', 'pscmdlet')
  $names = New-Object 'System.Collections.Generic.List[object]'
  foreach ($file in $Files) {
    $tree = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$null, [ref]$null)
    foreach ($var in $tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true)) {
      $path = $var.VariablePath.UserPath
      $name = $path -replace '^(script|global|local|private|using):', ''
      if (($name -match ':') -or ($automatic -contains $name.ToLowerInvariant())) { continue }
      $owner = $var.Parent
      while ($owner -and (-not ($owner -is [System.Management.Automation.Language.FunctionDefinitionAst]))) { $owner = $owner.Parent }
      $names.Add([pscustomobject]@{ Name = $name; Script = (($path -match '^script:') -or (-not $owner)); Owner = $owner; Where = "$(Split-Path -Leaf $file):$($var.Extent.StartLineNumber)" })
    }
  }
  $clashes = @()
  foreach ($entry in @($names | Where-Object { $_.Script })) {
    $other = @($names | Where-Object { ($_.Name -ieq $entry.Name) -and ($_.Name -cne $entry.Name) } | Select-Object -First 1)
    if ($other.Count -gt 0) { $clashes += "`$$($entry.Name) ($($entry.Where)) ~ `$$($other[0].Name) ($($other[0].Where))" }
  }
  foreach ($group in @($names | Where-Object { $_.Owner } | Group-Object { "$($_.Owner.Extent.File)|$($_.Owner.Extent.StartOffset)" })) {
    $first = @{}
    foreach ($entry in $group.Group) {
      $low = $entry.Name.ToLowerInvariant()
      if (-not $first.ContainsKey($low)) { $first[$low] = $entry.Name }
      elseif ($first[$low] -cne $entry.Name) { $clashes += "in $($entry.Owner.Name): `$$($first[$low]) ~ `$$($entry.Name) ($($entry.Where))" }
    }
  }
  return @($clashes | Sort-Object -Unique)
}
function Get-FunctionText { param($scriptFile, $functionName) return ((Get-FunctionAst $scriptFile $functionName).Extent.Text -replace "`r`n", "`n") }

$Setup = Join-Path $Root 'setup'
$Wizard = Join-Path $Setup '00_wizard.ps1'
$Steps = Join-Path $Setup '00_wizard_steps.ps1'
$Step23 = Join-Path $Setup '23_update.ps1'
$Engine = Join-Path $Setup '23_update_tree.ps1'
$Step09 = Join-Path $Setup '09_build_bots.ps1'
$TextFile = Join-Path $Setup '00_wizard_text.json'
$Utf8 = New-Object Text.UTF8Encoding($false)
foreach ($fn in 'Invoke-L2Git', 'Read-L2Text', 'Get-L2RemoteHeads', 'Get-L2UpdateState', 'Read-L2UpdateBefore', 'Get-L2ShortSha', 'Test-L2LogEnd',
  'Enter-L2StepLock', 'Test-L2StepLock', 'Get-L2HeldLocks', 'Test-L2ClickBlocked', 'Get-L2WizardName', 'New-L2Action', 'New-L2Step', 'Get-L2Steps', 'Test-L2PendingRestored') {
  Set-Item "function:$fn" (Get-Body (Find-WizardFile $fn) $fn)
}
function Invoke-TestGit {
  param($dir, [string[]]$gitArgs)
  $res = Invoke-L2Git $dir $gitArgs
  if ($res.Code -ne 0) { throw "git $($gitArgs -join ' ') in $dir failed: $($res.Err)" }
  return $res.Out.Trim()
}
function Write-TestFile {
  param($dir, $rel, $text)
  $path = Join-Path $dir $rel
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $path) | Out-Null
  [IO.File]::WriteAllText($path, $text, $Utf8)
}
function Save-TestCommit {
  param($dir, $message)
  Invoke-TestGit $dir @('add', '-A') | Out-Null
  Invoke-TestGit $dir @('-c', 'user.name=L2 Test', '-c', 'user.email=test@example.invalid', 'commit', '-q', '-m', $message) | Out-Null
  return (Invoke-TestGit $dir @('rev-parse', 'HEAD'))
}

try {
  "== the copies of the shared functions"
  Check 'Invoke-L2Git: the engine and the wizard have the same text' ((Get-FunctionText $Engine 'Invoke-L2Git') -ceq (Get-FunctionText $Steps 'Invoke-L2Git'))
  foreach ($fn in 'Enter-L2StepLock', 'Test-L2StepLock') {
    $text23 = Get-FunctionText $Step23 $fn
    Check "${fn}: 23_update.ps1, 09_build_bots.ps1 and 00_wizard_steps.ps1 have the same text" (($text23 -ceq (Get-FunctionText $Step09 $fn)) -and ($text23 -ceq (Get-FunctionText $Steps $fn)))
  }
  $wizardText = [IO.File]::ReadAllText($Wizard) + [IO.File]::ReadAllText($Steps)
  $wizardUrl = [regex]::Match($wizardText, "(?m)^\`$UpdateRepo = '([^']+)'").Groups[1].Value
  $stepUrl = [regex]::Match([IO.File]::ReadAllText($Step23), "\[string\]\`$RepoUrl = '([^']+)'").Groups[1].Value
  Check 'the wizard asks the same main repository as the default of step 23' (($wizardUrl -ne '') -and ($wizardUrl -eq $stepUrl))
  foreach ($file in $Wizard, $Steps) {
    $errs = $null; $tokens = $null
    $ast = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$tokens, [ref]$errs)
    $name = Split-Path -Leaf $file
    Check "$name parses without errors" ($errs.Count -eq 0)
    $noParam = @($ast.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true) | Where-Object { $_.Parameters -or (-not $_.Body.ParamBlock) } | ForEach-Object { $_.Name })
    Check "finding 16: every function of $name declares its parameters with param()$(if ($noParam) { ': ' + ($noParam -join ', ') })" ($noParam.Count -eq 0)
  }
  $stepsAst = [System.Management.Automation.Language.Parser]::ParseFile($Steps, [ref]$null, [ref]$null)
  $loose = @($stepsAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  Check 'round 6: 00_wizard_steps.ps1 has only functions (no top-level code); 00_wizard.ps1 dot-sources it' (($loose.Count -eq 0) -and ([IO.File]::ReadAllText($Wizard) -match "(?m)^\. \(Join-Path \`$Setup '00_wizard_steps\.ps1'\)"))
  foreach ($file in $Wizard, $Steps) { Check "round 6: $(Split-Path -Leaf $file) is well under 800 lines" (@([IO.File]::ReadAllLines($file)).Count -lt 700) }

  "== the state of step 8 on temporary repositories (finding 13)"
  $seed = Join-Path $Work 'seed'
  Invoke-TestGit $null @('init', '-q', $seed) | Out-Null
  Invoke-TestGit $seed @('symbolic-ref', 'HEAD', 'refs/heads/main') | Out-Null
  Write-TestFile $seed 'setup/23_update.ps1' '# the updater'
  Write-TestFile $seed 'README.txt' 'v1'
  $v1 = Save-TestCommit $seed 'v1'
  Write-TestFile $seed 'README.txt' 'v2'
  $v2 = Save-TestCommit $seed 'v2'
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'stage') | Out-Null
  Write-TestFile $seed 'stage.txt' 'stage'
  $stageSha = Save-TestCommit $seed 'stage'
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'dev', $v1) | Out-Null
  Invoke-TestGit $seed @('rm', '-q', 'setup/23_update.ps1') | Out-Null
  $devSha = Save-TestCommit $seed 'dev'
  $bare = Join-Path $Work 'main.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $seed, $bare) | Out-Null
  $heads = Get-L2RemoteHeads $bare
  Check 'remote heads: main / stage / dev tips of the bare repository' ($heads -and ($heads.main -eq $v2) -and ($heads.stage -eq $stageSha) -and ($heads.dev -eq $devSha))
  Check 'remote heads: a repository that does not answer - $null' ($null -eq (Get-L2RemoteHeads (Join-Path $Work 'no_such_repo.git')))
  $proj = Join-Path $Work 'proj'
  Invoke-TestGit $null @('clone', '-q', $bare, $proj) | Out-Null
  Invoke-TestGit $proj @('checkout', '-q', '-B', 'main', $v1) | Out-Null
  $upd = Get-L2UpdateState $proj $heads
  Check 'state behind: branch main, its SHA, newer by 1 commit, not a ZIP, not broken' (($upd.Branch -eq 'main') -and ($upd.Sha -eq $v1) -and $upd.Newer -and (-not $upd.Latest) -and ($upd.Count -eq 1) -and (-not $upd.Zip) -and (-not $upd.Broken))
  Check 'state: the downloaded dev tip has no updater, main and stage have' ((@($upd.NoUpdater) -join ',') -eq 'dev')
  Invoke-TestGit $proj @('checkout', '-q', '-B', 'main', $v2) | Out-Null
  $upd = Get-L2UpdateState $proj $heads
  Check 'state at the tip: up to date' ($upd.Latest -and (-not $upd.Newer))
  $upd = Get-L2UpdateState $proj @{ main = ('a' * 40); stage = ''; dev = '' }
  Check 'state: a tip not downloaded yet - newer, count unknown' ($upd.Newer -and ($upd.Count -eq -1))
  $upd = Get-L2UpdateState $proj $null
  Check 'state without an answer of the main repository: branch known, neither newer nor up to date' (($upd.Branch -eq 'main') -and (-not $upd.Newer) -and (-not $upd.Latest))
  Invoke-TestGit $proj @('checkout', '-q', '-b', 'feature/x') | Out-Null
  $upd = Get-L2UpdateState $proj $heads
  Check 'state on a working branch: its name, neither newer nor up to date' (($upd.Branch -eq 'feature/x') -and (-not $upd.Newer) -and (-not $upd.Latest))
  $zipDir = Join-Path $Work 'zip'
  New-Item -ItemType Directory -Force -Path $zipDir | Out-Null
  Check 'state of a ZIP install (no .git)' ((Get-L2UpdateState $zipDir $heads).Zip)
  Invoke-TestGit $null @('init', '-q', $zipDir) | Out-Null
  $upd = Get-L2UpdateState $zipDir $heads
  Check 'state of a .git without a commit (a run killed after git init): a ZIP install' ($upd.Zip -and (-not $upd.Broken))
  $outer = Join-Path $Work 'outer'
  Invoke-TestGit $null @('init', '-q', $outer) | Out-Null
  $broken = Join-Path $outer 'proj'
  New-Item -ItemType Directory -Force -Path (Join-Path $broken '.git') | Out-Null
  $upd = Get-L2UpdateState $broken $heads
  Check 'finding 13: an empty .git inside another repository - Broken (what git said), not Zip' ($upd.Broken -and (-not $upd.Zip))
  $brokenFile = Join-Path $Work 'brokenfile'
  Write-TestFile $brokenFile '.git' 'gitdir: C:/no/such/gitdir'
  $upd = Get-L2UpdateState $brokenFile $heads
  Check 'finding 13: a .git file pointing nowhere - Broken, not Zip' ($upd.Broken -and (-not $upd.Zip))
  $recordFile = Join-Path $Work 'before.txt'
  [IO.File]::WriteAllText($recordFile, "branch=main`r`ncommit=$v1`r`ntime=2026-12-02 10:00:00`r`nbackup=backup\update_20261202_100000`r`ntarget=stage`r`nafter=$v2`r`n", $Utf8)
  $record = Read-L2UpdateBefore $recordFile
  Check 'the record of the last update is read (branch, commit, backup); no record - $null' ($record -and ($record.branch -eq 'main') -and ($record.commit -eq $v1) -and ($record.backup -eq 'backup\update_20261202_100000') -and ($null -eq (Read-L2UpdateBefore (Join-Path $Work 'none.txt'))))
  Check 'short SHA: 7 letters, none for none' (((Get-L2ShortSha $v1) -eq $v1.Substring(0, 7)) -and ((Get-L2ShortSha 'none') -eq 'none'))

  "== the locks on real handles (findings 12 and 14)"
  $Logs = Join-Path $Work 'logs'
  New-Item -ItemType Directory -Force -Path $Logs | Out-Null
  Check 'no lock file: nothing held' (@(Get-L2HeldLocks $Logs).Count -eq 0)
  $lock23 = Enter-L2StepLock (Join-Path $Logs '23_update.lock') 'token23'
  Check 'the 23 lock held: 23' ((@(Get-L2HeldLocks $Logs) -join ',') -eq '23')
  Check 'the token of a held lock can be read' ((Test-L2StepLock (Join-Path $Logs '23_update.lock')).Token -eq 'token23')
  Check 'a second holder of the same lock is refused' ($null -eq (Enter-L2StepLock (Join-Path $Logs '23_update.lock') 'other'))
  $lock09 = Enter-L2StepLock (Join-Path $Logs '09_build_bots.lock') ''
  Check 'both held: 23 and 09' ((@(Get-L2HeldLocks $Logs) -join ',') -eq '23,09')
  $setupDir = Join-Path $Root 'setup'
  $serverAct = @{ Label = 'Start the server'; File = (Join-Path $Root ('start_' + 'server.bat')); Kind = 'run' }
  $stepAct = @{ Label = 'Update: Stable (main)'; File = (Join-Path $setupDir '23_update.bat'); Kind = 'run' }
  $runAct = @{ Label = 'Build the bots'; File = (Join-Path $setupDir '09_build_bots.bat'); Kind = 'run' }
  $folderAct = @{ Label = 'Open geodata_src'; File = (Join-Path $Root 'geodata_src'); Kind = 'folder' }
  $undoAct = @{ File = (Join-Path $setupDir '23_update_undo.bat'); Kind = 'confirm' }
  $heldNow = @(Get-L2HeldLocks $Logs)
  Check 'a lock held by a step started elsewhere: the server button waits' (Test-L2ClickBlocked $serverAct $null $false $setupDir $heldNow)
  Check 'a lock held: a step button and a confirm button wait' ((Test-L2ClickBlocked $runAct $null $false $setupDir $heldNow) -and (Test-L2ClickBlocked $undoAct $null $false $setupDir $heldNow))
  Check 'a lock held: opening a folder does not wait' (-not (Test-L2ClickBlocked $folderAct $null $false $setupDir $heldNow))
  $lock23.Dispose()
  $lock09.Dispose()
  $heldNow = @(Get-L2HeldLocks $Logs)
  Check 'the locks released: nothing held' ($heldNow.Count -eq 0)
  Check 'finding 14: a step of setup\ runs from the window - the server button waits' (Test-L2ClickBlocked $serverAct $stepAct $true $setupDir $heldNow)
  Check 'a step runs: another step and a confirm action wait, a folder does not' ((Test-L2ClickBlocked $runAct $stepAct $true $setupDir $heldNow) -and (Test-L2ClickBlocked $undoAct $stepAct $true $setupDir $heldNow) -and (-not (Test-L2ClickBlocked $folderAct $stepAct $true $setupDir $heldNow)))
  Check 'the server started from the window runs: the steps do not wait' (-not (Test-L2ClickBlocked $runAct $serverAct $true $setupDir $heldNow))
  Check 'the step is over, no lock: nothing waits' (-not (Test-L2ClickBlocked $serverAct $stepAct $false $setupDir $heldNow))

  "== the last end line of a log, the wizard's name"
  [IO.File]::WriteAllText((Join-Path $Logs '09_build_bots.log'), "09_build_bots`r`n`r`nSETUP 09 FAILED: Another build is running (lock)`r`n== 9. ==`r`n`r`nSETUP 09 FINISHED - start`r`n", $Utf8)
  Check 'a refusal in the middle, FINISHED at the end: the build counts as finished' (Test-L2LogEnd '09_build_bots.log' 'SETUP 09 FINISHED')
  [IO.File]::WriteAllText((Join-Path $Logs '09_build_bots.log'), "09_build_bots`r`nSETUP 09 FINISHED - start`r`n`r`nSETUP 09 FAILED: Step 23 (update) is running`r`n", $Utf8)
  Check 'FINISHED, then a refusal at the end: not finished' (-not (Test-L2LogEnd '09_build_bots.log' 'SETUP 09 FINISHED'))
  Check 'no log: not finished' (-not (Test-L2LogEnd 'none.log' 'SETUP 09 FINISHED'))
  $fakeSetup = Join-Path $Work 'fakesetup'
  New-Item -ItemType Directory -Force -Path $fakeSetup | Out-Null
  Check 'the wizard name: 00_wizard.bat when setup\ has none' ((Get-L2WizardName $fakeSetup) -eq '00_wizard.bat')
  Write-TestFile $fakeSetup '00_wizard.bat' '@echo off'
  Check 'the wizard name: the .bat of the wizard that is there' ((Get-L2WizardName $fakeSetup) -eq '00_wizard.bat')
  Check 'the window names the moved wizard (wizard_moved) when its own file is gone' ($wizardText -match "\(-not \(Test-Path -LiteralPath \`$WizardFile\)\)\) \{ \`$lblStatus\.Text = \(T 'wizard_moved' \(Get-L2WizardName \`$Setup\)\) \}")

  "== step 8 of the wizard with a stopped run (Get-L2Steps on a made-up state; T answers with the key)"
  function T { param($key) return $key }
  $UpdateBranches = @('main', 'stage', 'dev')
  $record = @{ branch = 'main'; commit = $v1; time = '2026-12-02 10:00:00'; backup = 'backup\update_1' }
  $fakeState = @{ Git = $true; Db = @(); UpdBefore = $record; UpdPending = $true; ServerRunning = $false
    Upd = @{ Zip = $false; Broken = ''; Sha = $v2; Branch = 'main'; Heads = $heads; Latest = $true; Newer = $false; Count = 0; NoUpdater = @() } }
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  $undoActs = @($step8.Actions | Where-Object { "$($_.File)" -like '*23_update_undo.bat' })
  Check 'finding 9 of the review: a record and the pointer - one undo button, about the stopped run (a_upd_pending, q_upd_pending)' (($undoActs.Count -eq 1) -and ($undoActs[0].Label -eq 'a_upd_pending') -and ($undoActs[0].Question -eq 'q_upd_pending') -and (@($step8.Lines) -contains 'upd_pending'))
  $fakeState.UpdPending = $false
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  $undoActs = @($step8.Actions | Where-Object { "$($_.File)" -like '*23_update_undo.bat' })
  Check 'a record, no pointer - the undo of the version (a_upd_undo, q_upd_undo)' (($undoActs.Count -eq 1) -and ($undoActs[0].Label -eq 'a_upd_undo') -and ($undoActs[0].Question -eq 'q_upd_undo'))
  $fakeState.UpdPending = $true
  $fakeState.UpdRunning = $true
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  $undoActs = @($step8.Actions | Where-Object { "$($_.File)" -like '*23_update_undo.bat' })
  Check 'section 9: the pointer while the lock of 23 is held - "an update is running" (upd_running), not "stopped"; no put-back button' ((@($step8.Lines) -contains 'upd_running') -and (-not (@($step8.Lines) -contains 'upd_pending')) -and (-not ($undoActs | Where-Object { $_.Label -eq 'a_upd_pending' })))
  $fakeState.UpdRunning = $false
  $fakeState.UpdRestored = $true
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  Check 'section 10: the pointer, restored=files, a readable .git - "the files are back, git is left" (upd_pending_git), the put-back button' ((@($step8.Lines) -contains 'upd_pending_git') -and (-not (@($step8.Lines) -contains 'upd_pending')) -and (@($step8.Actions | Where-Object { $_.Label -eq 'a_upd_pending' }).Count -eq 1))
  $fakeState.Upd = @{ Zip = $false; Broken = 'fatal: not a git repository'; Heads = $heads; NoUpdater = @() }
  $fakeState.UpdRestored = $false
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  Check 'section 9: a broken .git, the pointer, the files not back yet - "the button puts the files back", the button is there (fix)' ((@($step8.Lines) -contains 'upd_broken_pending_files') -and ($step8.Status -eq 'fix') -and (@($step8.Actions | Where-Object { $_.Label -eq 'a_upd_pending' }).Count -eq 1))
  $fakeState.UpdRestored = $true
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  Check 'a broken .git, the pointer, restored=files - the way out (upd_broken_pending), blocked, no buttons' ((@($step8.Lines) -contains 'upd_broken_pending') -and ($step8.Status -eq 'blocked') -and ($step8.Actions.Count -eq 0))
  $pointerDir = Join-Path $Work 'pointer'
  Write-TestFile $pointerDir 'setup/logs/23_update_pending.txt' "backup=backup\update_1`r`nop=rollback`r`n"
  Write-TestFile $pointerDir 'backup/update_1/tx.txt' "format=1`r`nop=update`r`n"
  $pointerFile = Join-Path $pointerDir 'setup\logs\23_update_pending.txt'
  $restoredBefore = Test-L2PendingRestored $pointerDir $pointerFile
  Write-TestFile $pointerDir 'backup/update_1/tx.txt' "format=1`r`nop=update`r`nrestored=files`r`n"
  Check 'Test-L2PendingRestored: reads tx.txt of the backup the pointer names (restored=files)' ((-not $restoredBefore) -and (Test-L2PendingRestored $pointerDir $pointerFile) -and (-not (Test-L2PendingRestored $pointerDir (Join-Path $Work 'none.txt'))))

  "== names of variables: no two spellings of one name across the files dot-sourced together (section 9)"
  foreach ($group in @(@('00_wizard.ps1', '00_wizard_steps.ps1', '19_find_mariadb.ps1'), @('23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1'))) {
    $clashes = @(Get-NameClashes @($group | ForEach-Object { Join-Path $Setup $_ }))
    Check "$($group -join ' + '): no script-scope name with another case anywhere, no two spellings inside one function$(if ($clashes) { ': ' + ($clashes -join '; ') })" ($clashes.Count -eq 0)
  }

  "== the texts"
  $texts = ConvertFrom-Json ([IO.File]::ReadAllText($TextFile, [Text.Encoding]::UTF8))
  $ruKeys = @($texts.ru.PSObject.Properties | ForEach-Object { $_.Name } | Sort-Object)
  $enKeys = @($texts.en.PSObject.Properties | ForEach-Object { $_.Name } | Sort-Object)
  Check "ru and en have the same keys ($($ruKeys.Count))" (($ruKeys -join '|') -ceq ($enKeys -join '|'))
  $asked = New-Object 'System.Collections.Generic.HashSet[string]'
  foreach ($m in [regex]::Matches($wizardText, "\bT\s+['""]([A-Za-z0-9_]+)['""]")) { [void]$asked.Add($m.Groups[1].Value) }
  foreach ($m in [regex]::Matches($wizardText, "New-L2Step '([a-z]+)'")) { [void]$asked.Add("s_$($m.Groups[1].Value)") }
  foreach ($m in [regex]::Matches($wizardText, "= '(h_[a-z0-9_]+)'")) { [void]$asked.Add($m.Groups[1].Value) }
  foreach ($code in 'main', 'stage', 'dev') { [void]$asked.Add("br_$code") }
  foreach ($code in 'done', 'ready', 'blocked', 'fix', 'info') { [void]$asked.Add("st_$code") }
  $missing = @($asked | Where-Object { ($ruKeys -cnotcontains $_) -or ($enKeys -cnotcontains $_) })
  Check "every key the wizard asks for ($($asked.Count)) is in ru and en$(if ($missing) { ': missing ' + ($missing -join ', ') })" ($missing.Count -eq 0)
  Check 'the new keys are asked for: wizard_moved, wait_lock_23 / 09, upd_broken, upd_pending, h_upd_held_undo, h_upd_putback' (-not (@('wizard_moved', 'wait_lock_23', 'wait_lock_09', 'upd_broken', 'upd_pending', 'q_upd_pending', 'a_upd_pending', 'upd_broken_pending', 'h_upd_cannot_move', 'h_upd_git_broken', 'h_upd_zip_nogit', 'h_upd_worktree', 'h_upd_link', 'h_upd_held_undo', 'h_upd_putback', 'h_upd_rollback_only', 'upd_running', 'upd_broken_pending_files', 'h_upd_tx_broken', 'upd_pending_git', 'h_upd_git_set') | Where-Object { -not $asked.Contains($_) }))
  Check 'wizard_moved names setup\{0} in both languages' (("$($texts.ru.wizard_moved)" -match 'setup\\\{0\}') -and ("$($texts.en.wizard_moved)" -match 'setup\\\{0\}'))
  $commitWord = [string][char]0x043A + [char]0x043E + [char]0x043C + [char]0x043C + [char]0x0438 + [char]0x0442
  $undoKeys = @('h_upd_held_undo', 'h_upd_local_undo', 'h_upd_09_undo', 'h_upd_rollback_only', 'h_upd_putback', 'q_upd_pending')
  $advises = @($undoKeys | Where-Object { ("$($texts.en.$_)" -match '(?i)commit') -or ("$($texts.ru.$_)" -match "(?i)commit|$commitWord") })
  Check "finding 4: the hints of the undo never advise to commit$(if ($advises) { ': ' + ($advises -join ', ') })" ($advises.Count -eq 0)
  Check 'the held-file hints differ for the update and the undo' (($texts.en.h_upd_held -ne $texts.en.h_upd_held_undo) -and ($texts.en.h_upd_held -match 'run the update again') -and ($texts.en.h_upd_held_undo -match 'run the undo again') -and (-not ($texts.en.h_upd_held_undo -match 'run the update')))
  Check 'round 5: the held-file hint no longer promises to deliver only those files' (-not ($texts.en.h_upd_held -match 'delivers only'))
  Check 'the update step is there: s_update, its log 23_update.log' ($wizardText -match "New-L2Step 'update' \`$status \`$lines \`$acts '23_update\.log'")
  Check 'the corner button reads Check / Proverit' (($texts.en.refresh -eq 'Check') -and ($texts.ru.refresh -eq ([string][char]0x041F + [char]0x0440 + [char]0x043E + [char]0x0432 + [char]0x0435 + [char]0x0440 + [char]0x0438 + [char]0x0442 + [char]0x044C)))

  "== the files of the wizard and of step 23"
  foreach ($old in '20_wizard.bat', '20_wizard.ps1', '20_wizard_text.json') { Check "setup\$old is gone" (-not (Test-Path -LiteralPath (Join-Path $Setup $old))) }
  $callers = @(Get-ChildItem -LiteralPath $Setup -File | Where-Object { $_.Extension -in '.bat', '.ps1', '.json' } | Where-Object { [IO.File]::ReadAllText($_.FullName) -match '20_wizard(\.bat|\.ps1|_text)' } | ForEach-Object { $_.Name })
  Check "no file of setup\ calls the old 20_wizard$(if ($callers) { ': ' + ($callers -join ', ') })" ($callers.Count -eq 0)
  foreach ($name in '00_wizard.ps1', '00_wizard_steps.ps1', '23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1', '09_build_bots.ps1', '10_server_rules.ps1', '10_rules_keep.ps1', '00_wizard.bat', '23_update.bat', '23_update_undo.bat') {
    $bytes = [IO.File]::ReadAllBytes((Join-Path $Setup $name))
    Check "$name is ASCII only" (-not ($bytes | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  }
  foreach ($name in '00_wizard.bat', '23_update.bat', '23_update_undo.bat') {
    $raw = [IO.File]::ReadAllText((Join-Path $Setup $name))
    Check "$name : CRLF line ends only" (($raw -replace "`r`n", '') -notmatch "[`r`n]")
    $rows = @($raw -split "`r?`n" | ForEach-Object { $_.Trim() })
    Check "$name : no labels and no goto" (-not ($rows | Where-Object { ($_ -match '^:') -or ($_ -match '(?i)(^|[\s&(])goto\b') }))
    $open = [array]::LastIndexOf($rows, '(')
    $close = [array]::LastIndexOf($rows, ')')
    $call = -1
    for ($i = 0; $i -lt $rows.Count; $i++) { if ($rows[$i] -match '^powershell ') { $call = $i } }
    Check "$name : the powershell call is inside the last ( ... ) block, exit /b right before the closing )" (($open -ge 0) -and ($open -lt $call) -and ($call -lt $close) -and ($rows[$close - 1] -eq 'exit /b'))
    Check "$name : nothing but empty lines after the block" (-not ($rows[($close + 1)..($rows.Count - 1)] | Where-Object { $_ }))
  }
  Check '00_wizard.bat starts 00_wizard.ps1; 23_update.bat passes the arguments; 23_update_undo.bat passes -Undo' (([IO.File]::ReadAllText((Join-Path $Setup '00_wizard.bat')) -match '"%~dp000_wizard\.ps1" %\*') -and ([IO.File]::ReadAllText((Join-Path $Setup '23_update.bat')) -match '23_update\.ps1" %\*') -and ([IO.File]::ReadAllText((Join-Path $Setup '23_update_undo.bat')) -match '23_update\.ps1" -Undo'))
  Check 'the wizard reads its texts from 00_wizard_text.json' ($wizardText -match "Join-Path \`$Setup '00_wizard_text\.json'")
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -eq 0) { "ALL OK, $($script:Checks)" } else { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
