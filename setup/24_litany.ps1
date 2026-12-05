# Step 24: the litany layer - the rules for Claude Code in VS Code (hooks, roles, checks), copied from setup\litany into
# .claude\, docs\litany\ and tools\litany\ of this project (ADR-0029; what the author gets - setup\litany\README.md).
# The payload setup\litany\ is built by the layer owner's script (it is not in this repo); never edit it by hand.
#  - checks setup\litany\MANIFEST.json and every payload file: SHA-256 of the file bytes with every CRLF turned into LF;
#  - needs Python 3.10+ (the hooks run "python"; the Microsoft Store alias does not count); git is optional: it merges
#    edited files (git merge-file, no repository needed) and writes the block into .git\info\exclude (a repository needed);
#  - a file that was there before and was not put by this step is not touched without -Force; with -Force it goes to
#    backup\litany\<time>\ and the undo returns it;
#  - a file edited since the last install is merged with the new version (base - the copy of the last install in
#    .claude\litany-base\); a conflict installs nothing and leaves the marked file in backup\litany\merge_<time>\;
#    -Force puts the new version over it and keeps the edited one in backup\litany\<time>\;
#  - before the first write every file it writes must open for writing (else nothing is written), and
#    .claude\litany-install.json is written with the planned hashes - an undo works after a break in the middle;
#  - writes the files with this project root instead of {{PROJECT_ROOT}}, builds the module map, adds the three folders to
#    .git\info\exclude (not in a linked worktree: that file is shared by all worktrees), writes .claude\litany-install.json
#    again (the hook of session start and the undo read it), then runs the guard self-test and the layer checks;
#  - an installed file deleted by the author stays deleted while the build does not change it; changed - a conflict;
#  - -Propose: the edited, new and deleted rule files to setup\litany\proposals\ for the layer owner (files\, PROPOSAL.json,
#    changes.diff), the project root put back as {{PROJECT_ROOT}}; secrets, local folders, big and binary files are skipped
#    (named in the log); an older proposal is moved to backup\litany\proposals_<time>\;
#  - -Undo: removes the unedited files, moves the edited ones (and an author's file on the place of a file from before) to
#    backup\litany\undo_<time>\, returns the files from before the install, removes the exclude block if this step wrote
#    it; setup\litany\ is not touched.
# -PythonExe and -GitExe are for the harness (tools\setup_test\LitanyStepTest.ps1): another python / git, or a missing one.
# Log: setup\logs\24_litany.log.
param([switch]$Undo, [switch]$Force, [switch]$Propose, [string]$PythonExe = 'python', [string]$GitExe = 'git')
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$RootText = $Root.TrimEnd('\')
$Payload = Join-Path $Root 'setup\litany'
$ManifestFile = Join-Path $Payload 'MANIFEST.json'
$InstallFile = Join-Path $Root '.claude\litany-install.json'
$BaseRoot = Join-Path $Root '.claude\litany-base'
$BackupRoot = Join-Path $Root 'backup\litany'
$LogFile = Join-Path $PSScriptRoot 'logs\24_litany.log'
$Placeholder = '{{PROJECT_ROOT}}'
$LayerRoots = @('.claude', 'docs/litany', 'tools/litany')
$MapTarget = 'docs/litany/module-map.md'
$Reserved = @('.claude/litany-install.json', '.claude/litany-base/', $MapTarget)
$ExcludeBegin = '# >>> litany layer (setup 24) >>>'
$ExcludeEnd = '# <<< litany layer (setup 24) <<<'
$ExcludeLines = @('/.claude/', '/docs/litany/', '/tools/litany/')
# Not proposed to the layer owner: the step's own files, the author's local files, generated and cache files.
$ProposeSkip = @('.claude/litany-install.json', '.claude/litany-base/**', '.claude/settings.local.json', '.claude/scheduled_tasks.lock',
  'docs/litany/HANDOFF.md', 'docs/litany/module-map.md', '__pycache__/', '*.pyc')
# Never proposed, named in the log: the secret names of the guard (.claude\hooks\guard.py), keys, the client's own folders.
$ProposeSecret = @('Database.ini', 'hexid.txt', 'agent.ini', '.env', '.env.*', '*.cnf', '*.key', '*.pem')
$ProposeLocal = @('.claude/worktrees/', '.claude/projects/')
$ProposeMaxBytes = 262144
$PayloadHint = 'take the branch again (git status, git switch) - setup\litany is rebuilt only by the layer owner'
$Utf8 = New-Object System.Text.UTF8Encoding($false)
$Utf8Strict = New-Object System.Text.UTF8Encoding($false, $true)
$Latin = [Text.Encoding]::GetEncoding(28591)
$Stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
$NowIso = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ', [Globalization.CultureInfo]::InvariantCulture)
$TmpRoot = $null
$GitInfo = $null
$GitPath = $null
$PyPath = $null

function Log { param($Message) Write-Host $Message; Add-Content -LiteralPath $LogFile -Value $Message -Encoding UTF8 }

# --- bytes, text, hashes (the hash contract of session_start.py: lf_sha, payload_digest) ---
function ConvertTo-LitLf { param([byte[]]$Bytes) return ,$Latin.GetBytes($Latin.GetString($Bytes).Replace("`r`n", "`n")) }
function ConvertTo-LitCrlf { param([byte[]]$Bytes) return ,$Latin.GetBytes($Latin.GetString($Bytes).Replace("`r`n", "`n").Replace("`n", "`r`n")) }
function Get-LitRawSha {
  param([byte[]]$Bytes)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { $digest = $hasher.ComputeHash($Bytes) } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}
function Get-LitSha { param([byte[]]$Bytes) return (Get-LitRawSha (ConvertTo-LitLf $Bytes)) }
function Get-LitFileSha {
  param([string]$Path)
  if (-not [IO.File]::Exists($Path)) { return $null }
  return (Get-LitSha ([IO.File]::ReadAllBytes($Path)))
}
function ConvertFrom-LitBytes {
  param([byte[]]$Bytes)
  $text = $Utf8.GetString($Bytes)
  if (($text.Length -gt 0) -and ($text[0] -eq [char]0xFEFF)) { $text = $text.Substring(1) }
  return $text
}
# Payload text -> the installed bytes: LF, the root instead of the placeholder, CRLF, UTF-8 without BOM.
function Get-LitRendered {
  param([byte[]]$Bytes, [bool]$Fill)
  $text = (ConvertFrom-LitBytes $Bytes).Replace("`r`n", "`n")
  if ($Fill) { $text = $text.Replace($Placeholder, $RootText) }
  return ,$Utf8.GetBytes($text.Replace("`n", "`r`n"))
}
# Installed text -> the proposed bytes: the root back to the placeholder (any letter case; D:\X, D:/X and the JSON form D:\\X), CRLF.
# The caller passes only UTF-8 text (Get-LitProposeSkip).
function Get-LitProposed {
  param([byte[]]$Bytes)
  $text = (ConvertFrom-LitBytes $Bytes).Replace("`r`n", "`n")
  $slash = [string][char]92
  foreach ($form in @($RootText.Replace($slash, $slash + $slash), $RootText, $RootText.Replace($slash, '/'))) {
    $text = [regex]::Replace($text, [regex]::Escape($form) + '(?![\w-])', $Placeholder.Replace('$', '$$'), 'IgnoreCase')
  }
  return ,$Utf8.GetBytes($text.Replace("`n", "`r`n"))
}
function Get-LitDigest {
  param($Files)
  $items = [object[]]@($Files)
  $keys = [string[]]@($items | ForEach-Object { [string]$_.path })
  [Array]::Sort($keys, $items, [StringComparer]::Ordinal)
  $text = -join @($items | ForEach-Object { "$($_.path) $($_.sha256)`n" })
  return (Get-LitRawSha $Utf8.GetBytes($text))
}

# --- paths and files ---
function Test-LitRel {
  param([string]$RelPath)
  if ([string]::IsNullOrEmpty($RelPath) -or $RelPath.StartsWith('/') -or $RelPath.Contains(':') -or $RelPath.Contains('\')) { return $false }
  $parts = $RelPath.Split('/')
  return (-not (($parts -contains '..') -or ($parts -contains '.') -or ($parts -contains '')))
}
function Test-LitLayerPath {
  param([string]$RelPath)
  foreach ($layer in $LayerRoots) { if ($RelPath.StartsWith("$layer/", [StringComparison]::OrdinalIgnoreCase)) { return $true } }
  return $false
}
function Get-LitDisk { param([string]$RelPath) return (Join-Path $Root $RelPath.Replace('/', '\')) }
function Get-LitBasePath { param([string]$PayloadPath) return (Join-Path $BaseRoot ($PayloadPath.Replace('/', '\') + '.base')) }
function Get-LitRelative { param([string]$Full) return $Full.Substring($RootText.Length + 1).Replace('\', '/') }
function Write-LitBytes {
  param([string]$Path, [byte[]]$Bytes)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Path))
  [IO.File]::WriteAllBytes($Path, $Bytes)
}
function Copy-LitFile {
  param([string]$From, [string]$To)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($To))
  [IO.File]::Copy($From, $To, $true)
}
function Get-LitFreeName {
  param([string]$Parent, [string]$Name)
  $dir = Join-Path $Parent $Name
  $next = 2
  while ([IO.Directory]::Exists($dir) -or [IO.File]::Exists($dir)) { $dir = Join-Path $Parent "${Name}_$next"; $next++ }
  return $dir
}
function New-LitFreeDir {
  param([string]$Parent, [string]$Name)
  $dir = Get-LitFreeName $Parent $Name
  [void][IO.Directory]::CreateDirectory($dir)
  return $dir
}
function Get-LitTmp {
  param()
  if (-not $script:TmpRoot) { $script:TmpRoot = New-LitFreeDir $BackupRoot ".tmp_$Stamp" }
  return $script:TmpRoot
}
function Remove-LitEmptyDirs {
  param([string]$Folder)
  if (-not [IO.Directory]::Exists($Folder)) { return }
  foreach ($sub in @([IO.Directory]::GetDirectories($Folder))) { Remove-LitEmptyDirs $sub }
  if (@([IO.Directory]::GetFileSystemEntries($Folder)).Count -eq 0) { [IO.Directory]::Delete($Folder) }
}
# The temporary folder of a run, then backup\litany and backup when this run left them empty.
function Remove-LitTemp {
  param()
  if ($script:TmpRoot -and [IO.Directory]::Exists($script:TmpRoot)) { [IO.Directory]::Delete($script:TmpRoot, $true) }
  if ([IO.Directory]::Exists($BackupRoot) -and (@([IO.Directory]::GetFileSystemEntries($BackupRoot)).Count -eq 0)) { [IO.Directory]::Delete($BackupRoot) }
  $backupTop = Split-Path -Parent $BackupRoot
  if ([IO.Directory]::Exists($backupTop) -and (@([IO.Directory]::GetFileSystemEntries($backupTop)).Count -eq 0)) { [IO.Directory]::Delete($backupTop) }
}

# --- processes: python, git (arguments quoted by the rules of CommandLineToArgvW; stdout as bytes) ---
function ConvertTo-LitArg {
  param([string]$Value)
  if ($Value -and ($Value -notmatch '[\s"]')) { return $Value }
  $quoted = '"'
  $slashes = 0
  foreach ($ch in $Value.ToCharArray()) {
    if ($ch -eq [char]'\') { $slashes++; continue }
    if ($ch -eq [char]'"') { $quoted += ('\' * ($slashes * 2 + 1)) + '"' } else { $quoted += ('\' * $slashes) + $ch }
    $slashes = 0
  }
  return $quoted + ('\' * ($slashes * 2)) + '"'
}
function Invoke-LitProcess {
  param([string]$FilePath, [string[]]$ArgList, [string]$WorkDir)
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $FilePath
  $info.Arguments = (@($ArgList | ForEach-Object { ConvertTo-LitArg $_ }) -join ' ')
  $info.UseShellExecute = $false
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.StandardErrorEncoding = $Utf8
  $info.CreateNoWindow = $true
  $info.WorkingDirectory = $WorkDir
  $info.EnvironmentVariables['PYTHONIOENCODING'] = 'utf-8'
  $proc = [Diagnostics.Process]::Start($info)
  $errTask = $proc.StandardError.ReadToEndAsync()
  $buffer = New-Object System.IO.MemoryStream
  $proc.StandardOutput.BaseStream.CopyTo($buffer)
  $proc.WaitForExit()
  return @{ Code = $proc.ExitCode; Out = $buffer.ToArray(); Err = $errTask.Result }
}
function Write-LitOutput {
  param($Result)
  $text = ($Utf8.GetString($Result.Out) + $Result.Err).Replace("`r`n", "`n").TrimEnd()
  if ($text) { foreach ($line in $text.Split("`n")) { Log "  | $line" } }
}

# --- refusals before any write ---
# The layer owner's tree: tools\litany\clone_build.py here without .claude\litany-install.json, or in the main tree of this worktree.
function Test-LitSourceTree {
  param()
  if ([IO.File]::Exists((Join-Path $Root 'tools\litany\clone_build.py')) -and (-not [IO.File]::Exists($InstallFile))) {
    throw "this is the layer owner's source tree (tools\litany\clone_build.py is here, .claude\litany-install.json is not) - step 24 does not run here, not even with -Force"
  }
  $repo = Get-LitGitInfo
  if ($repo.Worktree -and [IO.File]::Exists((Join-Path $repo.MainTree 'tools\litany\clone_build.py'))) {
    throw "this is a worktree of the layer owner's source tree ($($repo.MainTree) has tools\litany\clone_build.py) - step 24 does not run here, not even with -Force"
  }
}
function Read-LitManifest {
  param()
  if (-not [IO.File]::Exists($ManifestFile)) { throw "payload setup\litany does not match MANIFEST: there is no setup\litany\MANIFEST.json - $PayloadHint" }
  try { $data = ConvertFrom-Json (ConvertFrom-LitBytes ([IO.File]::ReadAllBytes($ManifestFile))) } catch { throw "payload setup\litany does not match MANIFEST: MANIFEST.json is not JSON - $PayloadHint" }
  $problems = New-Object 'System.Collections.Generic.List[string]'
  if ($data.format -ne 1) { $problems.Add("MANIFEST.json format '$($data.format)', 1 expected (a build that did not finish is format 0)") }
  if ($data.placeholder -ne $Placeholder) { $problems.Add("MANIFEST.json placeholder '$($data.placeholder)', '$Placeholder' expected") }
  $listed = @{}
  $targets = @{}
  foreach ($item in @($data.files | Where-Object { $_ })) {
    $rel = [string]$item.path
    if (-not (Test-LitRel $rel)) { $problems.Add("a path outside the folder: '$rel'"); continue }
    if ($listed.ContainsKey($rel)) { $problems.Add("$rel (listed twice)"); continue }
    $listed[$rel] = $true
    if ($null -ne $item.target) {
      $target = [string]$item.target
      $isReserved = @($Reserved | Where-Object { ($target -ieq $_) -or ($_.EndsWith('/') -and $target.StartsWith($_, [StringComparison]::OrdinalIgnoreCase)) }).Count -gt 0
      if ((-not (Test-LitRel $target)) -or (-not (Test-LitLayerPath $target)) -or $isReserved) { $problems.Add("$rel -> '$target' (not a place for a layer file)") }
      elseif ($targets.ContainsKey($target)) { $problems.Add("$rel -> '$target' (a target listed twice)") }
      $targets[$target] = $true
      if ($item.kind -notin @('rules', 'state')) { $problems.Add("$rel (kind '$($item.kind)' for an installed file)") }
    }
    if ([string]$item.sha256 -notmatch '^[0-9a-f]{64}$') { $problems.Add("$rel (no sha256)"); continue }
    $file = Join-Path $Payload $rel.Replace('/', '\')
    if (-not [IO.File]::Exists($file)) { $problems.Add("$rel (missing)") }
    elseif ((Get-LitFileSha $file) -ne $item.sha256) { $problems.Add("$rel (differs from its sha256)") }
  }
  if ($listed.Count -eq 0) { $problems.Add('MANIFEST.json lists no files') }
  foreach ($present in @(Get-ChildItem -LiteralPath $Payload -Recurse -File -Force)) {
    $rel = $present.FullName.Substring($Payload.Length + 1).Replace('\', '/')
    if (($rel -eq 'MANIFEST.json') -or $rel.StartsWith('proposals/', [StringComparison]::OrdinalIgnoreCase)) { continue }
    if (-not $listed.ContainsKey($rel)) { $problems.Add("$rel (not in MANIFEST.json)") }
  }
  if ($problems.Count -gt 0) {
    foreach ($line in $problems) { Log "  payload: $line" }
    throw "payload setup\litany does not match MANIFEST ($($problems.Count) problem(s), the first: $($problems[0])) - $PayloadHint"
  }
  Log "Payload: $($listed.Count) files match setup\litany\MANIFEST.json (built $($data.built), layer $($data.source_commit))"
  return $data
}
function Find-LitPython {
  param()
  $found = Get-Command $PythonExe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
  if (-not $found) { throw "Python 3.10+ not found (command '$PythonExe'): install it from python.org with 'Add python.exe to PATH', open a new window (setup\litany\README.md, installation, point 3)" }
  $exe = $found.Source
  if ($exe -match '\\WindowsApps\\') { throw "'$exe' is the Microsoft Store alias, not Python: turn off the app execution aliases python.exe and python3.exe, install Python 3.10+ from python.org (setup\litany\README.md, installation, point 3)" }
  try { $run = Invoke-LitProcess $exe @('-c', 'import sys; print("%d.%d" % sys.version_info[:2])') $Root } catch { throw "Python '$exe' does not start: $($_.Exception.Message)" }
  $version = $Utf8.GetString($run.Out).Trim()
  if (($run.Code -ne 0) -or ($version -notmatch '^(\d+)\.(\d+)$')) { throw "Python '$exe' does not start (exit code $($run.Code)): $($run.Err.Trim())" }
  if (([int]$Matches[1] -lt 3) -or (([int]$Matches[1] -eq 3) -and ([int]$Matches[2] -lt 10))) { throw "Python $version at '$exe' is too old: the hooks need Python 3.10+ (setup\litany\README.md, installation, point 3)" }
  Log "Python $version - $exe"
  return $exe
}
function Find-LitGit {
  param()
  $found = Get-Command $GitExe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
  if (-not $found) { Log "git: not found (command '$GitExe') - edited files cannot be merged, .git\info\exclude is not changed"; return $null }
  Log "git: $($found.Source)"
  return $found.Source
}

# --- .git\info\exclude ---
# A path printed by "git -C <root> rev-parse ..."; $null when git could not answer.
function Get-LitGitPath {
  param([string[]]$Query)
  $answer = Invoke-LitProcess $GitPath (@('-C', $RootText, 'rev-parse') + $Query) $RootText
  if ($answer.Code -ne 0) { return $null }
  $found = $Utf8.GetString($answer.Out).Trim().Replace('/', '\')
  if (-not $found) { return $null }
  if (-not [IO.Path]::IsPathRooted($found)) { $found = Join-Path $RootText $found }
  return [IO.Path]::GetFullPath($found).TrimEnd('\')
}
# Repo: the root is the top of a git work tree; Worktree: a linked worktree (--git-dir differs from --git-common-dir),
# MainTree: the folder above the common .git; Exclude: info/exclude of this tree (none for a linked worktree - it is shared).
function Get-LitGitInfo {
  param()
  if ($script:GitInfo) { return $script:GitInfo }
  $info = @{ Repo = $false; Worktree = $false; MainTree = $null; Exclude = $null }
  if ($GitPath -and ((Get-LitGitPath @('--show-toplevel')) -ieq $RootText)) {
    $info.Repo = $true
    $gitDir = Get-LitGitPath @('--git-dir')
    $commonDir = Get-LitGitPath @('--git-common-dir')
    if ($gitDir -and $commonDir -and ($gitDir -ine $commonDir)) { $info.Worktree = $true; $info.MainTree = Split-Path -Parent $commonDir }
    elseif ($gitDir) { $info.Exclude = Get-LitGitPath @('--git-path', 'info/exclude') }
  }
  $script:GitInfo = $info
  return $info
}
# Removes the block of this step; with $Add writes it again at the end. Returns $true when the file had the block.
function Set-LitExclude {
  param([string]$Path, [bool]$Add)
  $text = ''
  if ([IO.File]::Exists($Path)) { $text = ConvertFrom-LitBytes ([IO.File]::ReadAllBytes($Path)) }
  $newline = if ($text.Contains("`r`n")) { "`r`n" } else { "`n" }
  $pattern = '(?ms)^' + [regex]::Escape($ExcludeBegin) + '\r?$.*?^' + [regex]::Escape($ExcludeEnd) + '\r?(\n|\z)'
  $had = [regex]::IsMatch($text, $pattern)
  $text = [regex]::Replace($text, $pattern, '')
  if ($Add) {
    if ($text -and (-not $text.EndsWith("`n"))) { $text += $newline }
    $text += (@($ExcludeBegin) + $ExcludeLines + @($ExcludeEnd) -join $newline) + $newline
  }
  if ($Add -or $had) { Write-LitBytes $Path $Utf8.GetBytes($text) }
  return $had
}

# --- .claude\litany-install.json ---
function Read-LitState {
  param()
  if (-not [IO.File]::Exists($InstallFile)) { return $null }
  try { return (ConvertFrom-Json (ConvertFrom-LitBytes ([IO.File]::ReadAllBytes($InstallFile)))) } catch { throw ".claude\litany-install.json is unreadable ($($_.Exception.Message)) - the step does not know what it installed" }
}
function Save-LitState { param($StateData) Write-LitBytes $InstallFile $Utf8.GetBytes((ConvertTo-Json -InputObject $StateData -Depth 6)) }

# --- install / update ---
function Merge-LitFile {
  param([byte[]]$Mine, [byte[]]$Base, [byte[]]$Theirs, [int]$Number)
  $dir = Join-Path (Get-LitTmp) "merge$Number"
  $names = @('mine', 'base', 'new') | ForEach-Object { Join-Path $dir $_ }
  Write-LitBytes $names[0] (ConvertTo-LitLf $Mine)
  Write-LitBytes $names[1] (ConvertTo-LitLf $Base)
  Write-LitBytes $names[2] (ConvertTo-LitLf $Theirs)
  $run = Invoke-LitProcess $GitPath (@('merge-file', '-p', '-L', 'mine', '-L', 'base', '-L', 'new') + $names) $dir
  if (($run.Code -lt 0) -or ($run.Code -gt 127)) { throw "git merge-file could not merge (exit code $($run.Code)): $($run.Err.Trim())" }
  return @{ Conflicts = $run.Code; Bytes = (ConvertTo-LitCrlf $run.Out) }
}
function New-LitRow {
  param([string]$TargetRel, [string]$PayloadPath, [string]$Kind, $PayloadSha, $NewBytes, $PrevEntry)
  $newSha = if ($null -ne $NewBytes) { Get-LitSha $NewBytes } else { $null }
  return [pscustomobject]@{ Target = $TargetRel; Path = $PayloadPath; Kind = $Kind; PayloadSha = $PayloadSha; NewBytes = $NewBytes; NewSha = $newSha
    Prev = $PrevEntry; Action = ''; Note = ''; Foreign = $false; Merged = $null; Proposed = $null }
}
function New-LitEntry {
  param($PlanRow, $InstalledSha)
  $baseRel = if ($PlanRow.Path) { Get-LitRelative (Get-LitBasePath $PlanRow.Path) } else { $null }
  return [ordered]@{ target = $PlanRow.Target; path = $PlanRow.Path; kind = $PlanRow.Kind; payload_sha256 = $PlanRow.PayloadSha; installed_sha256 = $InstalledSha
    proposed_sha256 = $PlanRow.Proposed; base = $baseRel }
}
function Get-LitShown { param([string]$Full) if ($Full.StartsWith($RootText + '\', [StringComparison]::OrdinalIgnoreCase)) { return (Get-LitRelative $Full) } return $Full }
# Every existing file of the list opens for writing with no sharing (not read-only, not held by an editor); the ones that do not.
function Test-LitWritable {
  param([string[]]$Paths)
  $locked = @()
  foreach ($one in @($Paths | Where-Object { $_ -and [IO.File]::Exists($_) } | Sort-Object -Unique)) {
    try { $handle = [IO.File]::Open($one, 'Open', 'ReadWrite', 'None'); $handle.Dispose() } catch { $locked += "$(Get-LitShown $one) ($($_.Exception.GetBaseException().Message.Trim()))" }
  }
  return ,$locked
}
function Invoke-LitInstall {
  param()
  $script:GitPath = Find-LitGit
  Test-LitSourceTree
  $manifest = Read-LitManifest
  $script:PyPath = Find-LitPython
  $repo = Get-LitGitInfo
  $state = Read-LitState
  $prevByTarget = @{}
  if ($state) { foreach ($entry in @($state.files | Where-Object { $_ })) { $prevByTarget[[string]$entry.target] = $entry } }
  Log $(if ($state) { "Installed before: $($state.installed) (build $($state.payload_built)), $($prevByTarget.Count) files" } else { 'Installed before: nothing (first install)' })

  $rows = New-Object 'System.Collections.Generic.List[object]'
  $newTargets = @{}
  $mergeNo = 0
  foreach ($item in @($manifest.files | Where-Object { $null -ne $_.target } | Sort-Object { [string]$_.target })) {
    $target = [string]$item.target
    $newTargets[$target] = $true
    $rendered = Get-LitRendered ([IO.File]::ReadAllBytes((Join-Path $Payload ([string]$item.path).Replace('/', '\')))) ([bool]$item.placeholder)
    $row = New-LitRow $target ([string]$item.path) ([string]$item.kind) ([string]$item.sha256) $rendered $prevByTarget[$target]
    $prev = $row.Prev
    $current = Get-LitFileSha (Get-LitDisk $target)
    if (($null -eq $current) -and (-not $prev)) { $row.Action = 'install' }
    elseif ($null -eq $current) {
      # Deleted by the author after the install: an edit as any other (three-way: the base is the last installed version).
      if ($row.NewSha -eq $prev.installed_sha256) { $row.Action = 'keep'; $row.Note = 'deleted here, the new build did not change it - not put back'; $row.Proposed = $prev.proposed_sha256 }
      else { $row.Action = 'conflict'; $row.Note = 'deleted here, changed in the new build' }
    }
    elseif ($prev -and ($current -eq $prev.installed_sha256)) { $row.Action = 'replace' }
    elseif ($prev) {
      $baseFile = if ($prev.path) { Get-LitBasePath ([string]$prev.path) } else { $null }
      $baseOk = $baseFile -and ((Get-LitFileSha $baseFile) -eq $prev.installed_sha256)
      if (-not $baseOk) { $row.Action = 'blocked'; $row.Note = 'edited since the install, no copy of the last install in .claude\litany-base - nothing to merge with' }
      elseif ($row.NewSha -eq $prev.installed_sha256) { $row.Action = 'keep'; $row.Note = 'edited, the new build did not change it'; $row.Proposed = $prev.proposed_sha256 }
      elseif (-not $GitPath) { $row.Action = 'blocked'; $row.Note = 'edited since the install, git not found - nothing to merge with' }
      else {
        $mergeNo++
        $merge = Merge-LitFile ([IO.File]::ReadAllBytes((Get-LitDisk $target))) ([IO.File]::ReadAllBytes($baseFile)) $rendered $mergeNo
        $row.Merged = $merge.Bytes
        if ($merge.Conflicts -eq 0) { $row.Action = 'merged'; $row.Note = 'your edits kept' } else { $row.Action = 'conflict'; $row.Note = "$($merge.Conflicts) conflict(s)" }
      }
    } else { $row.Action = 'blocked'; $row.Foreign = $true; $row.Note = 'a file not put by this step' }
    $rows.Add($row)
  }
  # The module map: written by tools\litany\module_map.py after the files.
  $mapRow = New-LitRow $MapTarget $null 'generated' $null $null $prevByTarget[$MapTarget]
  $newTargets[$MapTarget] = $true
  if ([IO.File]::Exists((Get-LitDisk $MapTarget)) -and (-not ($mapRow.Prev -and ($mapRow.Prev.kind -eq 'generated')))) { $mapRow.Action = 'blocked'; $mapRow.Foreign = $true; $mapRow.Note = 'a file not put by this step' }
  else { $mapRow.Action = 'generate' }
  $rows.Add($mapRow)
  # Installed before, not in this build.
  foreach ($target in @($prevByTarget.Keys | Sort-Object)) {
    if ($newTargets.ContainsKey($target)) { continue }
    $prev = $prevByTarget[$target]
    $row = New-LitRow $target ([string]$prev.path) ([string]$prev.kind) $null $null $prev
    $current = Get-LitFileSha (Get-LitDisk $target)
    if ($null -eq $current) { $row.Action = 'untrack'; $row.Note = 'not in this build, already gone' }
    elseif ($current -eq $prev.installed_sha256) { $row.Action = 'delete'; $row.Note = 'not in this build' }
    else { $row.Action = 'leave'; $row.Note = 'not in this build, edited - left in place, no longer tracked' }
    $rows.Add($row)
  }

  $stuck = @($rows | Where-Object { $_.Action -in @('blocked', 'conflict') })
  if ($Force) { foreach ($row in $stuck) { $row.Note = "-Force over: $($row.Action), $($row.Note)"; $row.Action = 'force' } }
  Log "`nPlan (target -> action):"
  foreach ($row in $rows) { Log ("  {0} -> {1}{2}" -f $row.Target, $row.Action, $(if ($row.Note) { " ($($row.Note))" } else { '' })) }
  if ((-not $Force) -and $stuck.Count -gt 0) {
    $conflicts = @($stuck | Where-Object { $_.Action -eq 'conflict' })
    $hint = ''
    if ($conflicts.Count -gt 0) {
      $marked = @($conflicts | Where-Object { $null -ne $_.Merged })
      $mergeDir = if ($marked.Count -gt 0) { New-LitFreeDir $BackupRoot "merge_$Stamp" } else { $null }
      foreach ($row in $conflicts) {
        if ($null -eq $row.Merged) { Log "Conflict: $($row.Target) - deleted here, changed in the new build (restore the file and run again, or -Force)"; continue }
        $markedFile = Join-Path $mergeDir $row.Target.Replace('/', '\')
        Write-LitBytes $markedFile $row.Merged
        Log "Conflict: $($row.Target) - the file with the marks <<<<<<< / >>>>>>> is $markedFile"
      }
      if ($mergeDir) { $hint = " Conflicts: the marked files are in $(Get-LitRelative $mergeDir)\ - move what you need into your file and run again." }
    }
    throw "nothing installed - $($stuck.Count) file(s) need a decision: $(($stuck | ForEach-Object { "$($_.Target) ($($_.Action)$(if ($_.Note -like 'deleted here*') { ', deleted here' }))" }) -join ', ').$hint -Force puts the new version over them and keeps the old one in backup\litany\<time>\."
  }

  # Before the first write: every file this run writes or deletes must open for writing.
  $writeRows = @($rows | Where-Object { $_.Action -in @('install', 'replace', 'force', 'merged', 'delete') })
  $toWrite = @($writeRows | ForEach-Object { Get-LitDisk $_.Target }) + @($writeRows | Where-Object { $_.Path } | ForEach-Object { Get-LitBasePath $_.Path }) + @((Get-LitDisk $MapTarget), $InstallFile)
  if ($repo.Exclude) { $toWrite += $repo.Exclude }
  $locked = Test-LitWritable $toWrite
  if ($locked.Count -gt 0) { throw "nothing installed - $($locked.Count) file(s) cannot be written (close the program that holds them, clear read-only): $($locked -join '; ')" }

  # Saved copies: files from before the install (backups[], the undo returns them) and edited files put over by -Force.
  $backups = New-Object 'System.Collections.Generic.List[object]'
  $dropped = @{}
  foreach ($row in @($rows | Where-Object { $_.Action -in @('leave', 'untrack') })) { $dropped[$row.Target] = $true }
  if ($state) {
    foreach ($kept in @($state.backups | Where-Object { $_ })) {
      if ($dropped.ContainsKey([string]$kept.target)) { Log "Backup record dropped (the file is yours now, the undo leaves it): $($kept.target) - the copy stays in $($kept.backup)"; continue }
      $backups.Add([ordered]@{ target = [string]$kept.target; backup = [string]$kept.backup })
    }
  }
  $forceDir = $null
  foreach ($row in @($rows | Where-Object { ($_.Action -eq 'force') -and [IO.File]::Exists((Get-LitDisk $_.Target)) })) {
    if (-not $forceDir) { $forceDir = New-LitFreeDir $BackupRoot $Stamp }
    $saved = Join-Path $forceDir $row.Target.Replace('/', '\')
    Copy-LitFile (Get-LitDisk $row.Target) $saved
    Log "Saved before -Force: $($row.Target) -> $(Get-LitRelative $saved)"
    if (-not $row.Foreign) { continue }
    if (@($backups | Where-Object { $_.target -ieq $row.Target }).Count -gt 0) { Log "  an earlier copy of $($row.Target) is recorded for the undo - kept, this one is not recorded"; continue }
    $backups.Add([ordered]@{ target = $row.Target; backup = (Get-LitRelative $saved) })
  }
  # The install file before the first write: planned hashes, the copies - an undo works even after a break in the middle.
  $planned = New-Object 'System.Collections.Generic.List[object]'
  foreach ($row in $rows) {
    if ($row.Action -in @('install', 'replace', 'force', 'merged')) { if ($null -ne $row.NewBytes) { $planned.Add((New-LitEntry $row $row.NewSha)) } }
    elseif ($row.Action -in @('keep', 'delete')) { $planned.Add((New-LitEntry $row $row.Prev.installed_sha256)) }
  }
  $planned.Add([ordered]@{ target = $MapTarget; path = $null; kind = 'generated'; payload_sha256 = $null; installed_sha256 = $(if ($mapRow.Prev) { $mapRow.Prev.installed_sha256 } else { $null }); proposed_sha256 = $null; base = $null })
  $wasExcluded = [bool]($state -and $state.exclude_added)
  Save-LitState ([ordered]@{ format = 1; installed = $NowIso; root = $RootText; payload_built = $(if ($state) { [string]$state.payload_built } else { '' })
    payload_commit = $(if ($state) { [string]$state.payload_commit } else { '' }); payload_digest = $(if ($state) { [string]$state.payload_digest } else { '' })
    exclude_added = $wasExcluded; files = $planned.ToArray(); backups = $backups.ToArray() })
  Log 'Written before the files: .claude\litany-install.json with the planned hashes (an undo works from here on)'

  foreach ($row in $rows) {
    $disk = Get-LitDisk $row.Target
    switch ($row.Action) {
      { $_ -in @('install', 'replace') } { Write-LitBytes $disk $row.NewBytes }
      'force' { if ($null -ne $row.NewBytes) { Write-LitBytes $disk $row.NewBytes } }
      'merged' { Write-LitBytes $disk $row.Merged }
      'delete' { [IO.File]::Delete($disk) }
      'leave' { Log "Left in place (edited, no longer in the build, not tracked any more): $($row.Target)" }
    }
  }
  # Copies of the installed version (the base of the next merge); copies of files no longer tracked are removed.
  $entries = New-Object 'System.Collections.Generic.List[object]'
  $baseKeep = @{}
  foreach ($row in @($rows | Where-Object { ($_.Action -in @('install', 'replace', 'keep', 'merged', 'force')) -and ($null -ne $_.NewBytes) })) {
    $baseFile = Get-LitBasePath $row.Path
    Write-LitBytes $baseFile $row.NewBytes
    $baseKeep[$baseFile] = $true
    $entries.Add((New-LitEntry $row $(if ($row.Action -eq 'keep') { $row.Prev.installed_sha256 } else { $row.NewSha })))
  }
  if ([IO.Directory]::Exists($BaseRoot)) {
    foreach ($stale in @(Get-ChildItem -LiteralPath $BaseRoot -Recurse -File -Force | Where-Object { -not $baseKeep.ContainsKey($_.FullName) })) { [IO.File]::Delete($stale.FullName) }
    Remove-LitEmptyDirs $BaseRoot
  }
  Log "`nModule map: python tools\litany\module_map.py"
  $mapRun = Invoke-LitProcess $PyPath @((Join-Path $RootText 'tools\litany\module_map.py')) $RootText
  Write-LitOutput $mapRun
  $mapSha = Get-LitFileSha (Get-LitDisk $MapTarget)
  if ($null -ne $mapSha) { $entries.Add([ordered]@{ target = $MapTarget; path = $null; kind = 'generated'; payload_sha256 = $null; installed_sha256 = $mapSha; proposed_sha256 = $null; base = $null }) }
  $excludeAdded = $false
  if ($repo.Worktree) {
    Log 'Exclude: linked worktree: .git/info/exclude is shared by all worktrees - not written; keep .claude/, docs/litany/, tools/litany/ out of commits by hand'
  } elseif ($repo.Exclude) {
    [void](Set-LitExclude $repo.Exclude $true)
    $excludeAdded = $true
    Log "Exclude: the block for /.claude/, /docs/litany/, /tools/litany/ is in $($repo.Exclude)"
  } else { Log 'Exclude: skipped - no git, or the project root is not the top of a git repository (.git\info\exclude not changed)' }
  Save-LitState ([ordered]@{ format = 1; installed = $NowIso; root = $RootText; payload_built = [string]$manifest.built; payload_commit = [string]$manifest.source_commit
    payload_digest = (Get-LitDigest $manifest.files); exclude_added = $excludeAdded; files = $entries.ToArray(); backups = $backups.ToArray() })
  Log "Written: .claude\litany-install.json ($($entries.Count) files)"

  $failed = New-Object 'System.Collections.Generic.List[string]'
  if ($mapRun.Code -ne 0) { $failed.Add('tools\litany\module_map.py') }
  foreach ($check in @(@('.claude\hooks\test_guard.py'), @('tools\litany\team_check.py'), @('tools\litany\module_map.py', '--check'))) {
    Log "`nCheck: python $($check -join ' ')"
    $run = Invoke-LitProcess $PyPath (@((Join-Path $RootText $check[0])) + @($check | Select-Object -Skip 1)) $RootText
    Write-LitOutput $run
    if ($run.Code -ne 0) { $failed.Add($check -join ' ') }
  }
  if ($failed.Count -gt 0) { throw "installed, but $($failed -join ', ') failed - run setup\24_litany_undo.bat" }
}

# --- -Propose ---
function Test-LitSkip {
  param([string]$RelPath)
  foreach ($rule in $ProposeSkip) {
    if ($rule.EndsWith('/**')) { if ($RelPath.StartsWith($rule.Substring(0, $rule.Length - 2), [StringComparison]::OrdinalIgnoreCase)) { return $true } }
    elseif ($rule.EndsWith('/')) { if (('/' + $RelPath).IndexOf('/' + $rule, [StringComparison]::OrdinalIgnoreCase) -ge 0) { return $true } }
    elseif ($rule.StartsWith('*')) { if ($RelPath.EndsWith($rule.Substring(1), [StringComparison]::OrdinalIgnoreCase)) { return $true } }
    elseif ($RelPath -ieq $rule) { return $true }
  }
  return $false
}
# Why a file on disk is never proposed (named in the log), or $null: a secret name, a local folder of the client, too big, not UTF-8 text.
function Get-LitProposeSkip {
  param([string]$RelPath)
  $leaf = [IO.Path]::GetFileName($RelPath)
  foreach ($pattern in $ProposeSecret) { if ($leaf -like $pattern) { return "a secret name ($pattern)" } }
  foreach ($prefix in $ProposeLocal) { if ($RelPath.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) { return "a local folder of Claude Code ($prefix)" } }
  $disk = Get-LitDisk $RelPath
  if ((New-Object IO.FileInfo $disk).Length -gt $ProposeMaxBytes) { return "larger than $($ProposeMaxBytes / 1024) KB" }
  $content = [IO.File]::ReadAllBytes($disk)
  if ([Array]::IndexOf($content, [byte]0) -ge 0) { return 'not UTF-8 text (binary)' }
  try { [void]$Utf8Strict.GetString($content) } catch { return 'not UTF-8 text' }
  return $null
}
function ConvertTo-LitPayloadPath {
  param([string]$TargetRel)
  if ($TargetRel.StartsWith('.claude/')) { return 'claude/' + $TargetRel.Substring(8) }
  if ($TargetRel.StartsWith('docs/litany/')) { return 'docs/' + $TargetRel.Substring(12) }
  return 'tools/' + $TargetRel.Substring(13)
}
# The base text of a proposal with the placeholder: the copy of the install, or the payload file when it is that build.
function Get-LitBaseText {
  param($Record)
  $baseFile = Get-LitBasePath ([string]$Record.path)
  if ((Get-LitFileSha $baseFile) -eq $Record.installed_sha256) { return ,(ConvertTo-LitLf (Get-LitProposed ([IO.File]::ReadAllBytes($baseFile)))) }
  $payloadFile = Join-Path $Payload ([string]$Record.path).Replace('/', '\')
  if ((Get-LitFileSha $payloadFile) -eq $Record.payload_sha256) { return ,(ConvertTo-LitLf ([IO.File]::ReadAllBytes($payloadFile))) }
  return $null
}
function Invoke-LitPropose {
  param()
  $script:GitPath = Find-LitGit
  Test-LitSourceTree
  $state = Read-LitState
  if (-not $state) { throw 'nothing installed (.claude\litany-install.json is missing) - run setup\24_litany.bat first' }
  $byTarget = @{}
  foreach ($entry in @($state.files | Where-Object { $_ })) { $byTarget[[string]$entry.target] = $entry }
  $found = New-Object 'System.Collections.Generic.List[object]'
  foreach ($entry in @($state.files | Where-Object { $_ -and ($_.kind -in @('rules', 'state')) })) {
    $current = Get-LitFileSha (Get-LitDisk ([string]$entry.target))
    if ($null -eq $current) { $found.Add([pscustomobject]@{ Path = [string]$entry.path; Target = [string]$entry.target; Kind = [string]$entry.kind; Status = 'deleted'; Entry = $entry }) }
    elseif ($current -ne $entry.installed_sha256) {
      $why = Get-LitProposeSkip ([string]$entry.target)
      if ($why) { Log "not proposed: $($entry.target) ($why)"; continue }
      $found.Add([pscustomobject]@{ Path = [string]$entry.path; Target = [string]$entry.target; Kind = [string]$entry.kind; Status = 'modified'; Entry = $entry })
    }
  }
  foreach ($layer in $LayerRoots) {
    $layerDir = Get-LitDisk $layer
    if (-not [IO.Directory]::Exists($layerDir)) { continue }
    foreach ($file in @(Get-ChildItem -LiteralPath $layerDir -Recurse -File -Force)) {
      $rel = Get-LitRelative $file.FullName
      if ((Test-LitSkip $rel) -or $byTarget.ContainsKey($rel)) { continue }
      $why = Get-LitProposeSkip $rel
      if ($why) { Log "not proposed: $rel ($why)"; continue }
      $found.Add([pscustomobject]@{ Path = (ConvertTo-LitPayloadPath $rel); Target = $rel; Kind = 'rules'; Status = 'new'; Entry = $null })
    }
  }
  if ($found.Count -eq 0) { Log 'Nothing to propose: the installed rule files are as installed, no new files - setup\litany\proposals not touched.'; return }
  $items = $found.ToArray()
  $keys = [string[]]@($items | ForEach-Object { $_.Path })
  [Array]::Sort($keys, $items, [StringComparer]::Ordinal)

  $propDir = Join-Path $Payload 'proposals'
  if ([IO.Directory]::Exists($propDir)) {
    $oldCopy = Get-LitFreeName $BackupRoot "proposals_$Stamp"
    [void][IO.Directory]::CreateDirectory($BackupRoot)
    [IO.Directory]::Move($propDir, $oldCopy)
    Log "The old setup\litany\proposals moved to $(Get-LitRelative $oldCopy) (a proposal is always whole)."
  }
  $diffDir = Join-Path (Get-LitTmp) 'diff'
  $records = New-Object 'System.Collections.Generic.List[object]'
  foreach ($item in $items) {
    $sha = $null
    if ($item.Status -ne 'deleted') {
      $proposed = Get-LitProposed ([IO.File]::ReadAllBytes((Get-LitDisk $item.Target)))
      Write-LitBytes (Join-Path $propDir ('files\' + $item.Path.Replace('/', '\'))) $proposed
      Write-LitBytes (Join-Path $diffDir ('b\' + $item.Path.Replace('/', '\'))) (ConvertTo-LitLf $proposed)
      $sha = Get-LitSha $proposed
    }
    $baseSha = $null
    if ($item.Status -ne 'new') {
      $baseSha = [string]$item.Entry.payload_sha256
      $baseText = Get-LitBaseText $item.Entry
      if ($null -ne $baseText) { Write-LitBytes (Join-Path $diffDir ('a\' + $item.Path.Replace('/', '\'))) $baseText }
      else { Log "  no base text for $($item.Path) (copy of the install and payload file both changed) - changes.diff shows it as new" }
    }
    $records.Add([ordered]@{ path = $item.Path; target = $item.Target; kind = $item.Kind; status = $item.Status; base_sha256 = $baseSha; sha256 = $sha })
    Log "  $($item.Status): $($item.Target) -> proposals/files/$($item.Path)"
  }
  Write-LitBytes (Join-Path $propDir 'PROPOSAL.json') $Utf8.GetBytes((ConvertTo-Json -Depth 5 -InputObject ([ordered]@{ format = 1; created = $NowIso
    payload_built = $state.payload_built; payload_commit = $state.payload_commit; payload_digest = $state.payload_digest; placeholder = $Placeholder; files = $records.ToArray() })))
  if ($GitPath) {
    foreach ($side in 'a', 'b') { [void][IO.Directory]::CreateDirectory((Join-Path $diffDir $side)) }
    $diff = Invoke-LitProcess $GitPath @('-c', 'core.quotepath=false', '-c', 'core.autocrlf=false', 'diff', '--no-index', '--no-color', '--no-prefix', '--', 'a', 'b') $diffDir
    if ($diff.Code -in @(0, 1)) { Write-LitBytes (Join-Path $propDir 'changes.diff') $diff.Out; Log 'Written: setup\litany\proposals\changes.diff' }
    else { Log "changes.diff not written: git diff exit code $($diff.Code) $($diff.Err.Trim())" }
  } else { Log 'changes.diff not written: no git' }
  foreach ($entry in @($state.files | Where-Object { $_ })) {
    $mark = $null
    $hit = @($items | Where-Object { ($_.Status -in @('modified', 'deleted')) -and ($_.Target -eq [string]$entry.target) })
    # A proposed deletion is marked "deleted" (the hook of session start: no hash can stand for a missing file).
    if ($hit.Count -gt 0) { $mark = if ($hit[0].Status -eq 'deleted') { 'deleted' } else { Get-LitFileSha (Get-LitDisk ([string]$entry.target)) } }
    $entry | Add-Member -NotePropertyName proposed_sha256 -NotePropertyValue $mark -Force
  }
  Save-LitState $state
  Log "Proposal: $($items.Count) file(s) in setup\litany\proposals - commit this folder in a branch and open a PR."
}

# --- -Undo ---
function Invoke-LitUndo {
  param()
  $state = Read-LitState
  if (-not $state) { throw 'nothing to undo: .claude\litany-install.json is missing (step 24 was not run, or was undone already)' }
  $script:GitPath = Find-LitGit
  $undoDir = $null
  foreach ($entry in @($state.files | Where-Object { $_ })) {
    $disk = Get-LitDisk ([string]$entry.target)
    if (-not [IO.File]::Exists($disk)) { continue }
    if (($entry.kind -eq 'generated') -or ((Get-LitFileSha $disk) -eq $entry.installed_sha256)) { [IO.File]::Delete($disk); Log "Removed: $($entry.target)"; continue }
    if (-not $undoDir) { $undoDir = New-LitFreeDir $BackupRoot "undo_$Stamp" }
    $moved = Join-Path $undoDir ([string]$entry.target).Replace('/', '\')
    Copy-LitFile $disk $moved
    [IO.File]::Delete($disk)
    Log "Edited after the install, moved: $($entry.target) -> $(Get-LitRelative $moved)"
  }
  foreach ($kept in @($state.backups | Where-Object { $_ })) {
    $saved = Get-LitDisk ([string]$kept.backup)
    $place = Get-LitDisk ([string]$kept.target)
    if (-not [IO.File]::Exists($saved)) { Log "WARNING: $($kept.backup) is gone - $($kept.target) not returned"; continue }
    # A file of the author on that place (not one this step put there unedited) is never written over: it is moved first.
    if ([IO.File]::Exists($place)) {
      if (-not $undoDir) { $undoDir = New-LitFreeDir $BackupRoot "undo_$Stamp" }
      $moved = Join-Path $undoDir ([string]$kept.target).Replace('/', '\')
      Copy-LitFile $place $moved
      [IO.File]::Delete($place)
      Log "Not put by this step, moved before the return: $($kept.target) -> $(Get-LitRelative $moved)"
    }
    Copy-LitFile $saved $place
    Log "Returned (it was there before the install): $($kept.target) <- $($kept.backup)"
  }
  if ([IO.Directory]::Exists($BaseRoot)) { [IO.Directory]::Delete($BaseRoot, $true) }
  [IO.File]::Delete($InstallFile)
  if ($state.exclude_added -eq $true) {
    $repo = Get-LitGitInfo
    $excludeFile = $repo.Exclude
    if ((-not $excludeFile) -and (-not $repo.Worktree) -and [IO.File]::Exists((Join-Path $RootText '.git\info\exclude'))) { $excludeFile = Join-Path $RootText '.git\info\exclude' }
    if ($excludeFile -and (Set-LitExclude $excludeFile $false)) { Log "Exclude: the block removed from $excludeFile" } else { Log 'Exclude: no block of this step found' }
  } else { Log 'Exclude: this install did not write the block (exclude_added false) - .git\info\exclude not touched' }
  foreach ($layer in $LayerRoots) { Remove-LitEmptyDirs (Get-LitDisk $layer) }
}

New-Item -ItemType Directory -Force -Path (Split-Path $LogFile) | Out-Null
Set-Content -LiteralPath $LogFile -Value "24_litany $(Get-Date) root $Root" -Encoding UTF8
try {
  if ($Undo -and $Propose) { throw '-Undo and -Propose do not go together' }
  if ($Undo) {
    Invoke-LitUndo
    Remove-LitTemp
    Log "`nSETUP 24 UNDO FINISHED - the layer is removed; edited files (if any) are in backup\litany\undo_<time>\."
  } elseif ($Propose) {
    Invoke-LitPropose
    Remove-LitTemp
    Log "`nSETUP 24 FINISHED - see setup\litany\proposals (or the line above when there was nothing to propose)."
  } else {
    Invoke-LitInstall
    Remove-LitTemp
    Log "`nSETUP 24 FINISHED - open the project root in VS Code and start a new Claude Code session: the first lines are [litany] ... (setup\litany\README.md)."
  }
} catch {
  $reason = $_.Exception.Message
  try { Remove-LitTemp } catch { Log "The temporary folder was not removed: $($_.Exception.Message)" }
  if ($Undo) { Log "`nSETUP 24 UNDO FAILED: $reason" } else { Log "`nSETUP 24 FAILED: $reason" }
  exit 1
}
