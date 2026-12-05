# Harness of step 24 (setup\24_litany.ps1, ADR-0029): real runs of the step on temporary project copies, never on this project.
# Every case is a folder <TempRoot>\<case> with a copy of setup\24_litany.ps1 and setup\litany\** of this tree, a skeleton the layer
# checks need (src\aibots\AiDummy.java - tools\litany\module_map.py --check is green only with at least one module file) and, when
# the case says so, git init. The step runs as the .bat starts it (powershell -NoProfile -ExecutionPolicy Bypass -File ...); checked:
# the exit code, the last end line of setup\logs\24_litany.log, the files on disk, .claude\litany-install.json, .git\info\exclude and
# the hook of session start (python .claude\hooks\session_start.py of the case with CLAUDE_PROJECT_DIR = the case).
# A "new build" is made here: a payload file of the copy edited, its sha256 and "built" in MANIFEST.json rewritten (the hash of
# session_start.py: SHA-256 of the bytes with CRLF turned into LF).
#  1 fresh install          2 the same run again        3 an edit + the same build (keep)   4 an edit + a new build (merged)
#  5 crossing edits (conflict, nothing installed)       6 the same with -Force               7 -Propose (modified, new, deleted state + rules)
#  8 a file from before (-Force, -Undo returns it)      9 the layer owner's source tree      10 a spoiled payload
#  11 no Python, the Store alias                        12 no .git; no git + edit + new build   13 -Undo; -Undo again
#  14 files dropped from the build                      static: ASCII, CRLF of the .bat files, the arguments, name casing
#  15 a linked worktree (git worktree add): no exclude; its main tree as the source tree   16 -Undo and exclude_added false
#  17-19 backups[]: leave drops the record, the earliest stays, -Undo never writes over the author   20 a locked target / exclude
#  21 a break in the middle of the writes, -Undo after it   22 an installed file deleted by the author   23 a bad -TempRoot
#  Case 1 takes the payload with CRLF (as git hands it out), the others as it is in this tree.
# -Generator <clone_build.py of the layer owner>: case 7 also runs "python <Generator> proposals --out <case>"; without it those
# checks are SKIPPED (not OK). Result: ALL OK, N (exit 0); FAILED k of N (exit 1); SKIPPED s (exit 2) when nothing failed.
# A case root with a model or vendor word (a team_check.py of the payload without without_root() rejects it) turns the check "exit 0, FINISHED"
# of an install into SKIPPED when team_check.py is the only failure - the step itself still runs and every other check counts.
# -TempRoot must be absent or empty and outside any project tree (no CLAUDE.md in it or above); when nothing failed only what
# this run made is removed, otherwise everything is kept for a look.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\LitanyStepTest.ps1 -TempRoot <folder> [-Generator <path>]
param([Parameter(Mandatory)][string]$TempRoot, [string]$Generator)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$StepFile = Join-Path $Root 'setup\24_litany.ps1'
$PayloadSrc = Join-Path $Root 'setup\litany'
$Placeholder = '{{PROJECT_ROOT}}'
$Utf8 = New-Object System.Text.UTF8Encoding($false)
$Latin = [Text.Encoding]::GetEncoding(28591)
$script:Checks = 0
$script:Failed = 0
$script:Skipped = 0
$script:Built = 0
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
# The temporary folder: not inside a project (no CLAUDE.md in it or above it, not under this tree), absent or empty - checked
# before any action; at the end only what this run made is removed.
$refusal = $null
$probe = $TempRoot
while ($probe -and (-not $refusal)) {
  if ([IO.File]::Exists((Join-Path $probe 'CLAUDE.md'))) { $refusal = "it is inside a project tree ($probe has CLAUDE.md)" }
  $probe = Split-Path -Parent $probe
}
if ((-not $refusal) -and (($TempRoot -ieq $Root) -or $TempRoot.StartsWith($Root + '\', [StringComparison]::OrdinalIgnoreCase))) { $refusal = "it is inside this project ($Root)" }
if ((-not $refusal) -and [IO.File]::Exists($TempRoot)) { $refusal = 'it is a file' }
if ((-not $refusal) -and [IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0)) { $refusal = 'it is not empty' }
if ($refusal) { "REFUSED: -TempRoot $TempRoot - $refusal; give a new or empty folder outside the project. Nothing was done."; exit 1 }
# The highest folder of the path this run creates (removed at the end when it is empty again); $null when -TempRoot exists.
$CreatedTop = $null
$probe = $TempRoot
while ($probe -and (-not [IO.Directory]::Exists($probe))) { $CreatedTop = $probe; $probe = Split-Path -Parent $probe }
# The words team_check.py rejects in a profile (MODEL_WORDS without ALLOWED_MENTIONS) - a case root with one of them is in every profile.
$RootWord = $null
$wordHit = [regex]::Match(([regex]::Replace($TempRoot, '(?i)CLAUDE\.md|\.claude\b', '')), '(?i)\b(fable|opus|sonnet|haiku|claude|anthropic|gpt|gemini)\b')
if ($wordHit.Success) { $RootWord = $wordHit.Groups[1].Value.ToLowerInvariant() }

function Check {
  param([string]$Title, [bool]$Ok)
  $script:Checks++
  if ($Ok) { "  ok    $Title" } else { $script:Failed++; "  FAIL  $Title" }
}
function Skip {
  param([string]$Title, [string]$Why)
  $script:Skipped++
  "  SKIP  $Title - $Why"
}
function Get-LfBytes { param([byte[]]$Bytes) return ,$Latin.GetBytes($Latin.GetString($Bytes).Replace("`r`n", "`n")) }
function Get-RawHash {
  param([byte[]]$Bytes)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { $digest = $hasher.ComputeHash($Bytes) } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}
function Get-LfHash {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return $null }
  return (Get-RawHash (Get-LfBytes ([IO.File]::ReadAllBytes($FilePath))))
}
function Get-TextLf {
  param([string]$FilePath)
  $text = $Utf8.GetString([IO.File]::ReadAllBytes($FilePath))
  if (($text.Length -gt 0) -and ($text[0] -eq [char]0xFEFF)) { $text = $text.Substring(1) }
  return $text.Replace("`r`n", "`n")
}
function Set-TextCrlf {
  param([string]$FilePath, [string]$Content)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($FilePath))
  [IO.File]::WriteAllBytes($FilePath, $Utf8.GetBytes($Content.Replace("`r`n", "`n").Replace("`n", "`r`n")))
}
function Get-Disk { param([string]$CaseDir, [string]$RelPath) return (Join-Path $CaseDir $RelPath.Replace('/', '\')) }
function Test-SameBytes {
  param([string]$Left, [string]$Right)
  if (-not ([IO.File]::Exists($Left) -and [IO.File]::Exists($Right))) { return $false }
  return ((Get-RawHash ([IO.File]::ReadAllBytes($Left))) -eq (Get-RawHash ([IO.File]::ReadAllBytes($Right))))
}
function Read-Json { param([string]$FilePath) return (ConvertFrom-Json ($Utf8.GetString([IO.File]::ReadAllBytes($FilePath)).TrimStart([char]0xFEFF))) }
function Read-Manifest { param([string]$CaseDir) return (Read-Json (Join-Path $CaseDir 'setup\litany\MANIFEST.json')) }
function Read-Install {
  param([string]$CaseDir)
  $stateFile = Join-Path $CaseDir '.claude\litany-install.json'
  if (-not [IO.File]::Exists($stateFile)) { return $null }
  return (Read-Json $stateFile)
}
function Get-Entry { param($StateData, [string]$TargetRel) return (@($StateData.files | Where-Object { $_.target -eq $TargetRel }) | Select-Object -First 1) }
# payload_digest of session_start.py: "<path> <sha256>\n" for every file of the manifest, sorted by path (ordinal), UTF-8, SHA-256.
function Get-Digest {
  param($ManifestData)
  $items = [object[]]@($ManifestData.files)
  $keys = [string[]]@($items | ForEach-Object { [string]$_.path })
  [Array]::Sort($keys, $items, [StringComparer]::Ordinal)
  return (Get-RawHash $Utf8.GetBytes((-join @($items | ForEach-Object { "$($_.path) $($_.sha256)`n" }))))
}
# The installed text of a payload file as the step must write it (LF here): the placeholder replaced by the case root.
function Get-Expected {
  param([string]$CaseDir, $PayloadItem)
  $text = Get-TextLf (Get-Disk (Join-Path $CaseDir 'setup\litany') $PayloadItem.path)
  if ($PayloadItem.placeholder) { $text = $text.Replace($Placeholder, $CaseDir) }
  return $text
}
# Every file of a case: relative path -> SHA-256 of the raw bytes; paths starting with one of $SkipDirs left out.
function Get-Snapshot {
  param([string]$CaseDir, [string[]]$SkipDirs)
  $snap = @{}
  foreach ($file in @(Get-ChildItem -LiteralPath $CaseDir -Recurse -File -Force)) {
    $rel = $file.FullName.Substring($CaseDir.Length + 1).Replace('\', '/')
    if (@($SkipDirs | Where-Object { $rel.StartsWith($_, [StringComparison]::OrdinalIgnoreCase) }).Count -gt 0) { continue }
    $snap[$rel] = Get-RawHash ([IO.File]::ReadAllBytes($file.FullName))
  }
  return $snap
}
function Compare-Snapshot {
  param($Earlier, $Later)
  $diff = @()
  foreach ($key in $Earlier.Keys) { if (-not $Later.ContainsKey($key)) { $diff += "gone $key" } elseif ($Later[$key] -ne $Earlier[$key]) { $diff += "changed $key" } }
  foreach ($key in $Later.Keys) { if (-not $Earlier.ContainsKey($key)) { $diff += "new $key" } }
  return ,@($diff | Sort-Object)
}
# The files of a case project: the step, the payload (optionally turned into CRLF, as git hands it out), the skeleton.
function Add-CaseFiles {
  param([string]$CaseDir, [bool]$Crlf)
  [void][IO.Directory]::CreateDirectory((Join-Path $CaseDir 'setup'))
  Copy-Item -LiteralPath $StepFile -Destination (Join-Path $CaseDir 'setup\24_litany.ps1')
  Copy-Item -LiteralPath $PayloadSrc -Destination (Join-Path $CaseDir 'setup\litany') -Recurse
  $stale = Join-Path $CaseDir 'setup\litany\proposals'
  if ([IO.Directory]::Exists($stale)) { [IO.Directory]::Delete($stale, $true) }
  if ($Crlf) {
    foreach ($payloadFile in @(Get-ChildItem -LiteralPath (Join-Path $CaseDir 'setup\litany') -Recurse -File)) {
      $raw = [IO.File]::ReadAllBytes($payloadFile.FullName)
      [IO.File]::WriteAllBytes($payloadFile.FullName, $Latin.GetBytes($Latin.GetString($raw).Replace("`r`n", "`n").Replace("`n", "`r`n")))
    }
  }
  Set-TextCrlf (Join-Path $CaseDir 'src\aibots\AiDummy.java') "/**`n * A module file of the skeleton (module_map.py --check needs one).`n */`npublic class AiDummy`n{`n}`n"
}
function Invoke-Git {
  param([string[]]$GitArgs)
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $null = & git @GitArgs 2>&1
  $gitCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  return $gitCode
}
function New-Case {
  param([string]$Name, [bool]$WithGit, [bool]$Crlf)
  $newCaseDir = Join-Path $TempRoot $Name
  if ([IO.Directory]::Exists($newCaseDir)) { [IO.Directory]::Delete($newCaseDir, $true) }
  Add-CaseFiles $newCaseDir $Crlf
  if ($WithGit) { [void](Invoke-Git @('-C', $newCaseDir, 'init', '-q')) }
  return $newCaseDir
}
# A file held open by a reader that denies writers (an editor that locks it); Dispose() releases it.
function Lock-File { param([string]$FilePath) return [IO.File]::Open($FilePath, 'Open', 'Read', 'Read') }
# Runs the step copy of a case; the exit code, the last end line of its log and the log text.
function Invoke-Step {
  param([string]$CaseDir, [string[]]$StepArgs)
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $stepOut = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $CaseDir 'setup\24_litany.ps1') @StepArgs 2>&1 | Out-String
  $stepCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  $stepLog = Join-Path $CaseDir 'setup\logs\24_litany.log'
  $logText = if ([IO.File]::Exists($stepLog)) { (Get-TextLf $stepLog) } else { '' }
  $endLine = @($logText.Split("`n") | Where-Object { $_ -match '^SETUP 24 ' }) | Select-Object -Last 1
  return @{ Code = $stepCode; End = "$endLine"; Log = $logText; Out = $stepOut }
}
# The output of the hook of session start of a case (the hook installed by the step).
function Invoke-Hook {
  param([string]$CaseDir)
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $env:CLAUDE_PROJECT_DIR = $CaseDir
  $hookOut = & python (Join-Path $CaseDir '.claude\hooks\session_start.py') 2>&1 | Out-String
  Remove-Item Env:\CLAUDE_PROJECT_DIR
  $ErrorActionPreference = $keepPref
  return $hookOut.Replace("`r`n", "`n")
}
function Get-CloneLines { param([string]$HookText) return ,@($HookText.Split("`n") | Where-Object { $_ -match '^\[litany\] clone:' }) }
# A new build in the payload copy of a case: new texts (payload path -> LF text), dropped payload paths, a new "built".
function Update-Build {
  param([string]$CaseDir, [hashtable]$Texts, [string[]]$Drop)
  $payloadDir = Join-Path $CaseDir 'setup\litany'
  $manifest = Read-Manifest $CaseDir
  foreach ($key in $Texts.Keys) {
    $payloadFile = Get-Disk $payloadDir $key
    [IO.File]::WriteAllBytes($payloadFile, $Utf8.GetBytes($Texts[$key]))
    $item = @($manifest.files | Where-Object { $_.path -eq $key })[0]
    $item.sha256 = Get-LfHash $payloadFile
  }
  foreach ($key in @($Drop | Where-Object { $_ })) { [IO.File]::Delete((Get-Disk $payloadDir $key)) }
  if ($Drop) { $manifest.files = @($manifest.files | Where-Object { $Drop -notcontains $_.path }) }
  $script:Built++
  $manifest.built = '2099-01-01T00:00:{0:D2}Z' -f $script:Built
  [IO.File]::WriteAllBytes((Join-Path $payloadDir 'MANIFEST.json'), $Utf8.GetBytes((ConvertTo-Json -InputObject $manifest -Depth 8)))
}
# "exit 0, SETUP 24 FINISHED" of an install; SKIPPED only when team_check.py alone failed on a case root with a model word.
function Test-Installed {
  param($Result, [string]$What)
  $titleLine = "${What}: exit 0, SETUP 24 FINISHED (code $($Result.Code), end '$($Result.End)')"
  if (($Result.Code -eq 0) -and ($Result.End -like 'SETUP 24 FINISHED*')) { Check $titleLine $true; return }
  if ($RootWord -and ($Result.Code -eq 1) -and ($Result.End -eq 'SETUP 24 FAILED: installed, but tools\litany\team_check.py failed - run setup\24_litany_undo.bat')) {
    $teamPart = [regex]::Match($Result.Log, '(?s)Check: python tools\\litany\\team_check\.py\n(.*?)\n\nCheck: ').Groups[1].Value
    $problems = @($teamPart.Split("`n") | Where-Object { $_ -match '^\s+\|\s+- ' })
    $others = @($problems | Where-Object { $_ -notmatch ('a model or vendor is named in the text: ' + [regex]::Escape($RootWord) + '$') })
    if (($problems.Count -gt 0) -and ($others.Count -eq 0)) { Skip $titleLine "only team_check.py failed: the case root has '$RootWord' and the profiles carry the root (a blocker of the payload, not of the step)"; return }
  }
  Check $titleLine $false
}
function Test-NothingWritten {
  param([string]$CaseDir, $Earlier, [string]$What, [string[]]$SkipDirs)
  $diff = Compare-Snapshot $Earlier (Get-Snapshot $CaseDir $SkipDirs)
  Check "${What}: the tree did not change$(if ($diff.Count) { ' - ' + ($diff[0..([Math]::Min(4, $diff.Count - 1))] -join ', ') })" ($diff.Count -eq 0)
}

if (-not [IO.File]::Exists($StepFile)) { throw "No $StepFile" }
[void][IO.Directory]::CreateDirectory($TempRoot)
"LitanyStepTest: step $StepFile, payload $PayloadSrc, temporary folder $TempRoot"
if ($RootWord) { "NOTE: the temporary folder has the word '$RootWord' - tools\litany\team_check.py without without_root() rejects it in the profiles (see the header)" }

"== Static: the step and its .bat files"
$stepBytes = [IO.File]::ReadAllBytes($StepFile)
Check '24_litany.ps1: ASCII only' (-not ($stepBytes | Where-Object { $_ -gt 127 } | Select-Object -First 1))
$parseErrors = $null
[void][System.Management.Automation.Language.Parser]::ParseFile($StepFile, [ref]$null, [ref]$parseErrors)
Check "24_litany.ps1 parses ($($parseErrors.Count) errors)" ($parseErrors.Count -eq 0)
foreach ($scriptFile in @($StepFile, $PSCommandPath)) {
  $groups = @{}
  foreach ($hit in [regex]::Matches([IO.File]::ReadAllText($scriptFile), '\$(?:script:|env:)?([A-Za-z_][A-Za-z0-9_]*)')) {
    $low = $hit.Groups[1].Value.ToLowerInvariant()
    if (-not $groups.ContainsKey($low)) { $groups[$low] = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::Ordinal) }
    [void]$groups[$low].Add($hit.Groups[1].Value)
  }
  $twice = @($groups.Keys | Where-Object { $groups[$_].Count -gt 1 } | ForEach-Object { ($groups[$_] | Sort-Object) -join '/' })
  Check "$(Split-Path -Leaf $scriptFile): no variable name in two spellings$(if ($twice) { ': ' + ($twice -join ', ') })" ($twice.Count -eq 0)
}
foreach ($batName in '24_litany.bat', '24_litany_undo.bat') {
  $batFile = Join-Path $Root "setup\$batName"
  $batOk = [IO.File]::Exists($batFile)
  if ($batOk) {
    $batBytes = [IO.File]::ReadAllBytes($batFile)
    $batText = $Latin.GetString($batBytes)
    $batOk = (-not ($batBytes | Where-Object { $_ -gt 127 } | Select-Object -First 1)) -and (($batText -replace "`r`n", '') -notmatch "[`r`n]")
  }
  Check "${batName}: there, ASCII only, CRLF line ends only" $batOk
}
Check '24_litany.bat passes its arguments (%*); 24_litany_undo.bat passes -Undo' (([IO.File]::ReadAllText((Join-Path $Root 'setup\24_litany.bat')) -match '24_litany\.ps1" %\*') -and ([IO.File]::ReadAllText((Join-Path $Root 'setup\24_litany_undo.bat')) -match '24_litany\.ps1" -Undo'))

$litanyMd = 'claude/rules/litany.md'
$litanyTarget = '.claude/rules/litany.md'

"== 1. Fresh install (git repository)"
$caseA = New-Case 'case01_main' $true $true
$excludeFile = Join-Path $caseA '.git\info\exclude'
$excludeBefore = if ([IO.File]::Exists($excludeFile)) { [IO.File]::ReadAllBytes($excludeFile) } else { [byte[]]@() }
$run = Invoke-Step $caseA @()
Test-Installed $run '1'
$manifest = Read-Manifest $caseA
$state = Read-Install $caseA
$installable = @($manifest.files | Where-Object { $null -ne $_.target })
$wrong = @($installable | Where-Object { (-not [IO.File]::Exists((Get-Disk $caseA $_.target))) -or ((Get-TextLf (Get-Disk $caseA $_.target)) -cne (Get-Expected $caseA $_)) } | ForEach-Object { $_.target })
Check "1: every target of the manifest ($($installable.Count)) is there with the payload text, the root instead of the placeholder$(if ($wrong) { '; wrong: ' + ($wrong -join ', ') })" (($installable.Count -gt 0) -and ($wrong.Count -eq 0))
$withRoot = @($installable | Where-Object { $_.placeholder })
$leftToken = @($installable | Where-Object { (Get-TextLf (Get-Disk $caseA $_.target)).Contains($Placeholder) })
Check "1: placeholder files ($($withRoot.Count)) carry the case root, no file keeps $Placeholder" (($withRoot.Count -gt 0) -and ($leftToken.Count -eq 0) -and (Get-TextLf (Get-Disk $caseA $litanyTarget)).Contains($caseA))
$litanyBytes = [IO.File]::ReadAllBytes((Get-Disk $caseA $litanyTarget))
$litanyLatin = $Latin.GetString($litanyBytes)
Check '1: written with CRLF only and without BOM' ((($litanyLatin -replace "`r`n", '') -notmatch "`n") -and ($litanyLatin.Contains("`r`n")) -and (-not (($litanyBytes[0] -eq 0xEF) -and ($litanyBytes[1] -eq 0xBB))))
Check '1: README.md of the payload (kind doc, no target) is not installed' ($state -and (@($state.files | Where-Object { $_.path -eq 'README.md' }).Count -eq 0))
if ($state) {
  $rulesEntries = @($state.files | Where-Object { $_.kind -ne 'generated' })
  $badEntry = @($rulesEntries | Where-Object {
      $one = $_
      $source = @($manifest.files | Where-Object { $_.path -eq $one.path })[0]
      (-not $source) -or ($one.target -ne $source.target) -or ($one.kind -ne $source.kind) -or ($one.payload_sha256 -ne $source.sha256) -or
      ($one.installed_sha256 -ne (Get-LfHash (Get-Disk $caseA $one.target))) -or ($null -ne $one.proposed_sha256) -or
      ($one.base -ne ".claude/litany-base/$($one.path).base") -or (-not (Test-SameBytes (Get-Disk $caseA $one.base) (Get-Disk $caseA $one.target)))
    } | ForEach-Object { $_.target })
  Check "1: litany-install.json - an entry for every installed file ($($rulesEntries.Count)) with payload / installed sha256, proposed null, base = the installed bytes$(if ($badEntry) { '; wrong: ' + ($badEntry -join ', ') })" (($rulesEntries.Count -eq $installable.Count) -and ($badEntry.Count -eq 0))
  $mapEntry = Get-Entry $state 'docs/litany/module-map.md'
  Check '1: litany-install.json - docs/litany/module-map.md kind generated, path / base null, installed_sha256 of the file' ($mapEntry -and ($mapEntry.kind -eq 'generated') -and ($null -eq $mapEntry.path) -and ($null -eq $mapEntry.base) -and ($mapEntry.installed_sha256 -eq (Get-LfHash (Get-Disk $caseA 'docs/litany/module-map.md'))))
  Check '1: litany-install.json - format 1, root, built / commit / digest of the payload, exclude_added true, backups empty' (($state.format -eq 1) -and ($state.root -eq $caseA) -and ($state.payload_built -eq $manifest.built) -and ($state.payload_commit -eq $manifest.source_commit) -and ($state.payload_digest -eq (Get-Digest $manifest)) -and ($state.exclude_added -eq $true) -and (@($state.backups | Where-Object { $_ }).Count -eq 0) -and ($state.installed -match '^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$'))
} else { Check '1: .claude\litany-install.json is written' $false }
$excludeText = if ([IO.File]::Exists($excludeFile)) { Get-TextLf $excludeFile } else { '' }
$blockText = "# >>> litany layer (setup 24) >>>`n/.claude/`n/docs/litany/`n/tools/litany/`n# <<< litany layer (setup 24) <<<`n"
Check '1: .git\info\exclude has the block once, after what git wrote' (($excludeText.Split([string[]]@('# >>> litany layer'), 'None').Count -eq 2) -and $excludeText.EndsWith($blockText) -and $excludeText.StartsWith($Utf8.GetString($excludeBefore).Replace("`r`n", "`n")))
Check '1: the log has the guard self-test (failed 0) and the module map check (up to date)' (($run.Log -match 'guard self-test: \d+ cases checked .*failed 0') -and ($run.Log -match 'module map: \d+ module files checked - up to date'))
$hook = Invoke-Hook $caseA
Check "1: the hook prints [litany] and no clone line after a fresh install$(if ((Get-CloneLines $hook).Count) { ': ' + ((Get-CloneLines $hook) -join ' | ') })" (($hook -match '\[litany\] L2SinglePlayer') -and ((Get-CloneLines $hook).Count -eq 0))
# The build itself with a neutral root: team_check.py of the payload on its profiles and team map rendered with X:\Project.
$neutral = Join-Path $TempRoot 'neutral_team'
foreach ($one in @($manifest.files | Where-Object { ($_.target -like '.claude/agents/*') -or ($_.target -eq 'docs/litany/TEAM.md') })) {
  $text = Get-TextLf (Get-Disk (Join-Path $caseA 'setup\litany') $one.path)
  if ($one.placeholder) { $text = $text.Replace($Placeholder, 'X:\Project') }
  Set-TextCrlf (Get-Disk $neutral $one.target) $text
}
$keepPref = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$teamOut = & python (Join-Path $caseA 'setup\litany\tools\team_check.py') --root $neutral 2>&1 | Out-String
$teamCode = $LASTEXITCODE
$ErrorActionPreference = $keepPref
Check "1: team_check.py of the payload is green on its profiles with the root X:\Project (exit $teamCode`: $($teamOut.Trim().Split("`n")[-1].Trim()))" ($teamCode -eq 0)

"== 2. The same run again"
$before = Get-Snapshot $caseA @('setup/logs/', '.claude/litany-install.json')
$stateBefore = $state
$run = Invoke-Step $caseA @()
Test-Installed $run '2'
Test-NothingWritten $caseA $before '2 (but litany-install.json)' @('setup/logs/', '.claude/litany-install.json')
$state = Read-Install $caseA
$sameEntries = ((@($stateBefore.files | ForEach-Object { "$($_.target)|$($_.installed_sha256)|$($_.base)" }) -join ';') -eq (@($state.files | ForEach-Object { "$($_.target)|$($_.installed_sha256)|$($_.base)" }) -join ';'))
Check '2: litany-install.json - the same files and hashes, the same digest' ($sameEntries -and ($state.payload_digest -eq $stateBefore.payload_digest))
Check '2: the plan says replace for every file, no install / merge' (($run.Log -match '\.claude/rules/litany\.md -> replace') -and ($run.Log -notmatch '-> (install|merged|keep|blocked|conflict)'))
"   -Propose with nothing edited (an old proposals folder there)"
$oldProposal = Join-Path $caseA 'setup\litany\proposals\PROPOSAL.json'
Set-TextCrlf $oldProposal "{`"format`": 1, `"files`": []}`n"
$oldProposalHash = Get-LfHash $oldProposal
$run = Invoke-Step $caseA @('-Propose')
Check "2: -Propose with nothing edited - exit 0, FINISHED, 'Nothing to propose', the old proposals folder untouched (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 FINISHED*') -and ($run.Log -match 'Nothing to propose') -and ((Get-LfHash $oldProposal) -eq $oldProposalHash) -and (@(Get-ChildItem -LiteralPath (Split-Path $oldProposal) -Recurse -File).Count -eq 1))
[IO.Directory]::Delete((Split-Path $oldProposal), $true)

"== 3. An edit of the author + the same build"
$litanyFile = Get-Disk $caseA $litanyTarget
$authorText = (Get-TextLf $litanyFile) + "AUTHOR EDIT ONE`n"
Set-TextCrlf $litanyFile $authorText
$hook = Invoke-Hook $caseA
Check "3: the hook says 'you edited 1' after the edit" (@((Get-CloneLines $hook) -match 'you edited 1 installed rule file').Count -eq 1)
$installedBefore = (Get-Entry (Read-Install $caseA) $litanyTarget).installed_sha256
$run = Invoke-Step $caseA @()
Test-Installed $run '3'
Check '3: the plan says keep for the edited file, the edit is intact' (($run.Log -match '\.claude/rules/litany\.md -> keep') -and ((Get-TextLf $litanyFile) -ceq $authorText))
Check '3: installed_sha256 of the edited file did not change' ((Get-Entry (Read-Install $caseA) $litanyTarget).installed_sha256 -eq $installedBefore)

"== 4. The edit + a new build, the edits do not cross"
$payloadText = Get-TextLf (Get-Disk (Join-Path $caseA 'setup\litany') $litanyMd)
$cut = $payloadText.IndexOf("`n")
$newPayloadText = $payloadText.Substring(0, $cut + 1) + "BUILD EDIT ONE`n" + $payloadText.Substring($cut + 1)
Update-Build $caseA @{ $litanyMd = $newPayloadText } @()
$hook = Invoke-Hook $caseA
Check "4: the hook says 'newer build' after the new build came" (@((Get-CloneLines $hook) -match 'setup/litany has a newer build').Count -eq 1)
$run = Invoke-Step $caseA @()
Test-Installed $run '4'
$merged = Get-TextLf $litanyFile
Check '4: the plan says merged; the file has both edits (BUILD EDIT ONE as line 2, AUTHOR EDIT ONE at the end)' (($run.Log -match '\.claude/rules/litany\.md -> merged') -and ($merged.Split("`n")[1] -ceq 'BUILD EDIT ONE') -and $merged.EndsWith("AUTHOR EDIT ONE`n"))
$latin4 = $Latin.GetString([IO.File]::ReadAllBytes($litanyFile))
Check '4: the merged file is CRLF' (($latin4 -replace "`r`n", '') -notmatch "`n")
$state = Read-Install $caseA
$entry4 = Get-Entry $state $litanyTarget
$newRendered = $newPayloadText.Replace($Placeholder, $caseA)
Check '4: installed_sha256 and the base are the new build version (not the merged text), proposed null' (($entry4.installed_sha256 -eq (Get-RawHash $Utf8.GetBytes($newRendered))) -and ((Get-TextLf (Get-Disk $caseA $entry4.base)) -ceq $newRendered) -and ($null -eq $entry4.proposed_sha256))
Check '4: litany-install.json has the digest and built of the new build' (($state.payload_digest -eq (Get-Digest (Read-Manifest $caseA))) -and ($state.payload_built -eq (Read-Manifest $caseA).built))
$hook = Invoke-Hook $caseA
Check "4: the hook - no 'newer build', still 'you edited 1'" ((@((Get-CloneLines $hook) -match 'newer build').Count -eq 0) -and (@((Get-CloneLines $hook) -match 'you edited 1 installed rule file').Count -eq 1))

"== 13. -Undo (the edited file, an own settings.local.json of the author), -Undo again"
$localSettings = Join-Path $caseA '.claude\settings.local.json'
Set-TextCrlf $localSettings "{`"permissions`": {}}`n"
$localHash = Get-LfHash $localSettings
$payloadBefore = Get-Snapshot (Join-Path $caseA 'setup\litany') @()
$run = Invoke-Step $caseA @('-Undo')
Check "13: exit 0, SETUP 24 UNDO FINISHED (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*'))
$undoDirs = @(Get-ChildItem -LiteralPath (Join-Path $caseA 'backup\litany') -Directory -Filter 'undo_*' -ErrorAction SilentlyContinue)
$undoCopy = if ($undoDirs.Count -eq 1) { Get-Disk $undoDirs[0].FullName $litanyTarget } else { '' }
Check '13: the edited file is in backup\litany\undo_*\.claude\rules\litany.md with its text, not in .claude' (($undoDirs.Count -eq 1) -and [IO.File]::Exists($undoCopy) -and ((Get-TextLf $undoCopy) -ceq $merged) -and (-not [IO.File]::Exists($litanyFile)))
$leftFiles = @($installable | Where-Object { [IO.File]::Exists((Get-Disk $caseA $_.target)) } | ForEach-Object { $_.target })
Check "13: every other installed file and the module map are removed$(if ($leftFiles) { '; left: ' + ($leftFiles -join ', ') })" (($leftFiles.Count -eq 0) -and (-not [IO.File]::Exists((Get-Disk $caseA 'docs/litany/module-map.md'))))
Check '13: .claude\litany-base and litany-install.json are gone; tools\litany and docs\litany removed (empty)' ((-not [IO.Directory]::Exists((Join-Path $caseA '.claude\litany-base'))) -and (-not [IO.File]::Exists((Join-Path $caseA '.claude\litany-install.json'))) -and (-not [IO.Directory]::Exists((Join-Path $caseA 'tools\litany'))) -and (-not [IO.Directory]::Exists((Join-Path $caseA 'docs\litany'))))
Check '13: the own .claude\settings.local.json of the author is intact, .claude stays for it' ((Get-LfHash $localSettings) -eq $localHash)
$excludeAfter = if ([IO.File]::Exists($excludeFile)) { [IO.File]::ReadAllBytes($excludeFile) } else { [byte[]]@() }
Check '13: .git\info\exclude is byte for byte as before the install' ((Get-RawHash $excludeAfter) -eq (Get-RawHash $excludeBefore))
$payloadDiff = Compare-Snapshot $payloadBefore (Get-Snapshot (Join-Path $caseA 'setup\litany') @())
Check '13: setup\litany is not touched' ($payloadDiff.Count -eq 0)
$run = Invoke-Step $caseA @('-Undo')
Check "13: -Undo again - exit 1, SETUP 24 UNDO FAILED: nothing to undo (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 UNDO FAILED: nothing to undo*'))

"== 5. Crossing edits: a conflict, nothing installed"
$caseB = New-Case 'case05_conflict' $true
$run = Invoke-Step $caseB @()
Test-Installed $run '5 (install)'
$litanyB = Get-Disk $caseB $litanyTarget
$linesB = (Get-TextLf $litanyB).Split("`n")
$linesB[0] = '# AUTHOR TITLE'
$authorB = $linesB -join "`n"
Set-TextCrlf $litanyB $authorB
$payloadB = (Get-TextLf (Get-Disk (Join-Path $caseB 'setup\litany') $litanyMd)).Split("`n")
$payloadB[0] = '# BUILD TITLE'
Update-Build $caseB @{ $litanyMd = ($payloadB -join "`n") } @()
$before = Get-Snapshot $caseB @('setup/logs/', 'backup/')
$run = Invoke-Step $caseB @()
Check "5: exit 1, SETUP 24 FAILED: nothing installed, names the file (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed*') -and $run.End.Contains('.claude/rules/litany.md (conflict)'))
$mergeDirs = @(Get-ChildItem -LiteralPath (Join-Path $caseB 'backup\litany') -Directory -Filter 'merge_*' -ErrorAction SilentlyContinue)
$marked = if ($mergeDirs.Count -eq 1) { Get-Disk $mergeDirs[0].FullName $litanyTarget } else { '' }
$markedText = if ($marked -and [IO.File]::Exists($marked)) { Get-TextLf $marked } else { '' }
Check '5: backup\litany\merge_*\.claude\rules\litany.md has the marks <<<<<<< mine / ======= / >>>>>>> new and both titles' (($markedText -match '(?m)^<<<<<<< mine$') -and ($markedText -match '(?m)^=======$') -and ($markedText -match '(?m)^>>>>>>> new$') -and $markedText.Contains('# AUTHOR TITLE') -and $markedText.Contains('# BUILD TITLE'))
Check '5: the log has the plan line conflict and the path of the marked file' (($run.Log -match '\.claude/rules/litany\.md -> conflict') -and ($run.Log -match 'Conflict: \.claude/rules/litany\.md - the file with the marks'))
Test-NothingWritten $caseB $before '5 (but backup and logs)' @('setup/logs/', 'backup/')

"== 6. The same with -Force"
$run = Invoke-Step $caseB @('-Force')
Test-Installed $run '6'
$newB = (($payloadB -join "`n").Replace($Placeholder, $caseB))
Check '6: the file is the new build version' ((Get-TextLf $litanyB) -ceq $newB)
$forceDirs = @(Get-ChildItem -LiteralPath (Join-Path $caseB 'backup\litany') -Directory | Where-Object { $_.Name -match '^\d{8}_\d{6}(_\d+)?$' })
$savedB = if ($forceDirs.Count -eq 1) { Get-Disk $forceDirs[0].FullName $litanyTarget } else { '' }
Check '6: the author version is in backup\litany\<time>\.claude\rules\litany.md' (($forceDirs.Count -eq 1) -and [IO.File]::Exists($savedB) -and ((Get-TextLf $savedB) -ceq $authorB))
$stateB = Read-Install $caseB
Check '6: backups[] stays empty (an edited version is not a file from before); installed_sha256 = the new version' ((@($stateB.backups | Where-Object { $_ }).Count -eq 0) -and ((Get-Entry $stateB $litanyTarget).installed_sha256 -eq (Get-RawHash $Utf8.GetBytes($newB))))

"== 7. -Propose: modified, new, deleted"
$caseC = New-Case 'case07_propose' $true
$run = Invoke-Step $caseC @()
Test-Installed $run '7 (install)'
$litanyC = Get-Disk $caseC $litanyTarget
Set-TextCrlf $litanyC ((Get-TextLf $litanyC) + "AUTHOR RULE: see $caseC\docs\STATUS.md`n")
Set-TextCrlf (Get-Disk $caseC '.claude/rules/extra.md') "# Extra rule`n`nThe root is $caseC; also $($caseC.Replace('\', '/')).`n"
[IO.File]::Delete((Get-Disk $caseC 'docs/litany/README.md'))
$agentMd = 'claude/agents/run-analyst.md'
$agentTarget = '.claude/agents/run-analyst.md'
[IO.File]::Delete((Get-Disk $caseC $agentTarget))
Set-TextCrlf (Get-Disk $caseC '.claude/settings.local.json') "{}`n"
Set-TextCrlf (Get-Disk $caseC 'docs/litany/HANDOFF.md') "handoff`n"
Set-TextCrlf (Get-Disk $caseC '.claude/hooks/__pycache__/guard.cpython-312.pyc') "x`n"
Set-TextCrlf (Get-Disk $caseC 'tools/litany/x.pyc') "x`n"
# Item 8: the root in another letter case and JSON-escaped; item 6: files never proposed; item 7: an old proposal in the way.
$upperRoot = $caseC.ToUpperInvariant()
$jsonRoot = $caseC.Replace('\', '\\')
Set-TextCrlf $litanyC ((Get-TextLf $litanyC) + "UPPER: $upperRoot\docs`nJSON: `"$jsonRoot\\docs`"`n")
$neverProposed = @('.claude/Database.ini', '.claude/hexid.txt', '.claude/agent.ini', '.claude/.env', '.claude/.env.local', 'docs/litany/db.cnf',
  'docs/litany/id.key', 'docs/litany/cert.pem', '.claude/worktrees/w1/notes.md', '.claude/projects/p1/notes.md')
foreach ($rel in $neverProposed) { Set-TextCrlf (Get-Disk $caseC $rel) "secret or local`n" }
Set-TextCrlf (Get-Disk $caseC 'docs/litany/big.md') ('a' * 300000)
[IO.File]::WriteAllBytes((Get-Disk $caseC 'tools/litany/blob.dat'), [byte[]](80, 0, 255, 254))
Set-TextCrlf (Join-Path $caseC 'setup\litany\proposals\OLD.txt') "an older proposal`n"
$hook = Invoke-Hook $caseC
Check "7: before -Propose the hook says 'you edited 2' (litany.md modified, run-analyst.md deleted; the state file README.md is not counted)" (@((Get-CloneLines $hook) -match 'you edited 2 installed rule file').Count -eq 1)
$run = Invoke-Step $caseC @('-Propose')
Check "7: exit 0, SETUP 24 FINISHED (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 FINISHED*'))
$propDir = Join-Path $caseC 'setup\litany\proposals'
$proposal = if ([IO.File]::Exists((Join-Path $propDir 'PROPOSAL.json'))) { Read-Json (Join-Path $propDir 'PROPOSAL.json') } else { $null }
$stateC = Read-Install $caseC
$manifestC = Read-Manifest $caseC
$byStatus = @{}
foreach ($record in @($proposal.files | Where-Object { $_ })) { $byStatus["$($record.status)|$($record.path)"] = $record }
Check "7: PROPOSAL.json lists exactly modified claude/rules/litany.md, new claude/rules/extra.md, deleted docs/README.md and claude/agents/run-analyst.md ($(@($proposal.files | Where-Object { $_ }).Count) entries)" ($proposal -and (@($proposal.files).Count -eq 4) -and $byStatus.ContainsKey('modified|claude/rules/litany.md') -and $byStatus.ContainsKey('new|claude/rules/extra.md') -and $byStatus.ContainsKey('deleted|docs/README.md') -and $byStatus.ContainsKey("deleted|$agentMd"))
Check '7: PROPOSAL.json - format 1, built / commit / digest of the installed build, the placeholder' ($proposal -and ($proposal.format -eq 1) -and ($proposal.payload_built -eq $stateC.payload_built) -and ($proposal.payload_commit -eq $stateC.payload_commit) -and ($proposal.payload_digest -eq $stateC.payload_digest) -and ($proposal.placeholder -eq $Placeholder) -and ($proposal.created -match 'Z$'))
$modRec = $byStatus['modified|claude/rules/litany.md']
$newRec = $byStatus['new|claude/rules/extra.md']
$delRec = $byStatus['deleted|docs/README.md']
$delAgent = $byStatus["deleted|$agentMd"]
$sourceAgent = @($manifestC.files | Where-Object { $_.path -eq $agentMd })[0]
Check '7: the deleted profile - target, kind rules, base_sha256 of the payload, sha256 null, no file' ($delAgent -and ($delAgent.target -eq $agentTarget) -and ($delAgent.kind -eq 'rules') -and ($delAgent.base_sha256 -eq $sourceAgent.sha256) -and ($null -eq $delAgent.sha256) -and (-not [IO.File]::Exists((Join-Path $propDir 'files\claude\agents\run-analyst.md'))))
$sourceLit = @($manifestC.files | Where-Object { $_.path -eq $litanyMd })[0]
$sourceIdx = @($manifestC.files | Where-Object { $_.path -eq 'docs/README.md' })[0]
Check '7: base_sha256 - the payload sha256 for modified and deleted, null for new; targets and kinds' ($modRec -and $newRec -and $delRec -and ($modRec.base_sha256 -eq $sourceLit.sha256) -and ($delRec.base_sha256 -eq $sourceIdx.sha256) -and ($null -eq $newRec.base_sha256) -and ($modRec.target -eq $litanyTarget) -and ($newRec.target -eq '.claude/rules/extra.md') -and ($delRec.target -eq 'docs/litany/README.md') -and ($delRec.kind -eq 'state') -and ($modRec.kind -eq 'rules'))
$modFile = Join-Path $propDir 'files\claude\rules\litany.md'
$newFile = Join-Path $propDir 'files\claude\rules\extra.md'
Check '7: sha256 = the LF hash of files\<path> (modified, new); deleted - null and no file' ($modRec -and $newRec -and $delRec -and ($modRec.sha256 -eq (Get-LfHash $modFile)) -and ($newRec.sha256 -eq (Get-LfHash $newFile)) -and ($null -eq $delRec.sha256) -and (-not [IO.File]::Exists((Join-Path $propDir 'files\docs\README.md'))))
$modText = if ([IO.File]::Exists($modFile)) { Get-TextLf $modFile } else { '' }
$newText = if ([IO.File]::Exists($newFile)) { Get-TextLf $newFile } else { '' }
Check '7: the root is back to the placeholder in both forms, nowhere the case root' ($modText.Contains("AUTHOR RULE: see $Placeholder\docs\STATUS.md") -and $newText.Contains("The root is $Placeholder; also $Placeholder.") -and (-not $modText.Contains($caseC)) -and (-not $newText.Contains($caseC)) -and (-not $newText.Contains($caseC.Replace('\', '/'))))
Check '7: the modified file is the payload text plus the edit (the placeholder kept where the build had it)' ($modText -ceq ((Get-TextLf (Get-Disk (Join-Path $caseC 'setup\litany') $litanyMd)) + "AUTHOR RULE: see $Placeholder\docs\STATUS.md`nUPPER: $Placeholder\docs`nJSON: `"$Placeholder\\docs`"`n"))
$modLatin = if ([IO.File]::Exists($modFile)) { $Latin.GetString([IO.File]::ReadAllBytes($modFile)) } else { '' }
Check '7: files\ are CRLF without BOM' ($modLatin.Contains("`r`n") -and (($modLatin -replace "`r`n", '') -notmatch "`n") -and (-not $modLatin.StartsWith([string][char]0xEF)))
$listed = @(Get-ChildItem -LiteralPath (Join-Path $propDir 'files') -Recurse -File -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName.Substring($propDir.Length + 7).Replace('\', '/') } | Sort-Object)
Check "7: files\ holds only the two texts (settings.local.json, HANDOFF.md, .pyc, __pycache__ not proposed; got: $($listed -join ', '))" (($listed -join ',') -eq 'claude/rules/extra.md,claude/rules/litany.md')
$missingSkip = @(($neverProposed + @('docs/litany/big.md', 'tools/litany/blob.dat')) | Where-Object { $run.Log -notmatch ('(?m)^not proposed: ' + [regex]::Escape($_) + ' \(') })
Check "7 (item 6): never proposed and named in the log 'not proposed: <path> (<reason>)' - guard names, *.key, *.pem, .claude/worktrees, .claude/projects, > 256 KB, binary$(if ($missingSkip) { '; not named: ' + ($missingSkip -join ', ') })" ($missingSkip.Count -eq 0)
Check '7 (item 6): the reasons - larger than 256 KB, not UTF-8 text, a secret name, a local folder' (($run.Log -match 'not proposed: docs/litany/big\.md \(larger than 256 KB\)') -and ($run.Log -match 'not proposed: tools/litany/blob\.dat \(not UTF-8 text') -and ($run.Log -match 'not proposed: \.claude/Database\.ini \(a secret name') -and ($run.Log -match 'not proposed: \.claude/projects/p1/notes\.md \(a local folder'))
$oldMoved = @(Get-ChildItem -LiteralPath (Join-Path $caseC 'backup\litany') -Directory -Filter 'proposals_*' -ErrorAction SilentlyContinue)
Check '7 (item 7): the old proposals folder moved to backup\litany\proposals_*\ (OLD.txt there, not in the new proposals)' (($oldMoved.Count -eq 1) -and [IO.File]::Exists((Join-Path $oldMoved[0].FullName 'OLD.txt')) -and (-not [IO.File]::Exists((Join-Path $propDir 'OLD.txt'))))
Check '7 (item 8): the root in upper case and JSON-escaped (\\) is the placeholder too; no form of the root left in any letter case' ($modText.Contains("UPPER: $Placeholder\docs") -and $modText.Contains("JSON: `"$Placeholder\\docs`"") -and ($modText.IndexOf($caseC, [StringComparison]::OrdinalIgnoreCase) -lt 0) -and ($modText.IndexOf($jsonRoot, [StringComparison]::OrdinalIgnoreCase) -lt 0) -and ($modText.IndexOf($caseC.Replace('\', '/'), [StringComparison]::OrdinalIgnoreCase) -lt 0))
$diffText = if ([IO.File]::Exists((Join-Path $propDir 'changes.diff'))) { Get-TextLf (Join-Path $propDir 'changes.diff') } else { '' }
Check '7: changes.diff names the four paths, the added line, the placeholder and not the case root' (($diffText -match 'claude/rules/litany\.md') -and ($diffText -match 'claude/rules/extra\.md') -and ($diffText -match 'docs/README\.md') -and ($diffText -match 'claude/agents/run-analyst\.md') -and ($diffText -match ('(?m)^\+AUTHOR RULE: see ' + [regex]::Escape($Placeholder))) -and (-not $diffText.Contains($caseC)) -and (-not ($diffText -match "(?m)^[-+].*`r$")))
$entryC = Get-Entry $stateC $litanyTarget
Check '7: litany-install.json - proposed_sha256: litany.md = its current LF hash, run-analyst.md and README.md = deleted, the other entries null' (($entryC.proposed_sha256 -eq (Get-LfHash $litanyC)) -and ((Get-Entry $stateC $agentTarget).proposed_sha256 -eq 'deleted') -and ((Get-Entry $stateC 'docs/litany/README.md').proposed_sha256 -eq 'deleted') -and (@($stateC.files | Where-Object { ($_.target -notin @($litanyTarget, $agentTarget, 'docs/litany/README.md')) -and ($null -ne $_.proposed_sha256) }).Count -eq 0))
$hook = Invoke-Hook $caseC
Check "7: the hook has no 'edited' line after -Propose$(if ((Get-CloneLines $hook).Count) { ': ' + ((Get-CloneLines $hook) -join ' | ') })" (@((Get-CloneLines $hook) -match 'edited').Count -eq 0)
if ($Generator) {
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $genOut = & python $Generator proposals --out $caseC 2>&1 | Out-String
  $genCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  Check "7: python <Generator> proposals --out <case> - exit 0, the four paths in its output (exit $genCode)" (($genCode -eq 0) -and ($genOut -match '== claude/rules/litany\.md \[modified\]') -and ($genOut -match '== claude/rules/extra\.md \[new\]') -and ($genOut -match '== docs/README\.md \[deleted\]') -and ($genOut -match '== claude/agents/run-analyst\.md \[deleted\]') -and ($genOut -match '4 file\(s\): 4 based on the current build'))
  [IO.File]::AppendAllText($newFile, 'x')
  $ErrorActionPreference = 'Continue'
  $genOut = & python $Generator proposals --out $caseC 2>&1 | Out-String
  $genCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  Check "7: a spoiled proposals\files\claude\rules\extra.md - the generator exits 1 (exit $genCode)" (($genCode -eq 1) -and ($genOut -match 'extra\.md does not match its sha256'))
} else {
  Skip '7: python <Generator> proposals --out <case> - exit 0, the four paths in its output' 'no -Generator'
  Skip '7: a spoiled proposals\files\... - the generator exits 1' 'no -Generator'
}

"== 8. A file from before the install"
$caseD = New-Case 'case08_foreign' $true
$foreignFile = Get-Disk $caseD '.claude/settings.json'
[void][IO.Directory]::CreateDirectory((Split-Path $foreignFile))
$foreignBytes = $Utf8.GetBytes("{ `"foreign`": true }`r`n// the author's own`r`n")
[IO.File]::WriteAllBytes($foreignFile, $foreignBytes)
$before = Get-Snapshot $caseD @('setup/logs/')
$run = Invoke-Step $caseD @()
Check "8: without -Force - exit 1, SETUP 24 FAILED: nothing installed, names .claude/settings.json (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed*') -and $run.End.Contains('.claude/settings.json (blocked)'))
Test-NothingWritten $caseD $before '8 without -Force' @('setup/logs/')
$run = Invoke-Step $caseD @('-Force')
Test-Installed $run '8 with -Force'
$stateD = Read-Install $caseD
$backupD = @($stateD.backups | Where-Object { $_ })
$savedD = if ($backupD.Count -eq 1) { Get-Disk $caseD $backupD[0].backup } else { '' }
Check '8: backups[] has the file from before; its copy in backup\litany\<time>\ is byte for byte' (($backupD.Count -eq 1) -and ($backupD[0].target -eq '.claude/settings.json') -and ($backupD[0].backup -match '^backup/litany/\d{8}_\d{6}(_\d+)?/\.claude/settings\.json$') -and [IO.File]::Exists($savedD) -and ((Get-RawHash ([IO.File]::ReadAllBytes($savedD))) -eq (Get-RawHash $foreignBytes)))
Check '8: the payload settings.json is installed' ((Get-LfHash $foreignFile) -eq (@((Read-Manifest $caseD).files | Where-Object { $_.path -eq 'claude/settings.json' })[0]).sha256)
$run = Invoke-Step $caseD @('-Undo')
Check "8: -Undo - exit 0, UNDO FINISHED, the file from before is back byte for byte (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*') -and [IO.File]::Exists($foreignFile) -and ((Get-RawHash ([IO.File]::ReadAllBytes($foreignFile))) -eq (Get-RawHash $foreignBytes)))

"== 9. The layer owner's source tree"
$caseE = New-Case 'case09_source' $true
Set-TextCrlf (Get-Disk $caseE 'tools/litany/clone_build.py') "print('generator')`n"
$before = Get-Snapshot $caseE @('setup/logs/')
foreach ($argSet in @(@('-Force'), @('-Propose'))) {
  $run = Invoke-Step $caseE $argSet
  Check "9: $($argSet -join ' ') - exit 1, SETUP 24 FAILED: ... source tree (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 24 FAILED: this is the layer owner's source tree*"))
}
Test-NothingWritten $caseE $before '9' @('setup/logs/')

"== 10. A spoiled payload"
$caseF = New-Case 'case10_payload' $false
$teamPayload = Get-Disk $caseF 'setup/litany/docs/TEAM.md'
$teamBytes = [IO.File]::ReadAllBytes($teamPayload)
[IO.File]::WriteAllBytes($teamPayload, [byte[]]($teamBytes + [byte]32))
$before = Get-Snapshot $caseF @('setup/logs/')
$beforeOut = Get-Snapshot $caseF @('setup/logs/', 'setup/litany/')
$run = Invoke-Step $caseF @()
Check "10: one byte more in docs/TEAM.md - exit 1, SETUP 24 FAILED: payload ... does not match MANIFEST (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: payload setup\litany does not match MANIFEST*') -and $run.Log.Contains('docs/TEAM.md (differs from its sha256)'))
Test-NothingWritten $caseF $before '10 (a spoiled file)' @('setup/logs/')
[IO.File]::WriteAllBytes($teamPayload, $teamBytes)
Set-TextCrlf (Get-Disk $caseF 'setup/litany/claude/rules/stray.md') "stray`n"
$run = Invoke-Step $caseF @()
Check "10: a file not in MANIFEST.json - exit 1, payload ... does not match MANIFEST (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: payload setup\litany does not match MANIFEST*') -and $run.Log.Contains('claude/rules/stray.md (not in MANIFEST.json)'))
[IO.File]::Delete((Get-Disk $caseF 'setup/litany/claude/rules/stray.md'))
[IO.File]::Delete((Get-Disk $caseF 'setup/litany/docs/TEAM.md'))
$run = Invoke-Step $caseF @()
Check "10: a payload file missing - exit 1, payload ... does not match MANIFEST (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: payload setup\litany does not match MANIFEST*') -and $run.Log.Contains('docs/TEAM.md (missing)'))
Test-NothingWritten $caseF $beforeOut '10 (all three)' @('setup/logs/', 'setup/litany/')

"== 11. No Python; the Microsoft Store alias"
$caseG = New-Case 'case11_python' $false
$storeExe = Join-Path $TempRoot 'store\WindowsApps\python.exe'
[void][IO.Directory]::CreateDirectory((Split-Path $storeExe))
[IO.File]::WriteAllBytes($storeExe, [byte[]](77, 90, 0, 0))
$before = Get-Snapshot $caseG @('setup/logs/')
$run = Invoke-Step $caseG @('-PythonExe', (Join-Path $TempRoot 'nope\python.exe'))
Check "11: no Python - exit 1, SETUP 24 FAILED: Python 3.10+ not found (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: Python 3.10+ not found*'))
$run = Invoke-Step $caseG @('-PythonExe', $storeExe)
Check "11: the Store alias - exit 1, SETUP 24 FAILED: ... Microsoft Store alias (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED:*Microsoft Store alias*'))
Test-NothingWritten $caseG $before '11' @('setup/logs/')

"== 12. No .git; no git + an edit + a new build"
$caseH = New-Case 'case12_nogit' $false
$run = Invoke-Step $caseH @()
Test-Installed $run '12 without .git'
$stateH = Read-Install $caseH
Check '12: exclude_added false, the log says the exclude is skipped, no .git made' ($stateH -and ($stateH.exclude_added -eq $false) -and ($run.Log -match 'Exclude: skipped') -and (-not (Test-Path -LiteralPath (Join-Path $caseH '.git'))))
$litanyH = Get-Disk $caseH $litanyTarget
Set-TextCrlf $litanyH ((Get-TextLf $litanyH) + "AUTHOR EDIT H`n")
$payloadH = Get-TextLf (Get-Disk (Join-Path $caseH 'setup\litany') $litanyMd)
Update-Build $caseH @{ $litanyMd = ("BUILD EDIT H`n" + $payloadH) } @()
$before = Get-Snapshot $caseH @('setup/logs/')
$run = Invoke-Step $caseH @('-GitExe', (Join-Path $TempRoot 'nope\git.exe'))
Check "12: no git, an edit, a new build - exit 1, nothing installed, litany.md blocked (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed*') -and $run.End.Contains('.claude/rules/litany.md (blocked)') -and ($run.Log -match 'git not found - nothing to merge with'))
Test-NothingWritten $caseH $before '12 (no git)' @('setup/logs/')

"== 14. Files dropped from the build"
$caseI = New-Case 'case14_dropped' $true
$run = Invoke-Step $caseI @()
Test-Installed $run '14 (install)'
$editedI = Get-Disk $caseI 'docs/litany/ADR-0005-agent-team.md'
$editedText = (Get-TextLf $editedI) + "AUTHOR NOTE I`n"
Set-TextCrlf $editedI $editedText
Update-Build $caseI @{} @('docs/prestart-litany.md', 'docs/ADR-0005-agent-team.md')
$run = Invoke-Step $caseI @()
Test-Installed $run '14'
$stateI = Read-Install $caseI
Check '14: the unedited dropped file is removed with its base' ((-not [IO.File]::Exists((Get-Disk $caseI 'docs/litany/prestart-litany.md'))) -and (-not [IO.File]::Exists((Get-Disk $caseI '.claude/litany-base/docs/prestart-litany.md.base'))) -and ($run.Log -match 'docs/litany/prestart-litany\.md -> delete'))
Check '14: the edited dropped file is left with the edit, its base removed, a log line' (((Get-TextLf $editedI) -ceq $editedText) -and (-not [IO.File]::Exists((Get-Disk $caseI '.claude/litany-base/docs/ADR-0005-agent-team.md.base'))) -and ($run.Log -match 'docs/litany/ADR-0005-agent-team\.md -> leave') -and ($run.Log -match 'Left in place .*docs/litany/ADR-0005-agent-team\.md'))
Check '14: litany-install.json no longer lists either of them' ($stateI -and (-not (Get-Entry $stateI 'docs/litany/prestart-litany.md')) -and (-not (Get-Entry $stateI 'docs/litany/ADR-0005-agent-team.md')) -and (@($stateI.files).Count -eq (@((Read-Manifest $caseI).files | Where-Object { $null -ne $_.target }).Count + 1)))


# A payload file put back with its manifest entry (a later build lists it again), a new "built".
function Restore-Build {
  param([string]$CaseDir, [string]$PayloadPath, [byte[]]$PayloadBytes, $ManifestItem)
  $payloadDir = Join-Path $CaseDir 'setup\litany'
  [IO.File]::WriteAllBytes((Get-Disk $payloadDir $PayloadPath), $PayloadBytes)
  $manifest = Read-Manifest $CaseDir
  $manifest.files = @($manifest.files) + @($ManifestItem)
  $script:Built++
  $manifest.built = '2099-01-01T00:00:{0:D2}Z' -f $script:Built
  [IO.File]::WriteAllBytes((Join-Path $payloadDir 'MANIFEST.json'), $Utf8.GetBytes((ConvertTo-Json -InputObject $manifest -Depth 8)))
}
function Get-Backups { param([string]$CaseDir, [string]$TargetRel) return ,@((Read-Install $CaseDir).backups | Where-Object { $_ -and ($_.target -eq $TargetRel) }) }
$prestartTarget = 'docs/litany/prestart-litany.md'
$prestartMd = 'docs/prestart-litany.md'

"== 15. A linked worktree (git worktree add): the shared exclude is not written; its main tree as the source tree"
$mainW = Join-Path $TempRoot 'case15_main'
[void][IO.Directory]::CreateDirectory($mainW)
[void](Invoke-Git @('-C', $mainW, 'init', '-q'))
[void](Invoke-Git @('-C', $mainW, '-c', 'user.name=litany-test', '-c', 'user.email=litany-test@example.invalid', 'commit', '-q', '--allow-empty', '-m', 'init'))
$caseW = Join-Path $TempRoot 'case15_worktree'
$wtCode = Invoke-Git @('-C', $mainW, 'worktree', 'add', '-q', '-b', 'litany-wt', $caseW)
Check "15: git worktree add made a linked worktree (exit $wtCode, .git of the worktree is a file)" (($wtCode -eq 0) -and [IO.File]::Exists((Join-Path $caseW '.git')))
Add-CaseFiles $caseW $false
$mainExclude = Join-Path $mainW '.git\info\exclude'
$mainExcludeHash = if ([IO.File]::Exists($mainExclude)) { Get-RawHash ([IO.File]::ReadAllBytes($mainExclude)) } else { 'none' }
$run = Invoke-Step $caseW @()
Test-Installed $run '15 (item 1, in the worktree)'
$excludeNow = if ([IO.File]::Exists($mainExclude)) { Get-RawHash ([IO.File]::ReadAllBytes($mainExclude)) } else { 'none' }
Check '15 (item 1): the shared .git\info\exclude of the main repo is byte for byte as before' ($excludeNow -eq $mainExcludeHash)
Check '15 (item 1): the log says linked worktree ... not written ...; exclude_added false' ($run.Log.Contains('linked worktree: .git/info/exclude is shared by all worktrees - not written; keep .claude/, docs/litany/, tools/litany/ out of commits by hand') -and ((Read-Install $caseW).exclude_added -eq $false))
$run = Invoke-Step $caseW @('-Undo')
$excludeNow = if ([IO.File]::Exists($mainExclude)) { Get-RawHash ([IO.File]::ReadAllBytes($mainExclude)) } else { 'none' }
Check "15: -Undo in the worktree - UNDO FINISHED, the shared exclude untouched (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*') -and ($excludeNow -eq $mainExcludeHash))
Set-TextCrlf (Join-Path $mainW 'tools\litany\clone_build.py') "print('generator')`n"
$before = Get-Snapshot $caseW @('setup/logs/')
$run = Invoke-Step $caseW @('-Force')
Check "15 (item 1): the main tree has tools\litany\clone_build.py - exit 1, FAILED: a worktree of the layer owner's source tree, also with -Force (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 24 FAILED: this is a worktree of the layer owner's source tree*"))
Test-NothingWritten $caseW $before '15 (the main tree is the source)' @('setup/logs/')

"== 16. -Undo leaves .git\info\exclude alone when this install did not write the block"
$caseX = New-Case 'case16_noblock' $true
$run = Invoke-Step $caseX @('-GitExe', (Join-Path $TempRoot 'nope\git.exe'))
Test-Installed $run '16 (install without git)'
$excludeX = Join-Path $caseX '.git\info\exclude'
[IO.File]::AppendAllText($excludeX, "# >>> litany layer (setup 24) >>>`n/.claude/`n/docs/litany/`n/tools/litany/`n# <<< litany layer (setup 24) <<<`n")
$excludeXHash = Get-RawHash ([IO.File]::ReadAllBytes($excludeX))
$run = Invoke-Step $caseX @('-Undo')
Check "16 (item 1): exclude_added false - -Undo FINISHED, a block of that name in .git\info\exclude stays (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*') -and ((Get-RawHash ([IO.File]::ReadAllBytes($excludeX))) -eq $excludeXHash) -and ($run.Log -match 'exclude_added false'))

"== 17. A file from before, edited, then dropped from the build: its backup record goes, -Undo keeps the edit"
$caseL = New-Case 'case17_leave' $true
Set-TextCrlf (Get-Disk $caseL $prestartTarget) "FOREIGN BEFORE`n"
$run = Invoke-Step $caseL @('-Force')
Test-Installed $run '17 (install with -Force)'
Check '17: backups[] has the file from before' ((Get-Backups $caseL $prestartTarget).Count -eq 1)
$editedL = (Get-TextLf (Get-Disk $caseL $prestartTarget)) + "AUTHOR EDIT L`n"
Set-TextCrlf (Get-Disk $caseL $prestartTarget) $editedL
Update-Build $caseL @{} @($prestartMd)
$run = Invoke-Step $caseL @()
Test-Installed $run '17 (dropped, edited - leave)'
Check '17 (item 3): leave drops the backup record of that file (a log line), the file keeps the edit' (((Get-Backups $caseL $prestartTarget).Count -eq 0) -and ($run.Log -match 'Backup record dropped .*docs/litany/prestart-litany\.md') -and ((Get-TextLf (Get-Disk $caseL $prestartTarget)) -ceq $editedL))
$run = Invoke-Step $caseL @('-Undo')
Check "17 (item 3): -Undo does not put the old file over the edited one (code $($run.Code))" (($run.Code -eq 0) -and ((Get-TextLf (Get-Disk $caseL $prestartTarget)) -ceq $editedL))

"== 18. Two files from before on the same place: only the earliest is recorded"
$caseJ = New-Case 'case18_earliest' $true
$origItem = @((Read-Manifest $caseJ).files | Where-Object { $_.path -eq $prestartMd })[0]
$origPayload = [IO.File]::ReadAllBytes((Get-Disk (Join-Path $caseJ 'setup\litany') $prestartMd))
$firstBytes = $Utf8.GetBytes("FOREIGN ONE`r`n")
[void][IO.Directory]::CreateDirectory((Split-Path (Get-Disk $caseJ $prestartTarget)))
[IO.File]::WriteAllBytes((Get-Disk $caseJ $prestartTarget), $firstBytes)
$run = Invoke-Step $caseJ @('-Force')
Test-Installed $run '18 (install with -Force)'
$firstRecord = @(Get-Backups $caseJ $prestartTarget)
$firstBackup = if ($firstRecord.Count -eq 1) { $firstRecord[0].backup } else { '' }
Update-Build $caseJ @{} @($prestartMd)
$run = Invoke-Step $caseJ @()
Test-Installed $run '18 (dropped, unedited - delete)'
Check '18: the dropped file is deleted, its backup record stays' ((-not [IO.File]::Exists((Get-Disk $caseJ $prestartTarget))) -and ((Get-Backups $caseJ $prestartTarget).Count -eq 1))
Set-TextCrlf (Get-Disk $caseJ $prestartTarget) "AUTHOR TWO`n"
Restore-Build $caseJ $prestartMd $origPayload $origItem
$run = Invoke-Step $caseJ @('-Force')
Test-Installed $run '18 (listed again, -Force over the second file)'
$records = @(Get-Backups $caseJ $prestartTarget)
Check '18 (item 3): no second record for the same place - one record, the earliest; a log line' (($records.Count -eq 1) -and $firstBackup -and ($records[0].backup -eq $firstBackup) -and ($run.Log -match 'an earlier copy of docs/litany/prestart-litany\.md is recorded'))
$run = Invoke-Step $caseJ @('-Undo')
Check "18: -Undo returns the earliest file byte for byte (code $($run.Code))" (($run.Code -eq 0) -and ((Get-RawHash ([IO.File]::ReadAllBytes((Get-Disk $caseJ $prestartTarget)))) -eq (Get-RawHash $firstBytes)))

"== 19. -Undo never writes a backup over a file of the author"
$caseK = New-Case 'case19_undo_over' $true
$foreignK = $Utf8.GetBytes("FOREIGN K`r`n")
[void][IO.Directory]::CreateDirectory((Split-Path (Get-Disk $caseK $prestartTarget)))
[IO.File]::WriteAllBytes((Get-Disk $caseK $prestartTarget), $foreignK)
$run = Invoke-Step $caseK @('-Force')
Test-Installed $run '19 (install with -Force)'
Update-Build $caseK @{} @($prestartMd)
$run = Invoke-Step $caseK @()
Test-Installed $run '19 (dropped - delete)'
Set-TextCrlf (Get-Disk $caseK $prestartTarget) "AUTHOR K`n"
$run = Invoke-Step $caseK @('-Undo')
$undoK = @(Get-ChildItem -LiteralPath (Join-Path $caseK 'backup\litany') -Directory -Filter 'undo_*' -ErrorAction SilentlyContinue)
$movedK = if ($undoK.Count -eq 1) { Get-Disk $undoK[0].FullName $prestartTarget } else { '' }
Check "19 (item 3): -Undo moves the author's file on that place to backup\litany\undo_* first, then returns the old file (code $($run.Code))" (($run.Code -eq 0) -and ((Get-RawHash ([IO.File]::ReadAllBytes((Get-Disk $caseK $prestartTarget)))) -eq (Get-RawHash $foreignK)) -and $movedK -and [IO.File]::Exists($movedK) -and ((Get-TextLf $movedK) -ceq "AUTHOR K`n"))

"== 20. A target or .git\info\exclude that cannot be written: nothing written"
$caseM = New-Case 'case20_locked' $true
$run = Invoke-Step $caseM @()
Test-Installed $run '20 (install)'
$payM = Get-TextLf (Get-Disk (Join-Path $caseM 'setup\litany') $litanyMd)
Update-Build $caseM @{ $litanyMd = ("LOCK TEST`n" + $payM) } @()
$before = Get-Snapshot $caseM @('setup/logs/')
$held = Lock-File (Get-Disk $caseM 'tools/litany/team_check.py')
try { $run = Invoke-Step $caseM @() } finally { $held.Dispose() }
Check "20 (item 4): a target held by another program - exit 1, nothing installed, cannot be written, names it (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed - 1 file(s) cannot be written*') -and $run.End.Contains('tools/litany/team_check.py'))
Test-NothingWritten $caseM $before '20 (a target held)' @('setup/logs/')
$held = Lock-File (Join-Path $caseM '.git\info\exclude')
try { $run = Invoke-Step $caseM @() } finally { $held.Dispose() }
Check "20 (item 4): .git\info\exclude held - exit 1, nothing installed, names it (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed*') -and $run.End.Contains('.git/info/exclude'))
Test-NothingWritten $caseM $before '20 (exclude held)' @('setup/logs/')
$run = Invoke-Step $caseM @()
Test-Installed $run '20 (released)'
Check '20: after the release the new build is in' ((Get-TextLf (Get-Disk $caseM $litanyTarget)).StartsWith('LOCK TEST'))

"== 21. A break in the middle of the writes: the install file is already there, -Undo works"
$caseN = New-Case 'case21_break' $true
$foreignN = $Utf8.GetBytes("FOREIGN TEAM CHECK`r`n")
[void][IO.Directory]::CreateDirectory((Split-Path (Get-Disk $caseN 'tools/litany/team_check.py')))
[IO.File]::WriteAllBytes((Get-Disk $caseN 'tools/litany/team_check.py'), $foreignN)
Set-TextCrlf (Join-Path $caseN 'docs\litany') "a file where the folder docs\litany has to be`n"
$run = Invoke-Step $caseN @('-Force')
$stateN = Read-Install $caseN
$teamSha = @((Read-Manifest $caseN).files | Where-Object { $_.path -eq 'tools/team_check.py' })[0].sha256
Check "21 (item 4): docs\litany is a file - exit 1, FAILED in the middle; the .claude files are written (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED:*') -and [IO.File]::Exists((Get-Disk $caseN $litanyTarget)))
Check '21 (item 4): litany-install.json was written before the files - planned hashes, the record of the file from before' ($stateN -and ((Get-Entry $stateN 'tools/litany/team_check.py').installed_sha256 -eq $teamSha) -and ((Get-Backups $caseN 'tools/litany/team_check.py').Count -eq 1) -and ((Get-Entry $stateN $litanyTarget).installed_sha256 -eq (Get-LfHash (Get-Disk $caseN $litanyTarget))))
$run = Invoke-Step $caseN @('-Undo')
$undoN = @(Get-ChildItem -LiteralPath (Join-Path $caseN 'backup\litany') -Directory -Filter 'undo_*' -ErrorAction SilentlyContinue)
$movedN = if ($undoN.Count -eq 1) { Get-Disk $undoN[0].FullName 'tools/litany/team_check.py' } else { '' }
Check "21 (item 4): -Undo after the break - FINISHED, the written files removed, the unwritten target (foreign text) to undo_*, the file from before back byte for byte (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*') -and (-not [IO.File]::Exists((Get-Disk $caseN $litanyTarget))) -and ((Get-RawHash ([IO.File]::ReadAllBytes((Get-Disk $caseN 'tools/litany/team_check.py')))) -eq (Get-RawHash $foreignN)) -and $movedN -and [IO.File]::Exists($movedN) -and [IO.File]::Exists((Join-Path $caseN 'docs\litany')))

"== 22. An installed file deleted by the author: an edit for the three-way decision"
$caseO = New-Case 'case22_deleted' $true
$run = Invoke-Step $caseO @()
Test-Installed $run '22 (install)'
$litO = Get-Disk $caseO $litanyTarget
[IO.File]::Delete($litO)
$installedO = (Get-Entry (Read-Install $caseO) $litanyTarget).installed_sha256
$prestartText = Get-TextLf (Get-Disk (Join-Path $caseO 'setup\litany') $prestartMd)
Update-Build $caseO @{ $prestartMd = ($prestartText + "BUILD CHANGE O`n") } @()
$run = Invoke-Step $caseO @()
Test-Installed $run '22 (a new build, the deleted file unchanged in it)'
$entryO = Get-Entry (Read-Install $caseO) $litanyTarget
Check '22 (item 5): deleted here, unchanged in the new build - keep: not put back, the entry stays with its installed_sha256' ((-not [IO.File]::Exists($litO)) -and ($run.Log -match '\.claude/rules/litany\.md -> keep \(deleted here') -and $entryO -and ($entryO.installed_sha256 -eq $installedO))
$payO = (Get-TextLf (Get-Disk (Join-Path $caseO 'setup\litany') $litanyMd)) + "BUILD CHANGE O2`n"
Update-Build $caseO @{ $litanyMd = $payO } @()
$before = Get-Snapshot $caseO @('setup/logs/')
$run = Invoke-Step $caseO @()
Check "22 (item 5): deleted here, changed in the new build - exit 1, nothing installed, named as a conflict (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed*') -and $run.End.Contains('.claude/rules/litany.md (conflict, deleted here)') -and ($run.Log -match 'deleted here, changed in the new build'))
Test-NothingWritten $caseO $before '22 (deleted, changed)' @('setup/logs/')
$run = Invoke-Step $caseO @('-Force')
Test-Installed $run '22 (-Force)'
Check '22 (item 5): with -Force the new version is put' ((Get-TextLf $litO) -ceq $payO.Replace($Placeholder, $caseO))

"== 23. The harness refuses a bad -TempRoot (item 2)"
$guardNonEmpty = Join-Path $TempRoot 'guard_nonempty'
Set-TextCrlf (Join-Path $guardNonEmpty 'keep.txt') "keep`n"
$guardProject = Join-Path $TempRoot 'guard_project'
Set-TextCrlf (Join-Path $guardProject 'CLAUDE.md') "# a project`n"
$guardInside = Join-Path $guardProject 'sub\run'
$guardHere = Join-Path $Root 'litany_harness_tmp'
foreach ($guardCase in @(@($guardNonEmpty, 'it is not empty'), @($guardInside, 'it is inside a project tree'), @($guardHere, 'it is inside'))) {
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $guardOut = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $PSCommandPath -TempRoot $guardCase[0] 2>&1 | Out-String
  $guardCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  Check "23 (item 2): -TempRoot $($guardCase[0]) - REFUSED before any action, '$($guardCase[1])' (exit $guardCode)" (($guardCode -eq 1) -and $guardOut.Contains('REFUSED') -and $guardOut.Contains($guardCase[1]) -and (-not $guardOut.Contains('== Static')))
}
Check '23: after the refusals keep.txt is alone in its folder; sub\run and the folder in this tree were not made' ((@([IO.Directory]::GetFileSystemEntries($guardNonEmpty)).Count -eq 1) -and (-not (Test-Path -LiteralPath (Join-Path $guardProject 'sub'))) -and (-not (Test-Path -LiteralPath $guardHere)))

""
if ($script:Failed -eq 0) {
  # Only what this run made: everything inside -TempRoot (it was absent or empty), then the folders of the path it created.
  foreach ($made in @([IO.Directory]::GetFileSystemEntries($TempRoot))) { Remove-Item -LiteralPath $made -Recurse -Force }
  if ($CreatedTop) {
    $probe = $TempRoot
    while ($probe -and [IO.Directory]::Exists($probe) -and (@([IO.Directory]::GetFileSystemEntries($probe)).Count -eq 0)) {
      [IO.Directory]::Delete($probe)
      if ($probe -ieq $CreatedTop) { break }
      $probe = Split-Path -Parent $probe
    }
  }
  if ($script:Skipped -gt 0) { "ALL OK, $($script:Checks); SKIPPED $($script:Skipped)"; exit 2 }
  "ALL OK, $($script:Checks)"
  exit 0
}
"FAILED $($script:Failed) of $($script:Checks)$(if ($script:Skipped) { "; SKIPPED $($script:Skipped)" }) - the cases are kept in $TempRoot"
exit 1
