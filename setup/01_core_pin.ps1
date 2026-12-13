# The pinned L2J Mobius core (13.12, owner quiz 13.12): step 01 takes exactly this commit of the server core, never the newest master
# (13.12 Mobius changed RequestJoinParty.java - a new install cloned it and step 09 stopped at "[H2] anchor not found").
# This is the ONLY place of the project that names the core commit. A change of the core = this constant + the anchors of Apply-Hook
# in setup\09_build_bots.ps1 + "Verified API" in docs\STATUS.md + the hashes of tools\aggro_test.
# Dot-sourced by setup\01_setup.ps1 (Sync-L2Core: get or switch the core) and setup\09_build_bots.ps1 (the mark "the core does not fit").
# Only functions and the two constants below - no other statements, it never ends the script; every name carries the prefix L2Core (PowerShell names do
# not differ by case, and step 09 has many variables of its own).
# The mark "the core does not fit" - setup\logs\09_core_unfit.txt: a failed step 09 writes it when its hooks or its Ant build fail on a
# core other than the pinned one; only then step 01 switches an installed core. Lines: core_unfit, date, head, pinned, reason (anchor | ant).
$L2CoreCommit = 'a4c31517cd0c428783650e008e199f2ac42a8434'
$L2CoreUrl = 'https://gitlab.com/MobiusDevelopment/L2J_Mobius.git'

# A git command through cmd: its stderr never becomes a PowerShell error record (Windows PowerShell 5.1). Code and output lines.
function Invoke-L2CoreGit {
  param([string]$GitArgs)
  $coreGitOut = @(cmd /c "git $GitArgs 2>&1")
  return [pscustomobject]@{ Code = $LASTEXITCODE; Out = $coreGitOut }
}

# The first 8 characters of a commit (for the log lines).
function Get-L2CoreShort {
  param([string]$Sha)
  if ($Sha.Length -gt 8) { return $Sha.Substring(0, 8) }
  return $Sha
}

# The commit of the core tree: 40 hex characters, '' when there is no <RepoDir>\.git or HEAD cannot be read. Read through --git-dir,
# never git -C: a folder without .git inside a git project would give the project's commit.
function Get-L2CoreHead {
  param([string]$RepoDir)
  if (-not (Test-Path -LiteralPath (Join-Path $RepoDir '.git'))) { return '' }
  $coreHeadRun = Invoke-L2CoreGit "--git-dir=`"$(Join-Path $RepoDir '.git')`" rev-parse --verify -q `"HEAD^{commit}`""
  if ($coreHeadRun.Code -ne 0) { return '' }
  $coreHeadLine = "$(@($coreHeadRun.Out) | Select-Object -First 1)".Trim()
  if ($coreHeadLine -notmatch '^[0-9a-fA-F]{40}$') { return '' }
  return $coreHeadLine.ToLowerInvariant()
}

function Get-L2CoreUnfitPath {
  param([string]$LogsDir)
  return (Join-Path $LogsDir '09_core_unfit.txt')
}

# The mark as an object (Head / Pinned / Reason), $null when there is none. A broken file gives an object with an empty Head.
function Read-L2CoreUnfit {
  param([string]$LogsDir)
  $coreUnfitFile = Get-L2CoreUnfitPath -LogsDir $LogsDir
  if (-not (Test-Path -LiteralPath $coreUnfitFile -PathType Leaf)) { return $null }
  $coreUnfit = [pscustomobject]@{ Head = ''; Pinned = ''; Reason = '' }
  $coreUnfitText = ''
  try { $coreUnfitText = [IO.File]::ReadAllText($coreUnfitFile) } catch { return $coreUnfit }
  $coreUnfitLines = @($coreUnfitText -split '\r?\n')
  if ($coreUnfitLines[0].Trim() -ne 'core_unfit') { return $coreUnfit }
  foreach ($coreUnfitLine in $coreUnfitLines) {
    $coreUnfitPair = $coreUnfitLine -split "`t", 2
    if ($coreUnfitPair.Count -ne 2) { continue }
    $coreUnfitValue = $coreUnfitPair[1].Trim()
    switch ($coreUnfitPair[0].Trim()) {
      'head' { if ($coreUnfitValue -match '^[0-9a-fA-F]{40}$') { $coreUnfit.Head = $coreUnfitValue.ToLowerInvariant() } }
      'pinned' { if ($coreUnfitValue -match '^[0-9a-fA-F]{40}$') { $coreUnfit.Pinned = $coreUnfitValue.ToLowerInvariant() } }
      'reason' { $coreUnfit.Reason = $coreUnfitValue }
    }
  }
  return $coreUnfit
}

function Save-L2CoreUnfit {
  param([string]$LogsDir, [string]$Head, [string]$Pinned, [string]$Reason)
  if (-not (Test-Path -LiteralPath $LogsDir)) { New-Item -ItemType Directory -Force -Path $LogsDir -ErrorAction Stop | Out-Null }
  $coreUnfitBody = "core_unfit`r`ndate`t$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')`r`nhead`t$Head`r`npinned`t$Pinned`r`nreason`t$Reason`r`n"
  [IO.File]::WriteAllText((Get-L2CoreUnfitPath -LogsDir $LogsDir), $coreUnfitBody, (New-Object System.Text.UTF8Encoding($false)))
}

# Throws when the mark is there and could not be removed.
function Remove-L2CoreUnfit {
  param([string]$LogsDir)
  $coreUnfitFile = Get-L2CoreUnfitPath -LogsDir $LogsDir
  if (-not (Test-Path -LiteralPath $coreUnfitFile)) { return }
  try { Remove-Item -LiteralPath $coreUnfitFile -Force -ErrorAction Stop }
  catch { throw "Cannot remove the mark $coreUnfitFile - $($_.Exception.Message); delete it by hand, then run this step again." }
  if (Test-Path -LiteralPath $coreUnfitFile) { throw "The mark $coreUnfitFile is still there - delete it by hand, then run this step again." }
}

# The rule "the mark of the database" (idempotent): while the mark "the core does not fit" is there and no bots were ever built on
# server\ (no server\game\data\aibots), the database schema came from another core - step 02 must import it anew. Its own mark
# server\setup_state\db_schema_incomplete.txt (the form of Save-L2SchemaMark in setup\02_database.ps1) makes it do so. Nothing is
# created under server\game (step 02 would not unpack the server then). Output: the log lines.
function Set-L2CoreSchemaMark {
  param([string]$ServerDir, [string]$LogsDir, [string]$OtherHead)
  if (-not (Test-Path -LiteralPath (Get-L2CoreUnfitPath -LogsDir $LogsDir))) { return }
  if (Test-Path -LiteralPath (Join-Path $ServerDir 'game\data\aibots')) {
    "  bots were built on server\ already - server\ and the database are kept as they are"
    return
  }
  $coreSchemaFile = Join-Path $ServerDir 'setup_state\db_schema_incomplete.txt'
  if (Test-Path -LiteralPath $coreSchemaFile -PathType Leaf) {
    "  the mark $coreSchemaFile is there already - step 2 imports the database schema anew"
    return
  }
  $coreSchemaDir = Split-Path -Parent $coreSchemaFile
  if (-not (Test-Path -LiteralPath $coreSchemaDir)) { New-Item -ItemType Directory -Force -Path $coreSchemaDir -ErrorAction Stop | Out-Null }
  $coreSchemaText = "db_schema_incomplete`r`ndate`t$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')`r`nfailed_files`t0`r`nreason`tschema imported from another Mobius core $(Get-L2CoreShort $OtherHead)`r`n"
  [IO.File]::WriteAllText($coreSchemaFile, $coreSchemaText, (New-Object System.Text.UTF8Encoding($false)))
  "  mark left: $coreSchemaFile - step 2 imports the database schema anew (it came from another core)"
}

# origin of the core tree points at $CoreUrl (added when missing).
function Set-L2CoreOrigin {
  param([string]$RepoDir, [string]$CoreUrl)
  $coreOriginRun = Invoke-L2CoreGit "-C `"$RepoDir`" remote get-url origin"
  if ($coreOriginRun.Code -eq 0) { $coreOriginRun = Invoke-L2CoreGit "-C `"$RepoDir`" remote set-url origin `"$CoreUrl`"" }
  else { $coreOriginRun = Invoke-L2CoreGit "-C `"$RepoDir`" remote add origin `"$CoreUrl`"" }
  if ($coreOriginRun.Code -ne 0) { throw "git could not set the address of the core in $RepoDir (git exit code $($coreOriginRun.Code)): $((@($coreOriginRun.Out) | Select-Object -Last 3) -join ' | ')" }
}

# Only the objects of the pinned commit (no blobs: they come at the checkout of the chronicle folder). FETCH_HEAD = the commit.
function Invoke-L2CoreFetch {
  param([string]$RepoDir, [string]$CoreUrl, [string]$CoreCommit)
  $coreFetchRun = Invoke-L2CoreGit "-C `"$RepoDir`" -c protocol.version=2 fetch --depth 1 --filter=blob:none origin $CoreCommit"
  if ($coreFetchRun.Code -ne 0) {
    $coreFetchTail = (@($coreFetchRun.Out) | Where-Object { "$_".Trim() } | Select-Object -Last 4) -join ' | '
    throw "the server core $(Get-L2CoreShort $CoreCommit) could not be downloaded from $CoreUrl (git exit code $($coreFetchRun.Code)) - check the internet connection and run this step again; if it repeats, tell the project's author. git said: $coreFetchTail"
  }
}

# HEAD of the core tree must be the pinned commit now.
function Assert-L2CoreHead {
  param([string]$RepoDir, [string]$CoreCommit)
  $coreHeadNow = Get-L2CoreHead -RepoDir $RepoDir
  if ($coreHeadNow -ne $CoreCommit.ToLowerInvariant()) { throw "the core tree $RepoDir is at '$(Get-L2CoreShort $coreHeadNow)' after the checkout, not at the pinned $(Get-L2CoreShort $CoreCommit) - run this step again; if it repeats, tell the project's author." }
}

# While the mark "the core does not fit" is there: server\game without server\game\data\aibots is the server of another core (no bots
# were ever built on it) - it is set aside.
function Test-L2CoreServerOther {
  param([string]$ServerDir)
  return ((Test-Path -LiteralPath (Join-Path $ServerDir 'game')) -and (-not (Test-Path -LiteralPath (Join-Path $ServerDir 'game\data\aibots'))))
}

# The Login / Game server must be stopped before server\ is renamed (the same test as step 09).
function Assert-L2CoreServerStopped {
  param()
  $coreRunning = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match 'GameServer\.jar|LoginServer\.jar' }
  if ($coreRunning) { throw "Server is running (java pid $($coreRunning.ProcessId -join ', ')). Close the Login and Game server windows and run again - nothing was changed." }
}

# server\ renamed to backup\server_other_core_<time> in one operation (nothing deleted). Output: the log lines.
function Move-L2CoreServerAside {
  param([string]$Root, [string]$ServerDir)
  $coreBackup = Join-Path $Root 'backup'
  if (-not (Test-Path -LiteralPath $coreBackup)) { New-Item -ItemType Directory -Force -Path $coreBackup -ErrorAction Stop | Out-Null }
  $coreAside = Join-Path $coreBackup ('server_other_core_' + (Get-Date -Format 'yyyyMMdd_HHmmss'))
  try { [IO.Directory]::Move($ServerDir, $coreAside) }
  catch { throw "server\ could not be set aside to $coreAside ($($_.Exception.Message)) - close the programs that hold files in server\ and run this step again; the core and the mark are not changed." }
  "  server\ of the other core set aside (renamed, nothing deleted): $coreAside"
  "  its geodata is in $coreAside\game\data\geodata - step 3 puts it in place again from geodata_src"
}

# The end of the mark when the tree is at the pinned commit already: the server of another core set aside, the database mark, the mark
# removed last. Output: the log lines.
function Complete-L2CoreUnfit {
  param([string]$Root, [string]$ServerDir, [string]$LogsDir, [string]$OtherHead)
  if (Test-L2CoreServerOther -ServerDir $ServerDir) {
    Assert-L2CoreServerStopped
    Move-L2CoreServerAside -Root $Root -ServerDir $ServerDir
  }
  Set-L2CoreSchemaMark -ServerDir $ServerDir -LogsDir $LogsDir -OtherHead $OtherHead
  Remove-L2CoreUnfit -LogsDir $LogsDir
  "  mark removed: setup\logs\09_core_unfit.txt"
}

# Section 3 of step 01: the core tree L2J_Mobius at the pinned commit. Gives log lines; a stop is a throw with what to do.
#  a) no tree (or a tree whose HEAD cannot be read - a broken earlier try, or L2J_Mobius deleted by hand): a sparse partial download of
#     exactly the pinned commit; with the mark: the server must be stopped first when server\ is of another core, and after the checkout
#     Complete-L2CoreUnfit (server\ set aside, the database mark, the mark removed);
#  b) the pinned commit, no mark: nothing to do;
#  c) the pinned commit with the mark (an old one or a switch that stopped after its checkout): Complete-L2CoreUnfit;
#  d) another commit without the mark: kept - the bots were built on it;
#  e) another commit with a mark of an older tree: the mark goes, the tree is kept;
#  f) another commit with its mark (step 09 failed on it): the switch - server\ set aside to backup\ when no bots were ever built on it,
#     the database mark, old build zips and the module copy removed, the checkout; the mark is removed last (it is the journal of the switch).
function Sync-L2Core {
  param([string]$Root, [string]$CoreUrl, [string]$CoreCommit)
  if ($CoreCommit -notmatch '^[0-9a-fA-F]{40}$') { throw "the pinned core commit '$CoreCommit' is not a full commit id (40 hex characters) - setup\01_core_pin.ps1 is broken; update the project again." }
  $CoreCommit = $CoreCommit.ToLowerInvariant()
  $coreRepo = Join-Path $Root 'L2J_Mobius'
  $coreServer = Join-Path $Root 'server'
  $coreLogs = Join-Path $Root 'setup\logs'
  $corePin8 = Get-L2CoreShort $CoreCommit
  $coreHeadWas = Get-L2CoreHead -RepoDir $coreRepo
  $coreMark = Read-L2CoreUnfit -LogsDir $coreLogs

  if (-not $coreHeadWas) {
    # a) The fresh path: every command can be repeated after a broken try.
    "  downloading the server core $corePin8 (the one this project is built for) from $CoreUrl"
    if (@(Get-ChildItem -LiteralPath $coreRepo -Force -ErrorAction SilentlyContinue | Where-Object { $_.Name -ne '.git' }).Count -gt 0) {
      "  WARNING: L2J_Mobius has files, but git cannot read its commit - its core files are replaced by the pinned core $corePin8"
    }
    $coreFreshOther = Test-L2CoreServerOther -ServerDir $coreServer
    # With the mark the server of another core is set aside after the checkout - a running server stops the step now, before any change.
    if ($coreMark -and $coreFreshOther) { Assert-L2CoreServerStopped }
    if ((-not $coreMark) -and $coreFreshOther) {
      "  WARNING: server\ was unpacked before this core was downloaded - if it came from another core, delete server\ and run step 2 with -Reimport"
    }
    New-Item -ItemType Directory -Force -Path $coreRepo | Out-Null
    $coreRun = Invoke-L2CoreGit "init -q `"$coreRepo`""
    if ($coreRun.Code -ne 0) { throw "git init failed in $coreRepo (git exit code $($coreRun.Code)): $((@($coreRun.Out) | Select-Object -Last 3) -join ' | ')" }
    Set-L2CoreOrigin -RepoDir $coreRepo -CoreUrl $CoreUrl
    foreach ($coreSetting in 'remote.origin.promisor true', 'remote.origin.partialclonefilter blob:none') {
      $coreRun = Invoke-L2CoreGit "-C `"$coreRepo`" config --local $coreSetting"
      if ($coreRun.Code -ne 0) { throw "git config $coreSetting failed in $coreRepo (git exit code $($coreRun.Code))" }
    }
    Invoke-L2CoreFetch -RepoDir $coreRepo -CoreUrl $CoreUrl -CoreCommit $CoreCommit
    $coreDirs = @((Invoke-L2CoreGit "-C `"$coreRepo`" ls-tree -d --name-only FETCH_HEAD").Out)
    $coreChron = $coreDirs | Where-Object { ($_ -match 'Interlude') -and ($_ -notmatch 'Classic') } | Select-Object -First 1
    if (-not $coreChron) { throw "Interlude folder not found in the core $corePin8 - folders: $($coreDirs -join ', ')" }
    "  chronicle folder: $coreChron"
    $coreRun = Invoke-L2CoreGit "-C `"$coreRepo`" sparse-checkout set `"$coreChron`""
    if ($coreRun.Code -ne 0) { throw "git sparse-checkout failed in $coreRepo (git exit code $($coreRun.Code)): $((@($coreRun.Out) | Select-Object -Last 3) -join ' | ')" }
    # The insurance: without the sparse setting the checkout would put every chronicle of Mobius on the disk.
    $coreSparseRun = Invoke-L2CoreGit "-C `"$coreRepo`" config --get core.sparseCheckout"
    $coreSparse = "$(@($coreSparseRun.Out) | Select-Object -First 1)".Trim()
    if ($coreSparse -ne 'true') { throw "git did not switch on the sparse checkout in $coreRepo (core.sparseCheckout = '$coreSparse') - nothing was checked out; tell the project's author." }
    # --force: HEAD cannot be read here (nothing to lose); an index left by an older tree would stop a plain checkout ("would be overwritten").
    $coreFreshRun = Invoke-L2CoreGit "-C `"$coreRepo`" checkout -q --force --detach FETCH_HEAD"
    if ($coreFreshRun.Code -ne 0) { throw "git checkout of the core $corePin8 failed in $coreRepo (git exit code $($coreFreshRun.Code)): $((@($coreFreshRun.Out) | Select-Object -Last 3) -join ' | '); if it repeats, delete the folder L2J_Mobius and run this step again." }
    Assert-L2CoreHead -RepoDir $coreRepo -CoreCommit $CoreCommit
    "  core $corePin8 downloaded and checked out"
    if ($coreMark) {
      $coreFreshHead = $coreMark.Head
      if (-not $coreFreshHead) { $coreFreshHead = 'unknown' }
      Complete-L2CoreUnfit -Root $Root -ServerDir $coreServer -LogsDir $coreLogs -OtherHead $coreFreshHead
    }
  } elseif ($coreHeadWas -eq $CoreCommit) {
    if ($coreMark) {
      # c) A mark left over (an old one or a switch that stopped after its checkout): server\ of another core set aside, the database
      #    rule, then the mark goes.
      "  core $corePin8 is in place; the mark setup\logs\09_core_unfit.txt is left from an earlier run - finishing it"
      $coreOther = $coreMark.Head
      if (-not $coreOther) { $coreOther = 'unknown' }
      Complete-L2CoreUnfit -Root $Root -ServerDir $coreServer -LogsDir $coreLogs -OtherHead $coreOther
    }
    "  core $corePin8 - the one this project is built for"
  } elseif (-not $coreMark) {
    # d) Another core, no mark: kept.
    "  core $(Get-L2CoreShort $coreHeadWas) is not the pinned $corePin8 - kept (the bots were built on it); if step 4 says the core does not fit, run this step again"
  } elseif ($coreMark.Head -ne $coreHeadWas) {
    # e) The mark is of another tree (changed by hand): it goes, the tree stays.
    Remove-L2CoreUnfit -LogsDir $coreLogs
    "  the mark setup\logs\09_core_unfit.txt named another core tree ('$(Get-L2CoreShort $coreMark.Head)') - removed; core $(Get-L2CoreShort $coreHeadWas) kept"
  } else {
    # f) The switch. The mark is the journal of the operation - removed last.
    "  core $(Get-L2CoreShort $coreHeadWas) did not fit the bots (setup\logs\09_core_unfit.txt) - switching to the pinned $corePin8"
    "  the core before the switch: $coreHeadWas (to go back by hand: git -C L2J_Mobius reflog shows it too)"
    $coreSetAside = Test-L2CoreServerOther -ServerDir $coreServer
    if ($coreSetAside) { Assert-L2CoreServerStopped }
    Set-L2CoreOrigin -RepoDir $coreRepo -CoreUrl $CoreUrl
    Invoke-L2CoreFetch -RepoDir $coreRepo -CoreUrl $CoreUrl -CoreCommit $CoreCommit
    if ($coreSetAside) { Move-L2CoreServerAside -Root $Root -ServerDir $coreServer }
    Set-L2CoreSchemaMark -ServerDir $coreServer -LogsDir $coreLogs -OtherHead $coreHeadWas
    foreach ($coreOldZip in @(Get-ChildItem -LiteralPath (Join-Path $coreRepo 'build') -File -ErrorAction SilentlyContinue | Where-Object { ($_.Name -like '*.zip') -or ($_.Name -like 'zip*.tmp') })) {
      try { Remove-Item -LiteralPath $coreOldZip.FullName -Force -ErrorAction Stop }
      catch { throw "Cannot delete $($coreOldZip.FullName) (open in another program?) - close it or delete it by hand, then run this step again." }
      "  removed old build $($coreOldZip.Name)"
    }
    $coreModule = Join-Path $coreRepo 'L2J_Mobius_CT_0_Interlude\java\org\l2jmobius\gameserver\aibots'
    if (Test-Path -LiteralPath $coreModule) {
      try { Remove-Item -LiteralPath $coreModule -Recurse -Force -ErrorAction Stop }
      catch { throw "Cannot delete the module copy $coreModule - $($_.Exception.Message); close the programs that hold it and run this step again." }
      "  removed the module copy in the core tree (step 4 copies it again)"
    }
    $coreRun = Invoke-L2CoreGit "-C `"$coreRepo`" checkout -q --force --detach FETCH_HEAD"
    if ($coreRun.Code -ne 0) { throw "git checkout of the core $corePin8 failed in $coreRepo (git exit code $($coreRun.Code)): $((@($coreRun.Out) | Select-Object -Last 3) -join ' | ') - run this step again." }
    Assert-L2CoreHead -RepoDir $coreRepo -CoreCommit $CoreCommit
    Remove-L2CoreUnfit -LogsDir $coreLogs
    "  core switched $(Get-L2CoreShort $coreHeadWas) -> $corePin8; run step 2 (database) and step 4 (bots) again"
  }

  # Repo-local identity only (home account). Global config is never touched.
  foreach ($coreIdentity in 'user.name L2SinglePlayer', 'user.email l2singleplayer@users.noreply.github.com') {
    $null = Invoke-L2CoreGit "-C `"$coreRepo`" config --local $coreIdentity"
  }
}
