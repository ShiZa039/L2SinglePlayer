# Step 28 (12.12, owner's quiz, ADR-0064): where Git is on this PC - shared by setup\28_git.ps1, setup\01_setup.ps1, setup\23_update.ps1
# and the wizard (dot-sourced; functions only, no top-level code; nothing here writes a file, the registry or an environment variable
# of the machine or of the user - Use-L2GitInPath changes only PATH of this process).
#  The candidates, in this order (Get-L2GitCandidates):
#   1. git in PATH of this process (Get-Command -All, PATH order);
#   2. <target_dir>\cmd\git.exe of the record of step 28 (setup\logs\28_git_state.json);
#   3. git.exe in the entries of PATH of the machine, then of the user (read from the registry, never written);
#   4. InstallPath of Software\GitForWindows (HKCU, HKLM) - <InstallPath>\cmd\git.exe;
#   5. InstallLocation of the Uninstall entries (both views of the registry) that has cmd\git.exe;
#   6. the known folders: %LOCALAPPDATA%\Programs\Git, %ProgramFiles%\Git - <folder>\cmd\git.exe.
#  A candidate counts only when "git --version" answers "git version <x>" (Test-L2GitExe: no window, stdin closed, 10 s for the run and
#  the reading of its output together); the answer is kept per "path | size | time of the file" (the memo of this run, $script:L2GitMemo).
#  One rule "Git is there" for steps 01, 23, 28 and the wizard (12.12, the review of step 28): Find-L2GitUsable - the git Use-L2GitInPath
#  would put in PATH of this process: the first git of PATH of this process when it answers (then nothing else is read - no registry);
#  else the first candidate that answers and has a folder to put in front of PATH: its folder cmd (<x>\cmd\git.exe that answers; never
#  bin or usr\bin of a Git that has cmd: they carry sh, perl and the other tools of Git); a git of a PATH entry (of this process, the
#  machine, the user) without a folder cmd near it - its own folder (it is a PATH entry already); a git of the registry or of a known
#  folder is always <x>\cmd\git.exe. -> @{ Exe; Version; Line; Source; PathDir ('' - it is the first git of PATH already) }; $null - none.
#  Use-L2GitInPath: Find-L2GitUsable, and PathDir goes to the front of PATH of this process.
#  Every place can be replaced by a parameter (tools\setup_test\GitStepTest.ps1): the record file, the registry roots ($null - the
#  real ones; an empty list or 'none' reads no registry; a root that is a folder is a stand-in registry: a key is a folder, a value is
#  a file <name>.value), the known folders ($null - the real ones; 'none' - none), PATH of the machine and of the user ($null - read
#  from the registry; 'none' - empty; else that text).

# The registry roots read by default: GitForWindows and the Uninstall keys live under them.
function Get-L2GitDefaultRoots {
  param()
  return @('HKCU:\Software', 'HKCU:\Software\WOW6432Node', 'HKLM:\Software', 'HKLM:\Software\WOW6432Node')
}

# The record of step 28 next to its log: setup\logs\28_git_state.json.
function Get-L2GitStatePath {
  param([string]$SetupDir = $PSScriptRoot)
  return (Join-Path $SetupDir 'logs\28_git_state.json')
}

# The roots really read: the default ones for $null; the empty strings and 'none' are dropped (an empty list reads nothing).
function Get-L2GitRoots {
  param([string[]]$RegistryRoots)
  if ($null -eq $RegistryRoots) { return (Get-L2GitDefaultRoots) }
  return @($RegistryRoots | Where-Object { $_ -and ($_ -ne 'none') })
}

# The known folders of Git: %LOCALAPPDATA%\Programs\Git (step 28 puts it there), %ProgramFiles%\Git (the installer's own default).
function Get-L2GitKnownDirs {
  param([string[]]$KnownDirs)
  if ($null -eq $KnownDirs) {
    $programDir = if ($env:ProgramW6432) { $env:ProgramW6432 } else { $env:ProgramFiles }
    $known = @(Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'Programs\Git')
    if ($programDir) { $known += (Join-Path $programDir 'Git') }
    return $known
  }
  return @($KnownDirs | Where-Object { $_ -and ($_ -ne 'none') })
}

# PATH of the machine and of the user: @{ Machine; User }. $null - read from the registry (only read); 'none' - empty; else the text.
function Get-L2GitPathTexts {
  param($MachinePath = $null, $UserPath = $null)
  $machineNow = if ($null -eq $MachinePath) { [Environment]::GetEnvironmentVariable('Path', 'Machine') } elseif ($MachinePath -eq 'none') { '' } else { [string]$MachinePath }
  $userNow = if ($null -eq $UserPath) { [Environment]::GetEnvironmentVariable('Path', 'User') } elseif ($UserPath -eq 'none') { '' } else { [string]$UserPath }
  return @{ Machine = "$machineNow"; User = "$userNow" }
}

# A value of a registry key, or of a stand-in key (a folder: the value is the file <name>.value); $null when there is none.
function Get-L2GitKeyValue {
  param([string]$KeyPath, [string]$ValueName)
  $key = Get-Item -LiteralPath $KeyPath -ErrorAction SilentlyContinue
  if (-not $key) { return $null }
  if ($key -is [Microsoft.Win32.RegistryKey]) {
    $got = $key.GetValue($ValueName)
    if ($null -eq $got) { return $null }
    return [string]$got
  }
  $valueFile = Join-Path $KeyPath ($(if ($ValueName) { $ValueName } else { '(default)' }) + '.value')
  if (-not [IO.File]::Exists($valueFile)) { return $null }
  return ([IO.File]::ReadAllText($valueFile)).Trim()
}

# The names of the sub keys of a registry key, or of a stand-in key (the sub folders).
function Get-L2GitSubKeys {
  param([string]$KeyPath)
  return @(Get-ChildItem -LiteralPath $KeyPath -ErrorAction SilentlyContinue | Where-Object { $_.PSIsContainer } | ForEach-Object { $_.PSChildName })
}

# An argument quoted by the rules of CommandLineToArgvW.
function ConvertTo-L2GitArg {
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

# A process without a window and with a closed stdin: @{ Proc; OutTask; ErrTask; Clock }. With $ReadOutput its output is read in the
# background; without it stdout / stderr are not redirected (the installer and the uninstaller, which have their own log).
# $Arguments - the command line after the program, as it is (.NET puts the program itself in quotes).
function Start-L2GitProc {
  param([string]$FilePath, [string]$Arguments, [bool]$ReadOutput = $true)
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $FilePath
  $info.Arguments = $Arguments
  $info.UseShellExecute = $false
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $ReadOutput
  $info.RedirectStandardError = $ReadOutput
  if ($ReadOutput) {
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $info.StandardOutputEncoding = $utf8NoBom
    $info.StandardErrorEncoding = $utf8NoBom
  }
  $info.CreateNoWindow = $true
  $clock = [Diagnostics.Stopwatch]::StartNew()
  $proc = [Diagnostics.Process]::Start($info)
  $proc.StandardInput.Close()
  $outTask = $null
  $errTask = $null
  if ($ReadOutput) {
    $outTask = $proc.StandardOutput.ReadToEndAsync()
    $errTask = $proc.StandardError.ReadToEndAsync()
  }
  return @{ Proc = $proc; OutTask = $outTask; ErrTask = $errTask; Clock = $clock }
}

# Waits for a process of Start-L2GitProc: @{ TimedOut; Pid; Code; Out; Err }. On a timeout the process is killed only with
# $KillOnTimeout (the probes); the installer and the uninstaller are never killed. The output is read within the same time (what is
# left of it, at least 500 ms): a child that keeps the inherited pipe open gives TimedOut with the exit code, never a wait without end.
function Wait-L2GitProc {
  param($Launched, [int]$TimeoutMs, [bool]$KillOnTimeout)
  $proc = $Launched.Proc
  if (-not $proc.WaitForExit($TimeoutMs)) {
    if ($KillOnTimeout) { try { $proc.Kill(); [void]$proc.WaitForExit(3000) } catch { } }
    return @{ TimedOut = $true; Pid = $proc.Id; Code = $null; Out = ''; Err = '' }
  }
  if (-not $Launched.OutTask) { return @{ TimedOut = $false; Pid = $proc.Id; Code = $proc.ExitCode; Out = ''; Err = '' } }
  $leftMs = [Math]::Max(500, $TimeoutMs - [int]$Launched.Clock.ElapsedMilliseconds)
  $readers = [Threading.Tasks.Task[]]@($Launched.OutTask, $Launched.ErrTask)
  if (-not [Threading.Tasks.Task]::WaitAll($readers, $leftMs)) { return @{ TimedOut = $true; Pid = $proc.Id; Code = $proc.ExitCode; Out = ''; Err = '' } }
  return @{ TimedOut = $false; Pid = $proc.Id; Code = $proc.ExitCode; Out = $Launched.OutTask.Result; Err = $Launched.ErrTask.Result }
}

# Start-L2GitProc and Wait-L2GitProc in one call.
function Invoke-L2GitProc {
  param([string]$FilePath, [string]$Arguments, [int]$TimeoutMs, [bool]$KillOnTimeout, [bool]$ReadOutput = $true)
  return (Wait-L2GitProc (Start-L2GitProc $FilePath $Arguments $ReadOutput) $TimeoutMs $KillOnTimeout)
}

# Runs "<exe> --version": @{ Exe; Version (as git says it, e.g. 2.56.1.windows.2); Line } or $null when it does not answer. The answer
# of a file in the same state ("path | size | time") is kept for this run.
function Test-L2GitExe {
  param([string]$Exe)
  if ((-not $Exe) -or (-not [IO.File]::Exists($Exe))) { return $null }
  if ($null -eq $script:L2GitMemo) { $script:L2GitMemo = @{} }
  $exeInfo = New-Object IO.FileInfo($Exe)
  $memoKey = "$($exeInfo.FullName)|$($exeInfo.Length)|$($exeInfo.LastWriteTimeUtc.Ticks)"
  if ($script:L2GitMemo.ContainsKey($memoKey)) { return $script:L2GitMemo[$memoKey] }
  $answer = $null
  try { $run = Invoke-L2GitProc $exeInfo.FullName '--version' 10000 $true } catch { $run = $null }
  if ($run -and (-not $run.TimedOut) -and ($run.Code -eq 0)) {
    $firstLine = @($run.Out.Replace("`r`n", "`n").Split("`n") | ForEach-Object { $_.Trim() } | Where-Object { $_ }) | Select-Object -First 1
    if ("$firstLine" -match '^git version (\S+)$') { $answer = [pscustomobject]@{ Exe = $exeInfo.FullName; Version = $Matches[1]; Line = "$firstLine" } }
  }
  $script:L2GitMemo[$memoKey] = $answer
  return $answer
}

# The entries of a PATH text (as in the registry: %VAR% expanded), without the closing backslash; the empty ones dropped.
function Split-L2GitPath {
  param([string]$PathText)
  if (-not $PathText) { return @() }
  return @($PathText.Split(';') | ForEach-Object { [Environment]::ExpandEnvironmentVariables($_.Trim()).TrimEnd('\') } | Where-Object { $_ })
}

# The record of step 28: @{ Why; Data }. Why '' - read and checked; 'none' - no file; otherwise why it cannot be used.
function Read-L2GitRecord {
  param([string]$RecordFile)
  $read = @{ Why = ''; Data = $null }
  if (-not [IO.File]::Exists($RecordFile)) { $read.Why = 'none'; return $read }
  try {
    $text = (New-Object System.Text.UTF8Encoding($false, $true)).GetString([IO.File]::ReadAllBytes($RecordFile)).TrimStart([char]0xFEFF)
    $data = ConvertFrom-Json $text
  } catch { $read.Why = "it cannot be read: $($_.Exception.Message)"; return $read }
  if ($data -isnot [Management.Automation.PSCustomObject]) { $read.Why = 'not a JSON object'; return $read }
  if ($data.format -ne 1) { $read.Why = "format '$($data.format)', 1 expected"; return $read }
  if ($data.state -notin @('installing', 'installed', 'failed')) { $read.Why = "state '$($data.state)', installing, installed or failed expected"; return $read }
  if ([string]$data.version -notmatch '^\d+\.\d+\.\d+(\.windows\.\d+)?$') { $read.Why = "version '$($data.version)'"; return $read }
  # target_dir: a full path as it is - not relative, no '..', no '/', not '\x' of the current drive (GetFullPath gives it back unchanged).
  $targetText = [string]$data.target_dir
  $targetFull = ''
  try { if ($targetText -and [IO.Path]::IsPathRooted($targetText)) { $targetFull = [IO.Path]::GetFullPath($targetText) } } catch { $targetFull = '' }
  if ((-not $targetFull) -or ($targetFull.TrimEnd('\') -cne $targetText.TrimEnd('\'))) { $read.Why = "target_dir '$targetText' is not a full path"; return $read }
  if (-not [string]$data.user_sid) { $read.Why = 'no user_sid'; return $read }
  $read.Data = $data
  return $read
}

# A folder of the registry or of PATH joined with a file: quotes and spaces around it dropped; '' - not a path.
function Join-L2GitPath {
  param([string]$Folder, [string]$Leaf)
  $clean = "$Folder".Trim().Trim('"').Trim().TrimEnd('\')
  if (-not $clean) { return '' }
  try { return [IO.Path]::Combine($clean, $Leaf) } catch { return '' }
}

# The places to try, in order, without running them: @{ Source = path | step28 | machine-path | user-path | registry | uninstall | known;
# File }. Only files that are there; a file is listed once (its first place).
function Get-L2GitCandidates {
  param([string]$RecordFile = '', [string[]]$RegistryRoots = $null, [string[]]$KnownDirs = $null, $MachinePath = $null, $UserPath = $null)
  if (-not $RecordFile) { $RecordFile = Get-L2GitStatePath }
  $places = @()
  foreach ($cmd in @(Get-Command git -CommandType Application -All -ErrorAction SilentlyContinue)) { $places += ,@('path', [string]$cmd.Source) }
  $record = Read-L2GitRecord $RecordFile
  # A record 'failed' (its installer ended with an error) gives no candidate: step 28 asks for its undo first.
  if ((-not $record.Why) -and ($record.Data.state -ne 'failed')) { $places += ,@('step28', (Join-L2GitPath ([string]$record.Data.target_dir) 'cmd\git.exe')) }
  $pathTexts = Get-L2GitPathTexts $MachinePath $UserPath
  foreach ($entry in (Split-L2GitPath $pathTexts.Machine)) { $places += ,@('machine-path', (Join-L2GitPath $entry 'git.exe')) }
  foreach ($entry in (Split-L2GitPath $pathTexts.User)) { $places += ,@('user-path', (Join-L2GitPath $entry 'git.exe')) }
  $roots = Get-L2GitRoots $RegistryRoots
  foreach ($regRoot in $roots) {
    $installDir = Get-L2GitKeyValue (Join-Path $regRoot 'GitForWindows') 'InstallPath'
    if ($installDir) { $places += ,@('registry', (Join-L2GitPath $installDir 'cmd\git.exe')) }
  }
  foreach ($entry in (Get-L2GitUninstallEntries $roots)) { $places += ,@('uninstall', (Join-L2GitPath $entry.Dir 'cmd\git.exe')) }
  foreach ($knownDir in (Get-L2GitKnownDirs $KnownDirs)) { $places += ,@('known', (Join-L2GitPath $knownDir 'cmd\git.exe')) }
  $list = @()
  $seen = @{}
  foreach ($place in $places) {
    $placeFile = [string]$place[1]
    if ((-not $placeFile) -or (-not [IO.File]::Exists($placeFile))) { continue }
    try { $placeFile = [IO.Path]::GetFullPath($placeFile) } catch { continue }
    if ($seen.ContainsKey($placeFile.ToLowerInvariant())) { continue }
    $seen[$placeFile.ToLowerInvariant()] = $true
    $list += [pscustomobject]@{ Source = [string]$place[0]; File = $placeFile }
  }
  return $list
}

# The Uninstall entries (every root - the 64-bit and the 32-bit view) with an InstallLocation: @{ Root; Name; Dir }. The name of the key
# and the DisplayName of Git for Windows are not relied on: an entry counts as Git by cmd\git.exe in its folder (Get-L2GitCandidates)
# or by its folder being the target folder (Get-L2GitRegistered).
function Get-L2GitUninstallEntries {
  param([string[]]$RootList)
  $found = @()
  foreach ($regRoot in $RootList) {
    $uninstallKey = Join-Path $regRoot 'Microsoft\Windows\CurrentVersion\Uninstall'
    foreach ($entryName in (Get-L2GitSubKeys $uninstallKey)) {
      $entryKey = Join-Path $uninstallKey $entryName
      $location = Get-L2GitKeyValue $entryKey 'InstallLocation'
      if (-not $location) { continue }
      $shownName = Get-L2GitKeyValue $entryKey 'DisplayName'
      if (-not $shownName) { $shownName = $entryName }
      $found += [pscustomobject]@{ Root = $regRoot; Name = $shownName; Dir = $location.Trim().Trim('"').Trim().TrimEnd('\') }
    }
  }
  return $found
}

# The folder cmd of the Git a git.exe belongs to: its own folder when it is named cmd, else <up to three folders up>\cmd with a git.exe
# (bin\git.exe, mingw64\bin\git.exe); '' - none.
function Get-L2GitCmdDir {
  param([string]$Exe)
  $exeDir = [IO.Path]::GetDirectoryName($Exe)
  if ((Split-Path -Leaf $exeDir) -ieq 'cmd') { return $exeDir }
  $upDir = $exeDir
  for ($level = 0; $level -lt 3; $level++) {
    $upDir = [IO.Path]::GetDirectoryName($upDir)
    if (-not $upDir) { break }
    if ([IO.File]::Exists((Join-Path $upDir 'cmd\git.exe'))) { return (Join-Path $upDir 'cmd') }
  }
  return ''
}

# The folder a git found as a candidate goes to PATH with: its folder cmd when there is one (it must answer, else ''); without a folder
# cmd - its own folder, only for a git of a PATH entry (path, machine-path, user-path); '' - this git cannot be put in PATH.
function Get-L2GitUseDir {
  param([string]$Exe, [string]$FoundIn)
  $cmdDir = Get-L2GitCmdDir $Exe
  if ($cmdDir) {
    if (Test-L2GitExe (Join-Path $cmdDir 'git.exe')) { return $cmdDir }
    return ''
  }
  if ($FoundIn -in @('path', 'machine-path', 'user-path')) { return [IO.Path]::GetDirectoryName($Exe) }
  return ''
}

# The git Use-L2GitInPath would put in PATH of this process (the header of this file): @{ Exe; Version; Line; Source; PathDir }; $null -
# none. -SkipSources - the places not to look at (step 28 judges its own record itself); -Seen - a list that gets one line per git
# asked ("(<source>): <file> - <answer>").
function Find-L2GitUsable {
  param([string]$RecordFile = '', [string[]]$RegistryRoots = $null, [string[]]$KnownDirs = $null, $MachinePath = $null, $UserPath = $null,
    [string[]]$SkipSources = @(), $Seen = $null)
  $first = @(Get-Command git -CommandType Application -All -ErrorAction SilentlyContinue) | Select-Object -First 1
  $firstFile = ''
  if ($first -and ($SkipSources -notcontains 'path')) {
    $firstFile = [string]$first.Source
    $firstAnswer = Test-L2GitExe $firstFile
    if ($null -ne $Seen) { $Seen.Add("(path): $firstFile - $(if ($firstAnswer) { $firstAnswer.Line } else { 'no answer' })") }
    if ($firstAnswer) { return [pscustomobject]@{ Exe = $firstAnswer.Exe; Version = $firstAnswer.Version; Line = $firstAnswer.Line; Source = 'path'; PathDir = '' } }
  }
  foreach ($cand in (Get-L2GitCandidates $RecordFile $RegistryRoots $KnownDirs $MachinePath $UserPath)) {
    if ($SkipSources -contains $cand.Source) { continue }
    if ($firstFile -and ($cand.File -ieq $firstFile)) { continue }
    $answer = Test-L2GitExe $cand.File
    $useDir = if ($answer) { Get-L2GitUseDir $cand.File $cand.Source } else { '' }
    if ($null -ne $Seen) { $Seen.Add("($($cand.Source)): $($cand.File) - $(if (-not $answer) { 'no answer' } elseif (-not $useDir) { "$($answer.Line), no folder to put in PATH" } else { $answer.Line })") }
    if (-not $useDir) { continue }
    $useAnswer = Test-L2GitExe (Join-Path $useDir 'git.exe')
    if ($useAnswer) { return [pscustomobject]@{ Exe = $useAnswer.Exe; Version = $useAnswer.Version; Line = $useAnswer.Line; Source = $cand.Source; PathDir = $useDir } }
  }
  return $null
}

# Git for the command git of this process: Find-L2GitUsable, and its PathDir goes to the front of PATH of this process.
function Use-L2GitInPath {
  param([string]$RecordFile = '', [string[]]$RegistryRoots = $null, [string[]]$KnownDirs = $null, $MachinePath = $null, $UserPath = $null)
  $found = Find-L2GitUsable $RecordFile $RegistryRoots $KnownDirs $MachinePath $UserPath
  if (-not $found) { return $null }
  if ($found.PathDir) { $env:PATH = $found.PathDir + ';' + $env:PATH }
  return $found
}

# Git for Windows registered on this PC by anything (it may not answer): the key GitForWindows, an Uninstall entry whose folder has
# cmd\git.exe or is the target folder, cmd\git.exe or unins*.exe in the target folder. A list of @{ What; Dir }; empty - none.
function Get-L2GitRegistered {
  param([string]$TargetDir, [string[]]$RegistryRoots)
  $signs = @()
  $roots = Get-L2GitRoots $RegistryRoots
  foreach ($regRoot in $roots) {
    $gfwKey = Join-Path $regRoot 'GitForWindows'
    if (-not (Get-Item -LiteralPath $gfwKey -ErrorAction SilentlyContinue)) { continue }
    $installDir = Get-L2GitKeyValue $gfwKey 'InstallPath'
    $signs += [pscustomobject]@{ What = "the key $gfwKey"; Dir = $(if ($installDir) { $installDir.TrimEnd('\') } else { '' }) }
  }
  foreach ($entry in (Get-L2GitUninstallEntries $roots)) {
    $entryGit = Join-L2GitPath $entry.Dir 'cmd\git.exe'
    if (($entryGit -and [IO.File]::Exists($entryGit)) -or ($TargetDir -and ($entry.Dir -ieq $TargetDir.TrimEnd('\')))) {
      $signs += [pscustomobject]@{ What = "the Uninstall entry '$($entry.Name)' in $($entry.Root)"; Dir = $entry.Dir }
    }
  }
  if ($TargetDir -and [IO.File]::Exists((Join-Path $TargetDir 'cmd\git.exe'))) { $signs += [pscustomobject]@{ What = "$TargetDir\cmd\git.exe"; Dir = $TargetDir } }
  if ($TargetDir -and [IO.Directory]::Exists($TargetDir) -and (@(Get-ChildItem -LiteralPath $TargetDir -Filter 'unins*.exe' -File -ErrorAction SilentlyContinue).Count -gt 0)) {
    $signs += [pscustomobject]@{ What = "an uninstaller (unins*.exe) in $TargetDir"; Dir = $TargetDir }
  }
  return $signs
}

# The git.exe a new window starts: the first entry of the machine PATH, then of the user PATH, that has git.exe; '' - none.
function Get-L2GitNewWindowGit {
  param([string]$MachineText, [string]$UserText)
  foreach ($pathEntry in @(Split-L2GitPath $MachineText) + @(Split-L2GitPath $UserText)) {
    $candidateExe = Join-L2GitPath $pathEntry 'git.exe'
    if ($candidateExe -and [IO.File]::Exists($candidateExe)) { return $candidateExe }
  }
  return ''
}

# The raw entries of a PATH text that lead into the folder (the folder itself or below it).
function Get-L2GitPathLeftovers {
  param([string]$PathText, [string]$Folder)
  $dirFull = $Folder.TrimEnd('\')
  if (-not $PathText) { return @() }
  return @($PathText.Split(';') | Where-Object {
    $expanded = [Environment]::ExpandEnvironmentVariables($_.Trim()).TrimEnd('\')
    $expanded -and (($expanded -ieq $dirFull) -or $expanded.StartsWith($dirFull + '\', [StringComparison]::OrdinalIgnoreCase))
  })
}
