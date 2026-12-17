# Quest audit without the game (STATUS E9 (3), ADR-0059): every quest of the datapack against kb\quest_plan.json, kb\npcs.json,
# the quest scripts in kb\source\datapack.zip and (if it is there) tools\reach_test\out\reach_report.json. Reads only; writes the
# report tools\quest_audit_test\out\quest_audit.json. Needs Python 3 (standard library only) on PATH or -PyExe.
#   -SelfTest   checks of the audit on made-up data + spoilage of a real NPC / monster in a copy in memory
#   -Publish    after a good run copies the report to server\game\data\aibots\reports\quest_audit.json (temp file + move)
#   -Dump <id>  facts of one quest script and its audit record (diagnostics, no report written)
# The last line: "QUEST AUDIT DONE quests=N ok=N warn=N fail=N skip=N" / "QUEST AUDIT FAILED: ..." or, with -SelfTest,
# "QUEST AUDIT SELFTEST ALL OK (N)" / "QUEST AUDIT SELFTEST FAILED ...". Exit code 0 = good, 1 = a failure.
param(
	[switch]$SelfTest,
	[switch]$Publish,
	[string]$Dump = '',
	[string]$PyExe = 'python'
)
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$auditPy = Join-Path $PSScriptRoot 'audit.py'
$reportFile = Join-Path $PSScriptRoot 'out\quest_audit.json'

$pyArgs = @('-I', $auditPy, '--out', $reportFile)
if ($SelfTest) { $pyArgs += '--selftest' }
elseif ($Dump -ne '') { $pyArgs += @('--dump', $Dump) }

$pyCmd = Get-Command $PyExe -ErrorAction SilentlyContinue
if ($null -eq $pyCmd) { Write-Output ('QUEST AUDIT FAILED: Python not found (' + $PyExe + ')'); exit 1 }

# Python prints everything (tracebacks too) to stdout; a native stderr line must not stop the script here.
$ErrorActionPreference = 'Continue'
& $PyExe @pyArgs
$runCode = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
if ($runCode -ne 0) { Write-Output ('quest audit: python exit code ' + $runCode); exit 1 }

if ($Publish) {
	if ($SelfTest -or $Dump -ne '') { Write-Output 'publish: skipped (only after a full audit run)'; exit 0 }
	if (-not (Test-Path $reportFile)) { Write-Output 'QUEST AUDIT FAILED: no report to publish'; exit 1 }
	$publishDir = Join-Path $projectRoot 'server\game\data\aibots\reports'
	$targetFile = Join-Path $publishDir 'quest_audit.json'
	$tempFile = $targetFile + '.tmp'
	try {
		New-Item -ItemType Directory -Force $publishDir | Out-Null
		Copy-Item -LiteralPath $reportFile -Destination $tempFile -Force
		Move-Item -LiteralPath $tempFile -Destination $targetFile -Force
	}
	catch {
		Write-Output ('QUEST AUDIT FAILED: publish to ' + $targetFile + ': ' + $_.Exception.Message)
		exit 1
	}
	Write-Output ('published: ' + $targetFile)
}
exit 0
