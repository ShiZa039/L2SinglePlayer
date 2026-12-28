# Step 01: portable JDK 27 + Apache Ant, sparse clone of L2J Mobius (C6 Interlude only), build.
# JDK and Ant go to L2_Bot_Build\tools. Git: when none answers (setup\28_git_find.ps1) and the folder of the project is fine, step 28
# downloads MinGit (the portable Git, about 50 MB) into tools\git of the project, as JDK and Ant (14.12, owner's quiz) - nothing is
# installed outside the project folder any more. No admin rights needed. Does not touch global git config, MySQL or any passwords.
# 13.12: the core is the pinned commit of setup\01_core_pin.ps1; -CoreUrl / -CoreCommit only for the harness (empty - the pinned ones).
# -Fresh (28.12, ADR-2011): the sources of the core taken anew when the ones on the disk are broken. L2J_Mobius is renamed to
#  L2J_Mobius.old, then sections 3 and 4 as always. Done - the old folder is renamed to L2J_Mobius.gone and deleted. A failure (no internet,
#  a failed build) - what was downloaded goes away the same way and the old folder comes back. A run that was stopped (L2J_Mobius.old is
#  there): the next -Fresh throws away the unfinished L2J_Mobius, keeps the old one aside and starts anew; a run without the key that
#  has built the core deletes L2J_Mobius.old too (its L2J_Mobius is whole now). A failure before section 3 moves nothing. A core other
#  than the pinned one (kept by a plain run) becomes the pinned one - a NOTE line names both. server\ is not touched. While
#  step 09 has left its mark "the core does not fit" the switch of 01_core_pin.ps1 does the work - without the renames.
# For the harness (tools\setup_test\GitStepTest.ps1): -GitRegistryRoots / -GitKnownDirs / -GitMachinePath / -GitUserPath - the places
# where Git is looked for (see 28_git_find.ps1); without them the real ones.
param([string]$CoreUrl = '', [string]$CoreCommit = '', [string[]]$GitRegistryRoots = $null, [string[]]$GitKnownDirs = $null, $GitMachinePath = $null,
  $GitUserPath = $null, [switch]$Fresh)
# 'Continue': in Windows PowerShell 5.1 stderr of native tools (git, java) would otherwise abort the script.
$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

try {
$Root  = Split-Path -Parent $PSScriptRoot          # ...\L2_Bot_Build
$Tools = Join-Path $Root 'tools'
$Repo  = Join-Path $Root 'L2J_Mobius'
New-Item -ItemType Directory -Force -Path $Tools | Out-Null
function Step($t) { "`n===== $t ===== $(Get-Date -Format 'HH:mm:ss')" }
# Native tools run through cmd so their stderr never becomes a PowerShell error record.
function Run($cmdline) { cmd /c "$cmdline 2>&1"; $script:rc = $LASTEXITCODE }

# -Fresh: a core folder deleted under the name L2J_Mobius.gone - never a half-deleted L2J_Mobius or L2J_Mobius.old. rd: no 260 letters
# limit with \\?\, read-only files of git too, a link is not entered. $true - nothing of that name is left.
function Remove-L2CoreFolder {
  param([string]$FolderPath)
  $gonePath = "$Repo.gone"
  foreach ($gonePass in 1, 2) {
    if ([IO.Directory]::Exists($gonePath)) { cmd /c "rd /s /q `"\\?\$gonePath`" >nul 2>&1" }
    if ([IO.Directory]::Exists($gonePath)) { return $false }
    if (($gonePass -eq 1) -and [IO.Directory]::Exists($FolderPath)) { Move-L2CoreFolder $FolderPath $gonePath }
  }
  return $true
}
# A folder renamed; a program that has just ended or a virus scanner may hold a file for a moment - tried again for 10 s.
function Move-L2CoreFolder {
  param([string]$FromPath, [string]$ToPath)
  $moveUntil = (Get-Date).AddSeconds(10)
  while ($true) {
    try { [IO.Directory]::Move($FromPath, $ToPath); return }
    catch {
      if ((Get-Date) -ge $moveUntil) { throw "$FromPath could not be renamed to $(Split-Path -Leaf $ToPath) ($($_.Exception.GetBaseException().Message.Trim())) - close the programs that hold files in it (an editor, a folder window, a build) and run this step again" }
      Start-Sleep -Milliseconds 500
    }
  }
}
$OldRepo = "$Repo.old"
# Written into the old folder when the new core is built: it only waits to be deleted and never comes back.
$OldDone = Join-Path $OldRepo '.l2_replaced'
# This run works with L2J_Mobius.old (set by -Fresh in section 3): on a failure from there on the old sources come back.
$freshOn = $false

# ---------- 0. What would stop the install later - said now, before anything is downloaded ----------
# 30.11 (a user's log): no git on the PC - JDK and Ant were downloaded, then "'git' is not recognized" and a bare
# "git clone failed with exit code 1"; the project sat in "C:\Program Files (x86)\Lineage 2\..." - a path with spaces in a
# protected folder, while the README asks for a plain path.
Step "Checks"
$problems = @()
if ($Root -match '\s') { $problems += "The project folder has a space in its path: `"$Root`". Move the whole folder to a plain path, for example C:\L2SinglePlayer or D:\L2Offline." }
if ($Root -match '[^\x00-\x7F]') { $problems += "The project folder has non-English letters in its path: `"$Root`". Move it to a path of English letters only." }
if ($Root -match '(?i)\\Program Files') { $problems += "The project folder is inside Program Files - Windows protects it. Move it out, for example to C:\L2SinglePlayer." }
# 12.12 / 14.12 (owner's quiz): Git is looked for by setup\28_git_find.ps1 (PATH, the MinGit of the project tools\git\cmd, PATH of the
# machine and of the user, the registry, the known folders) - a Git found outside PATH of this process goes in front of it: a git of
# an entry of PATH with its own folder, the MinGit of the project, one of the registry or the known folders with its cmd folder only.
# None and no other problem: step 28 downloads MinGit into tools\git (its own process, no pipe: nothing it starts may hold this step),
# then Git is looked for again. Without the find file - the old probe of the command git.
$gitFindFile = Join-Path $PSScriptRoot '28_git_find.ps1'
$step28 = Join-Path $PSScriptRoot '28_git.ps1'
$gitSeen = $null
if (Test-Path -LiteralPath $gitFindFile -PathType Leaf) {
  . $gitFindFile
  $gitSeen = Use-L2GitInPath -RegistryRoots $GitRegistryRoots -KnownDirs $GitKnownDirs -MachinePath $GitMachinePath -UserPath $GitUserPath
  if ((-not $gitSeen) -and ($problems.Count -eq 0) -and (Test-Path -LiteralPath $step28 -PathType Leaf)) {
    "  Git not found - running step 28 (setup\28_git.ps1: MinGit, about 50 MB, into tools\git; its log setup\logs\28_git.log)"
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $step28
    "  step 28 ended with code $LASTEXITCODE"
    $gitSeen = Use-L2GitInPath -RegistryRoots $GitRegistryRoots -KnownDirs $GitKnownDirs -MachinePath $GitMachinePath -UserPath $GitUserPath
  }
  if ($gitSeen) { "  git found ($($gitSeen.Source)): $($gitSeen.Exe)$(if ($gitSeen.PathDir) { " - $($gitSeen.PathDir) put in front of PATH of this step" })" }
} else {
  cmd /c "git --version >nul 2>&1"
  if ($LASTEXITCODE -eq 0) { $gitSeen = 'path' }
}
if (-not $gitSeen) {
  if ($problems.Count -gt 0) { $problems += "Git is not installed (the server core is downloaded with it) - once the problems above are fixed, this step downloads MinGit into tools\git by step 28 (setup\28_git.bat, its log setup\logs\28_git.log)." }
  else { $problems += "Git is not installed (the server core is downloaded with it) and step 28 did not download MinGit into tools\git - the reason is at the end of setup\logs\28_git.log; run setup\28_git.bat, then this step again." }
}
if ($problems.Count -gt 0) {
  $problems | ForEach-Object { "  - $_" }
  throw "the install cannot go on: $($problems.Count) problem(s) above - fix them and run this step again. JDK, Ant and the server core were not downloaded."
}
"  git: " + (cmd /c "git --version 2>&1")
"  folder: $Root"

# ---------- 1. JDK 27 (portable, Eclipse Temurin early-access; Mobius build.xml requires source=27) ----------
Step "JDK 27"
$Jdk = Get-ChildItem $Tools -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $Jdk) {
  $zip = Join-Path $Tools 'jdk27.zip'
  "Downloading Temurin JDK 27 (early access)..."
  try {
    Invoke-WebRequest -ErrorAction Stop 'https://api.adoptium.net/v3/binary/latest/27/ga/windows/x64/jdk/hotspot/normal/eclipse' -OutFile $zip
    "Got GA build."
  } catch {
    Invoke-WebRequest -ErrorAction Stop 'https://api.adoptium.net/v3/binary/latest/27/ea/windows/x64/jdk/hotspot/normal/eclipse' -OutFile $zip
    "Got EA build."
  }
  Expand-Archive -ErrorAction Stop $zip -DestinationPath $Tools -Force
  Remove-Item $zip
  $Jdk = Get-ChildItem $Tools -Directory -Filter 'jdk-27*' | Select-Object -First 1
  if (-not $Jdk) { "Folders in tools:"; Get-ChildItem $Tools -Directory | Select-Object -ExpandProperty Name; throw "JDK 27 folder not found after unpacking" }
}
$env:JAVA_HOME = $Jdk.FullName
$env:PATH = "$($Jdk.FullName)\bin;$env:PATH"
Run 'java -version'

# ---------- 2. Apache Ant (portable) ----------
Step "Apache Ant"
$AntVer = '1.10.15'
$Ant = Join-Path $Tools "apache-ant-$AntVer"
if (-not (Test-Path $Ant)) {
  $zip = Join-Path $Tools 'ant.zip'
  "Downloading Ant $AntVer..."
  Invoke-WebRequest -ErrorAction Stop "https://archive.apache.org/dist/ant/binaries/apache-ant-$AntVer-bin.zip" -OutFile $zip
  Expand-Archive -ErrorAction Stop $zip -DestinationPath $Tools -Force
  Remove-Item $zip
}
$env:ANT_HOME = $Ant
$env:PATH = "$Ant\bin;$env:PATH"
Run 'ant -version'

# ---------- 3. L2J Mobius at the pinned commit (sparse, C6 Interlude only) ----------
# 13.12 (owner quiz): never the newest master - setup\01_core_pin.ps1 names the commit; an installed other core is switched only after
# step 09 failed on it (its mark setup\logs\09_core_unfit.txt).
Step "L2J Mobius core (pinned commit, C6 Interlude only)"
$pinScript = Join-Path $PSScriptRoot '01_core_pin.ps1'
if (-not (Test-Path -LiteralPath $pinScript -PathType Leaf)) { throw "setup\01_core_pin.ps1 not found - the setup folder is incomplete; update the project again (setup\23_update.bat) or take the whole folder." }
. $pinScript
if (-not $CoreUrl) { $CoreUrl = $L2CoreUrl }
if (-not $CoreCommit) { $CoreCommit = $L2CoreCommit }
if ($Fresh) {
  if ((Test-Path -LiteralPath (Get-L2CoreUnfitPath -LogsDir (Join-Path $PSScriptRoot 'logs'))) -and (-not [IO.Directory]::Exists($OldRepo))) {
    "  -Fresh: the mark setup\logs\09_core_unfit.txt is there - the core is switched below, L2J_Mobius is not set aside"
  } else {
    if ([IO.File]::Exists($OldDone) -and (-not (Remove-L2CoreFolder $OldRepo))) { throw "$Repo.gone (the sources before the last -Fresh) could not be deleted - close the programs that hold files in it, or delete that folder by hand, then run this step again. Nothing was changed." }
    $headWas = Get-L2CoreHead -RepoDir $(if ([IO.Directory]::Exists($OldRepo)) { $OldRepo } else { $Repo })
    if ($headWas -and ($headWas -ne $CoreCommit.ToLowerInvariant())) { "  NOTE: -Fresh: the server core was $headWas, it becomes the pinned $($CoreCommit.ToLowerInvariant())" }
    if ([IO.Directory]::Exists($OldRepo)) {
      $freshOn = $true
      "  -Fresh: a run that was stopped is finished - the unfinished L2J_Mobius goes away, the old one is in L2J_Mobius.old"
      if (-not (Remove-L2CoreFolder $Repo)) { throw "$Repo.gone could not be deleted - close the programs that hold files in it, or delete that folder by hand, then run this step again. The old sources are in L2J_Mobius.old." }
    } elseif ([IO.Directory]::Exists($Repo)) {
      if (-not (Remove-L2CoreFolder '')) { throw "$Repo.gone (left by an earlier run) could not be deleted - close the programs that hold files in it, or delete that folder by hand, then run this step again. Nothing was changed." }
      Move-L2CoreFolder $Repo $OldRepo
      $freshOn = $true
      "  -Fresh: L2J_Mobius is set aside as L2J_Mobius.old until the new one is built"
    }
  }
}
Sync-L2Core -Root $Root -CoreUrl $CoreUrl -CoreCommit $CoreCommit
Push-Location $Repo
"Top-level folders in repository:"
$dirs = cmd /c "git ls-tree -d --name-only HEAD"
$dirs
$C6 = $dirs | Where-Object { $_ -match 'Interlude' -and $_ -notmatch 'Classic' } | Select-Object -First 1
if (-not $C6) { throw "Interlude folder not found in repository - see list above." }
"Selected chronicle folder: $C6"
"HEAD commit: " + (cmd /c "git log -1 --format=%h_%cd --date=short")
Pop-Location

# ---------- 4. Build ----------
Step "ant build"
$C6Path = Join-Path $Repo $C6
"Build files in ${C6Path}:"
Get-ChildItem $C6Path -Filter 'build*.xml' | Select-Object -ExpandProperty Name
Push-Location $C6Path
$buildStart = (Get-Date).AddSeconds(-1)
$out = Run 'ant -f build.xml'
$out | Select-Object -Last 60
"ant exit code: $rc"
Pop-Location
"Build output:"
Get-ChildItem $C6Path -Recurse -Include *.zip -ErrorAction SilentlyContinue | Select-Object FullName, @{n='MB';e={[math]::Round($_.Length/1MB,1)}} | Format-Table -AutoSize | Out-String
# 02.12 (quiz): a failed Ant build is a failed step - the same checks as step 09 (exit code, then the build zip it deploys from).
if ($rc -ne 0) { throw "Ant build failed ($rc)" }
$zipPath = Join-Path $Repo 'build\L2J_Mobius_CT_0_Interlude.zip'
if (-not (Test-Path -LiteralPath $zipPath)) { throw "Ant build gave no $zipPath" }
# Review 02.12: step 01 does not delete an old zip first (step 09 does) - the zip must be written by this build.
if ((Get-Item -LiteralPath $zipPath).LastWriteTime -lt $buildStart) { throw "Ant build did not write $zipPath - the one there is from an earlier build" }

if ([IO.Directory]::Exists($OldRepo)) {
  # The core in its place is built from here on: a failure to delete the old one is only a warning. Without -Fresh too (28.12): what a
  # stopped -Fresh left aside must not replace this whole core at the next -Fresh.
  $freshOn = $false
  $oldGone = $false
  try { [IO.File]::WriteAllText($OldDone, "replaced`r`n"); $oldGone = Remove-L2CoreFolder $OldRepo } catch { "  $($_.Exception.Message)" }
  if ($oldGone) { "  the old sources (L2J_Mobius.old, set aside by -Fresh) are deleted" } else { "  WARNING: the old sources (L2J_Mobius.old or L2J_Mobius.gone) could not be deleted - delete them by hand; the new ones are in place" }
}

"`nSETUP 01 FINISHED"
} catch {
  $stepError = $_
  # -Fresh: the old sources come back; what was downloaded goes away.
  if ($freshOn -and [IO.Directory]::Exists($OldRepo) -and (-not [IO.File]::Exists($OldDone))) {
    Set-Location -LiteralPath $Root
    try {
      $newGone = Remove-L2CoreFolder $Repo
      if ([IO.Directory]::Exists($Repo)) { throw "$Repo.gone could not be deleted" }
      Move-L2CoreFolder $OldRepo $Repo
      "  -Fresh: the old L2J_Mobius is back in its place$(if (-not $newGone) { '; WARNING: L2J_Mobius.gone could not be deleted - delete it by hand' })"
    } catch { "  WARNING: the old L2J_Mobius could not be put back ($($_.Exception.Message)) - it is in L2J_Mobius.old; run this step with -Fresh again" }
  }
  "`nSETUP 01 FAILED: $($stepError.Exception.Message)"
  $stepError.ScriptStackTrace
  exit 1
}
