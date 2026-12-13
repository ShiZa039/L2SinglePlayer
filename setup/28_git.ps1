# Step 28 (12.12, owner's quiz and the architect's note, ADR-0056): Git for Windows 2.56.1 from GitHub for this Windows user - step 01
# clones the server core with git, step 23 updates the project with it. The finding of Git is setup\28_git_find.ps1 (dot-sourced).
#  One run at a time (12.12, the review of step 28): setup\logs\28_git.lock is held for the whole run of the step and of the undo (as
#  the locks of steps 09 / 23: the holder keeps the file open for writing, others may only read the token - the PID of the holder; a
#  killed holder frees it by itself). It is taken before the log starts: a second run never touches the log of the first one, it says
#  "SETUP 28 FAILED: step 28 already runs ..." on the screen only and exits 1.
#  What is found decides (before anything is downloaded):
#   - the record of this step (setup\logs\28_git_state.json), in this order: another Windows user (SID) - a refusal, the record is not
#     touched; state 'failed' (the installer of an earlier run ended with an error and left files) - a refusal: the undo first; state
#     'installing' whose installer still runs (its PID, the path of this installer, started not before the record) - a refusal: wait;
#     <target>\cmd\git.exe answers the version of the record with the print the step wrote (git_exe_print: size | CreationTimeUtc ticks |
#     LastWriteTimeUtc ticks) - FINISHED; another print - a refusal (that Git was reinstalled or replaced, not by this step); an
#     'installing' record without a print becomes 'installed' with the prints of now - of git.exe and of the only unins???.exe (the
#     installer of an earlier run ended after its timeout);
#   - the git Use-L2GitInPath of 28_git_find.ps1 would put in PATH (the rule of steps 01 / 23 and the wizard; the record aside) -
#     FINISHED, nothing to install, no record;
#   - Git for Windows registered (the key GitForWindows, an Uninstall entry, cmd\git.exe or unins*.exe in the target folder without a
#     record) that does not answer - a refusal: repair it or remove it via Windows Settings - Apps;
#   - nothing - the install.
#  The install: not in an elevated window (with administrator rights the installer would put Git for all users) and Windows 10+ 64-bit,
#  else a refusal; the pinned installer downloaded to backup\git\Git-2.56.1.2-64-bit.exe.part (System.Net.WebClient: http, https,
#  file:// and a local path), its size and SHA-256 checked, then renamed; a file that is there already is checked again on every run;
#  a wrong file is deleted and the step stops. The Authenticode signature is only a log line.
#  The record is written with state 'installing' before the installer starts (atomically: a temporary file, then replaced), then the
#  installer runs: /VERYSILENT /NORESTART /NOCANCEL /SP- /SUPPRESSMSGBOXES /DIR="<target>" /LOG="setup\logs\28_git_install.log"
#  /o:PathOption=Cmd (no window, stdin closed, its output not redirected). On a timeout it is never killed: FAILED, the record stays
#  'installing', the next run reads the result. Success is the code 0 and <target>\cmd\git.exe answering "git version 2.56.1.windows.2";
#  the record gets the print of that git.exe and the only <target>\unins???.exe with its print (none or several - the field stays
#  empty, the install is still a success; the undo then refers to Windows Settings - Apps). Any other end (another code, or git.exe not
#  answering the pinned version) - FAILED with the number and the log of the installer (the meaning of the codes of this installer is
#  not known to this step); files left in the target - the record gets state 'failed' with the code and the prints of what is there.
#  Only read and written to the log (not verified by this step): PATH of the machine and of the user before and after the installer
#  (never written) and whether a new window finds git - a WARNING when it does not; the global git config files (%USERPROFILE%\.gitconfig,
#  %XDG_CONFIG_HOME%\git\config or %USERPROFILE%\.config\git\config, %PROGRAMDATA%\Git\config) - there or not and SHA-256 before and
#  after, a WARNING with the path when one changed (the content never goes to the log).
#  The record is checked when it is read: target_dir a full path without '..', version the pinned one, installer inside InstallerDir,
#  sha256 64 hex digits - else it is damaged: a refusal, nothing changed.
#  -Undo: only with a record of this Windows user. Its installer still runs - a refusal. No <target>\cmd\git.exe and no unins???.exe in
#  the target (the uninstaller of an earlier undo finished its work after that undo ended) - the record and the installer are removed,
#  UNDO FINISHED. Else: a record 'failed' - git.exe, if it is there, has the recorded print; another record - git.exe answers the version
#  of the record and has the recorded print; no program running from the folder; an uninstaller right in the target folder
#  (unins???.exe) with the recorded print - else a refusal with Windows Settings - Apps. Runs it /VERYSILENT /SUPPRESSMSGBOXES
#  /NORESTART; success - the code 0 and cmd\git.exe gone (asked again for up to -GoneSec, 180 s: the uninstaller finishes its work in
#  a copy of itself). PATH entries left in the folder - a WARNING with the lines (PATH is never edited); a folder with files left stays
#  (only empty folders are removed); the record and the installer are removed.
#  The log starts anew right after the lock; everything after it (the find file, the parameters) runs inside the try of the end lines.
#  This step never sets an environment variable and never writes the registry or a git config.
# For the harness (tools\setup_test\GitStepTest.ps1): -InstallerUrl / -InstallerSha256 / -InstallerBytes, -TargetDir, -StateFile,
# -InstallerDir, -LogFile, -LockFile, -TimeoutSec, -GoneSec, -RegistryRoots / -KnownDirs / -MachinePath / -UserPath (see
# 28_git_find.ps1), -GitConfigFiles (the config files to watch, ';' between them; 'none' - none), -AssumeElevated (the refusal of an
# elevated window without one).
# Logs: setup\logs\28_git.log; the installer: setup\logs\28_git_install.log.
param([switch]$Undo,
  [string]$InstallerUrl = 'https://github.com/git-for-windows/git/releases/download/v2.56.1.windows.2/Git-2.56.1.2-64-bit.exe',
  [string]$InstallerSha256 = '4666c08263a3d9e2b2631cc27a4b4b4fac67ce9815470b8fe10219dc09bd8b1f',
  [long]$InstallerBytes = 75244576, [string]$TargetDir = '', [string]$StateFile = '', [string]$InstallerDir = '', [string]$LogFile = '',
  [string]$LockFile = '', [int]$TimeoutSec = 900, [int]$GoneSec = 180, [string[]]$RegistryRoots = $null, [string[]]$KnownDirs = $null,
  $MachinePath = $null, $UserPath = $null, [string]$GitConfigFiles = '', [switch]$AssumeElevated)
$ErrorActionPreference = 'Stop'

# The step lock (the same two functions as in setup\23_update.ps1): the holder keeps the file open for writing and lets others only
# read it - a second holder is refused, the token inside can be read. A killed holder frees the lock by itself.
function Enter-L2StepLock {
  param($LockPath, [string]$Token)
  $stream = $null
  try { $stream = New-Object IO.FileStream($LockPath, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read) }
  catch { return $null }
  try {
    $bytes = [Text.Encoding]::ASCII.GetBytes("$Token")
    $stream.SetLength(0)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
  } catch { $stream.Dispose(); return $null }
  return $stream
}

function Test-L2StepLock {
  param($LockPath)
  $state = @{ Held = $false; Token = '' }
  $probe = $null
  # 10.12 (ADR-0045): no typed catch - once PS 5.1 compiles this function it stops unwrapping the error of New-Object (a held lock read as free).
  try { $probe = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None) }
  catch {
    $failure = $_.Exception
    while ((($failure -is [Management.Automation.RuntimeException]) -or ($failure -is [Reflection.TargetInvocationException])) -and $failure.InnerException) { $failure = $failure.InnerException }
    if (($failure -is [IO.FileNotFoundException]) -or ($failure -is [IO.DirectoryNotFoundException])) { return $state }
    if ($failure -is [IO.IOException]) { $state.Held = $true } else { return $state }
  }
  finally { if ($probe) { $probe.Dispose() } }
  if (-not $state.Held) { return $state }
  try {
    $reader = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try {
      $buffer = New-Object byte[] 256
      $count = $reader.Read($buffer, 0, $buffer.Length)
      $state.Token = [Text.Encoding]::ASCII.GetString($buffer, 0, $count).Trim()
    } finally { $reader.Dispose() }
  } catch { }
  return $state
}

# One run at a time: the lock first, before the log - a second run must not start the log of the running one anew.
if (-not $LockFile) {
  $LockFile = Join-Path $PSScriptRoot 'logs\28_git.lock'
}
$stepLock = $null
try {
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LockFile))
  $stepLock = Enter-L2StepLock $LockFile "$PID"
} catch { $stepLock = $null }
if (-not $stepLock) {
  $lockState = Test-L2StepLock $LockFile
  $reason = if ($lockState.Held) { "step 28 already runs (the lock $LockFile is held$(if ($lockState.Token) { " by PID $($lockState.Token)" })) - wait until it ends, then run this step again. Nothing was changed." } else { "the lock $LockFile cannot be opened. Nothing was changed." }
  if ($Undo) { Write-Host "`nSETUP 28 UNDO FAILED: $reason" } else { Write-Host "`nSETUP 28 FAILED: $reason" }
  exit 1
}

# The log starts anew before anything else (as steps 12, 24 and 27): a step that stops later never leaves the end line of an earlier run.
# A log that cannot be started - the end line on the screen only, exit 1.
if (-not $LogFile) {
  $LogFile = Join-Path $PSScriptRoot 'logs\28_git.log'
}
try {
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $LogFile) | Out-Null
  Set-Content -LiteralPath $LogFile -Value "28_git $(Get-Date)" -Encoding UTF8
} catch {
  $reason = "the log $LogFile cannot be started - $($_.Exception.Message)"
  if ($Undo) { Write-Host "`nSETUP 28 UNDO FAILED: $reason" } else { Write-Host "`nSETUP 28 FAILED: $reason" }
  exit 1
}

function Log { param($Message) Write-Host $Message; Add-Content -LiteralPath $LogFile -Value $Message -Encoding UTF8 }

# A path from the project folder when it is inside it, else the full path.
function Get-L2GitShown {
  param([string]$FullPath)
  if ($FullPath.StartsWith($Root + '\', [StringComparison]::OrdinalIgnoreCase)) { return $FullPath.Substring($Root.Length + 1) }
  return $FullPath
}

function Get-L2GitFileSha {
  param([string]$FilePath)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try {
    $stream = [IO.File]::OpenRead($FilePath)
    try { $digest = $hasher.ComputeHash($stream) } finally { $stream.Dispose() }
  } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}

# The record written atomically: a temporary file next to it, then replaced (as Save-L2BuildRecord of step 09).
function Save-L2GitRecord {
  param($RecordTable)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($StateFile))
  $temp = $StateFile + '.tmp'
  [IO.File]::WriteAllText($temp, (ConvertTo-Json -InputObject $RecordTable -Depth 4), (New-Object System.Text.UTF8Encoding($false)))
  if ([IO.File]::Exists($StateFile)) { [IO.File]::Replace($temp, $StateFile, [NullString]::Value) } else { [IO.File]::Move($temp, $StateFile) }
}

# The record of the file as an ordered table (the fields of format 1), to change and save again.
function ConvertTo-L2GitRecordData {
  param($RecordObject)
  $table = [ordered]@{}
  foreach ($field in 'format', 'state', 'version', 'target_dir', 'installer', 'sha256', 'url', 'user_sid', 'installer_pid', 'started_utc', 'finished_utc', 'exit_code', 'machine_path_before', 'user_path_before', 'git_exe_print', 'uninstaller', 'uninstaller_print') {
    $table[$field] = $RecordObject.$field
  }
  return $table
}

function Get-L2GitMismatchText {
  param([string]$HaveSha, [string]$WantSha, [long]$HaveBytes, [long]$WantBytes)
  $bytesPart = if ($WantBytes -ge 0) { "$HaveBytes bytes, expected $WantBytes" } else { "$HaveBytes bytes" }
  return "the downloaded file is not the pinned $InstallerName (SHA-256 $HaveSha, expected $WantSha; $bytesPart). The file was deleted, nothing was installed. If a second run says the same - tell the developers and do not install that file."
}

# The installer at $Dest, checked: SHA-256 and (when $WantBytes >= 0) the size. A file there is checked again; a wrong one is deleted
# and the step stops. The download goes to <file>.part and is renamed after the check.
function Get-L2GitInstaller {
  param([string]$Url, [string]$WantSha, [long]$WantBytes, [string]$Dest)
  $WantSha = $WantSha.ToLowerInvariant()
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Dest))
  if ([IO.File]::Exists($Dest)) {
    $gotSha = Get-L2GitFileSha $Dest
    $gotBytes = (New-Object IO.FileInfo($Dest)).Length
    if (($gotSha -eq $WantSha) -and (($WantBytes -lt 0) -or ($gotBytes -eq $WantBytes))) { Log "Installer: $(Get-L2GitShown $Dest) is there, SHA-256 $gotSha matches"; return $Dest }
    [IO.File]::Delete($Dest)
    throw (Get-L2GitMismatchText $gotSha $WantSha $gotBytes $WantBytes)
  }
  $part = $Dest + '.part'
  if ([IO.File]::Exists($part)) { [IO.File]::Delete($part) }
  Log "Downloading $Url -> $(Get-L2GitShown $part)"
  try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    $client = New-Object System.Net.WebClient
    try { $client.DownloadFile($Url, $part) } finally { $client.Dispose() }
  } catch {
    $netError = $_.Exception.GetBaseException().Message.Trim().TrimEnd('.')
    if ([IO.File]::Exists($part)) { [IO.File]::Delete($part) }
    throw "cannot download ${Url}: $netError. Nothing was installed. Check the internet connection and run this step again, or install Git for Windows yourself."
  }
  $gotSha = Get-L2GitFileSha $part
  $gotBytes = (New-Object IO.FileInfo($part)).Length
  if (($gotSha -ne $WantSha) -or (($WantBytes -ge 0) -and ($gotBytes -ne $WantBytes))) {
    [IO.File]::Delete($part)
    throw (Get-L2GitMismatchText $gotSha $WantSha $gotBytes $WantBytes)
  }
  [IO.File]::Move($part, $Dest)
  Log "Installer: $(Get-L2GitShown $Dest), $gotBytes bytes, SHA-256 $gotSha (pinned)"
  return $Dest
}

# The Authenticode signature: only a log line; not Valid - a WARNING, not a stop (the pinned SHA-256 decides).
function Write-L2GitSignature {
  param([string]$FilePath)
  try {
    $signature = Get-AuthenticodeSignature -LiteralPath $FilePath
    $subject = if ($signature.SignerCertificate) { $signature.SignerCertificate.Subject } else { 'no signer certificate' }
    Log "Signature: $($signature.Status), $subject"
    if ([string]$signature.Status -ne 'Valid') { Log "WARNING: the signature of the installer is $($signature.Status), not Valid - the file matches the pinned SHA-256, the step goes on" }
  } catch { Log "WARNING: the signature of the installer cannot be read ($($_.Exception.Message)) - the file matches the pinned SHA-256, the step goes on" }
}

# The installer of an earlier run still runs: a process with that id whose path is the installer path and that started not before the
# record (started_utc, whole seconds). A path that cannot be read is not ours (the installer runs as this user without administrator
# rights - its path can be read); a process started before the record is not ours (the id came to another program, e.g. after a reboot).
function Test-L2GitInstallerAlive {
  param([long]$ProcId, [string]$ExePath, [string]$StartedUtc)
  if ($ProcId -le 0) { return $false }
  $found = Get-Process -Id $ProcId -ErrorAction SilentlyContinue
  if (-not $found) { return $false }
  $procPath = $null
  try { $procPath = $found.Path } catch { $procPath = $null }
  if (-not $procPath) { return $false }
  if ($procPath -ine $ExePath) { return $false }
  try {
    $recordStart = [DateTime]::ParseExact($StartedUtc, "yyyy-MM-dd'T'HH:mm:ss'Z'", [Globalization.CultureInfo]::InvariantCulture, ([Globalization.DateTimeStyles]::AssumeUniversal -bor [Globalization.DateTimeStyles]::AdjustToUniversal))
    $procStart = $found.StartTime.ToUniversalTime()
  } catch { return $false }
  return ($procStart -ge $recordStart)
}

# The field installer of the record leads inside InstallerDir (a path from the project folder or a full one). The step never uses it
# as a path: the installer is always <InstallerDir>\Git-2.56.1.2-64-bit.exe.
function Test-L2GitInstallerField {
  param([string]$Recorded)
  if (-not $Recorded) { return $false }
  try {
    $recordedFull = if ([IO.Path]::IsPathRooted($Recorded)) { [IO.Path]::GetFullPath($Recorded) } else { [IO.Path]::GetFullPath([IO.Path]::Combine($Root, $Recorded)) }
  } catch { return $false }
  return $recordedFull.StartsWith($InstallerDir + '\', [StringComparison]::OrdinalIgnoreCase)
}

# The record of step 28 (Read-L2GitRecord: @{ Why; Data }) with the fields this step relies on checked; a bad one is "damaged".
function Read-L2GitOwnRecord {
  param()
  $record = Read-L2GitRecord $StateFile
  if ($record.Why) { return $record }
  $data = $record.Data
  $damaged = ''
  if ([string]$data.version -ne $PinnedVersion) { $damaged = "version '$($data.version)', this step installs $PinnedVersion" }
  elseif (-not (Test-L2GitInstallerField ([string]$data.installer))) { $damaged = "installer '$($data.installer)' is not inside $InstallerDir" }
  elseif ([string]$data.sha256 -notmatch '^[0-9a-fA-F]{64}$') { $damaged = "sha256 '$($data.sha256)' is not 64 hex digits" }
  if ($damaged) { return @{ Why = "it is damaged: $damaged"; Data = $null } }
  return $record
}

# The print of a file: "<length>|<CreationTimeUtc ticks>|<LastWriteTimeUtc ticks>"; '' - no file. A file put there again (another
# install, by hand or by anything) has another creation time (NTFS gives a new file the time it is made, tunneling aside - 15 s).
function Get-L2GitFilePrint {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return '' }
  $fileInfo = New-Object IO.FileInfo($FilePath)
  return "$($fileInfo.Length)|$($fileInfo.CreationTimeUtc.Ticks)|$($fileInfo.LastWriteTimeUtc.Ticks)"
}

# The uninstallers right in the folder (unins???.exe), full paths.
function Get-L2GitUninstallers {
  param([string]$Folder)
  if (-not [IO.Directory]::Exists($Folder)) { return @() }
  return @(Get-ChildItem -LiteralPath $Folder -Filter 'unins*.exe' -File -ErrorAction SilentlyContinue | Where-Object { $_.Name -like 'unins???.exe' } | ForEach-Object { $_.FullName })
}

# The fields uninstaller / uninstaller_print of a record table: the only unins???.exe of the folder and its print; none or several - empty.
function Set-L2GitUninstallerFields {
  param($RecordTable, [string]$Folder)
  $uninstallers = @(Get-L2GitUninstallers $Folder)
  if ($uninstallers.Count -eq 1) {
    $RecordTable.uninstaller = $uninstallers[0]
    $RecordTable.uninstaller_print = Get-L2GitFilePrint $uninstallers[0]
    Log "Uninstaller: $($uninstallers[0]) (print $($RecordTable.uninstaller_print))"
  } else {
    $RecordTable.uninstaller = ''
    $RecordTable.uninstaller_print = ''
    Log "Uninstaller: $($uninstallers.Count) files unins???.exe in $Folder - the record keeps none; the undo of this Git is Windows Settings - Apps - Git."
  }
}

# Is <Folder>\cmd\git.exe the Git of that version: @{ Ok; Answer; Why } (Why - what is wrong, for a message).
function Get-L2GitCheck {
  param([string]$Folder, [string]$WantVersion)
  $exeFile = Join-Path $Folder.TrimEnd('\') 'cmd\git.exe'
  if (-not [IO.File]::Exists($exeFile)) { return [pscustomobject]@{ Ok = $false; Answer = $null; Why = 'is not there' } }
  $answer = Test-L2GitExe $exeFile
  if (-not $answer) { return [pscustomobject]@{ Ok = $false; Answer = $null; Why = 'does not answer git --version (in 10 s)' } }
  if ($answer.Version -ne $WantVersion) { return [pscustomobject]@{ Ok = $false; Answer = $answer; Why = "answers $($answer.Line)" } }
  return [pscustomobject]@{ Ok = $true; Answer = $answer; Why = '' }
}

# '' - <Folder>\cmd\git.exe has the print of the record; otherwise the refusal (the same text for the install and the undo).
function Get-L2GitPrintRefusal {
  param($OwnRecord, [string]$Folder)
  $recordPrint = [string]$OwnRecord.git_exe_print
  if ($recordPrint -and ((Get-L2GitFilePrint (Join-Path $Folder 'cmd\git.exe')) -ceq $recordPrint)) { return '' }
  return "the Git in $Folder is not the one step 28 installed (it was reinstalled or replaced) - remove it via Windows Settings - Apps if you want; nothing was changed"
}

# PATH of the machine and of the user, read only - two log lines.
function Write-L2GitPaths {
  param([string]$When)
  $texts = Get-L2GitPathTexts $MachinePath $UserPath
  Log "PATH of the machine $When`: $($texts.Machine)"
  Log "PATH of the user $When`: $($texts.User)"
  return $texts
}

# The global git config files the step watches (only read): -GitConfigFiles ('none' - none; else ';' between them), by default
# %USERPROFILE%\.gitconfig, %XDG_CONFIG_HOME%\git\config (else %USERPROFILE%\.config\git\config), %PROGRAMDATA%\Git\config.
function Get-L2GitConfigPaths {
  param()
  if ($GitConfigFiles -eq 'none') { return @() }
  if ($GitConfigFiles) { return @($GitConfigFiles.Split(';') | Where-Object { $_ }) }
  $profileDir = [Environment]::GetFolderPath('UserProfile')
  $xdgDir = if ($env:XDG_CONFIG_HOME) { $env:XDG_CONFIG_HOME } else { Join-Path $profileDir '.config' }
  return @((Join-Path $profileDir '.gitconfig'), (Join-Path $xdgDir 'git\config'), (Join-Path ([Environment]::GetFolderPath('CommonApplicationData')) 'Git\config'))
}

# Each watched config file: its SHA-256, '' - not there, 'unreadable'. Logged as one line per file, never its content.
function Get-L2GitConfigState {
  param([string]$When)
  $configState = [ordered]@{}
  foreach ($configPath in (Get-L2GitConfigPaths)) {
    $configSha = ''
    if ([IO.File]::Exists($configPath)) { try { $configSha = Get-L2GitFileSha $configPath } catch { $configSha = 'unreadable' } }
    $configState[$configPath] = $configSha
    Log "Git config $When`: $configPath - $(if ($configSha) { "SHA-256 $configSha" } else { 'not there' })"
  }
  return $configState
}

# What a new window starts for the command git (PATH of the machine and of the user, read only).
function Write-L2GitNewWindow {
  param([string]$Folder)
  $texts = Get-L2GitPathTexts $MachinePath $UserPath
  $ourExe = Join-Path $Folder 'cmd\git.exe'
  $winner = Get-L2GitNewWindowGit $texts.Machine $texts.User
  if ($winner -ieq $ourExe) { Log "A new window finds this Git for the command git ($ourExe)."; return }
  if ($winner) { Log "WARNING: a new window starts $winner for the command git, not $ourExe (its folder comes first in PATH) - steps 01, 23 and the wizard find this Git themselves (the record of step 28); this step does not edit PATH."; return }
  Log "WARNING: PATH of the machine and of the user has no git.exe - a new window will not find the command git. Steps 01, 23 and the wizard find this Git themselves (the record of step 28); this step does not edit PATH."
}

# The end of an undo: PATH entries left in the folder (a WARNING each), the empty folders (the deepest first; a file is never deleted
# here), the record, the installer and its folder when it is empty.
function Remove-L2GitLeftovers {
  param([string]$Folder)
  $texts = Get-L2GitPathTexts $MachinePath $UserPath
  foreach ($scope in 'Machine', 'User') {
    foreach ($leftEntry in (Get-L2GitPathLeftovers $texts[$scope] $Folder)) {
      Log "WARNING: PATH of the $($scope.ToLowerInvariant()) still has '$leftEntry' - it leads into the removed Git; remove it in Windows Settings - Environment variables (this step never edits PATH)."
    }
  }
  if ([IO.Directory]::Exists($Folder)) {
    $leftFiles = @(Get-ChildItem -LiteralPath $Folder -Recurse -File -Force -ErrorAction SilentlyContinue).Count
    if ($leftFiles -eq 0) {
      $emptyDirs = @(Get-ChildItem -LiteralPath $Folder -Recurse -Directory -Force -ErrorAction SilentlyContinue | Sort-Object { $_.FullName.Length } -Descending | ForEach-Object { $_.FullName }) + @($Folder)
      foreach ($emptyDir in $emptyDirs) { try { if (@([IO.Directory]::GetFileSystemEntries($emptyDir)).Count -eq 0) { [IO.Directory]::Delete($emptyDir) } } catch { } }
      if (-not [IO.Directory]::Exists($Folder)) { Log "Removed the empty folder $Folder" }
    } else {
      Log "$Folder is not empty: $leftFiles file(s) left - not removed by this step."
    }
  }
  [IO.File]::Delete($StateFile)
  if ([IO.File]::Exists($InstallerFile)) { [IO.File]::Delete($InstallerFile) }
  if ([IO.Directory]::Exists($InstallerDir) -and (@([IO.Directory]::GetFileSystemEntries($InstallerDir)).Count -eq 0)) { [IO.Directory]::Delete($InstallerDir) }
  Log "Removed: $(Get-L2GitShown $StateFile) and $(Get-L2GitShown $InstallerFile)"
}

function Invoke-L2GitInstall {
  param()
  $shownState = Get-L2GitShown $StateFile
  $record = Read-L2GitOwnRecord
  if ($record.Why -and ($record.Why -ne 'none')) { throw "the record of step 28 ($shownState) cannot be used: $($record.Why). Nothing was changed - if step 28 installed no Git here, remove that file and run this step again." }
  $ours = $null
  if (-not $record.Why) {
    $ours = $record.Data
    if ([string]$ours.user_sid -ne $UserSid) { throw "the record of step 28 ($shownState) was made by another Windows user (SID $($ours.user_sid)) - this step installs Git only for the user who runs it and leaves that record alone. Nothing was changed." }
    $ourDir = ([string]$ours.target_dir).TrimEnd('\')
    if ($ours.state -eq 'failed') { throw "the last install of step 28 into $ourDir failed (code $($ours.exit_code)) and left files there - run 28_git_undo.bat, then this step again. Nothing was changed." }
    # The installer of an earlier run is asked before its git.exe: while it runs, its files are not final.
    if (($ours.state -eq 'installing') -and (Test-L2GitInstallerAlive ([long]$ours.installer_pid) $InstallerFile ([string]$ours.started_utc))) {
      throw "the Git installer of an earlier run still runs (PID $($ours.installer_pid)) - wait until it ends, then run this step again: it reads the result. Nothing was changed."
    }
    $ourCheck = Get-L2GitCheck $ourDir ([string]$ours.version)
    if ($ourCheck.Ok) {
      $doneData = ConvertTo-L2GitRecordData $ours
      if (($ours.state -eq 'installing') -and (-not [string]$ours.git_exe_print)) {
        $doneData.git_exe_print = Get-L2GitFilePrint (Join-Path $ourDir 'cmd\git.exe')
        Log "The record of step 28 said installing without a print of git.exe (the installer of that run ended after its timeout) - the print now: $($doneData.git_exe_print)"
        Set-L2GitUninstallerFields $doneData $ourDir
      } else {
        $printRefusal = Get-L2GitPrintRefusal $ours $ourDir
        if ($printRefusal) { throw $printRefusal }
      }
      if ($ours.state -eq 'installing') {
        $doneData.state = 'installed'
        if (-not $doneData.finished_utc) { $doneData.finished_utc = & $NowUtc }
        Save-L2GitRecord $doneData
        Log "The record of step 28 said installing; $ourDir\cmd\git.exe answers $($ourCheck.Answer.Line) - the record is set to installed."
      }
      Write-L2GitNewWindow $ourDir
      return "Git $($ourCheck.Answer.Version) installed by this step answers ($ourDir\cmd\git.exe) - nothing to install"
    }
    if ($ourDir -ine $TargetDir) { throw "the record of step 28 ($shownState) is for the folder $ourDir, not $TargetDir. Nothing was changed - run this step with -TargetDir ""$ourDir"", or 28_git_undo.bat first." }
    Log "The record of step 28 ($($ours.state)): $ourDir\cmd\git.exe $($ourCheck.Why) - the install runs again."
  }

  # The git steps 01 / 23 and the wizard would use (Find-L2GitUsable of 28_git_find.ps1; the record of this step was judged above).
  $seenLines = New-Object 'System.Collections.Generic.List[string]'
  $usable = Find-L2GitUsable $StateFile $RegistryRoots $KnownDirs $MachinePath $UserPath @('step28') $seenLines
  foreach ($seenLine in $seenLines) { Log "Found $seenLine" }
  if ($usable) { return "Git $($usable.Version) answers ($($usable.Exe)) - nothing to install" }
  if (-not $ours) {
    $signs = @(Get-L2GitRegistered $TargetDir $RegistryRoots)
    if ($signs.Count -gt 0) {
      foreach ($sign in $signs) { Log "Git for Windows found: $($sign.What)$(if ($sign.Dir) { " ($($sign.Dir))" })" }
      $signDir = @($signs | Where-Object { $_.Dir } | ForEach-Object { $_.Dir }) | Select-Object -First 1
      if (-not $signDir) { $signDir = $signs[0].What }
      throw "Git for Windows is registered on this PC ($signDir), not by this step, but no git of it answers git --version. Step 28 does not touch that Git: repair it, or remove it via Windows Settings - Apps - Git, then run this step again. Nothing was changed."
    }
  }

  # Before the first change: not elevated, Windows, then the pinned installer.
  if ($AssumeElevated -or ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw "this window runs with administrator rights - the installer would then put Git for all users of this PC, not for you. Run this step without administrator rights (a usual window, or the button of the wizard), or install Git for Windows yourself. Nothing was downloaded."
  }
  $osVersion = [Environment]::OSVersion.Version
  if (($osVersion.Major -lt 10) -or (-not [Environment]::Is64BitOperatingSystem)) {
    throw "Git for Windows $PinnedShort needs Windows 10 or newer (64-bit); this PC has Windows $osVersion ($(if ([Environment]::Is64BitOperatingSystem) { '64-bit' } else { '32-bit' })). Nothing was downloaded."
  }
  $installer = Get-L2GitInstaller $InstallerUrl $InstallerSha256 $InstallerBytes $InstallerFile
  Write-L2GitSignature $installer

  $pathBefore = Write-L2GitPaths 'before'
  $configBefore = Get-L2GitConfigState 'before'
  $recordData = [ordered]@{ format = 1; state = 'installing'; version = $PinnedVersion; target_dir = $TargetDir; installer = (Get-L2GitShown $installer)
    sha256 = $InstallerSha256.ToLowerInvariant(); url = $InstallerUrl; user_sid = $UserSid; installer_pid = $null; started_utc = (& $NowUtc); finished_utc = $null
    exit_code = $null; machine_path_before = $pathBefore.Machine; user_path_before = $pathBefore.User; git_exe_print = $null; uninstaller = ''; uninstaller_print = '' }
  Save-L2GitRecord $recordData
  Log "Written before the installer: $shownState (state installing)"
  $installArgs = '/VERYSILENT /NORESTART /NOCANCEL /SP- /SUPPRESSMSGBOXES /DIR="' + $TargetDir + '" /LOG="' + $InstallLog + '" /o:PathOption=Cmd'
  Log "Running: ""$installer"" $installArgs"
  $started = Start-L2GitProc $installer $installArgs $false
  $recordData.installer_pid = $started.Proc.Id
  Save-L2GitRecord $recordData
  $run = Wait-L2GitProc $started ($TimeoutSec * 1000) $false
  if ($run.TimedOut) { throw "the Git installer did not end in $TimeoutSec s (PID $($run.Pid)); it was not stopped and the record stays 'installing' - when it ends, run this step again: it reads the result." }
  $recordData.exit_code = $run.Code
  $recordData.finished_utc = & $NowUtc
  $check = Get-L2GitCheck $TargetDir $PinnedVersion
  [void](Write-L2GitPaths 'after')
  $configAfter = Get-L2GitConfigState 'after'
  foreach ($configPath in $configBefore.Keys) {
    if ($configAfter[$configPath] -cne $configBefore[$configPath]) { Log "WARNING: the git config $configPath changed while the installer ran ($(if ($configBefore[$configPath]) { 'it was there' } else { 'it was not there' }), $(if ($configAfter[$configPath]) { 'now it is there' } else { 'now it is gone' })) - step 28 only reads it; look at it if git behaves otherwise." }
  }
  if (($run.Code -eq 0) -and $check.Ok) {
    $recordData.state = 'installed'
    $recordData.git_exe_print = Get-L2GitFilePrint (Join-Path $TargetDir 'cmd\git.exe')
    Set-L2GitUninstallerFields $recordData $TargetDir
    Save-L2GitRecord $recordData
    Log "The installer ended with code 0; $TargetDir\cmd\git.exe answers $($check.Answer.Line) - the record is set to installed (print of git.exe $($recordData.git_exe_print))."
    Write-L2GitNewWindow $TargetDir
    return "Git for Windows $PinnedShort ($($check.Answer.Line)) is installed in $TargetDir"
  }
  $leftExe = [IO.File]::Exists((Join-Path $TargetDir 'cmd\git.exe'))
  $leftUnins = @(Get-L2GitUninstallers $TargetDir).Count -gt 0
  if ((-not $leftExe) -and (-not $leftUnins)) {
    [IO.File]::Delete($StateFile)
    $endNote = 'Nothing was installed.'
  } else {
    # Files left: the record says 'failed' - the next run refuses until the undo, the undo knows what it may remove.
    $recordData.state = 'failed'
    $recordData.git_exe_print = Get-L2GitFilePrint (Join-Path $TargetDir 'cmd\git.exe')
    Set-L2GitUninstallerFields $recordData $TargetDir
    Save-L2GitRecord $recordData
    Log "The record of step 28 is set to failed (code $($run.Code), print of git.exe '$($recordData.git_exe_print)')."
    $endNote = 'A part may be installed: run 28_git_undo.bat, then this step again.'
  }
  $butPart = if ($run.Code -eq 0) { ", but $TargetDir\cmd\git.exe $($check.Why)" } else { '' }
  throw "the Git installer ended with code $($run.Code)$butPart, its log is $(Get-L2GitShown $InstallLog). $endNote"
}

function Invoke-L2GitUndo {
  param()
  $shownState = Get-L2GitShown $StateFile
  $record = Read-L2GitOwnRecord
  if ($record.Why -eq 'none') { return 'step 28 installed no Git here - nothing to undo. A Git you installed yourself is never removed by this step.' }
  if ($record.Why) { throw "the record of step 28 ($shownState) cannot be used: $($record.Why). Nothing was changed." }
  $ours = $record.Data
  if ([string]$ours.user_sid -ne $UserSid) { throw "the record of step 28 ($shownState) was made by another Windows user (SID $($ours.user_sid)), not by you (SID $UserSid) - step 28 removes only a Git it installed for you. Nothing was changed." }
  $ourDir = ([string]$ours.target_dir).TrimEnd('\')
  $ourVersion = [string]$ours.version
  $ourExe = Join-Path $ourDir 'cmd\git.exe'
  if (($ours.state -eq 'installing') -and (Test-L2GitInstallerAlive ([long]$ours.installer_pid) $InstallerFile ([string]$ours.started_utc))) {
    throw "the Git installer of an earlier run still runs (PID $($ours.installer_pid)) - wait until it ends, then run the undo again. Nothing was changed."
  }
  # Nothing of this Git is left (the uninstaller of an earlier undo ended its work after that undo gave up waiting): only the record
  # and the installer go.
  if ((-not [IO.File]::Exists($ourExe)) -and (@(Get-L2GitUninstallers $ourDir).Count -eq 0)) {
    Log "$ourExe and the uninstaller are not there - the uninstaller of an earlier undo finished its work after that undo ended."
    Remove-L2GitLeftovers $ourDir
    return "Git for Windows $PinnedShort removed from $ourDir"
  }
  if ($ours.state -eq 'failed') {
    # A failed install: git.exe may answer anything or be missing; what is there must be what the step recorded.
    if ([IO.File]::Exists($ourExe)) {
      $failedRefusal = Get-L2GitPrintRefusal $ours $ourDir
      if ($failedRefusal) { throw $failedRefusal }
    }
  } else {
    $ourCheck = Get-L2GitCheck $ourDir $ourVersion
    if (-not $ourCheck.Ok) { throw "$ourDir\cmd\git.exe $($ourCheck.Why), not the Git $ourVersion step 28 installed - the step removes only a Git it recognizes. Nothing was changed (the record stays); to remove a Git use Windows Settings - Apps." }
    if (($ours.state -eq 'installing') -and (-not [string]$ours.git_exe_print)) { throw "the record of step 28 ($shownState) says installing and has no print of $ourDir\cmd\git.exe yet (the installer of that run ended after its timeout) - run 28_git.bat first, it reads the result of that install; then the undo. Nothing was changed." }
    $undoRefusal = Get-L2GitPrintRefusal $ours $ourDir
    if ($undoRefusal) { throw $undoRefusal }
  }
  $busy = @(Get-Process -ErrorAction SilentlyContinue | Where-Object { $procPath = $null; try { $procPath = $_.Path } catch { }; $procPath -and $procPath.StartsWith($ourDir + '\', [StringComparison]::OrdinalIgnoreCase) })
  if ($busy.Count -gt 0) { throw "a program from $ourDir runs ($(($busy | ForEach-Object { "$($_.ProcessName) PID $($_.Id)" }) -join ', ')) - close it and run the undo again. Nothing was changed." }
  # The uninstaller: only a file right in the folder by the pattern with the print of the record - never a path of the record.
  $uninstallPrint = [string]$ours.uninstaller_print
  $uninstall = @(Get-L2GitUninstallers $ourDir | Where-Object { $uninstallPrint -and ((Get-L2GitFilePrint $_) -ceq $uninstallPrint) })
  if ($uninstall.Count -ne 1) { throw "the uninstaller step 28 recorded ('$($ours.uninstaller)') is not in $ourDir with its print - the step does not run another one. Remove this Git via Windows Settings - Apps - Git. Nothing was changed (the record stays)." }
  $undoArgs = '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART'
  Log "Running: ""$($uninstall[0])"" $undoArgs"
  $run = Invoke-L2GitProc $uninstall[0] $undoArgs ($TimeoutSec * 1000) $false $false
  if ($run.TimedOut) { throw "the Git uninstaller did not end in $TimeoutSec s (PID $($run.Pid)); it was not stopped and the record stays - when it ends, run the undo again." }
  if ($run.Code -ne 0) { throw "the Git uninstaller ended with code $($run.Code). The record stays; remove this Git via Windows Settings - Apps - Git if the undo says the same again." }
  # The uninstaller may finish its work in a copy of itself after it ended: cmd\git.exe is asked again for up to $GoneSec s.
  $goneClock = [Diagnostics.Stopwatch]::StartNew()
  while ([IO.File]::Exists($ourExe) -and ($goneClock.Elapsed.TotalSeconds -lt $GoneSec)) { Start-Sleep -Milliseconds 250 }
  if ([IO.File]::Exists($ourExe)) { throw "the Git uninstaller ended with code 0, but $ourExe is still there after $GoneSec s. The record stays; remove this Git via Windows Settings - Apps - Git." }
  Log "The uninstaller ended with code 0; $ourExe is gone ($([Math]::Round($goneClock.Elapsed.TotalSeconds, 1)) s)."
  Remove-L2GitLeftovers $ourDir
  return "Git for Windows $PinnedShort removed from $ourDir"
}

try {
  $Root = (Split-Path -Parent $PSScriptRoot).TrimEnd('\')
  $PinnedVersion = '2.56.1.windows.2'
  $PinnedShort = '2.56.1'
  $InstallerName = 'Git-2.56.1.2-64-bit.exe'
  $LogDir = Split-Path -Parent $LogFile
  $InstallLog = Join-Path $LogDir '28_git_install.log'
  $findScript = Join-Path $PSScriptRoot '28_git_find.ps1'
  if (-not [IO.File]::Exists($findScript)) { throw "setup\28_git_find.ps1 is not next to this step - the setup folder is incomplete; take the whole folder again (setup\23_update.bat). Nothing was changed." }
  . $findScript
  if (-not $TargetDir) { $TargetDir = Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'Programs\Git' }
  try { $TargetDir = [IO.Path]::GetFullPath($TargetDir).TrimEnd('\') } catch { throw "-TargetDir '$TargetDir' is not a folder path - $($_.Exception.GetBaseException().Message) Nothing was changed." }
  if (-not $StateFile) { $StateFile = Get-L2GitStatePath $PSScriptRoot }
  if (-not $InstallerDir) { $InstallerDir = Join-Path $Root 'backup\git' }
  try { $InstallerDir = [IO.Path]::GetFullPath($InstallerDir).TrimEnd('\') } catch { throw "-InstallerDir '$InstallerDir' is not a folder path - $($_.Exception.GetBaseException().Message) Nothing was changed." }
  $InstallerFile = Join-Path $InstallerDir $InstallerName
  $UserSid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
  $NowUtc = { (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ', [Globalization.CultureInfo]::InvariantCulture) }
  Log "Target folder: $TargetDir"
  if ($Undo) {
    $done = Invoke-L2GitUndo
    Log "`nSETUP 28 UNDO FINISHED: $done"
  } else {
    $done = Invoke-L2GitInstall
    Log "`nSETUP 28 FINISHED: $done"
  }
} catch {
  $reason = $_.Exception.Message
  if ($Undo) { Log "`nSETUP 28 UNDO FAILED: $reason" } else { Log "`nSETUP 28 FAILED: $reason" }
  exit 1
}
