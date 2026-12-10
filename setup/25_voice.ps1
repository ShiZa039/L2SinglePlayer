# Step 25 (09.12): engines of the voice helper (start_voice.bat) next to the game client.
#  - whisper.cpp server (speech recognition) into voice\whisper, its model ggml-small.bin;
#  - piper (speech) into voice\piper, two Russian voices (irina, ruslan) into voice\voices.
# Every file is downloaded only when it is not there yet: into <name>.part, then renamed; the size must be above zero.
# Downloaded files and the files already there are checked by SHA-256 (the .onnx.json configs are not: this step edits them);
# a wrong file is deleted and the step stops with both hashes.
# The voice configs (.onnx.json) lose the phoneme_id_map keys that are not exactly one character (piper for Windows stops on them);
# the edit is idempotent. Undo: 25_voice_undo.bat (removes voice\ except voice\voice.ini).
param()
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$VoiceDir = Join-Path $Root 'voice'
$LogFile = Join-Path $PSScriptRoot 'logs\25_voice.log'
$WhisperZipUrl = 'https://github.com/ggml-org/whisper.cpp/releases/download/b5907/whisper-bin-x64.zip'
$PiperZipUrl = 'https://github.com/rhasspy/piper/releases/download/2023.11.14-2/piper_windows_amd64.zip'
$ModelUrl = 'https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.bin'
# Voices are pinned to the v1.0.0 revision of rhasspy/piper-voices: the main branch replaced
# ru_RU-ruslan-medium.onnx on 10.12.2026 and every install started to fail the SHA-256 check (ADR-0041).
$VoicesUrl = 'https://huggingface.co/rhasspy/piper-voices/resolve/375a0fe641dea077c2a47b4e9a056d6da521eed3/ru/ru_RU'
$VoiceNames = @('irina', 'ruslan')
# Reference SHA-256 of the files (path under voice\). The two .exe are checked after their archive is unpacked.
$Reference = @(
  @{ Path = 'whisper\ggml-small.bin'; Sha256 = '1BE3A9B2063867B937E64E2EC7483364A79917E157FA98C5D94B5C1FFFEA987B' }
  @{ Path = 'voices\ru_RU-irina-medium.onnx'; Sha256 = '4B728CB782E535C3042DF35A7F29C08A720E72CEB3AD681D5BC786DB4011FADD' }
  @{ Path = 'voices\ru_RU-ruslan-medium.onnx'; Sha256 = '72A5F88E0B20928064EB45D88E1DAA21F8AF62D18613580D32CBB4AED48DCF7F' }
  @{ Path = 'whisper\Release\whisper-server.exe'; Sha256 = '214418F6705775F8A10FA21F9E4C76F1CD64B3446253CB4D6D9CE0D7C54E9292' }
  @{ Path = 'piper\piper.exe'; Sha256 = '96F3DA3811151580073E40BB4DD20EB0FB8115F5F5F76E2FB54282B3EDFA5C1F' }
)
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot 'logs') | Out-Null
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "25_voice $(Get-Date)" -Encoding UTF8

# Downloads a URL into a file: <file>.part (resumable), then renamed. Throws when curl fails or the file is empty.
function Get-L2Download {
  param([string]$Url, [string]$Target)
  $partFile = "$Target.part"
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Target) | Out-Null
  Log "  downloading $Url"
  & curl.exe -L --fail --retry 5 -C - -o $partFile $Url
  if ($LASTEXITCODE -ne 0) { throw "download failed (curl code $LASTEXITCODE): $Url - run 25_voice.bat again to resume" }
  if (-not (Test-Path -LiteralPath $partFile) -or ((Get-Item -LiteralPath $partFile).Length -le 0)) { throw "download is empty: $Url" }
  Move-Item -LiteralPath $partFile -Destination $Target -Force
  Log ("  saved {0} ({1:N1} MB)" -f $Target, ((Get-Item -LiteralPath $Target).Length / 1MB))
}

# Checks a file under voice\ against its reference SHA-256; a wrong file is deleted and the step stops with both hashes.
function Test-L2Hash {
  param([string]$RelPath)
  $refEntry = $Reference | Where-Object { $_.Path -eq $RelPath } | Select-Object -First 1
  if (-not $refEntry) { throw "no reference hash for $RelPath" }
  $filePath = Join-Path $VoiceDir $RelPath
  if (-not (Test-Path -LiteralPath $filePath)) { throw "missing after install: voice\$RelPath" }
  $actualHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $filePath).Hash
  if ($actualHash -ne $refEntry.Sha256) {
    Remove-Item -LiteralPath $filePath -Force
    throw "SHA-256 mismatch: voice\$RelPath expected $($refEntry.Sha256), got $actualHash - the file is deleted"
  }
  Log "  ok  voice\$RelPath  sha256 $actualHash"
}

# A file under voice\ from a URL, only when it is not there yet.
function Install-L2File {
  param([string]$RelPath, [string]$Url)
  $filePath = Join-Path $VoiceDir $RelPath
  if (Test-Path -LiteralPath $filePath) { Log "  already here: voice\$RelPath"; return }
  Get-L2Download $Url $filePath
}

# A release archive unpacked into a folder, only when the program it brings is not there yet.
function Install-L2Archive {
  param([string]$Url, [string]$ZipName, [string]$DestDir, [string]$ExeRel)
  $exePath = Join-Path $VoiceDir $ExeRel
  if (Test-Path -LiteralPath $exePath) { Log "  already here: voice\$ExeRel"; return }
  $zipPath = Join-Path $VoiceDir $ZipName
  if (-not (Test-Path -LiteralPath $zipPath)) { Get-L2Download $Url $zipPath }
  Log "  unpacking $ZipName into $DestDir"
  New-Item -ItemType Directory -Force -Path $DestDir | Out-Null
  Expand-Archive -LiteralPath $zipPath -DestinationPath $DestDir -Force
  if (-not (Test-Path -LiteralPath $exePath)) { throw "the archive $ZipName has no voice\$ExeRel" }
  Remove-Item -LiteralPath $zipPath -Force
}

# A JSON string literal (with its quotes) to its text.
function ConvertFrom-L2JsonString {
  param([string]$Literal)
  $inner = $Literal.Substring(1, $Literal.Length - 2)
  $sb = New-Object System.Text.StringBuilder
  $pos = 0
  while ($pos -lt $inner.Length) {
    $ch = $inner[$pos]
    if ($ch -ne '\') { [void]$sb.Append($ch); $pos++; continue }
    $esc = $inner[$pos + 1]
    switch -CaseSensitive ([string]$esc) {
      'u' { [void]$sb.Append([char][Convert]::ToInt32($inner.Substring($pos + 2, 4), 16)); $pos += 6 }
      'n' { [void]$sb.Append("`n") }
      't' { [void]$sb.Append("`t") }
      'r' { [void]$sb.Append("`r") }
      'b' { [void]$sb.Append([char]8) }
      'f' { [void]$sb.Append([char]12) }
      default { [void]$sb.Append($esc) }
    }
    if ([string]$esc -cne 'u') { $pos += 2 }
  }
  return $sb.ToString()
}

# Number of Unicode code points (a surrogate pair is one).
function Get-L2CodePoints {
  param([string]$Text)
  $points = 0
  foreach ($unit in $Text.ToCharArray()) { if (-not [char]::IsLowSurrogate($unit)) { $points++ } }
  return $points
}

# Removes from phoneme_id_map every key that is not exactly one character; returns how many were removed (0 = file untouched).
function Repair-L2VoiceConfig {
  param([string]$ConfigPath)
  $jsonText = [IO.File]::ReadAllText($ConfigPath, [Text.Encoding]::UTF8)
  $mapStart = [regex]::Match($jsonText, '"phoneme_id_map"\s*:\s*\{')
  if (-not $mapStart.Success) { throw "no phoneme_id_map in $ConfigPath" }
  $entryRx = New-Object System.Text.RegularExpressions.Regex('\G\s*("(?:[^"\\]|\\.)*")\s*:\s*(\[[^\]]*\])\s*,?')
  $cursor = $mapStart.Index + $mapStart.Length
  $kept = New-Object System.Collections.Generic.List[string]
  $removed = 0
  while ($true) {
    $entry = $entryRx.Match($jsonText, $cursor)
    if (-not $entry.Success) { break }
    $keyText = ConvertFrom-L2JsonString $entry.Groups[1].Value
    if ((Get-L2CodePoints $keyText) -eq 1) { $kept.Add($entry.Groups[1].Value + ': ' + $entry.Groups[2].Value) } else { $removed++ }
    $cursor = $entry.Index + $entry.Length
  }
  $mapEnd = [regex]::Match($jsonText.Substring($cursor), '^\s*\}')
  if (-not $mapEnd.Success) { throw "phoneme_id_map of $ConfigPath is not read to its end (at $cursor)" }
  if ($removed -eq 0) { return 0 }
  $newText = $jsonText.Substring(0, $mapStart.Index + $mapStart.Length) + ($kept -join ', ') + '}' + $jsonText.Substring($cursor + $mapEnd.Length)
  [IO.File]::WriteAllText($ConfigPath, $newText, $Utf8NoBom)
  return $removed
}

try {
  if (-not (Get-Command curl.exe -ErrorAction SilentlyContinue)) { throw 'curl.exe is not found (Windows 10 1803 or newer has it in System32)' }
  New-Item -ItemType Directory -Force -Path $VoiceDir | Out-Null

  Log "`n== 1. Speech recognition: whisper.cpp server =="
  Install-L2Archive $WhisperZipUrl 'whisper-bin-x64.zip' (Join-Path $VoiceDir 'whisper') 'whisper\Release\whisper-server.exe'
  Test-L2Hash 'whisper\Release\whisper-server.exe'
  Install-L2File 'whisper\ggml-small.bin' $ModelUrl
  Test-L2Hash 'whisper\ggml-small.bin'

  Log "`n== 2. Speech: piper =="
  Install-L2Archive $PiperZipUrl 'piper_windows_amd64.zip' $VoiceDir 'piper\piper.exe'
  Test-L2Hash 'piper\piper.exe'

  Log "`n== 3. Voices =="
  foreach ($voiceName in $VoiceNames) {
    $onnxRel = "voices\ru_RU-$voiceName-medium.onnx"
    Install-L2File $onnxRel "$VoicesUrl/$voiceName/medium/ru_RU-$voiceName-medium.onnx"
    Test-L2Hash $onnxRel
    Install-L2File "$onnxRel.json" "$VoicesUrl/$voiceName/medium/ru_RU-$voiceName-medium.onnx.json"
    $removedKeys = Repair-L2VoiceConfig (Join-Path $VoiceDir "$onnxRel.json")
    if ($removedKeys -gt 0) { Log "  voice\$onnxRel.json: removed $removedKeys phoneme_id_map keys longer than one character" }
    else { Log "  voice\$onnxRel.json: phoneme_id_map is fine, nothing to fix" }
  }

  Log "`nSETUP 25 FINISHED - start start_voice.bat next to the game (hold the middle mouse button in the game window and speak)."
} catch {
  Log "`nSETUP 25 FAILED: $($_.Exception.Message)"
  exit 1
}
