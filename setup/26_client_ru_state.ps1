# Step 26 (ADR-0043, addendum 16.12; owner's decision 16.12: the wizard has a button of Russian chat in step 7 "Client"): the state of
# the Russian chat patch of the game client - read by setup\00_wizard.ps1 (dot-sourced; functions only, no top-level code). Only reads,
# writes nothing, never throws to the window; the patch and its undo are setup\26_client_ru.ps1 (its signs of "stock" / "patched" are
# repeated here: when step 26 changes them, this file changes too - tools\client_ru_test\ClientRuTest.ps1 runs both on the same clients).
#  - Get-L2ClientRuBytes: the length of a file and some of its bytes, with shared access (the game or an antivirus may hold it);
#  - Get-L2ClientRuIni: what Localization.ini (Lineage2Ver111) says, read as step 26 reads it; throws as it does;
#  - Get-L2ClientRuCopies: the originals in client\backups\ru_font - each none / good / bad. Step 26 never checks them: its undo puts
#    them back as they are, its patch keeps a copy that is there already - a spoiled nwindow.dll put back would kill the client;
#  - Get-L2ClientRuState -ClientDir -RootDir: @{ State; Why; Changed; Backup; BadCopies; ReadOnly }:
#      patched  - nwindow.dll patched, the ini Russian, both .gly tables and the font texture are in the client;
#      need     - nwindow.dll and the ini are stock, the texture is in the client or in client_ru_patch\systextures of the project;
#      partial  - some of it is done, step 26 does the rest;
#      notex    - not done in full and no texture in either place (step 26 refuses);
#      unknown  - other bytes in nwindow.dll, or an ini neither Russian nor with the stock lines (step 26 refuses; Why - the reason);
#      nofile   - no nwindow.dll or no Localization.ini;  bad - a file cannot be read, or the project has no .gly tables (Why).
#    Changed - nwindow.dll or the ini is not the original now; Backup - both copies of the originals are good (the undo needs them);
#    BadCopies / ReadOnly (need, partial) - of the files step 26 has still to write: the spoiled copies, the read-only files;
#  - Get-L2ClientRuView: the same, kept in $script:RuMemo of the window while the files are the same;
#  - Test-L2ClientRuGame: a game runs, by the sign of step 26 (any process l2, not only the one of this client);
#  - Get-L2ClientRuPart: the lines and buttons of the wizard (T and New-L2Action of 00_wizard_steps.ps1, its $Setup).

# @{ Length; Bytes }: $Count bytes from $Offset (all of the file when $Count is -1; fewer when the file is shorter).
function Get-L2ClientRuBytes {
  param([string]$FilePath, [long]$Offset = 0, [long]$Count = -1)
  $stream = $null
  try {
    $stream = New-Object IO.FileStream($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
    $fileLength = [long]$stream.Length
    $want = [math]::Max([long]0, $fileLength - $Offset)
    if ($Count -ge 0) { $want = [math]::Min($want, $Count) }
    $buffer = New-Object byte[] $want
    [void]$stream.Seek($Offset, [IO.SeekOrigin]::Begin)
    $got = 0
    while ($got -lt $want) {
      $portion = $stream.Read($buffer, $got, $want - $got)
      if ($portion -le 0) { throw "$(Split-Path -Leaf $FilePath) became shorter while it was read" }
      $got += $portion
    }
    return @{ Length = $fileLength; Bytes = $buffer }
  } finally { if ($stream) { $stream.Dispose() } }
}

# @{ Russian; Missing } of the bytes of a Localization.ini: the Russian font set is there; the first of the 4 stock lines that is not
# there ('' - all are). Lineage2Ver111: 28-byte UTF-16 header, body XOR 0xAC (cp1252), 20-byte tail (0, a, b, crc32 of the rest, 0).
function Get-L2ClientRuIni {
  param([byte[]]$Data, [string]$Leaf = 'Localization.ini')
  $total = $Data.Length
  if ($total -lt 48) { throw "$Leaf is too short for a Lineage2Ver111 file ($total bytes)" }
  if ([Text.Encoding]::Unicode.GetString($Data, 0, 28) -cne 'Lineage2Ver111') { throw "$Leaf is not a Lineage2Ver111 file" }
  if (([BitConverter]::ToUInt32($Data, $total - 20) -ne 0) -or ([BitConverter]::ToUInt32($Data, $total - 4) -ne 0)) { throw "$Leaf has an unexpected tail" }
  $crcTable = New-Object uint32[] 256
  for ($i = 0; $i -lt 256; $i++) {
    $cell = [uint32]$i
    for ($k = 0; $k -lt 8; $k++) {
      if (($cell -band 1) -ne 0) { $cell = [uint32](3988292384 -bxor ($cell -shr 1)) } else { $cell = [uint32]($cell -shr 1) }
    }
    $crcTable[$i] = $cell
  }
  $sum = [uint32]::MaxValue
  for ($i = 0; $i -lt ($total - 20); $i++) { $sum = [uint32]($crcTable[($sum -bxor $Data[$i]) -band 0xFF] -bxor ($sum -shr 8)) }
  if ([uint32]($sum -bxor [uint32]::MaxValue) -ne [BitConverter]::ToUInt32($Data, $total - 8)) { throw "$Leaf has a wrong CRC in its tail" }
  $body = New-Object byte[] ($total - 48)
  for ($i = 0; $i -lt $body.Length; $i++) { $body[$i] = $Data[28 + $i] -bxor 0xAC }
  $iniText = [Text.Encoding]::GetEncoding(1252).GetString($body)
  $missing = ''
  foreach ($stockLine in 'English_Font=L2Font-e.SmallFont-e', 'English_Glyph=SmallFont-e.gly', 'English_Font2=L2Font-e.LargeFont-e', 'English_Glyph2=LargeFont-e.gly') {
    if (-not $iniText.Contains($stockLine)) { $missing = $stockLine; break }
  }
  return @{ Russian = $iniText.Contains('L2Font-r.SmallFont-r'); Missing = $missing }
}

# @{ Dll; Ini }, each 'none' / 'good' / 'bad' by the content. A copy that cannot be read now (held by a program) is not "bad" - the
# window would tell the user to delete it: the error goes up, the whole state is "bad" until the next refresh.
function Get-L2ClientRuCopies {
  param([string]$ClientDir, [long]$DllLength)
  $copies = @{ Dll = 'none'; Ini = 'none' }
  $keptDll = Join-Path $ClientDir 'backups\ru_font\nwindow.dll'
  $keptIni = Join-Path $ClientDir 'backups\ru_font\Localization.ini'
  if (Test-Path -LiteralPath $keptDll) {
    $kept = Get-L2ClientRuBytes -FilePath $keptDll -Offset (0x18FCB - 2) -Count 6
    $copies.Dll = 'bad'
    if (($kept.Length -eq $DllLength) -and ([BitConverter]::ToString($kept.Bytes) -ceq '81-FB-81-00-00-00')) { $copies.Dll = 'good' }
  }
  if (Test-Path -LiteralPath $keptIni) {
    $keptBytes = (Get-L2ClientRuBytes -FilePath $keptIni).Bytes
    $copies.Ini = 'bad'
    try {
      $keptSays = Get-L2ClientRuIni -Data $keptBytes
      if ((-not $keptSays.Russian) -and (-not $keptSays.Missing)) { $copies.Ini = 'good' }
    } catch { }
  }
  return $copies
}

function Get-L2ClientRuState {
  param([string]$ClientDir, [string]$RootDir)
  $seen = @{ State = 'bad'; Why = ''; Changed = $false; Backup = $false; BadCopies = @(); ReadOnly = @() }
  try {
    $dllFile = Join-Path $ClientDir 'system\nwindow.dll'
    $iniFile = Join-Path $ClientDir 'system\Localization.ini'
    foreach ($needed in $dllFile, $iniFile) {
      if (-not (Test-Path -LiteralPath $needed)) { $seen.State = 'nofile'; $seen.Why = "no $needed"; return $seen }
    }
    # nwindow.dll: the opcode 81 FB and the number after it (file offset 0x18FCB) - 81 00 00 00 stock, FF FF FF FF patched.
    $filter = Get-L2ClientRuBytes -FilePath $dllFile -Offset (0x18FCB - 2) -Count 6
    if ($filter.Bytes.Length -lt 6) { throw "nwindow.dll is too short ($($filter.Length) bytes)" }
    $filterHex = [BitConverter]::ToString($filter.Bytes)
    $dllState = 'unknown'
    if ($filterHex -ceq '81-FB-81-00-00-00') { $dllState = 'stock' }
    if ($filterHex -ceq '81-FB-FF-FF-FF-FF') { $dllState = 'patched' }
    $iniSays = Get-L2ClientRuIni -Data (Get-L2ClientRuBytes -FilePath $iniFile).Bytes
    # What step 26 refuses for good: the files of another client build.
    if ($dllState -eq 'unknown') { $seen.State = 'unknown'; $seen.Why = 'nwindow.dll has unexpected bytes at 0x18FCB, it is not the stock NA Interlude build'; return $seen }
    if ((-not $iniSays.Russian) -and $iniSays.Missing) { $seen.State = 'unknown'; $seen.Why = "Localization.ini has no line '$($iniSays.Missing)', its [English] section is not the stock one"; return $seen }
    $seen.Changed = ($dllState -eq 'patched') -or $iniSays.Russian
    $copies = Get-L2ClientRuCopies -ClientDir $ClientDir -DllLength $filter.Length
    $seen.Backup = ($copies.Dll -eq 'good') -and ($copies.Ini -eq 'good')
    $tables = @('SmallFont-r.gly', 'LargeFont-r.gly')
    $tablesHere = @($tables | Where-Object { Test-Path -LiteralPath (Join-Path (Join-Path $ClientDir 'system') $_) }).Count
    $textureHere = Test-Path -LiteralPath (Join-Path $ClientDir 'systextures\l2font-r.utx')
    if (($dllState -eq 'patched') -and $iniSays.Russian -and ($tablesHere -eq $tables.Count) -and $textureHere) { $seen.State = 'patched'; return $seen }
    if ((-not $textureHere) -and (-not (Test-Path -LiteralPath (Join-Path $RootDir 'client_ru_patch\systextures\l2font-r.utx')))) { $seen.State = 'notex'; return $seen }
    # Step 26 copies the tables from the project at every run.
    foreach ($table in $tables) {
      $tableSource = Join-Path (Join-Path $RootDir 'tools\client_ru_font\files') $table
      if (-not (Test-Path -LiteralPath $tableSource)) { throw "no $tableSource, the project folder is incomplete" }
    }
    # The files step 26 has still to write: a spoiled copy would stay as it is (the original lost), a read-only file stops it half-way.
    if ($dllState -eq 'stock') {
      if ($copies.Dll -eq 'bad') { $seen.BadCopies += (Join-Path $ClientDir 'backups\ru_font\nwindow.dll') }
      if ((Get-Item -LiteralPath $dllFile -Force).IsReadOnly) { $seen.ReadOnly += $dllFile }
    }
    if (-not $iniSays.Russian) {
      if ($copies.Ini -eq 'bad') { $seen.BadCopies += (Join-Path $ClientDir 'backups\ru_font\Localization.ini') }
      if ((Get-Item -LiteralPath $iniFile -Force).IsReadOnly) { $seen.ReadOnly += $iniFile }
    }
    if ($seen.Changed) { $seen.State = 'partial' } else { $seen.State = 'need' }
  } catch {
    $cause = $_.Exception
    while ($cause.InnerException) { $cause = $cause.InnerException }
    $seen.State = 'bad'
    $seen.Why = "$($cause.Message)".Trim().TrimEnd('.')
  }
  return $seen
}

# The state of the client for the window: the files are parsed again only when the length, the time or the read-only mark of one of them
# changes (the two tables of the project - there or not); $script:RuMemo. A bad read is not kept, as in Get-L2FireView: a file held for
# a moment reads well at the next refresh.
function Get-L2ClientRuView {
  param([string]$ClientDir, [string]$RootDir)
  try {
    $watched = @()
    foreach ($part in 'system\nwindow.dll', 'system\Localization.ini', 'system\SmallFont-r.gly', 'system\LargeFont-r.gly', 'systextures\l2font-r.utx', 'backups\ru_font\nwindow.dll', 'backups\ru_font\Localization.ini') { $watched += (Join-Path $ClientDir $part) }
    $watched += (Join-Path $RootDir 'client_ru_patch\systextures\l2font-r.utx')
    $stamps = @()
    foreach ($watchedFile in $watched) {
      if (Test-Path -LiteralPath $watchedFile -PathType Leaf) { $watchedItem = Get-Item -LiteralPath $watchedFile -Force; $stamps += "$($watchedItem.Length)/$($watchedItem.LastWriteTimeUtc.Ticks)/$($watchedItem.IsReadOnly)" }
      else { $stamps += 'none' }
    }
    foreach ($table in 'SmallFont-r.gly', 'LargeFont-r.gly') { $stamps += [string](Test-Path -LiteralPath (Join-Path (Join-Path $RootDir 'tools\client_ru_font\files') $table)) }
    $memoKey = "$([IO.Path]::GetFullPath($ClientDir))|$([IO.Path]::GetFullPath($RootDir))|$($stamps -join '|')"
    if (($script:RuMemo -is [hashtable]) -and $script:RuMemo.ContainsKey($memoKey)) { return $script:RuMemo[$memoKey] }
    $seen = Get-L2ClientRuState -ClientDir $ClientDir -RootDir $RootDir
    if (($script:RuMemo -is [hashtable]) -and ($seen.State -ne 'bad')) { $script:RuMemo[$memoKey] = $seen }
    return $seen
  } catch { return @{ State = 'bad'; Why = "$($_.Exception.Message)".Trim().TrimEnd('.') } }
}

# Step 26 refuses while ANY process l2 runs (Test-L2GameRunning of 22_client_fire_pe.ps1 looks only at the one of this client).
function Test-L2ClientRuGame {
  param()
  return [bool](Get-Process -Name 'l2' -ErrorAction SilentlyContinue)
}

# @{ Lines; Acts } for step 7 "Client" of the wizard. Russian chat is at will: it never changes the status of the step.
#  - "turn on" in need / partial, unless a spoiled copy or a read-only file is in the way (a line for each says what to do);
#  - "turn off" when the client is changed and both originals are good - in patched, partial and notex;
#  - a game runs: step 26 would refuse - one line instead of the buttons. No view - nothing.
function Get-L2ClientRuPart {
  param($View, $GameRunning, [string]$PageUrl)
  $ruLines = @(); $ruActs = @()
  $ruState = if ($View) { "$($View.State)" } else { '' }
  if (-not $PageUrl) { $PageUrl = 'http://127.0.0.1:8787/ai.html' }
  if ($ruState -in 'need', 'partial') {
    if ($ruState -eq 'need') { $ruLines += (T 'client_ru_need') } else { $ruLines += (T 'client_ru_partial') }
    $inTheWay = @()
    foreach ($badCopy in $View.BadCopies) { $inTheWay += (T 'client_ru_badcopy' $badCopy) }
    foreach ($lockedFile in $View.ReadOnly) { $inTheWay += (T 'client_ru_readonly' $lockedFile) }
    $ruLines += $inTheWay
    if ($inTheWay.Count -eq 0) { $ruActs += (New-L2Action (T 'a_ru') (Join-Path $Setup '26_client_ru.bat') '' 'run') }
  }
  elseif ($ruState -eq 'patched') {
    $ruLines += (T 'client_ru_patched' $PageUrl)
    if (-not $View.Backup) { $ruLines += (T 'client_ru_nocopies') }
  }
  elseif ($ruState -eq 'notex') { $ruLines += (T 'client_ru_notex') }
  elseif ($ruState -eq 'bad') { $ruLines += (T 'client_ru_unread' "$($View.Why)") }
  elseif ($ruState -in 'unknown', 'nofile') { $ruLines += (T 'client_ru_bad' "$($View.Why)") }
  if (($ruState -in 'patched', 'partial', 'notex') -and $View.Changed -and $View.Backup) {
    $ruActs += (New-L2Action (T 'a_ru_undo') (Join-Path $Setup '26_client_ru_undo.bat') '' 'confirm' (T 'q_ru_undo'))
  }
  if ($GameRunning -and ($ruActs.Count -gt 0)) { $ruActs = @(); $ruLines += (T 'client_ru_game') }
  return @{ Lines = $ruLines; Acts = $ruActs }
}
