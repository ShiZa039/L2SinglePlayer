# Harness of step 28 (setup\28_git.ps1, setup\28_git_find.ps1) and of the Git part of steps 01 and 23 (12.12, owner's quiz and the
# architect's note, ADR-0056): real runs of the steps on temporary folders, never with the real installer and never on this project.
#  - Fakes built here with Add-Type -OutputAssembly (ConsoleApplication):
#      fake_git_installer.exe - as the installer: writes its command line (fake_calls.txt) and its arguments (fake_args.txt) next to
#        itself, the file of /LOG=, the record of step 28 as it saw it at its start (fake_seen_state.txt); by fake_mode.txt next to it:
#        ok, code:<n>, part:<n>, hang (sleeps fake_hang_ms.txt ms, then ok, then fake_done.txt), child (starts itself as "/linger
#        <fake_child_ms.txt>" - a child that inherits its handles and lives longer than it; then ok), no_git, wrong_version, two_unins,
#        unins:<n> (only <DIR>\unins000.exe, exit n); ok puts payload_git.exe into <DIR>\cmd\git.exe (+ git.exe.cfg, version
#        2.56.1.windows.2) and itself as <DIR>\unins000.exe (+ unins000.cfg: the installer folder); a path in fake_touch_config.txt - a
#        line is added to that file (a stand-in git config) first, in every mode;
#      the same file named unins*.exe - as the uninstaller: its command line to fake_calls.txt of the installer folder; by
#        fake_uninstall_mode.txt: ok (as Inno: a copy of itself in the installer folder finishes the work after it ended - deletes
#        unins*, the cfg / runs files and cmd\git.exe last, after fake_phase2_ms.txt ms), code:<n>, stay (exit 0, nothing deleted);
#      fake_git.exe - by <exe>.cfg (version=, sleep_ms=): --version prints "git version <v>"; anything else exits 0 without output;
#        each run is a line in <exe>.runs.
#    Neither touches the registry or PATH.
#  - Every step run gets all the substitutes (-InstallerUrl a local path or file://, -InstallerSha256 / -InstallerBytes of the fake,
#    -TargetDir under a profile with a space and Cyrillic letters, -StateFile, -InstallerDir, -LogFile, -LockFile, -RegistryRoots a
#    stand-in folder, -KnownDirs / -MachinePath / -UserPath 'none' or a stand-in, -GitConfigFiles three stand-in files of the case) and
#    PATH of its process = the folders of the case + System32; the harness refuses to start step 28 with an http(s) / ftp address.
#  - The texts of the steps are read with every line end made CRLF (the checks and the mutants do not depend on the line ends of the
#    checkout).
#  - Step 01: a copy of it in a temporary project with a stand-in step 28 (never the real one) and Invoke-WebRequest replaced by a
#    refusal (the JDK and Ant folders and L2J_Mobius\.git are there, so nothing is downloaded); step 23: parsed, and a copy without
#    28_git_find.ps1 on a PATH without git.
#  - A fix is proven by a "mutant": a copy with that fix taken back - the check that passes on the step must fail on it.
# -TempRoot must be absent or empty, outside any project tree (no CLAUDE.md in it or above), without spaces and non-English letters
# (step 01 refuses such a folder); when nothing failed only what this run made is removed, otherwise everything is kept for a look.
# Result: ALL OK, N (exit 0); FAILED k of N (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\GitStepTest.ps1 -TempRoot <folder>
param([Parameter(Mandatory)][string]$TempRoot)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$StepSrc = Join-Path $Root 'setup\28_git.ps1'
$FindSrc = Join-Path $Root 'setup\28_git_find.ps1'
$Step01Src = Join-Path $Root 'setup\01_setup.ps1'
$Step23Src = Join-Path $Root 'setup\23_update.ps1'
$Utf8 = New-Object System.Text.UTF8Encoding($false)
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
$refusal = $null
$probe = $TempRoot
while ($probe -and (-not $refusal)) {
  if ([IO.File]::Exists((Join-Path $probe 'CLAUDE.md'))) { $refusal = "it is inside a project tree ($probe has CLAUDE.md)" }
  $probe = Split-Path -Parent $probe
}
if ((-not $refusal) -and (($TempRoot -ieq $Root) -or $TempRoot.StartsWith($Root + '\', [StringComparison]::OrdinalIgnoreCase))) { $refusal = "it is inside this project ($Root)" }
if ((-not $refusal) -and [IO.File]::Exists($TempRoot)) { $refusal = 'it is a file' }
if ((-not $refusal) -and [IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0)) { $refusal = 'it is not empty' }
if ((-not $refusal) -and (($TempRoot -match '\s') -or ($TempRoot -match '[^\x00-\x7F]'))) { $refusal = 'it has a space or non-English letters (step 01 refuses such a project folder)' }
if ((-not $refusal) -and ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { $refusal = 'this window runs with administrator rights (step 28 refuses every install there)' }
if ($refusal) { "REFUSED: -TempRoot $TempRoot - $refusal; give a new or empty folder outside the project. Nothing was done."; exit 1 }
$CreatedTop = $null
$probe = $TempRoot
while ($probe -and (-not [IO.Directory]::Exists($probe))) { $CreatedTop = $probe; $probe = Split-Path -Parent $probe }
[void][IO.Directory]::CreateDirectory($TempRoot)
# Cyrillic letters without putting them in this ASCII file: "Imya", "Fam".
$CyrA = -join @([char]0x0418, [char]0x043C, [char]0x044F)
$CyrB = -join @([char]0x0424, [char]0x0430, [char]0x043C)
$BasePath = @((Join-Path $env:SystemRoot 'System32'), (Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0'), (Join-Path $env:SystemRoot 'System32\Wbem'))
$MySid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$Pinned = '2.56.1.windows.2'
$script:Started = New-Object 'System.Collections.Generic.List[object]'

function Check {
  param([string]$Title, [bool]$Ok)
  $script:Checks++
  if ($Ok) { "  ok    $Title" } else { $script:Failed++; "  FAIL  $Title" }
}
function Write-Text {
  param([string]$FilePath, [string]$Text)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($FilePath))
  [IO.File]::WriteAllText($FilePath, $Text, $Utf8)
}
function Read-Text {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return '' }
  return ([IO.File]::ReadAllText($FilePath)).TrimStart([char]0xFEFF).Replace("`r`n", "`n")
}
function Get-Sha {
  param([string]$FilePath)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { $digest = $hasher.ComputeHash([IO.File]::ReadAllBytes($FilePath)) } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}
function ConvertTo-Arg {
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
function Get-Body {
  param([string]$ScriptText, [string]$FunctionName)
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseInput($ScriptText, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { return $null }
  return ($ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $FunctionName) }, $true) | Select-Object -First 1)
}
# PowerShell names are case-blind: in files dot-sourced together a script-scope name has one spelling in all of them, and inside one
# function one spelling per name (as UpdateWizardTest).
function Get-NameClashes {
  param([string[]]$Files)
  $automatic = @('_', 'args', 'this', 'null', 'true', 'false', 'matches', 'lastexitcode', 'psscriptroot', 'myinvocation', 'erroractionpreference', 'input', 'psboundparameters', 'host', 'pid', 'home', 'error', 'foreach', 'switch', 'sender', 'eventargs', 'pscmdlet', 'progresspreference', 'pshome')
  $names = New-Object 'System.Collections.Generic.List[object]'
  foreach ($file in $Files) {
    $tree = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$null, [ref]$null)
    foreach ($var in $tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true)) {
      $path = $var.VariablePath.UserPath
      $varName = $path -replace '^(script|global|local|private|using):', ''
      if (($varName -match ':') -or ($automatic -contains $varName.ToLowerInvariant())) { continue }
      $owner = $var.Parent
      while ($owner -and (-not ($owner -is [System.Management.Automation.Language.FunctionDefinitionAst]))) { $owner = $owner.Parent }
      $names.Add([pscustomobject]@{ Name = $varName; Script = (($path -match '^script:') -or (-not $owner)); Owner = $owner; Where = "$(Split-Path -Leaf $file):$($var.Extent.StartLineNumber)" })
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

# ---- the fakes ----
$Bin = Join-Path $TempRoot 'bin'
[void][IO.Directory]::CreateDirectory($Bin)
$installerSource = @'
using System;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading;
public static class L2FakeGitInstaller {
  static UTF8Encoding U = new UTF8Encoding(false);
  static string Here;
  static string Read(string dir, string name, string fallback) {
    string p = Path.Combine(dir, name);
    return File.Exists(p) ? File.ReadAllText(p, Encoding.UTF8).Trim() : fallback;
  }
  static void Put(string target, string version, int uninstallers) {
    string self = Process.GetCurrentProcess().MainModule.FileName;
    Directory.CreateDirectory(Path.Combine(target, "cmd"));
    File.Copy(Path.Combine(Here, "payload_git.exe"), Path.Combine(target, "cmd", "git.exe"), true);
    File.WriteAllText(Path.Combine(target, "cmd", "git.exe.cfg"), "version=" + version + "\n", U);
    for (int i = 0; i < uninstallers; i++) {
      File.Copy(self, Path.Combine(target, "unins00" + i + ".exe"), true);
      File.WriteAllText(Path.Combine(target, "unins00" + i + ".cfg"), Here, U);
    }
    File.WriteAllText(Path.Combine(Here, "fake_target.txt"), target, U);
  }
  static int Uninstall(string self) {
    string target = Path.GetDirectoryName(self);
    string cfg = Path.ChangeExtension(self, ".cfg");
    string inst = File.Exists(cfg) ? File.ReadAllText(cfg, Encoding.UTF8).Trim() : "";
    if (inst.Length == 0) return 7;
    File.AppendAllText(Path.Combine(inst, "fake_calls.txt"), Environment.CommandLine + "\n", U);
    string mode = Read(inst, "fake_uninstall_mode.txt", "ok");
    if (mode.StartsWith("code:")) return int.Parse(mode.Substring(5));
    if (mode == "stay") return 0;
    int me = Process.GetCurrentProcess().Id;
    string phase2 = Path.Combine(inst, "unins_phase2_" + me + ".exe");
    File.Copy(self, phase2, true);
    ProcessStartInfo info = new ProcessStartInfo(phase2, "/phase2 " + me + " \"" + target + "\"");
    info.UseShellExecute = false;
    info.CreateNoWindow = true;
    Process.Start(info);
    return 0;
  }
  static int Phase2(int parentPid, string target) {
    try { Process.GetProcessById(parentPid).WaitForExit(30000); } catch { }
    string inst = Path.GetDirectoryName(Process.GetCurrentProcess().MainModule.FileName);
    Thread.Sleep(int.Parse(Read(inst, "fake_phase2_ms.txt", "800")));
    foreach (string f in Directory.GetFiles(target, "unins*")) { try { File.Delete(f); } catch { } }
    string cmd = Path.Combine(target, "cmd");
    foreach (string n in new string[] { "git.exe.cfg", "git.exe.runs" }) { string f = Path.Combine(cmd, n); if (File.Exists(f)) File.Delete(f); }
    string git = Path.Combine(cmd, "git.exe");
    if (File.Exists(git)) File.Delete(git);
    File.WriteAllText(Path.Combine(inst, "fake_phase2_done.txt"), "done", U);
    return 0;
  }
  public static int Main(string[] args) {
    if (args.Length == 2 && args[0] == "/linger") { Thread.Sleep(int.Parse(args[1])); return 0; }
    if (args.Length == 3 && args[0] == "/phase2") return Phase2(int.Parse(args[1]), args[2]);
    string self = Process.GetCurrentProcess().MainModule.FileName;
    if (Path.GetFileName(self).ToLowerInvariant().StartsWith("unins")) return Uninstall(self);
    Here = Path.GetDirectoryName(self);
    File.AppendAllText(Path.Combine(Here, "fake_calls.txt"), Environment.CommandLine + "\n", U);
    File.WriteAllText(Path.Combine(Here, "fake_args.txt"), string.Join("\n", args), U);
    File.WriteAllText(Path.Combine(Here, "fake_pid.txt"), Process.GetCurrentProcess().Id.ToString(), U);
    string statePath = Read(Here, "fake_state_path.txt", "");
    if (statePath.Length > 0) File.WriteAllText(Path.Combine(Here, "fake_seen_state.txt"), File.Exists(statePath) ? File.ReadAllText(statePath, Encoding.UTF8) : "<none>", U);
    string target = null;
    foreach (string a in args) {
      if (a.StartsWith("/LOG=")) File.WriteAllText(a.Substring(5), "fake installer log: " + Environment.CommandLine + "\n", U);
      if (a.StartsWith("/DIR=")) target = a.Substring(5);
    }
    string mode = Read(Here, "fake_mode.txt", "ok");
    if (target == null) return 98;
    string touch = Read(Here, "fake_touch_config.txt", "");
    if (touch.Length > 0) Directory.CreateDirectory(Path.GetDirectoryName(touch));
    if (touch.Length > 0) File.AppendAllText(touch, "[core]\n\tautocrlf = true\n", U);
    if (mode.StartsWith("unins:")) {
      Directory.CreateDirectory(target);
      File.Copy(self, Path.Combine(target, "unins000.exe"), true);
      File.WriteAllText(Path.Combine(target, "unins000.cfg"), Here, U);
      return int.Parse(mode.Substring(6));
    }
    if (mode == "hang") { Thread.Sleep(int.Parse(Read(Here, "fake_hang_ms.txt", "8000"))); Put(target, "2.56.1.windows.2", 1); File.WriteAllText(Path.Combine(Here, "fake_done.txt"), "done", U); return 0; }
    if (mode == "ok") { Put(target, "2.56.1.windows.2", 1); return 0; }
    if (mode == "two_unins") { Put(target, "2.56.1.windows.2", 2); return 0; }
    if (mode == "child") {
      ProcessStartInfo kidInfo = new ProcessStartInfo(self, "/linger " + Read(Here, "fake_child_ms.txt", "20000"));
      kidInfo.UseShellExecute = false;
      kidInfo.CreateNoWindow = true;
      Process kid = Process.Start(kidInfo);
      File.WriteAllText(Path.Combine(Here, "fake_child_pid.txt"), kid.Id.ToString(), U);
      Put(target, "2.56.1.windows.2", 1);
      return 0;
    }
    if (mode == "no_git") return 0;
    if (mode == "wrong_version") { Put(target, "2.40.0.windows.1", 1); return 0; }
    if (mode.StartsWith("part:")) { Put(target, "2.56.1.windows.2", 1); return int.Parse(mode.Substring(5)); }
    if (mode.StartsWith("code:")) return int.Parse(mode.Substring(5));
    return 99;
  }
}
'@
$gitSource = @'
using System;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading;
public static class L2FakeGit {
  public static int Main(string[] args) {
    UTF8Encoding u = new UTF8Encoding(false);
    string self = Process.GetCurrentProcess().MainModule.FileName;
    File.AppendAllText(self + ".runs", string.Join("|", args) + "\n", u);
    string cfg = self + ".cfg";
    if (!File.Exists(cfg)) return 9;
    string version = null; int sleepMs = 0;
    foreach (string line in File.ReadAllLines(cfg, Encoding.UTF8)) {
      int eq = line.IndexOf('=');
      if (eq < 0) continue;
      string k = line.Substring(0, eq).Trim(); string v = line.Substring(eq + 1).Trim();
      if (k == "version") version = v; else if (k == "sleep_ms") sleepMs = int.Parse(v);
    }
    if (sleepMs > 0) Thread.Sleep(sleepMs);
    if (args.Length == 1 && args[0] == "--version") {
      if (version == null) return 1;
      byte[] b = u.GetBytes("git version " + version + "\n");
      Stream o = Console.OpenStandardOutput(); o.Write(b, 0, b.Length); o.Flush();
    }
    return 0;
  }
}
'@
$FakeInstaller = Join-Path $Bin 'fake_git_installer.exe'
$FakeGit = Join-Path $Bin 'fake_git.exe'
Add-Type -TypeDefinition $installerSource -OutputAssembly $FakeInstaller -OutputType ConsoleApplication
Add-Type -TypeDefinition $gitSource -OutputAssembly $FakeGit -OutputType ConsoleApplication
$FakeSha = Get-Sha $FakeInstaller
$FakeBytes = (New-Object IO.FileInfo($FakeInstaller)).Length
"== Fakes: fake_git_installer.exe $FakeBytes bytes, SHA-256 $FakeSha; fake_git.exe"
$baseHits = @($BasePath | ForEach-Object { $hit = Join-Path $_ 'git.exe'; if ([IO.File]::Exists($hit)) { $hit } })
Check "the base PATH of the step processes (System32, WindowsPowerShell, Wbem) has no git.exe$(if ($baseHits) { ': ' + ($baseHits -join ', ') })" ($baseHits.Count -eq 0)
if ($baseHits.Count -gt 0) { "FAILED - the harness cannot control what the steps find"; exit 1 }

# A fake git in a folder (cmd\git.exe by default) answering $Version ('' - no cfg: it does not answer).
function Set-FakeGit {
  param([string]$Folder, [string]$Version, [string]$ExeName = 'git.exe', [string]$More = '')
  [void][IO.Directory]::CreateDirectory($Folder)
  $exeAt = Join-Path $Folder $ExeName
  Copy-Item -LiteralPath $FakeGit -Destination $exeAt -Force
  if ($Version) { Write-Text ($exeAt + '.cfg') ("version=$Version`n" + $More) }
  return $exeAt
}
# A case: a project copy (setup\28_git.ps1, 28_git_find.ps1), the installer folder with the payload and the mode, the target under a
# profile with a space and Cyrillic letters.
function New-GitCase {
  param([string]$Name, [string]$Mode = 'ok')
  $caseDir = Join-Path $TempRoot $Name
  $setupDir = Join-Path $caseDir 'proj\setup'
  [void][IO.Directory]::CreateDirectory($setupDir)
  Copy-Item -LiteralPath $StepSrc -Destination (Join-Path $setupDir '28_git.ps1')
  Copy-Item -LiteralPath $FindSrc -Destination (Join-Path $setupDir '28_git_find.ps1')
  $instDir = Join-Path $caseDir 'inst'
  [void][IO.Directory]::CreateDirectory($instDir)
  Copy-Item -LiteralPath $FakeGit -Destination (Join-Path $instDir 'payload_git.exe')
  $stateAt = Join-Path $caseDir 'state\28_git_state.json'
  Write-Text (Join-Path $instDir 'fake_mode.txt') $Mode
  Write-Text (Join-Path $instDir 'fake_state_path.txt') $stateAt
  $pathDir = Join-Path $caseDir 'path'
  [void][IO.Directory]::CreateDirectory($pathDir)
  $regDir = Join-Path $caseDir 'reg'
  [void][IO.Directory]::CreateDirectory($regDir)
  $cfgDir = Join-Path $caseDir 'gitcfg'
  return [pscustomobject]@{ Dir = $caseDir; Step = (Join-Path $setupDir '28_git.ps1'); Find = (Join-Path $setupDir '28_git_find.ps1'); Inst = $instDir
    Lock = (Join-Path $caseDir 'lock\28_git.lock'); Cfg = @((Join-Path $cfgDir 'home\.gitconfig'), (Join-Path $cfgDir 'xdg\git\config'), (Join-Path $cfgDir 'pd\Git\config'))
    Target = (Join-Path $caseDir "Users\$CyrA $CyrB\AppData\Local\Programs\Git"); State = $stateAt; Log = (Join-Path $caseDir 'logs\28_git.log'); LogDir = (Join-Path $caseDir 'logs')
    Reg = $regDir; Known = 'none'; Machine = 'none'; User = 'none'; PathDirs = @($pathDir); PathDir = $pathDir; Timeout = 60; Gone = 10
    Installer = (Join-Path $instDir 'Git-2.56.1.2-64-bit.exe') }
}
# Refuses a real download: only a local path or file:// goes to step 28.
function Assert-LocalUrl {
  param([string]$Url)
  if ($Url -match '^\s*(?i)(https?|ftp)://') { throw "REFUSED: the harness never starts step 28 with the address $Url (a real download)" }
  if (-not $Url) { throw 'REFUSED: no -InstallerUrl - step 28 would take the GitHub address' }
}
# Runs a script in powershell.exe as the .bat does, no window, PATH of the process = $PathDirs + System32: @{ Code; Out }.
function Invoke-PsOut {
  param([string]$ScriptPath, [string[]]$ScriptArgs, [string[]]$PathDirs)
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $PsExe
  $info.Arguments = (@(@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $ScriptPath) + @($ScriptArgs) | ForEach-Object { ConvertTo-Arg $_ }) -join ' ')
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.EnvironmentVariables['PATH'] = ((@($PathDirs) + $BasePath) -join ';')
  $proc = [Diagnostics.Process]::Start($info)
  $outTask = $proc.StandardOutput.ReadToEndAsync()
  $errTask = $proc.StandardError.ReadToEndAsync()
  if (-not $proc.WaitForExit(240000)) { try { $proc.Kill() } catch { }; return @{ Code = -1; Out = '' } }
  if (-not [Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]@($outTask, $errTask), 30000)) { return @{ Code = $proc.ExitCode; Out = '' } }
  return @{ Code = $proc.ExitCode; Out = ($outTask.Result + $errTask.Result).Replace("`r`n", "`n") }
}
# The same without reading the output (a step whose installer leaves a child with the inherited handles): the exit code.
function Invoke-Ps {
  param([string]$ScriptPath, [string[]]$ScriptArgs, [string[]]$PathDirs)
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $PsExe
  $info.Arguments = (@(@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $ScriptPath) + @($ScriptArgs) | ForEach-Object { ConvertTo-Arg $_ }) -join ' ')
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.EnvironmentVariables['PATH'] = ((@($PathDirs) + $BasePath) -join ';')
  $proc = [Diagnostics.Process]::Start($info)
  if (-not $proc.WaitForExit(240000)) { try { $proc.Kill() } catch { }; return -1 }
  return $proc.ExitCode
}
# Starts a script as Invoke-Ps does and returns its process at once (the first of two runs at the same time).
function Start-PsAsync {
  param([string]$ScriptPath, [string[]]$ScriptArgs, [string[]]$PathDirs)
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $PsExe
  $info.Arguments = (@(@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $ScriptPath) + @($ScriptArgs) | ForEach-Object { ConvertTo-Arg $_ }) -join ' ')
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.EnvironmentVariables['PATH'] = ((@($PathDirs) + $BasePath) -join ';')
  $proc = [Diagnostics.Process]::Start($info)
  $script:Started.Add($proc)
  return $proc
}
# Waits until a file is there: $true, or $false after $TimeoutMs.
function Wait-File {
  param([string]$FilePath, [int]$TimeoutMs)
  $fileWatch = [Diagnostics.Stopwatch]::StartNew()
  while ($fileWatch.ElapsedMilliseconds -lt $TimeoutMs) {
    if ([IO.File]::Exists($FilePath)) { return $true }
    Start-Sleep -Milliseconds 200
  }
  return [IO.File]::Exists($FilePath)
}
# A sleeper started from a copy of the fake installer at $ExePath ("/linger <ms>" - it writes nothing): its process.
function Start-Linger {
  param([string]$ExePath, [int]$LingerMs)
  if (-not [IO.File]::Exists($ExePath)) { Copy-Item -LiteralPath $FakeInstaller -Destination $ExePath }
  $lingerProc = Start-Process -FilePath $ExePath -ArgumentList '/linger', "$LingerMs" -WindowStyle Hidden -PassThru
  $script:Started.Add($lingerProc)
  return $lingerProc
}
function Get-Step28Args {
  param($Case, [string[]]$Extra, [string]$Url, [string]$Sha, [long]$Bytes)
  Assert-LocalUrl $Url
  return (@('-InstallerUrl', $Url, '-InstallerSha256', $Sha, '-InstallerBytes', "$Bytes", '-TargetDir', $Case.Target, '-StateFile', $Case.State,
    '-InstallerDir', $Case.Inst, '-LogFile', $Case.Log, '-LockFile', $Case.Lock, '-TimeoutSec', "$($Case.Timeout)", '-GoneSec', "$($Case.Gone)",
    '-RegistryRoots', $Case.Reg, '-KnownDirs', $Case.Known, '-MachinePath', $Case.Machine, '-UserPath', $Case.User, '-GitConfigFiles', ($Case.Cfg -join ';')) + @($Extra))
}
function Invoke-Step28 {
  param($Case, [string[]]$Extra = @(), [string]$Url = $FakeInstaller, [string]$Sha = $FakeSha, [long]$Bytes = $FakeBytes)
  $stepArgs = Get-Step28Args $Case $Extra $Url $Sha $Bytes
  $stepCode = Invoke-Ps $Case.Step $stepArgs $Case.PathDirs
  $logText = Read-Text $Case.Log
  $endLine = @($logText.Split("`n") | Where-Object { $_ -match '^SETUP 28 ' }) | Select-Object -Last 1
  return @{ Code = $stepCode; End = "$endLine"; Log = $logText }
}
function Get-Calls { param($Case) return ,@((Read-Text (Join-Path $Case.Inst 'fake_calls.txt')).Split("`n") | Where-Object { $_ }) }
function Read-State {
  param($Case)
  if (-not [IO.File]::Exists($Case.State)) { return $null }
  return (ConvertFrom-Json (Read-Text $Case.State))
}
function Write-State {
  param($Case, [string]$StateName, [string]$Sid, [string]$Version = $Pinned, [string]$TargetDir = '', [long]$InstallerPid = 0, [string]$StartedUtc = '2026-12-12T00:00:00Z')
  if (-not $TargetDir) { $TargetDir = $Case.Target }
  $table = [ordered]@{ format = 1; state = $StateName; version = $Version; target_dir = $TargetDir; installer = $Case.Installer; sha256 = $FakeSha; url = $FakeInstaller
    user_sid = $Sid; installer_pid = $InstallerPid; started_utc = $StartedUtc; finished_utc = $null; exit_code = $null; machine_path_before = ''; user_path_before = ''
    git_exe_print = $null; uninstaller = ''; uninstaller_print = '' }
  Write-Text $Case.State (ConvertTo-Json -InputObject $table)
}
# A copy with a fix taken back: $Pairs - old text, new text, ...; each old text must be in the source exactly once.
function Set-Mutant {
  param([string]$SourceFile, [string]$CopyFile, [string]$Title, [string[]]$Pairs)
  $mutantText = [IO.File]::ReadAllText($SourceFile) -replace '\r?\n', "`r`n"
  $notFound = @()
  for ($i = 0; $i -lt $Pairs.Count; $i += 2) {
    if ($mutantText.Split([string[]]@($Pairs[$i]), 'None').Count -ne 2) { $notFound += $Pairs[$i] } else { $mutantText = $mutantText.Replace($Pairs[$i], $Pairs[$i + 1]) }
  }
  [IO.File]::WriteAllText($CopyFile, $mutantText, $Utf8)
  Check "mutant '$Title': the fix is taken back in the copy$(if ($notFound) { '; not found: ' + ($notFound -join ' | ') })" ($notFound.Count -eq 0)
}
function Wait-Gone {
  param([int]$ProcId, [int]$TimeoutMs)
  $gone = [Diagnostics.Stopwatch]::StartNew()
  while ($gone.ElapsedMilliseconds -lt $TimeoutMs) {
    if (-not (Get-Process -Id $ProcId -ErrorAction SilentlyContinue)) { return $true }
    Start-Sleep -Milliseconds 200
  }
  return $false
}
function Get-Pid { param($Case) $pidText = Read-Text (Join-Path $Case.Inst 'fake_pid.txt'); if ($pidText -match '^\d+') { return [int]$pidText } return 0 }
# The print step 28 keeps of a file: length | CreationTimeUtc ticks | LastWriteTimeUtc ticks; '' - no file.
function Get-FilePrint {
  param([string]$FilePath)
  $fileInfo = New-Object IO.FileInfo($FilePath)
  if (-not $fileInfo.Exists) { return '' }
  return "$($fileInfo.Length)|$($fileInfo.CreationTimeUtc.Ticks)|$($fileInfo.LastWriteTimeUtc.Ticks)"
}
# A file put there again: deleted, copied anew, its creation time 20 s later (as NTFS gives a file made again after the tunneling time).
function Set-PutAgain {
  param([string]$FilePath)
  $wasCreated = (New-Object IO.FileInfo($FilePath)).CreationTimeUtc
  $keep = [IO.File]::ReadAllBytes($FilePath)
  [IO.File]::Delete($FilePath)
  [IO.File]::WriteAllBytes($FilePath, $keep)
  (New-Object IO.FileInfo($FilePath)).CreationTimeUtc = $wasCreated.AddSeconds(20)
}
# The lingering child of a fake installer in the mode child: stopped, it is only a sleeper.
function Stop-FakeChild {
  param([string]$Folder)
  $kidText = Read-Text (Join-Path $Folder 'fake_child_pid.txt')
  if ($kidText -notmatch '^\d+') { return }
  $kid = Get-Process -Id ([int]$kidText) -ErrorAction SilentlyContinue
  if ($kid -and ($kid.Path -like "$Folder\*")) { try { $kid.Kill(); [void]$kid.WaitForExit(5000) } catch { } }
}
$installLine = { param($Case) '"' + $Case.Installer + '" /VERYSILENT /NORESTART /NOCANCEL /SP- /SUPPRESSMSGBOXES /DIR="' + $Case.Target + '" /LOG="' + (Join-Path $Case.LogDir '28_git_install.log') + '" /o:PathOption=Cmd' }

$pathKeep = $env:PATH
$xdgKeep = $env:XDG_CONFIG_HOME
try {
  "== Static: step 28 and its find file never set an environment variable of the machine / the user and never write the registry"
  $forbidden = '(?i)SetEnvironmentVariable|HKCU:\\Environment|Set-ItemProperty|New-ItemProperty|Remove-ItemProperty|Rename-ItemProperty|\.SetValue\(|\.DeleteValue\(|CreateSubKey|DeleteSubKey|\breg(\.exe)?\s+(add|delete|import)\b|New-Item\b[^\r\n]*\bHK(CU|LM)|Remove-Item\b[^\r\n]*\bHK(CU|LM)|setx\b'
  foreach ($scanned in @($StepSrc, $FindSrc, $Step01Src, $Step23Src)) {
    $hits = @([regex]::Matches([IO.File]::ReadAllText($scanned), $forbidden) | ForEach-Object { $_.Value })
    Check "$([IO.Path]::GetFileName($scanned)): no environment / registry writer$(if ($hits) { ': ' + ($hits -join ', ') })" ($hits.Count -eq 0)
  }
  $spoiledScan = ([IO.File]::ReadAllText($StepSrc) -replace '\r?\n', "`r`n").Replace('function Write-L2GitNewWindow {', "function Write-L2GitNewWindow {`r`n  [Environment]::SetEnvironmentVariable('Path', 'x', 'User')")
  Check 'static (proof): a SetEnvironmentVariable put into the step is found' ([regex]::IsMatch($spoiledScan, $forbidden))
  $findText = [IO.File]::ReadAllText($FindSrc) -replace '\r?\n', "`r`n"
  $envSets = @([regex]::Matches($findText, '(?im)^[^#\r\n]*\$env:(\w+)\s*=') | ForEach-Object { $_.Groups[1].Value })
  Check "28_git_find.ps1: the only environment change is `$env:PATH of this process, once ($($envSets -join ', '))" ((($envSets -join ',') -eq 'PATH'))
  $findAst = [System.Management.Automation.Language.Parser]::ParseInput($findText, [ref]$null, [ref]$null)
  $findLoose = @($findAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  Check '28_git_find.ps1: only functions (no top-level code, no param block)' (($findLoose.Count -eq 0) -and (-not $findAst.ParamBlock))
  $stepText = [IO.File]::ReadAllText($StepSrc) -replace '\r?\n', "`r`n"
  Check 'step 28: $LogFile = Join-Path $PSScriptRoot ''logs\28_git.log'' (the form SetupFilesTest reads)' ($stepText -match "(?m)^\s*\`$LogFile\s*=\s*Join-Path \`$PSScriptRoot 'logs\\28_git\.log'\r?$")
  Check 'step 28: the four end lines FINISHED / FAILED / UNDO FINISHED / UNDO FAILED' ($stepText.Contains('SETUP 28 FINISHED: ') -and $stepText.Contains('SETUP 28 FAILED: ') -and $stepText.Contains('SETUP 28 UNDO FINISHED: ') -and $stepText.Contains('SETUP 28 UNDO FAILED: '))
  Check 'step 28: the pinned version, file, size, SHA-256 and the GitHub address' ($stepText.Contains("'https://github.com/git-for-windows/git/releases/download/v2.56.1.windows.2/Git-2.56.1.2-64-bit.exe'") -and $stepText.Contains("'4666c08263a3d9e2b2631cc27a4b4b4fac67ce9815470b8fe10219dc09bd8b1f'") -and $stepText.Contains('[long]$InstallerBytes = 75244576') -and $stepText.Contains("`$PinnedVersion = '2.56.1.windows.2'") -and $stepText.Contains("`$InstallerName = 'Git-2.56.1.2-64-bit.exe'"))
  Check 'step 28: the undo asks for git.exe to be gone up to 180 s by default ([int]$GoneSec = 180)' $stepText.Contains('[int]$GoneSec = 180')
  $lockAt = $stepText.IndexOf('$stepLock = Enter-L2StepLock $LockFile "$PID"')
  $logAt = $stepText.IndexOf('Set-Content -LiteralPath $LogFile -Value "28_git $(Get-Date)"')
  Check "step 28: the lock is taken before the log starts anew (offsets $lockAt < $logAt)" (($lockAt -gt 0) -and ($logAt -gt $lockAt))
  Check 'step 28: no MSI code table copied from step 27 (1602 / 1603 / 1618 / 1638 / 3010 / 1641 nowhere)' (-not ($stepText -match '\b(1602|1603|1618|1638|3010|1641)\b'))
  # The order of the install (parsed): the elevated check, the Windows check, then the installer, then the record 'installing', then the start.
  $orderOk = {
    param([string]$ScriptText)
    $fn = Get-Body $ScriptText 'Invoke-L2GitInstall'
    if (-not $fn) { return $false }
    $calls = @($fn.FindAll({ param($node) $node -is [System.Management.Automation.Language.CommandAst] }, $true))
    $firstOf = { param($cmdName, $after) $hit = @($calls | Where-Object { ($_.GetCommandName() -eq $cmdName) -and ($_.Extent.StartOffset -gt $after) } | Sort-Object { $_.Extent.StartOffset }) | Select-Object -First 1; if ($hit) { $hit.Extent.StartOffset } else { -1 } }
    $ifOf = { param($a, $b) $node = @($fn.FindAll({ param($n) ($n -is [System.Management.Automation.Language.IfStatementAst]) -and $n.Clauses[0].Item1.Extent.Text.Contains($a) -and $n.Clauses[0].Item1.Extent.Text.Contains($b) }, $true)) | Select-Object -First 1; if ($node) { $node.Extent.StartOffset } else { -1 } }
    $adminAt = & $ifOf 'AssumeElevated' 'IsInRole'
    $osAt = & $ifOf 'Is64BitOperatingSystem' '.Major -lt 10'
    $getAt = & $firstOf 'Get-L2GitInstaller' 0
    $saveAt = & $firstOf 'Save-L2GitRecord' $getAt
    $startAt = & $firstOf 'Start-L2GitProc' 0
    return (($adminAt -ge 0) -and ($osAt -gt $adminAt) -and ($getAt -gt $osAt) -and ($saveAt -gt $getAt) -and ($startAt -gt $saveAt))
  }
  Check 'step 28 (parsed): elevated check -> Windows 10 / 64-bit check -> Get-L2GitInstaller -> Save-L2GitRecord (installing) -> Start-L2GitProc' (& $orderOk $stepText)
  $lateSave = $stepText.Replace("  Save-L2GitRecord `$recordData`r`n  Log ""Written before the installer", "  Log ""Written before the installer").Replace("  `$recordData.installer_pid = `$started.Proc.Id`r`n  Save-L2GitRecord `$recordData", "  `$recordData.installer_pid = `$started.Proc.Id")
  Check 'step 28 order (proof): without the saves before the start the parsed order fails' (($lateSave -ne $stepText) -and (-not (& $orderOk $lateSave)))
  $noOs = $stepText.Replace('if (($osVersion.Major -lt 10) -or (-not [Environment]::Is64BitOperatingSystem)) {', 'if ($false) {')
  Check 'step 28 order (proof): without the Windows check the parsed order fails' (($noOs -ne $stepText) -and (-not (& $orderOk $noOs)))
  $noAdmin = $stepText.Replace('if ($AssumeElevated -or ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {', 'if ($false) {')
  Check 'step 28 order (proof): without the elevated check the parsed order fails' (($noAdmin -ne $stepText) -and (-not (& $orderOk $noAdmin)))
  "== Names of variables: no two spellings of one name (case-blind PowerShell) in the new scripts and the files loaded with them"
  foreach ($group in @(@('28_git.ps1', '28_git_find.ps1'), @('01_setup.ps1', '28_git_find.ps1'), @('23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1', '23_world.ps1', '23_update_overlay.ps1', '28_git_find.ps1'))) {
    $clashes = @(Get-NameClashes @($group | ForEach-Object { Join-Path $Root "setup\$_" }))
    Check "$($group -join ' + '): no name with two spellings$(if ($clashes) { ': ' + ($clashes -join '; ') })" ($clashes.Count -eq 0)
  }
  $clashSpoil = Join-Path $TempRoot 'clash_spoil.ps1'
  Write-Text $clashSpoil ($findText + "`r`nfunction Get-L2GitSpoil {`r`n  param()`r`n  `$found = 1`r`n  `$Found = 2`r`n  return `$found`r`n}`r`n")
  Check 'names (proof): a function with $found and $Found is caught' (@(Get-NameClashes @($clashSpoil)).Count -gt 0)
  foreach ($parsed in @($StepSrc, $FindSrc, $Step01Src, $Step23Src)) {
    $errs = $null; $tokens = $null
    [void][System.Management.Automation.Language.Parser]::ParseFile($parsed, [ref]$tokens, [ref]$errs)
    Check "$([IO.Path]::GetFileName($parsed)) parses (Parser::ParseFile, $($errs.Count) errors)" ($errs.Count -eq 0)
  }
  foreach ($asciiFile in @($StepSrc, $FindSrc, (Join-Path $Root 'setup\28_git.bat'), (Join-Path $Root 'setup\28_git_undo.bat'), $PSCommandPath)) {
    Check "$([IO.Path]::GetFileName($asciiFile)): ASCII only" (-not ([IO.File]::ReadAllBytes($asciiFile) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  }

  "== The functions of 28_git_find.ps1 (dot-sourced here, stand-in places)"
  . $FindSrc
  $pf = Join-Path $TempRoot 'pure'
  $g240 = Set-FakeGit (Join-Path $pf 'a240\cmd') '2.40.0.windows.1'
  $answer = Test-L2GitExe $g240
  Check "Test-L2GitExe: 'git version 2.40.0.windows.1' - Version and Line ($($answer.Version) / $($answer.Line))" ($answer -and ($answer.Version -eq '2.40.0.windows.1') -and ($answer.Line -eq 'git version 2.40.0.windows.1') -and ($answer.Exe -eq $g240))
  [void](Test-L2GitExe $g240); [void](Test-L2GitExe $g240)
  $runs240 = @((Read-Text ($g240 + '.runs')).Split("`n") | Where-Object { $_ })
  Check "the memo: three asks, one run, the argument --version ($($runs240 -join ' / '))" (($runs240.Count -eq 1) -and ($runs240[0] -eq '--version'))
  $gMute = Set-FakeGit (Join-Path $pf 'mute\cmd') ''
  Check 'Test-L2GitExe: a git without an answer - $null' ($null -eq (Test-L2GitExe $gMute))
  $gSlow = Set-FakeGit (Join-Path $pf 'slow\cmd') '2.40.0.windows.1' 'git.exe' "sleep_ms=13000`n"
  $slowWatch = [Diagnostics.Stopwatch]::StartNew()
  $slowAnswer = Test-L2GitExe $gSlow
  $slowMs = $slowWatch.ElapsedMilliseconds
  Check "Test-L2GitExe: a git that answers after 13 s - `$null within the 10 s ($slowMs ms)" (($null -eq $slowAnswer) -and ($slowMs -lt 12500))
  # Every kind of place, each with its own git, in a stand-in registry; PATH of this process has one too.
  $places = Join-Path $pf 'places'
  $placeGit = [ordered]@{
    path = Set-FakeGit (Join-Path $places 'p_path') '2.1.0'
    step28 = Set-FakeGit (Join-Path $places "p record $CyrA\cmd") '2.2.0'
    'machine-path' = Set-FakeGit (Join-Path $places 'p_machine') '2.3.0'
    'user-path' = Set-FakeGit (Join-Path $places 'p_user') '2.4.0'
    registry = Set-FakeGit (Join-Path $places 'p_reg\cmd') '2.5.0'
    uninstall = Set-FakeGit (Join-Path $places 'p uninstall\cmd') '2.6.0'
    known = Set-FakeGit (Join-Path $places 'p_known\cmd') '2.7.0'
  }
  $placeReg = Join-Path $places 'reg'
  Write-Text (Join-Path $placeReg 'GitForWindows\InstallPath.value') (Join-Path $places 'p_reg')
  Write-Text (Join-Path $placeReg 'Microsoft\Windows\CurrentVersion\Uninstall\Git_x\InstallLocation.value') ('"' + (Join-Path $places 'p uninstall') + '\"')
  Write-Text (Join-Path $placeReg 'Microsoft\Windows\CurrentVersion\Uninstall\Other\InstallLocation.value') 'C:\l2git-nowhere'
  $placeRecord = Join-Path $places 'logs\28_git_state.json'
  $placeCase = [pscustomobject]@{ State = $placeRecord; Target = (Join-Path $places "p record $CyrA"); Installer = 'x' }
  Write-State $placeCase 'installed' $MySid
  $env:PATH = (Join-Path $places 'p_path') + ';' + $pathKeep
  $env:L2GITTEST_USER = Join-Path $places 'p_user'
  $cands = @(Get-L2GitCandidates $placeRecord @($placeReg) @((Join-Path $places 'p_known')) (Join-Path $places 'p_machine') '%L2GITTEST_USER%\')
  $cands2 = @(Get-L2GitCandidates $placeRecord @($placeReg) @((Join-Path $places 'p_known')) ((Join-Path $places 'p_machine') + ';' + (Join-Path $places 'p_known\cmd')) '%L2GITTEST_USER%\')
  $env:PATH = $pathKeep
  $wantOrder = @($placeGit.Keys)
  $wantFiles = @($placeGit.Values)
  $ourCands = @($cands | Where-Object { $_.File -like "$places\*" })
  $gotOrder = @($ourCands | ForEach-Object { $_.Source })
  $gotFiles = @($ourCands | ForEach-Object { $_.File })
  Check "Get-L2GitCandidates: path, step28, machine-path, user-path (%VAR% expanded), registry, uninstall (a quoted InstallLocation), known - in this order, each its own file ($($gotOrder -join ', '))" ((($gotOrder -join ',') -eq ($wantOrder -join ',')) -and (($gotFiles -join '|') -eq ($wantFiles -join '|')))
  $knownHits = @($cands2 | Where-Object { $_.File -eq $placeGit.known })
  Check "Get-L2GitCandidates: a file in two places (a machine PATH entry and the known folder) is listed once, at its first place ($(($knownHits | ForEach-Object { $_.Source }) -join ', '))" (($knownHits.Count -eq 1) -and ($knownHits[0].Source -eq 'machine-path') -and ($cands2.Count -eq ($cands.Count)))
  Check 'Get-L2GitCandidates: nothing of the real PC with an empty list of roots, known folders and PATH texts none (no real record)' (@(Get-L2GitCandidates (Join-Path $places 'none.json') @() @('none') 'none' 'none' | Where-Object { $_.Source -ne 'path' }).Count -eq 0)
  # Find: a git of PATH that does not answer is passed over; the lines of what was asked.
  $env:PATH = (Split-Path -Parent $gMute) + ';' + ($BasePath -join ';')
  $seenSkip = New-Object 'System.Collections.Generic.List[string]'
  $findSkip = Find-L2GitUsable $placeRecord @() @('none') 'none' 'none' @() $seenSkip
  $findNone = Find-L2GitUsable $placeRecord @() @('none') 'none' 'none' @('step28')
  $env:PATH = $pathKeep
  Check "Find-L2GitUsable: the first git of PATH does not answer - the record's git (step28, 2.2.0, its cmd folder for PATH) ($($findSkip.Source) $($findSkip.Version) $($findSkip.PathDir))" ($findSkip -and ($findSkip.Source -eq 'step28') -and ($findSkip.Version -eq '2.2.0') -and ($findSkip.PathDir -eq (Split-Path -Parent $placeGit.step28)))
  Check "Find-L2GitUsable: one line per git asked, '(<source>): <file> - <answer>' ($($seenSkip -join ' | '))" (($seenSkip.Count -eq 2) -and ($seenSkip[0] -ceq "(path): $gMute - no answer") -and ($seenSkip[1] -ceq "(step28): $($placeGit.step28) - git version 2.2.0"))
  Check 'Find-L2GitUsable: -SkipSources step28 - the record is not looked at, nothing else answers - $null' ($null -eq $findNone)
  # Use-L2GitInPath: the folder Find-L2GitUsable gives goes in front of PATH of this process.
  $noRec = Join-Path $pf 'norecord.json'
  $useCase = {
    param([string]$PathFront, [string[]]$Known, [string]$Machine, [string]$User = 'none')
    $env:PATH = $(if ($PathFront) { $PathFront + ';' } else { '' }) + ($BasePath -join ';')
    $before = $env:PATH
    $used = Use-L2GitInPath $noRec @() $Known $Machine $User
    $after = $env:PATH
    $env:PATH = $pathKeep
    return @{ Used = $used; Before = $before; After = $after }
  }
  $ua = & $useCase (Split-Path -Parent $g240) @('none') 'none'
  Check "Use-L2GitInPath: the first git of PATH answers - PATH unchanged, PathDir empty ($($ua.Used.Exe))" ($ua.Used -and ($ua.Used.Exe -eq $g240) -and ($ua.After -ceq $ua.Before) -and (-not $ua.Used.PathDir))
  # 12.12 (the review of step 28): the first git of PATH answers - nothing else is read (no candidates, no registry).
  $candsKeep = ${function:Get-L2GitCandidates}
  $script:CandReads = 0
  Set-Item function:Get-L2GitCandidates { $script:CandReads++; & $candsKeep @args }
  $uaRead = & $useCase (Split-Path -Parent $g240) @('none') 'none'
  $readWhenFirst = $script:CandReads
  $uaMute = & $useCase (Split-Path -Parent $gMute) @('none') 'none'
  $readWhenMute = $script:CandReads - $readWhenFirst
  $firstMutant = $findText.Replace("    if (`$firstAnswer) { return [pscustomobject]@{ Exe = `$firstAnswer.Exe; Version = `$firstAnswer.Version; Line = `$firstAnswer.Line; Source = 'path'; PathDir = '' } }`r`n", '')
  Set-Item function:Find-L2GitUsable (Get-Body $firstMutant 'Find-L2GitUsable').Body.GetScriptBlock()
  $script:CandReads = 0
  [void](& $useCase (Split-Path -Parent $g240) @('none') 'none')
  $readMutant = $script:CandReads
  Set-Item function:Find-L2GitUsable (Get-Body $findText 'Find-L2GitUsable').Body.GetScriptBlock()
  Set-Item function:Get-L2GitCandidates $candsKeep
  Check "Use-L2GitInPath: the first git of PATH answers - the candidates are not read ($readWhenFirst reads; $($uaRead.Used.Exe))" (($readWhenFirst -eq 0) -and $uaRead.Used -and ($uaRead.Used.Exe -eq $g240))
  Check "Use-L2GitInPath: the first git of PATH is mute - the candidates are read ($readWhenMute)" (($readWhenMute -eq 1) -and ($null -eq $uaMute.Used))
  Check "Use-L2GitInPath (proof): without the early return the candidates are read ($readMutant; the copy differs: $($firstMutant -ne $findText))" (($firstMutant -ne $findText) -and ($readMutant -ge 1))
  $kDir = Join-Path $pf "known $CyrB"
  $kGit = Set-FakeGit (Join-Path $kDir 'cmd') $Pinned
  $ub = & $useCase '' @($kDir) 'none'
  Check "Use-L2GitInPath: no git in PATH, a known folder - PATH gets only <known>\cmd in front ($($ub.After.Split(';')[0]))" ($ub.Used -and ($ub.Used.Exe -eq $kGit) -and ($ub.After -ceq ((Join-Path $kDir 'cmd') + ';' + $ub.Before)) -and ($ub.Used.PathDir -eq (Join-Path $kDir 'cmd')))
  $rDir = Join-Path $pf 'gitroot'
  $rCmd = Set-FakeGit (Join-Path $rDir 'cmd') $Pinned
  [void](Set-FakeGit (Join-Path $rDir 'bin') $Pinned)
  [void](Set-FakeGit (Join-Path $rDir 'usr\bin') $Pinned)
  [void](Set-FakeGit (Join-Path $rDir 'mingw64\bin') $Pinned)
  $rootPath = (Join-Path $rDir 'mingw64\bin') + ';' + (Join-Path $rDir 'usr\bin') + ';' + (Join-Path $rDir 'bin')
  $uc = & $useCase '' @('none') $rootPath
  $addedC = @($uc.After.Split(';') | Where-Object { $uc.Before.Split(';') -notcontains $_ })
  Check "Use-L2GitInPath: found by a machine PATH entry mingw64\bin - only <root>\cmd goes in front, no bin / usr\bin / mingw64\bin ($($addedC -join ' | '))" ($uc.Used -and ($uc.Used.Exe -eq $rCmd) -and (($addedC -join '|') -eq (Join-Path $rDir 'cmd')) -and $uc.After.StartsWith((Join-Path $rDir 'cmd') + ';'))
  $sDir = Join-Path $pf 'scoop\shims'
  $sGit = Set-FakeGit $sDir $Pinned
  $ud = & $useCase '' @('none') $sDir
  Check "Use-L2GitInPath: a git of a machine PATH entry without a folder cmd near it - its own folder goes in front ($($ud.After.Split(';')[0]))" ($ud.Used -and ($ud.Used.Exe -eq $sGit) -and ($ud.Used.Source -eq 'machine-path') -and ($ud.Used.PathDir -eq $sDir) -and ($ud.After -ceq ($sDir + ';' + $ud.Before)))
  $udu = & $useCase '' @('none') 'none' $sDir
  Check "Use-L2GitInPath: the same in the user PATH - its own folder goes in front ($($udu.Used.Source))" ($udu.Used -and ($udu.Used.Source -eq 'user-path') -and ($udu.After -ceq ($sDir + ';' + $udu.Before)))
  $regOnly = Join-Path $pf 'regnocmd'
  $regOnlyRoot = Join-Path $regOnly 'reg'
  [void](Set-FakeGit (Join-Path $regOnly 'Git') $Pinned)
  Write-Text (Join-Path $regOnlyRoot 'GitForWindows\InstallPath.value') (Join-Path $regOnly 'Git')
  $env:PATH = $BasePath -join ';'
  $regOnlyUsed = Use-L2GitInPath $noRec @($regOnlyRoot) @((Join-Path $regOnly 'Git')) 'none' 'none'
  $env:PATH = $pathKeep
  Check 'Use-L2GitInPath: a git of the registry / a known folder right in the folder (no cmd\git.exe) - not used, $null' ($null -eq $regOnlyUsed)
  $eDir = Join-Path $pf 'mutecmd'
  [void](Set-FakeGit (Join-Path $eDir 'bin') $Pinned)
  [void](Set-FakeGit (Join-Path $eDir 'cmd') '')
  $ue = & $useCase '' @('none') (Join-Path $eDir 'bin')
  Check 'Use-L2GitInPath: bin\git.exe answers, cmd\git.exe does not - $null, PATH unchanged' (($null -eq $ue.Used) -and ($ue.After -ceq $ue.Before))
  $useText = (Get-Body $findText 'Use-L2GitInPath').Extent.Text
  $useDirKeep = (Get-Body $findText 'Get-L2GitUseDir').Body.GetScriptBlock()
  $parentMutant = $findText.Replace("  `$cmdDir = Get-L2GitCmdDir `$Exe`r`n", "  `$cmdDir = ''`r`n")
  Check 'mutant ''the folder of the found git in front of PATH (no look for cmd)'': the fix is taken back in the copy' ($parentMutant -ne $findText)
  Set-Item function:Get-L2GitUseDir (Get-Body $parentMutant 'Get-L2GitUseDir').Body.GetScriptBlock()
  $ucm = & $useCase '' @('none') $rootPath
  Set-Item function:Get-L2GitUseDir $useDirKeep
  Check "Use-L2GitInPath (proof): with the folder of the found git mingw64\bin goes in front ($($ucm.After.Split(';')[0]))" ($ucm.After.Split(';')[0] -eq (Join-Path $rDir 'mingw64\bin'))
  $ownMutant = $findText.Replace("  if (`$FoundIn -in @('path', 'machine-path', 'user-path')) { return [IO.Path]::GetDirectoryName(`$Exe) }`r`n", '')
  Set-Item function:Get-L2GitUseDir (Get-Body $ownMutant 'Get-L2GitUseDir').Body.GetScriptBlock()
  $udm = & $useCase '' @('none') 'none' $sDir
  Set-Item function:Get-L2GitUseDir $useDirKeep
  Check "Use-L2GitInPath (proof): without the own folder of a PATH entry the git of the user PATH is not used (the copy differs: $($ownMutant -ne $findText))" (($ownMutant -ne $findText) -and ($null -eq $udm.Used))
  Check 'Use-L2GitInPath: one PATH assignment, $env:PATH = $found.PathDir + '';'' + $env:PATH' ($useText.Contains("`$env:PATH = `$found.PathDir + ';' + `$env:PATH") -and ([regex]::Matches($useText, '\$env:PATH\s*=').Count -eq 1))
  # The record, the registered signs, a new window, the leftovers.
  $badRecord = Join-Path $pf 'rec\bad.json'
  Write-Text $badRecord '{ "format": 1, "state": '
  Check 'Read-L2GitRecord: a cut JSON - a reason' ((Read-L2GitRecord $badRecord).Why -match 'cannot be read')
  Write-Text $badRecord '{ "format": 2, "state": "installed", "version": "2.56.1.windows.2", "target_dir": "C:\\x", "user_sid": "S-1" }'
  Check 'Read-L2GitRecord: format 2 - a reason' ((Read-L2GitRecord $badRecord).Why -match 'format')
  Write-Text $badRecord '{ "format": 1, "state": "installed", "version": "2.56.1 windows", "target_dir": "C:\\x", "user_sid": "S-1" }'
  Check 'Read-L2GitRecord: a version that is no git version - a reason' ((Read-L2GitRecord $badRecord).Why -match 'version')
  foreach ($badTarget in @(@('C:\x\..\y', '..'), @('\Git', 'drive-relative'), @('C:/Git', 'slash'), @('x', 'relative'))) {
    Write-Text $badRecord ('{ "format": 1, "state": "installed", "version": "2.56.1.windows.2", "target_dir": ' + (ConvertTo-Json $badTarget[0]) + ', "user_sid": "S-1" }')
    Check "Read-L2GitRecord: target_dir $($badTarget[0]) ($($badTarget[1])) - not a full path" ((Read-L2GitRecord $badRecord).Why -match 'target_dir .* is not a full path')
  }
  Write-Text $badRecord '{ "format": 1, "state": "installed", "version": "2.56.1.windows.2", "target_dir": "C:\\Git 2\\", "user_sid": "S-1" }'
  Check 'Read-L2GitRecord: a full target_dir with a closing backslash - read' (-not (Read-L2GitRecord $badRecord).Why)
  $sigReg = Join-Path $pf 'sigreg'
  Write-Text (Join-Path $sigReg 'GitForWindows\InstallPath.value') 'C:\l2git-gone'
  $sigDir = Join-Path $pf 'sigloc'
  [void](Set-FakeGit (Join-Path $sigDir 'cmd') '')
  Write-Text (Join-Path $sigReg 'Microsoft\Windows\CurrentVersion\Uninstall\{G}\InstallLocation.value') ('"' + $sigDir + '"')
  Write-Text (Join-Path $sigReg 'Microsoft\Windows\CurrentVersion\Uninstall\{G}\DisplayName.value') 'Git'
  Write-Text (Join-Path $sigReg 'Microsoft\Windows\CurrentVersion\Uninstall\{N}\InstallLocation.value') 'C:\l2git-other-app'
  $sigTarget = Join-Path $pf 'sigtarget'
  Write-Text (Join-Path $sigTarget 'unins000.exe') 'x'
  $signs = @(Get-L2GitRegistered $sigTarget @($sigReg))
  Check "Get-L2GitRegistered: the key GitForWindows, the Uninstall entry with cmd\git.exe (not the other one), unins000.exe in the target ($(($signs | ForEach-Object { $_.What }) -join '; '))" (($signs.Count -eq 3) -and ($signs[0].Dir -eq 'C:\l2git-gone') -and ($signs[1].Dir -eq $sigDir) -and ($signs[2].Dir -eq $sigTarget))
  Check 'Get-L2GitRegistered: nothing with no roots and a target folder that is not there' (@(Get-L2GitRegistered (Join-Path $pf 'none') @()).Count -eq 0)
  $nwA = Join-Path $pf 'nwA'
  $nwB = Join-Path $pf "nw $CyrB"
  [void](Set-FakeGit $nwA '')
  [void](Set-FakeGit $nwB '')
  $env:L2GITTEST_NW = $nwB
  Check 'Get-L2GitNewWindowGit: the user PATH entry (%VAR% expanded) when the machine PATH has none' ((Get-L2GitNewWindowGit 'C:\l2git-none' '%L2GITTEST_NW%\') -eq (Join-Path $nwB 'git.exe'))
  Check 'Get-L2GitNewWindowGit: the machine PATH comes first; a quoted entry is read' ((Get-L2GitNewWindowGit "C:\l2git-none;""$nwA""" "$nwB") -eq (Join-Path $nwA 'git.exe'))
  $leftovers = @(Get-L2GitPathLeftovers "C:\a;$nwB;$nwB\cmd\;C:\b;$nwB-other" $nwB)
  Check "Get-L2GitPathLeftovers: the folder and below, the raw lines, not a sibling ($($leftovers -join ' | '))" (($leftovers.Count -eq 2) -and ($leftovers[0] -eq $nwB) -and ($leftovers[1] -eq "$nwB\cmd\"))

  "== Guards of the harness"
  $guardCase = New-GitCase 'guard'
  $guardText = ''
  try { [void](Invoke-Step28 $guardCase @() 'https://github.com/git-for-windows/git/releases/download/v2.56.1.windows.2/Git-2.56.1.2-64-bit.exe') } catch { $guardText = $_.Exception.Message }
  Check "the harness refuses step 28 with an https address, before any process ($guardText)" ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guardCase.Log)))
  $guardText = ''
  try { [void](Invoke-Step28 $guardCase @() 'HTTP://example.invalid/x.exe') } catch { $guardText = $_.Exception.Message }
  Check 'the harness refuses an HTTP address in capitals too' ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guardCase.Log)))

  "== 1. A fresh install: TargetDir under a profile with a space and Cyrillic letters"
  $c1 = New-GitCase 'fresh'
  $c1.User = Join-Path $c1.Target 'cmd'
  $run = Invoke-Step28 $c1
  Check "1: exit 0, SETUP 28 FINISHED: Git for Windows 2.56.1 (git version $Pinned) is installed in <target> (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git for Windows 2.56.1 (git version $Pinned) is installed in $($c1.Target)"))
  $calls1 = Get-Calls $c1
  $want1 = & $installLine $c1
  Check "1: one installer call, the command line exactly ($($calls1.Count) call(s))" (($calls1.Count -eq 1) -and ($calls1[0] -ceq $want1))
  if (($calls1.Count -ge 1) -and ($calls1[0] -cne $want1)) { "        got:  $($calls1[0])"; "        want: $want1" }
  $args1 = @((Read-Text (Join-Path $c1.Inst 'fake_args.txt')).Split("`n"))
  $installLog1 = Join-Path $c1.LogDir '28_git_install.log'
  $wantArgs = @('/VERYSILENT', '/NORESTART', '/NOCANCEL', '/SP-', '/SUPPRESSMSGBOXES', "/DIR=$($c1.Target)", "/LOG=$installLog1", '/o:PathOption=Cmd')
  Check "1: the installer gets each parameter as one argument ($($args1.Count) of $($wantArgs.Count))" ((($args1 -join '|') -ceq ($wantArgs -join '|')))
  Check '1: the installer wrote the file of /LOG= (setup\logs\28_git_install.log of the case)' ([IO.File]::Exists($installLog1))
  Check '1: the record was there with state installing when the installer started (by fact)' ((Read-Text (Join-Path $c1.Inst 'fake_seen_state.txt')) -match '"state":\s*"installing"')
  $state1 = Read-State $c1
  $pid1 = Get-Pid $c1
  $unins1 = Join-Path $c1.Target 'unins000.exe'
  $fieldsOk = $state1 -and ($state1.format -eq 1) -and ($state1.state -eq 'installed') -and ($state1.version -eq $Pinned) -and ($state1.target_dir -eq $c1.Target) -and ($state1.installer -eq $c1.Installer) -and ($state1.sha256 -eq $FakeSha) -and ($state1.url -eq $FakeInstaller) -and ($state1.user_sid -eq $MySid) -and ($state1.installer_pid -eq $pid1) -and ($state1.exit_code -eq 0) -and $state1.started_utc -and $state1.finished_utc -and ($state1.user_path_before -eq $c1.User) -and ($state1.PSObject.Properties.Name -contains 'machine_path_before')
  Check "1: the record - installed, every field (pid $pid1, sid, sha256, url, installer, times, exit_code 0, PATH before)" $fieldsOk
  Check "1: the record keeps the print of cmd\git.exe ($($state1.git_exe_print))" ($state1.git_exe_print -and ($state1.git_exe_print -ceq (Get-FilePrint (Join-Path $c1.Target 'cmd\git.exe'))))
  Check "1: the record keeps the uninstaller <target>\unins000.exe and its print ($($state1.uninstaller_print))" (($state1.uninstaller -eq $unins1) -and $state1.uninstaller_print -and ($state1.uninstaller_print -ceq (Get-FilePrint $unins1)))
  Check '1: the installer stays in the installer folder under its name, no .part' ([IO.File]::Exists($c1.Installer) -and (-not [IO.File]::Exists($c1.Installer + '.part')))
  Check '1: the log - the signature line and its WARNING (the fake is not signed)' (($run.Log -match '(?m)^Signature: NotSigned, ') -and ($run.Log -match '(?m)^WARNING: the signature of the installer is NotSigned'))
  Check '1: the log - PATH of the machine and of the user before and after (read only)' ($run.Log.Contains('PATH of the machine before: ') -and $run.Log.Contains("PATH of the user before: $($c1.User)") -and $run.Log.Contains('PATH of the machine after: ') -and $run.Log.Contains("PATH of the user after: $($c1.User)"))
  Check '1: the log - a new window finds this Git (the user PATH has <target>\cmd)' ($run.Log.Contains("A new window finds this Git for the command git ($($c1.Target)\cmd\git.exe)."))
  Check '1: the log - the record written before the installer' ($run.Log -match '(?m)^Written before the installer: ')
  $cfgLines = @($c1.Cfg | ForEach-Object { "Git config before: $_ - not there"; "Git config after: $_ - not there" })
  Check "1: the log - each watched git config before and after the installer ($($cfgLines.Count) lines: not there), no WARNING about them" ((@($cfgLines | Where-Object { -not $run.Log.Contains($_) }).Count -eq 0) -and (-not $run.Log.Contains('WARNING: the git config')))

  "== 2. The same run again: the record answers, nothing is installed"
  $run = Invoke-Step28 $c1
  Check "2: exit 0, FINISHED installed by this step answers, no second installer call (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git $Pinned installed by this step answers ($($c1.Target)\cmd\git.exe) - nothing to install") -and ((Get-Calls $c1).Count -eq 1))
  $c2 = New-GitCase 'newwindow_none'
  $run = Invoke-Step28 $c2
  Check '2: PATH of the machine and of the user without git.exe - the WARNING a new window will not find git' ($run.Log -match '(?m)^WARNING: PATH of the machine and of the user has no git\.exe - a new window will not find the command git\.')
  $c2b = New-GitCase 'newwindow_other'
  $otherGit = Set-FakeGit (Join-Path $c2b.Dir 'other\cmd') ''
  $c2b.Machine = Split-Path -Parent $otherGit
  $run = Invoke-Step28 $c2b
  Check "2: the machine PATH has another git.exe (it does not answer) - installed, the WARNING names it (end '$($run.End)')" (($run.Code -eq 0) -and $run.Log.Contains("WARNING: a new window starts $otherGit for the command git, not $($c2b.Target)\cmd\git.exe"))

  "== 3. Mutants of the command line"
  $c3 = New-GitCase 'mut_pathoption'
  Set-Mutant $StepSrc $c3.Step '/o:PathOption=Cmd dropped' @('" /o:PathOption=Cmd''', '"''')
  [void](Invoke-Step28 $c3)
  $calls3 = Get-Calls $c3
  Check '3 (proof): without /o:PathOption=Cmd the exact command line check fails' (($calls3.Count -eq 1) -and ($calls3[0] -cne (& $installLine $c3)))
  $c3b = New-GitCase 'mut_quotes'
  Set-Mutant $StepSrc $c3b.Step '/DIR without quotes' @('/DIR="'' + $TargetDir + ''" /LOG=', '/DIR='' + $TargetDir + '' /LOG=')
  $run = Invoke-Step28 $c3b
  $args3b = @((Read-Text (Join-Path $c3b.Inst 'fake_args.txt')).Split("`n"))
  Check "3 (proof): without the quotes the target with a space is split - the installer gets another /DIR ($($args3b.Count) arguments, end '$($run.End)')" (($args3b -notcontains "/DIR=$($c3b.Target)") -and ($run.Code -eq 1))

  "== 4. The pinned file: SHA-256, size, a wrong file already there"
  $c4 = New-GitCase 'badsha'
  $run = Invoke-Step28 $c4 @() $FakeInstaller ('0' * 64)
  Check "4: a wrong SHA-256 - exit 1, FAILED is not the pinned file, deleted, not run, no record (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 28 FAILED: the downloaded file is not the pinned Git-2.56.1.2-64-bit.exe (SHA-256 $FakeSha, expected $('0' * 64); $FakeBytes bytes, expected $FakeBytes). The file was deleted, nothing was installed. If a second run says the same - tell the developers and do not install that file.") -and (@(Get-ChildItem -LiteralPath $c4.Inst -Filter 'Git-2.56.1.2-64-bit.exe*' -File).Count -eq 0) -and ((Get-Calls $c4).Count -eq 0) -and (-not [IO.File]::Exists($c4.State)))
  $c4b = New-GitCase 'badsize'
  $run = Invoke-Step28 $c4b @() $FakeInstaller $FakeSha ($FakeBytes + 1)
  Check "4: a wrong size with the right SHA-256 - FAILED, deleted, not run, no record (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "*$FakeBytes bytes, expected $($FakeBytes + 1)*") -and (@(Get-ChildItem -LiteralPath $c4b.Inst -Filter 'Git-2.56.1.2-64-bit.exe*' -File).Count -eq 0) -and ((Get-Calls $c4b).Count -eq 0) -and (-not [IO.File]::Exists($c4b.State)))
  $c4c = New-GitCase 'badfile'
  Write-Text $c4c.Installer 'not the installer'
  $run = Invoke-Step28 $c4c
  Check "4: a wrong file already in the installer folder - checked again, deleted, FAILED, not run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 FAILED: the downloaded file is not the pinned*') -and (-not [IO.File]::Exists($c4c.Installer)) -and ((Get-Calls $c4c).Count -eq 0))
  $run = Invoke-Step28 $c4c
  Check "4: the second run downloads the pinned file and installs (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 28 FINISHED: Git for Windows 2.56.1 *is installed*'))
  $c4d = New-GitCase 'mut_sha'
  Set-Mutant $StepSrc $c4d.Step 'the check of the download off' @('  if (($gotSha -ne $WantSha) -or (($WantBytes -ge 0) -and ($gotBytes -ne $WantBytes))) {', '  if ($false) {')
  [void](Invoke-Step28 $c4d @() $FakeInstaller ('0' * 64))
  Check '4 (proof): without the check a wrong SHA-256 reaches the installer' ((Get-Calls $c4d).Count -gt 0)

  "== 5. The download: a missing source, a file:// address"
  $c5 = New-GitCase 'nosource'
  $run = Invoke-Step28 $c5 @() (Join-Path $c5.Dir 'nowhere\git.exe')
  Check "5: a source that is not there - exit 1, FAILED cannot download ... Nothing was installed, no record, not run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 FAILED: cannot download *: *. Nothing was installed. Check the internet connection and run this step again, or install Git for Windows yourself.') -and (-not [IO.File]::Exists($c5.State)) -and ((Get-Calls $c5).Count -eq 0) -and (@(Get-ChildItem -LiteralPath $c5.Inst -Filter 'Git-2.56.1.2-64-bit.exe*' -File).Count -eq 0))
  $c5b = New-GitCase 'fileuri'
  $run = Invoke-Step28 $c5b @() ([Uri]$FakeInstaller).AbsoluteUri
  Check "5: a file:// address downloads and installs (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 28 FINISHED: Git for Windows 2.56.1 *') -and ((Read-State $c5b).url -like 'file:///*'))

  "== 6. Exit codes of the installer: 0 and a git that answers is the only success"
  $codeCases = @(
    @{ Name = 'c1'; Mode = 'code:1'; End = 'SETUP 28 FAILED: the Git installer ended with code 1, its log is *28_git_install.log. Nothing was installed.'; State = $null },
    @{ Name = 'c2'; Mode = 'code:2'; End = 'SETUP 28 FAILED: the Git installer ended with code 2, its log is *28_git_install.log. Nothing was installed.'; State = $null },
    @{ Name = 'cneg'; Mode = 'code:-1073741819'; End = 'SETUP 28 FAILED: the Git installer ended with code -1073741819, its log is *Nothing was installed.'; State = $null },
    @{ Name = 'cpart'; Mode = 'part:5'; End = 'SETUP 28 FAILED: the Git installer ended with code 5, its log is *28_git_install.log. A part may be installed: run 28_git_undo.bat, then this step again.'; State = 'failed' },
    @{ Name = 'cnogit'; Mode = 'no_git'; End = 'SETUP 28 FAILED: the Git installer ended with code 0, but *\cmd\git.exe is not there, its log is *Nothing was installed.'; State = $null },
    @{ Name = 'cwrong'; Mode = 'wrong_version'; End = 'SETUP 28 FAILED: the Git installer ended with code 0, but *\cmd\git.exe answers git version 2.40.0.windows.1, its log is *A part may be installed*'; State = 'failed' })
  foreach ($codeCase in $codeCases) {
    $cc = New-GitCase $codeCase.Name $codeCase.Mode
    $run = Invoke-Step28 $cc
    $ccState = Read-State $cc
    $ccUnins = Join-Path $cc.Target 'unins000.exe'
    $stateOkHere = if ($null -eq $codeCase.State) { $null -eq $ccState } else { $ccState -and ($ccState.state -eq $codeCase.State) -and ($null -ne $ccState.exit_code) -and ($ccState.git_exe_print -ceq (Get-FilePrint (Join-Path $cc.Target 'cmd\git.exe'))) -and ($ccState.uninstaller -eq $ccUnins) -and ($ccState.uninstaller_print -ceq (Get-FilePrint $ccUnins)) }
    Check "6: $($codeCase.Mode) - exit 1, the end line, record $(if ($codeCase.State) { "$($codeCase.State) with the code, the prints of git.exe and of the uninstaller" } else { 'removed' }) (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like $codeCase.End) -and $stateOkHere)
  }
  $c6m = New-GitCase 'mut_success' 'no_git'
  Set-Mutant $StepSrc $c6m.Step 'success by the code alone' @('  if (($run.Code -eq 0) -and $check.Ok) {', '  if ($run.Code -eq 0) {')
  $run = Invoke-Step28 $c6m
  Check "6 (proof): with success by the code alone a missing git.exe FINISHES (code $($run.Code))" ($run.Code -eq 0)
  $c6t = New-GitCase 'two_unins' 'two_unins'
  $run = Invoke-Step28 $c6t
  $state6t = Read-State $c6t
  Check "6: two uninstallers in the target - still a success, the record keeps none, the log says so (end '$($run.End)')" (($run.Code -eq 0) -and ($state6t.state -eq 'installed') -and (-not $state6t.uninstaller) -and (-not $state6t.uninstaller_print) -and $run.Log.Contains("Uninstaller: 2 files unins???.exe in $($c6t.Target) - the record keeps none"))
  $run = Invoke-Step28 $c6t @('-Undo')
  Check "6: its undo - UNDO FAILED with Windows Settings - Apps, nothing run, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 UNDO FAILED: the uninstaller step 28 recorded * is not in * with its print*Windows Settings - Apps - Git*') -and ((Get-Calls $c6t).Count -eq 1) -and [IO.File]::Exists($c6t.State))

  "== 7. A timeout: the installer is not killed, the next run reads the result"
  $c7 = New-GitCase 'hang' 'hang'
  $c7.Timeout = 2
  Write-Text (Join-Path $c7.Inst 'fake_hang_ms.txt') '9000'
  $hangWatch = [Diagnostics.Stopwatch]::StartNew()
  $run = Invoke-Step28 $c7
  $hangMs = $hangWatch.ElapsedMilliseconds
  $pid7 = Get-Pid $c7
  $state7 = Read-State $c7
  Check "7: exit 1 in $hangMs ms, FAILED did not end in 2 s, record installing with the pid of the installer ($pid7) (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 FAILED: the Git installer did not end in 2 s (PID $pid7); it was not stopped*") -and $state7 -and ($state7.state -eq 'installing') -and ($state7.installer_pid -eq $pid7) -and ($hangMs -lt 8500))
  $alive7 = [bool](Get-Process -Id $pid7 -ErrorAction SilentlyContinue)
  $run = Invoke-Step28 $c7
  Check "7: a run while the installer still runs (alive $alive7) - FAILED still runs, nothing changed (end '$($run.End)')" ($alive7 -and ($run.Code -eq 1) -and ($run.End -like "SETUP 28 FAILED: the Git installer of an earlier run still runs (PID $pid7)*") -and ((Get-Calls $c7).Count -eq 1))
  $gone7 = Wait-Gone $pid7 30000
  Check "7: the installer was not killed - it ended by itself and finished its work (fake_done.txt; gone $gone7)" ($gone7 -and [IO.File]::Exists((Join-Path $c7.Inst 'fake_done.txt')))
  $run = Invoke-Step28 $c7
  $state7 = Read-State $c7
  Check "7: the next run - FINISHED, the record set to installed, no new installer call (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like "SETUP 28 FINISHED: Git $Pinned installed by this step answers*") -and ($state7.state -eq 'installed') -and $run.Log.Contains('the record is set to installed') -and ((Get-Calls $c7).Count -eq 1))
  Check "7: the record 'installing' without a print got the print of git.exe on the move to installed ($($state7.git_exe_print))" ($state7.git_exe_print -and ($state7.git_exe_print -ceq (Get-FilePrint (Join-Path $c7.Target 'cmd\git.exe'))))
  $unins7 = Join-Path $c7.Target 'unins000.exe'
  Check "7: ... and the only uninstaller with its print ($($state7.uninstaller_print))" (($state7.uninstaller -eq $unins7) -and $state7.uninstaller_print -and ($state7.uninstaller_print -ceq (Get-FilePrint $unins7)) -and $run.Log.Contains("Uninstaller: $unins7 (print "))
  $run = Invoke-Step28 $c7 @('-Undo')
  Check "7: the undo of that recovered record - UNDO FINISHED, git.exe and the record gone (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 UNDO FINISHED: Git for Windows 2.56.1 removed from $($c7.Target)") -and (-not [IO.File]::Exists((Join-Path $c7.Target 'cmd\git.exe'))) -and (-not [IO.File]::Exists($c7.State)) -and ((Get-Calls $c7).Count -eq 2))
  $c7m = New-GitCase 'mut_kill' 'hang'
  $c7m.Timeout = 2
  Write-Text (Join-Path $c7m.Inst 'fake_hang_ms.txt') '6000'
  Set-Mutant $StepSrc $c7m.Step 'kill on the timeout' @('  $run = Wait-L2GitProc $started ($TimeoutSec * 1000) $false', '  $run = Wait-L2GitProc $started ($TimeoutSec * 1000) $true')
  [void](Invoke-Step28 $c7m)
  [void](Wait-Gone (Get-Pid $c7m) 15000)
  Start-Sleep -Milliseconds 300
  Check '7 (proof): a step that kills on the timeout leaves no fake_done.txt' (-not [IO.File]::Exists((Join-Path $c7m.Inst 'fake_done.txt')))

  "== 8. What is found decides"
  $noChange = { param($Case) (-not [IO.File]::Exists($Case.State)) -and (-not [IO.File]::Exists($Case.Installer)) -and ((Get-Calls $Case).Count -eq 0) }
  $c8a = New-GitCase 'path240'
  $p8a = Set-FakeGit $c8a.PathDir '2.40.0.windows.1'
  $run = Invoke-Step28 $c8a
  Check "8: git 2.40 in PATH - exit 0, FINISHED nothing to install, no record, nothing downloaded or run (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git 2.40.0.windows.1 answers ($p8a) - nothing to install") -and (& $noChange $c8a))
  $c8b = New-GitCase 'known'
  $k8b = Set-FakeGit (Join-Path $c8b.Dir 'Known Git\cmd') '2.45.0.windows.1'
  $c8b.Known = Join-Path $c8b.Dir 'Known Git'
  $run = Invoke-Step28 $c8b
  Check "8: git only in a known folder - FINISHED nothing to install, the log line Found (known) (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git 2.45.0.windows.1 answers ($k8b) - nothing to install") -and $run.Log.Contains("Found (known): $k8b - git version 2.45.0.windows.1") -and (& $noChange $c8b))
  $c8c = New-GitCase 'regkey'
  $r8c = Set-FakeGit (Join-Path $c8c.Dir "Reg $CyrA\cmd") '2.46.0.windows.1'
  Write-Text (Join-Path $c8c.Reg 'GitForWindows\InstallPath.value') (Join-Path $c8c.Dir "Reg $CyrA")
  $run = Invoke-Step28 $c8c
  Check "8: InstallPath of GitForWindows answers - FINISHED nothing to install (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git 2.46.0.windows.1 answers ($r8c) - nothing to install") -and (& $noChange $c8c))
  $c8d = New-GitCase 'machinepath'
  $m8d = Set-FakeGit (Join-Path $c8d.Dir 'mp\cmd') '2.47.0.windows.1'
  $c8d.Machine = 'C:\l2git-none;' + (Split-Path -Parent $m8d)
  $run = Invoke-Step28 $c8d
  Check "8: a git of the machine PATH (not in PATH of the process) - FINISHED nothing to install (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git 2.47.0.windows.1 answers ($m8d) - nothing to install") -and (& $noChange $c8d))
  $c8e = New-GitCase 'pathmute'
  [void](Set-FakeGit $c8e.PathDir '')
  $u8e = Set-FakeGit (Join-Path $c8e.Dir 'up\cmd') '2.48.0.windows.1'
  $c8e.User = Split-Path -Parent $u8e
  $run = Invoke-Step28 $c8e
  Check "8: git of PATH does not answer, one of the user PATH does - FINISHED with that one, both logged (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git 2.48.0.windows.1 answers ($u8e) - nothing to install") -and $run.Log.Contains("Found (path): $(Join-Path $c8e.PathDir 'git.exe') - no answer") -and (& $noChange $c8e))
  $registeredText = ', not by this step, but no git of it answers git --version. Step 28 does not touch that Git: repair it, or remove it via Windows Settings - Apps - Git, then run this step again. Nothing was changed.'
  $c8f = New-GitCase 'reg_mute'
  [void](Set-FakeGit (Join-Path $c8f.Dir 'Broken Git\cmd') '')
  Write-Text (Join-Path $c8f.Reg 'GitForWindows\InstallPath.value') (Join-Path $c8f.Dir 'Broken Git')
  $run = Invoke-Step28 $c8f
  Check "8: the key GitForWindows, its git does not answer - FAILED registered, nothing downloaded or run, no record (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq ('SETUP 28 FAILED: Git for Windows is registered on this PC (' + (Join-Path $c8f.Dir 'Broken Git') + ')' + $registeredText)) -and (& $noChange $c8f))
  $c8g = New-GitCase 'uninstall_mute'
  [void](Set-FakeGit (Join-Path $c8g.Dir 'U Git\cmd') '')
  Write-Text (Join-Path $c8g.Reg 'Microsoft\Windows\CurrentVersion\Uninstall\Git_is1\InstallLocation.value') ('"' + (Join-Path $c8g.Dir 'U Git') + '\"')
  $run = Invoke-Step28 $c8g
  Check "8: an Uninstall entry (a quoted InstallLocation) whose git does not answer - FAILED registered (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq ('SETUP 28 FAILED: Git for Windows is registered on this PC (' + (Join-Path $c8g.Dir 'U Git') + ')' + $registeredText)) -and (& $noChange $c8g))
  $c8h = New-GitCase 'target_unins'
  Write-Text (Join-Path $c8h.Target 'unins000.exe') 'left'
  $run = Invoke-Step28 $c8h
  Check "8: unins000.exe in the target folder without a record - FAILED registered (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq ("SETUP 28 FAILED: Git for Windows is registered on this PC ($($c8h.Target))" + $registeredText)) -and (& $noChange $c8h))
  $c8i = New-GitCase 'target_git'
  [void](Set-FakeGit (Join-Path $c8i.Target 'cmd') '')
  $run = Invoke-Step28 $c8i
  Check "8: cmd\git.exe in the target folder without a record - FAILED registered (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq ("SETUP 28 FAILED: Git for Windows is registered on this PC ($($c8i.Target))" + $registeredText)) -and (& $noChange $c8i))
  $c8j = New-GitCase 'record_installing'
  [void](Set-FakeGit (Join-Path $c8j.Target 'cmd') $Pinned)
  Write-State $c8j 'installing' $MySid
  $run = Invoke-Step28 $c8j
  Check "8: our record installing and its git answers $Pinned - FINISHED, the record set to installed with the print, not run (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like "SETUP 28 FINISHED: Git $Pinned installed by this step answers*") -and ((Read-State $c8j).state -eq 'installed') -and ((Read-State $c8j).git_exe_print -ceq (Get-FilePrint (Join-Path $c8j.Target 'cmd\git.exe'))) -and ((Get-Calls $c8j).Count -eq 0))
  $c8k = New-GitCase 'record_other_sid'
  [void](Set-FakeGit $c8k.PathDir '2.40.0.windows.1')
  Write-State $c8k 'installed' 'S-1-5-21-1-2-3-1001'
  $before8k = Get-Sha $c8k.State
  $run = Invoke-Step28 $c8k
  Check "8: a record of another Windows user - FAILED, the record unchanged, not run (even with a git in PATH) (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 FAILED: the record of step 28 * was made by another Windows user*Nothing was changed.') -and ((Get-Sha $c8k.State) -eq $before8k) -and ((Get-Calls $c8k).Count -eq 0))
  $c8l = New-GitCase 'record_other_dir'
  Write-State $c8l 'installed' $MySid $Pinned (Join-Path $c8l.Dir 'Elsewhere\Git')
  $run = Invoke-Step28 $c8l
  Check "8: our record for another folder that does not answer - FAILED with -TargetDir, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 FAILED: the record of step 28 * is for the folder $(Join-Path $c8l.Dir 'Elsewhere\Git'), not $($c8l.Target). Nothing was changed - run this step with -TargetDir*") -and ((Get-Calls $c8l).Count -eq 0))
  $c8m = New-GitCase 'elevated'
  $run = Invoke-Step28 $c8m @('-AssumeElevated')
  Check "8: an elevated window and nothing found - FAILED run without administrator rights, nothing downloaded or run, no record (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq 'SETUP 28 FAILED: this window runs with administrator rights - the installer would then put Git for all users of this PC, not for you. Run this step without administrator rights (a usual window, or the button of the wizard), or install Git for Windows yourself. Nothing was downloaded.') -and (& $noChange $c8m))
  $c8n = New-GitCase 'elevated_found'
  $p8n = Set-FakeGit $c8n.PathDir '2.40.0.windows.1'
  $run = Invoke-Step28 $c8n @('-AssumeElevated')
  Check "8: an elevated window with a git that answers - FINISHED nothing to install (only an install is refused) (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git 2.40.0.windows.1 answers ($p8n) - nothing to install"))
  $c8mm = New-GitCase 'mut_elevated'
  Set-Mutant $StepSrc $c8mm.Step 'the elevated check off' @('  if ($AssumeElevated -or ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {', '  if ($false) {')
  $run = Invoke-Step28 $c8mm @('-AssumeElevated')
  Check "8 (proof): without the elevated check an elevated window installs (code $($run.Code))" (($run.Code -eq 0) -and ((Get-Calls $c8mm).Count -eq 1))
  $c8o = New-GitCase 'mut_registered'
  Write-Text (Join-Path $c8o.Target 'unins000.exe') 'left'
  Set-Mutant $StepSrc $c8o.Step 'the registered signs not looked at' @('    if ($signs.Count -gt 0) {', '    if ($false) {')
  $run = Invoke-Step28 $c8o
  Check "8 (proof): without the look at the registered signs the step installs over them (code $($run.Code))" ((Get-Calls $c8o).Count -eq 1)

  "== 9. The undo"
  $c9a = New-GitCase 'undo_none'
  $run = Invoke-Step28 $c9a @('-Undo')
  Check "9: no record - exit 0, the end line exactly (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq 'SETUP 28 UNDO FINISHED: step 28 installed no Git here - nothing to undo. A Git you installed yourself is never removed by this step.'))
  $c9b = New-GitCase 'undo_ok'
  $c9b.User = 'C:\l2git-a;' + (Join-Path $c9b.Target 'cmd') + '\'
  [void](Invoke-Step28 $c9b)
  Write-Text (Join-Path $c9b.Target 'etc\my.gitconfig') "[user]`n"
  $run = Invoke-Step28 $c9b @('-Undo')
  $calls9b = Get-Calls $c9b
  $wantUndo = '"' + (Join-Path $c9b.Target 'unins000.exe') + '" /VERYSILENT /SUPPRESSMSGBOXES /NORESTART'
  Check "9: after an install - exit 0, UNDO FINISHED removed (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 UNDO FINISHED: Git for Windows 2.56.1 removed from $($c9b.Target)"))
  Check '9: the uninstall command line exactly - the uninstaller of the target folder' (($calls9b.Count -eq 2) -and ($calls9b[1] -ceq $wantUndo))
  $goneLine = @($run.Log.Split("`n") | Where-Object { $_ -match '^The uninstaller ended with code 0; .*cmd\\git\.exe is gone \(([\d.,]+) s\)\.$' }) | Select-Object -First 1
  $goneSec = if ($goneLine -match '\(([\d.,]+) s\)') { [double]($Matches[1].Replace(',', '.')) } else { -1 }
  Check "9: git.exe was asked again until it was gone - the uninstaller ended at once, its copy removed git.exe later ($goneSec s)" ($goneSec -ge 0.5)
  Check '9: the record, the installer and git.exe gone; the folder with a user file stays, the log counts 1 file' ((-not [IO.File]::Exists($c9b.State)) -and (-not [IO.File]::Exists($c9b.Installer)) -and (-not [IO.File]::Exists((Join-Path $c9b.Target 'cmd\git.exe'))) -and [IO.File]::Exists((Join-Path $c9b.Target 'etc\my.gitconfig')) -and $run.Log.Contains('is not empty: 1 file(s) left'))
  Check '9: the PATH entry left in the folder - a WARNING with the raw line (PATH is never edited)' ($run.Log.Contains("WARNING: PATH of the user still has '$(Join-Path $c9b.Target 'cmd')\' - it leads into the removed Git"))
  $c9c = New-GitCase 'undo_empty'
  [void](Invoke-Step28 $c9c)
  $run = Invoke-Step28 $c9c @('-Undo')
  Check "9: a target folder with only empty folders after the uninstall is removed (end '$($run.End)')" (($run.Code -eq 0) -and (-not [IO.Directory]::Exists($c9c.Target)) -and $run.Log.Contains("Removed the empty folder $($c9c.Target)"))
  $c9cm = New-GitCase 'mut_nopoll'
  [void](Invoke-Step28 $c9cm)
  Set-Mutant $StepSrc $c9cm.Step 'git.exe not asked again after the uninstaller' @('  while ([IO.File]::Exists($ourExe) -and ($goneClock.Elapsed.TotalSeconds -lt $GoneSec)) { Start-Sleep -Milliseconds 250 }', '')
  $run = Invoke-Step28 $c9cm @('-Undo')
  Check "9 (proof): without asking again the undo fails while the copy of the uninstaller works (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like '*is still there after*'))
  $c9d = New-GitCase 'undo_sid'
  [void](Invoke-Step28 $c9d)
  Write-Text $c9d.State ((Read-Text $c9d.State).Replace($MySid, 'S-1-5-21-1-2-3-1001'))
  $before9d = Get-Sha $c9d.State
  $run = Invoke-Step28 $c9d @('-Undo')
  Check "9: a record of another SID - UNDO FAILED, the record and git.exe stay, no uninstall (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 UNDO FAILED: the record of step 28 * was made by another Windows user*') -and ((Get-Sha $c9d.State) -eq $before9d) -and [IO.File]::Exists((Join-Path $c9d.Target 'cmd\git.exe')) -and ((Get-Calls $c9d).Count -eq 1))
  $c9dm = New-GitCase 'mut_undo_sid'
  [void](Invoke-Step28 $c9dm)
  Write-Text $c9dm.State ((Read-Text $c9dm.State).Replace($MySid, 'S-1-5-21-1-2-3-1001'))
  Set-Mutant $StepSrc $c9dm.Step 'the SID check of the undo off' @('  if ([string]$ours.user_sid -ne $UserSid) { throw "the record of step 28 ($shownState) was made by another Windows user (SID $($ours.user_sid)), not by you', '  if ($false) { throw "the record of step 28 ($shownState) was made by another Windows user (SID $($ours.user_sid)), not by you')
  $run = Invoke-Step28 $c9dm @('-Undo')
  Check "9 (proof): without the SID check the undo removes the Git of another user (code $($run.Code))" (($run.Code -eq 0) -and (-not [IO.File]::Exists((Join-Path $c9dm.Target 'cmd\git.exe'))))
  $c9e = New-GitCase 'undo_version'
  [void](Invoke-Step28 $c9e)
  Write-Text (Join-Path $c9e.Target 'cmd\git.exe.cfg') "version=2.40.0.windows.1`n"
  $run = Invoke-Step28 $c9e @('-Undo')
  Check "9: git.exe answers another version - UNDO FAILED, the record stays, no uninstall (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 UNDO FAILED: *\cmd\git.exe answers git version 2.40.0.windows.1, not the Git $Pinned step 28 installed*Windows Settings - Apps.") -and [IO.File]::Exists($c9e.State) -and ((Get-Calls $c9e).Count -eq 1))
  $notOurs = 'the Git in {0} is not the one step 28 installed (it was reinstalled or replaced) - remove it via Windows Settings - Apps if you want; nothing was changed'
  $c9f = New-GitCase 'reinstalled'
  [void](Invoke-Step28 $c9f)
  Set-PutAgain (Join-Path $c9f.Target 'cmd\git.exe')
  $before9f = Get-Sha $c9f.State
  $run = Invoke-Step28 $c9f @('-Undo')
  Check "9: git.exe put there again (another creation time) - UNDO FAILED with the text exactly, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq ('SETUP 28 UNDO FAILED: ' + ($notOurs -f $c9f.Target))) -and [IO.File]::Exists((Join-Path $c9f.Target 'cmd\git.exe')) -and ((Get-Sha $c9f.State) -eq $before9f) -and ((Get-Calls $c9f).Count -eq 1))
  $run = Invoke-Step28 $c9f
  Check "9: the install with that record - FAILED with the same text, nothing installed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq ('SETUP 28 FAILED: ' + ($notOurs -f $c9f.Target))) -and ((Get-Sha $c9f.State) -eq $before9f) -and ((Get-Calls $c9f).Count -eq 1))
  $c9fm = New-GitCase 'mut_print_undo'
  [void](Invoke-Step28 $c9fm)
  Set-PutAgain (Join-Path $c9fm.Target 'cmd\git.exe')
  Set-Mutant $StepSrc $c9fm.Step 'the print check of the undo off' @('  if ($undoRefusal) { throw $undoRefusal }', '')
  $run = Invoke-Step28 $c9fm @('-Undo')
  Check "9 (proof): without the print check the undo removes the Git put there again (code $($run.Code))" (($run.Code -eq 0) -and (-not [IO.File]::Exists((Join-Path $c9fm.Target 'cmd\git.exe'))))
  $c9fn = New-GitCase 'mut_print_install'
  [void](Invoke-Step28 $c9fn)
  Set-PutAgain (Join-Path $c9fn.Target 'cmd\git.exe')
  Set-Mutant $StepSrc $c9fn.Step 'the print check of the install off' @('        if ($printRefusal) { throw $printRefusal }', '')
  $run = Invoke-Step28 $c9fn
  Check "9 (proof): without the print check the install says installed by this step (end '$($run.End)')" ($run.End -like "SETUP 28 FINISHED: Git $Pinned installed by this step answers*")
  $c9g = New-GitCase 'installing_noprint'
  [void](Invoke-Step28 $c9g)
  $noPrint = Read-State $c9g
  $noPrint.state = 'installing'
  $noPrint.git_exe_print = $null
  Write-Text $c9g.State (ConvertTo-Json -InputObject $noPrint)
  $before9g = Get-Sha $c9g.State
  $run = Invoke-Step28 $c9g @('-Undo')
  Check "9: the undo of a record 'installing' without a print - UNDO FAILED run 28_git.bat first, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 UNDO FAILED: the record of step 28 * says installing and has no print of *run 28_git.bat first*Nothing was changed.') -and ((Get-Sha $c9g.State) -eq $before9g) -and ((Get-Calls $c9g).Count -eq 1))
  $c9h = New-GitCase 'undo_busy'
  [void](Invoke-Step28 $c9h)
  $sleeper = Set-FakeGit $c9h.Target $Pinned 'sleeper.exe' "sleep_ms=60000`n"
  $sleepProc = Start-Process -FilePath $sleeper -ArgumentList 'x' -WindowStyle Hidden -PassThru
  $script:Started.Add($sleepProc)
  Start-Sleep -Milliseconds 500
  $run = Invoke-Step28 $c9h @('-Undo')
  Check "9: a program runs from the target folder - UNDO FAILED, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 UNDO FAILED: a program from $($c9h.Target) runs (sleeper PID $($sleepProc.Id))*") -and [IO.File]::Exists($c9h.State) -and ((Get-Calls $c9h).Count -eq 1))
  try { $sleepProc.Kill(); [void]$sleepProc.WaitForExit(5000) } catch { }
  $c9i = New-GitCase 'undo_unins_again'
  [void](Invoke-Step28 $c9i)
  Set-PutAgain (Join-Path $c9i.Target 'unins000.exe')
  $run = Invoke-Step28 $c9i @('-Undo')
  Check "9: unins000.exe put there again (not the print of the record) - UNDO FAILED with Settings - Apps, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 UNDO FAILED: the uninstaller step 28 recorded * is not in $($c9i.Target) with its print*Windows Settings - Apps - Git*") -and ((Get-Calls $c9i).Count -eq 1) -and [IO.File]::Exists((Join-Path $c9i.Target 'cmd\git.exe')))
  $c9im = New-GitCase 'mut_unins_print'
  [void](Invoke-Step28 $c9im)
  Set-PutAgain (Join-Path $c9im.Target 'unins000.exe')
  Set-Mutant $StepSrc $c9im.Step 'the print of the uninstaller not compared' @('Where-Object { $uninstallPrint -and ((Get-L2GitFilePrint $_) -ceq $uninstallPrint) }', 'Where-Object { $true }')
  [void](Invoke-Step28 $c9im @('-Undo'))
  Check '9 (proof): without the print of the uninstaller the undo runs the one put there again' ((Get-Calls $c9im).Count -eq 2)
  $c9j = New-GitCase 'undo_code'
  [void](Invoke-Step28 $c9j)
  Write-Text (Join-Path $c9j.Inst 'fake_uninstall_mode.txt') 'code:3'
  $run = Invoke-Step28 $c9j @('-Undo')
  Check "9: the uninstaller ends with 3 - UNDO FAILED with the code, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 UNDO FAILED: the Git uninstaller ended with code 3. The record stays*') -and [IO.File]::Exists($c9j.State))
  $c9k = New-GitCase 'undo_stay'
  $c9k.Gone = 2
  [void](Invoke-Step28 $c9k)
  Write-Text (Join-Path $c9k.Inst 'fake_uninstall_mode.txt') 'stay'
  $run = Invoke-Step28 $c9k @('-Undo')
  Check "9: the uninstaller ends with 0, git.exe stays - UNDO FAILED after 2 s, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 UNDO FAILED: the Git uninstaller ended with code 0, but *\cmd\git.exe is still there after 2 s. The record stays*") -and [IO.File]::Exists($c9k.State))

  "== 10. The record is checked (damaged - a refusal, nothing changed)"
  $c10 = New-GitCase 'record_outside'
  [void](Invoke-Step28 $c10)
  $outside = Read-State $c10
  $outside.installer = Join-Path $c10.Dir "outside $CyrA\Git-2.56.1.2-64-bit.exe"
  Write-Text $c10.State (ConvertTo-Json -InputObject $outside)
  $before10 = Get-Sha $c10.State
  $run = Invoke-Step28 $c10 @('-Undo')
  Check "10: installer of the record outside the installer folder - UNDO FAILED damaged, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 UNDO FAILED: the record of step 28 * cannot be used: it is damaged: installer '*' is not inside *. Nothing was changed.") -and [IO.File]::Exists((Join-Path $c10.Target 'cmd\git.exe')) -and ((Get-Sha $c10.State) -eq $before10) -and ((Get-Calls $c10).Count -eq 1))
  $run = Invoke-Step28 $c10
  Check "10: the same record and the install - FAILED damaged, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 FAILED: the record of step 28 * cannot be used: it is damaged: installer*') -and ((Get-Sha $c10.State) -eq $before10) -and ((Get-Calls $c10).Count -eq 1))
  $c10m = New-GitCase 'mut_record_installer'
  [void](Invoke-Step28 $c10m)
  $outsideM = Read-State $c10m
  $outsideM.installer = Join-Path $c10m.Dir 'outside\Git-2.56.1.2-64-bit.exe'
  Write-Text $c10m.State (ConvertTo-Json -InputObject $outsideM)
  Set-Mutant $StepSrc $c10m.Step 'the installer field trusted' @('  elseif (-not (Test-L2GitInstallerField ([string]$data.installer))) {', '  elseif ($false) {')
  $run = Invoke-Step28 $c10m
  Check "10 (proof): with the field trusted the damaged record passes (end '$($run.End)')" ($run.Code -eq 0)
  $c10v = New-GitCase 'record_version'
  [void](Invoke-Step28 $c10v)
  $otherVersion = Read-State $c10v
  $otherVersion.version = '2.40.0.windows.1'
  Write-Text $c10v.State (ConvertTo-Json -InputObject $otherVersion)
  $run = Invoke-Step28 $c10v @('-Undo')
  Check "10: version of the record not the pinned one - UNDO FAILED damaged (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 UNDO FAILED: the record of step 28 * cannot be used: it is damaged: version '2.40.0.windows.1', this step installs $Pinned. Nothing was changed.") -and ((Get-Calls $c10v).Count -eq 1))
  $c10s = New-GitCase 'record_sha'
  [void](Invoke-Step28 $c10s)
  $badSha = Read-State $c10s
  $badSha.sha256 = 'abc'
  Write-Text $c10s.State (ConvertTo-Json -InputObject $badSha)
  $run = Invoke-Step28 $c10s @('-Undo')
  Check "10: sha256 of the record not 64 hex digits - UNDO FAILED damaged (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 UNDO FAILED: the record of step 28 * cannot be used: it is damaged: sha256 'abc' is not 64 hex digits. Nothing was changed."))
  $c10t = New-GitCase 'record_dotdot'
  [void](Invoke-Step28 $c10t)
  $dotdot = Read-State $c10t
  $dotdot.target_dir = (Join-Path $c10t.Dir 'x\..') + '\Users\Git'
  Write-Text $c10t.State (ConvertTo-Json -InputObject $dotdot)
  $run = Invoke-Step28 $c10t @('-Undo')
  Check "10: target_dir of the record with '..' - UNDO FAILED, not a full path (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 UNDO FAILED: the record of step 28 * cannot be used: target_dir '*' is not a full path. Nothing was changed.") -and [IO.File]::Exists((Join-Path $c10t.Target 'cmd\git.exe')))

  "== 11. An installer that leaves a child with its handles: the step does not wait for it"
  $c11 = New-GitCase 'child' 'child'
  Write-Text (Join-Path $c11.Inst 'fake_child_ms.txt') '20000'
  $childWatch = [Diagnostics.Stopwatch]::StartNew()
  $run = Invoke-Step28 $c11
  $childMs = $childWatch.ElapsedMilliseconds
  $childAlive = [bool](Get-Process -Id ([int](Read-Text (Join-Path $c11.Inst 'fake_child_pid.txt'))) -ErrorAction SilentlyContinue)
  Stop-FakeChild $c11.Inst
  Check "11: the installer ends, its child lives 20 s - FINISHED in $childMs ms while the child still ran ($childAlive) (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 28 FINISHED: Git for Windows 2.56.1 *') -and $childAlive -and ($childMs -lt 15000))
  $c11m = New-GitCase 'mut_child' 'child'
  Write-Text (Join-Path $c11m.Inst 'fake_child_ms.txt') '20000'
  Set-Mutant $StepSrc $c11m.Step 'the output of the installer read' @('  $started = Start-L2GitProc $installer $installArgs $false', '  $started = Start-L2GitProc $installer $installArgs $true')
  $childWatch = [Diagnostics.Stopwatch]::StartNew()
  [void](Invoke-Step28 $c11m)
  $childMsM = $childWatch.ElapsedMilliseconds
  Stop-FakeChild $c11m.Inst
  Check "11 (proof): reading the output of the installer the step waits for its child ($childMsM ms)" ($childMsM -ge 18000)

  "== 12. The start: the log first, the find file and the parameters inside the try"
  $earlier = "28_git earlier`r`nSETUP 28 FINISHED: Git for Windows 2.56.1 is installed (an earlier run)`r`n"
  $c12a = New-GitCase 'nofind'
  [IO.File]::Delete($c12a.Find)
  Write-Text $c12a.Log $earlier
  $run = Invoke-Step28 $c12a
  $noFindOk = { param($runNow) ($runNow.Code -eq 1) -and ($runNow.End -like 'SETUP 28 FAILED: setup\28_git_find.ps1 is not next to this step*') -and (-not $runNow.Log.Contains('an earlier run')) }
  Check "12: no 28_git_find.ps1 next to the step - exit 1, SETUP 28 FAILED in a new log, not the FINISHED of the earlier run (end '$($run.End)')" (& $noFindOk $run)
  $c12m = New-GitCase 'mut_find_outside'
  [IO.File]::Delete($c12m.Find)
  Write-Text $c12m.Log $earlier
  Set-Mutant $StepSrc $c12m.Step 'the find file dot-sourced before the log, outside the try' @("  . `$findScript`r`n", '', "`$ErrorActionPreference = 'Stop'`r`n", "`$ErrorActionPreference = 'Stop'`r`n. (Join-Path `$PSScriptRoot '28_git_find.ps1')`r`n")
  $run = Invoke-Step28 $c12m
  Check "12 (proof): dot-sourced outside the try the log keeps the earlier FINISHED (end '$($run.End)')" (-not (& $noFindOk $run))
  $c12b = New-GitCase 'badtarget'
  $c12b.Target = 'C:\l2git|bad'
  Write-Text $c12b.Log $earlier
  $run = Invoke-Step28 $c12b
  Check "12: a -TargetDir that is not a path - exit 1, SETUP 28 FAILED in a new log (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 FAILED: -TargetDir '$($c12b.Target)' is not a folder path - *Nothing was changed.") -and (-not $run.Log.Contains('an earlier run')) -and ((Get-Calls $c12b).Count -eq 0))
  $c12c = New-GitCase 'nolog'
  Write-Text (Join-Path $c12c.Dir 'blocker') "a file where the log folder should be`n"
  $c12c.Log = Join-Path $c12c.Dir 'blocker\logs\28_git.log'
  $outRun = Invoke-PsOut $c12c.Step (Get-Step28Args $c12c @() $FakeInstaller $FakeSha $FakeBytes) $c12c.PathDirs
  Check "12: the log cannot be started - exit 1, SETUP 28 FAILED: the log ... on the screen, nothing else done (code $($outRun.Code))" (($outRun.Code -eq 1) -and ($outRun.Out -match 'SETUP 28 FAILED: the log .* cannot be started') -and ((Get-Calls $c12c).Count -eq 0) -and (-not [IO.File]::Exists($c12c.State)))
  $outRun = Invoke-PsOut $c12c.Step (Get-Step28Args $c12c @('-Undo') $FakeInstaller $FakeSha $FakeBytes) $c12c.PathDirs
  Check "12: the same for the undo - SETUP 28 UNDO FAILED on the screen (code $($outRun.Code))" (($outRun.Code -eq 1) -and ($outRun.Out -match 'SETUP 28 UNDO FAILED: the log .* cannot be started'))

  "== 13. Step 01 before the clone (a copy with a stand-in step 28; nothing is downloaded)"
  $standIn = "# A stand-in of step 28 (GitStepTest): says it ran, puts the record of the case, exits with stand_code.txt.`r`n" +
    "Set-Content -LiteralPath (Join-Path `$PSScriptRoot 'stand_ran.txt') -Value `$args.Count`r`n" +
    "`$standCode = [int](Get-Content -LiteralPath (Join-Path `$PSScriptRoot 'stand_code.txt'))`r`n" +
    "if (`$standCode -eq 0) { New-Item -ItemType Directory -Force -Path (Join-Path `$PSScriptRoot 'logs') | Out-Null; Copy-Item -LiteralPath (Join-Path `$PSScriptRoot 'stand_record.json') -Destination (Join-Path `$PSScriptRoot 'logs\28_git_state.json') -Force }`r`n" +
    "exit `$standCode`r`n"
  $noDownload = "function Invoke-WebRequest { throw 'REFUSED: GitStepTest - no download from a copy of step 01' }`r`n"
  $paramLine = "param([string[]]`$GitRegistryRoots = `$null, [string[]]`$GitKnownDirs = `$null, `$GitMachinePath = `$null, `$GitUserPath = `$null)`r`n"
  function New-Step01Case {
    param([string]$ProjDir, [string]$StandCode, [string]$Source = $Step01Src, [string]$FindSource = $FindSrc)
    $setupDir = Join-Path $ProjDir 'setup'
    [void][IO.Directory]::CreateDirectory($setupDir)
    $text01 = [IO.File]::ReadAllText($Source) -replace '\r?\n', "`r`n"
    if ($text01.Split([string[]]@($paramLine), 'None').Count -ne 2) { throw "the param line of step 01 is not found once - the harness cannot put its guard in" }
    Write-Text (Join-Path $setupDir '01_setup.ps1') $text01.Replace($paramLine, $paramLine + $noDownload)
    Copy-Item -LiteralPath $FindSource -Destination (Join-Path $setupDir '28_git_find.ps1')
    [IO.File]::WriteAllText((Join-Path $setupDir '28_git.ps1'), $standIn, [Text.Encoding]::ASCII)
    Write-Text (Join-Path $setupDir 'stand_code.txt') $StandCode
    $targetGit = Set-FakeGit (Join-Path $ProjDir 'home\AppData\Local\Programs\Git\cmd') $Pinned
    $standRecord = [ordered]@{ format = 1; state = 'installed'; version = $Pinned; target_dir = (Join-Path $ProjDir 'home\AppData\Local\Programs\Git'); installer = 'backup\git\Git-2.56.1.2-64-bit.exe'
      sha256 = $FakeSha; url = 'stand-in'; user_sid = $MySid; installer_pid = 0; started_utc = '2026-12-12T00:00:00Z'; finished_utc = '2026-12-12T00:01:00Z'; exit_code = 0 }
    Write-Text (Join-Path $setupDir 'stand_record.json') (ConvertTo-Json -InputObject $standRecord)
    foreach ($made in 'tools\jdk-27-stub\bin', 'tools\apache-ant-1.10.15', 'L2J_Mobius\.git') { [void][IO.Directory]::CreateDirectory((Join-Path $ProjDir $made)) }
    return [pscustomobject]@{ Proj = $ProjDir; Step = (Join-Path $setupDir '01_setup.ps1'); Setup = $setupDir; Git = $targetGit; PathDir = (Join-Path $ProjDir 'path') }
  }
  $none01 = @('-GitRegistryRoots', 'none', '-GitKnownDirs', 'none', '-GitMachinePath', 'none', '-GitUserPath', 'none')
  $s13b = New-Step01Case (Join-Path $TempRoot 's01_found\proj') '0'
  $run = Invoke-PsOut $s13b.Step $none01 @()
  $runs13b = @((Read-Text ($s13b.Git + '.runs')).Split("`n") | Where-Object { $_ })
  Check "13: no git - step 28 started (no arguments), its record gives the Git, its cmd folder put in front of PATH ($((Read-Text (Join-Path $s13b.Setup 'stand_ran.txt')).Trim()) arguments)" (((Read-Text (Join-Path $s13b.Setup 'stand_ran.txt')).Trim() -eq '0') -and $run.Out.Contains('  Git not found - running step 28 (setup\28_git.ps1, its log setup\logs\28_git.log)') -and $run.Out.Contains('  step 28 ended with code 0') -and $run.Out.Contains("  git found (step28): $($s13b.Git) - $(Split-Path -Parent $s13b.Git) put in front of PATH of this step"))
  Check "13: ... the command git of step 01 is that Git: git: git version $Pinned, ls-tree run by it, the step goes past the checks to the clone folder ($($runs13b -join ' / '))" ($run.Out.Contains("  git: git version $Pinned") -and ($runs13b -contains 'ls-tree|-d|--name-only|HEAD') -and $run.Out.Contains('SETUP 01 FAILED: Interlude folder not found') -and (-not $run.Out.Contains('REFUSED')))
  $s13c = New-Step01Case (Join-Path $TempRoot 's01_notfound\proj') '1'
  $run = Invoke-PsOut $s13c.Step $none01 @()
  Check "13: no git and step 28 exits 1 - SETUP 01 FAILED, the problem names step 28 and its log, not git-scm.com (code $($run.Code))" (($run.Code -eq 1) -and $run.Out.Contains('  - Git is not installed (the server core is downloaded with it) and step 28 did not install it - the reason is at the end of setup\logs\28_git.log; run setup\28_git.bat, then this step again.') -and $run.Out.Contains('SETUP 01 FAILED: the install cannot go on: 1 problem(s) above') -and (-not $run.Out.Contains('git-scm')) -and ((Read-Text (Join-Path $s13c.Setup 'stand_ran.txt')).Trim() -eq '0'))
  $s13a = New-Step01Case (Join-Path $TempRoot 's01 space\proj') '0'
  $run = Invoke-PsOut $s13a.Step $none01 @()
  Check "13: a project folder with a space - step 28 not started, two problems: the space and Git (after the move) (code $($run.Code))" (($run.Code -eq 1) -and (-not [IO.File]::Exists((Join-Path $s13a.Setup 'stand_ran.txt'))) -and $run.Out.Contains('has a space in its path') -and $run.Out.Contains('  - Git is not installed (the server core is downloaded with it) - once the problems above are fixed, this step installs it by step 28 (setup\28_git.bat, its log setup\logs\28_git.log).') -and $run.Out.Contains('2 problem(s) above'))
  $s13d = New-Step01Case (Join-Path $TempRoot 's01_inpath\proj') '0'
  $p13d = Set-FakeGit $s13d.PathDir '2.40.0.windows.1'
  $run = Invoke-PsOut $s13d.Step $none01 @($s13d.PathDir)
  Check "13: a git in PATH - step 28 not started, git: git version 2.40.0.windows.1 (code $($run.Code))" ((-not [IO.File]::Exists((Join-Path $s13d.Setup 'stand_ran.txt'))) -and $run.Out.Contains("  git found (path): $p13d") -and $run.Out.Contains('  git: git version 2.40.0.windows.1') -and $run.Out.Contains('SETUP 01 FAILED: Interlude folder not found'))
  $s13e = New-Step01Case (Join-Path $TempRoot 's01_nofind\proj') '0'
  [IO.File]::Delete((Join-Path $s13e.Setup '28_git_find.ps1'))
  $run = Invoke-PsOut $s13e.Step $none01 @()
  Check "13: without 28_git_find.ps1 - the old probe of the command git, step 28 not started, the stop names step 28 (code $($run.Code))" (($run.Code -eq 1) -and (-not [IO.File]::Exists((Join-Path $s13e.Setup 'stand_ran.txt'))) -and $run.Out.Contains('step 28 did not install it'))
  $mutant01 = Join-Path $TempRoot 'mutant01.ps1'
  Set-Mutant $Step01Src $mutant01 'step 28 also with other problems' @('  if ((-not $gitSeen) -and ($problems.Count -eq 0) -and (Test-Path -LiteralPath $step28 -PathType Leaf)) {', '  if ((-not $gitSeen) -and (Test-Path -LiteralPath $step28 -PathType Leaf)) {')
  $s13am = New-Step01Case (Join-Path $TempRoot 's01m space\proj') '0' $mutant01
  [void](Invoke-PsOut $s13am.Step $none01 @())
  Check '13 (proof): without "no other problem" step 28 starts in a project folder with a space' ([IO.File]::Exists((Join-Path $s13am.Setup 'stand_ran.txt')))
  $mutant01b = Join-Path $TempRoot 'mutant01b.ps1'
  Set-Mutant $Step01Src $mutant01b 'no second look after step 28' @("    ""  step 28 ended with code `$LASTEXITCODE""`r`n    `$gitSeen = Use-L2GitInPath -RegistryRoots `$GitRegistryRoots -KnownDirs `$GitKnownDirs -MachinePath `$GitMachinePath -UserPath `$GitUserPath`r`n", "    ""  step 28 ended with code `$LASTEXITCODE""`r`n")
  $s13bm = New-Step01Case (Join-Path $TempRoot 's01m_found\proj') '0' $mutant01b
  $run = Invoke-PsOut $s13bm.Step $none01 @()
  Check '13 (proof): without the second look the Git step 28 put is not used - the step stops' ($run.Out.Contains('step 28 did not install it') -and (-not $run.Out.Contains('Interlude folder not found')))
  $text01 = [IO.File]::ReadAllText($Step01Src) -replace '\r?\n', "`r`n"
  Check 'step 01: the head no longer says "Installs nothing system-wide"; no git-scm.com; the old probe kept for a setup folder without the find file' ((-not $text01.Contains('Installs nothing system-wide')) -and (-not $text01.Contains('git-scm')) -and $text01.Contains('No admin rights needed') -and $text01.Contains('cmd /c "git --version >nul 2>&1"'))
  $bat01 = [IO.File]::ReadAllText((Join-Path $Root 'setup\01_setup.bat'))
  Check 'setup\01_setup.bat: the caption names Git for Windows by step 28' ($bat01.Contains('Git for Windows by step 28 if it is missing'))

  "== 14. Step 23 (parsed; a copy without 28_git_find.ps1 on a PATH without git)"
  $text23 = [IO.File]::ReadAllText($Step23Src) -replace '\r?\n', "`r`n"
  $soft23 = {
    param([string]$ScriptText)
    $tree = [System.Management.Automation.Language.Parser]::ParseInput($ScriptText, [ref]$null, [ref]$null)
    $softLoad = @($tree.EndBlock.Statements | Where-Object { ($_ -is [System.Management.Automation.Language.IfStatementAst]) -and $_.Clauses[0].Item1.Extent.Text.Contains('Test-Path -LiteralPath $GitFindFile') -and $_.Clauses[0].Item2.Extent.Text.Contains('. $GitFindFile') }).Count
    $setFind = $ScriptText.Contains("`$GitFindFile = Join-Path `$PSScriptRoot '28_git_find.ps1'")
    $useAt = $ScriptText.IndexOf('$null = Use-L2GitInPath')
    $throwAt = $ScriptText.IndexOf('throw "Git is not installed')
    $required = [regex]::Match($ScriptText, "foreach \(\`$part in @\(([^\r\n]+)\)\) \{").Groups[1].Value
    return (($softLoad -eq 1) -and $setFind -and ($useAt -gt 0) -and ($throwAt -gt $useAt) -and $required -and (-not $required.Contains('28_git')))
  }
  Check 'step 23 (parsed): 28_git_find.ps1 loaded only when it is there, not in the list of required parts; Use-L2GitInPath before the "Git is not installed" stop' (& $soft23 $text23)
  Check 'step 23 (proof): without the call the parsed check fails' (-not (& $soft23 $text23.Replace('$null = Use-L2GitInPath', '$null = 0')))
  Check 'step 23 (proof): a hard load fails it too' (-not (& $soft23 $text23.Replace('if (Test-Path -LiteralPath $GitFindFile) { . $GitFindFile }', '. $GitFindFile')))
  $throw23 = [regex]::Match($text23, 'throw "Git is not installed[^"]*"').Value
  Check "step 23: the stop names step 28, its button and log, not git-scm.com ($throw23)" ($throw23.Contains('step 28') -and $throw23.Contains('Install Git') -and $throw23.Contains('setup\28_git.bat') -and $throw23.Contains('setup\logs\28_git.log') -and (-not $text23.Contains('git-scm')))
  $p23 = Join-Path $TempRoot 's23\proj'
  $s23 = Join-Path $p23 'setup'
  [void][IO.Directory]::CreateDirectory($s23)
  foreach ($part23 in '23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1', '23_world.ps1', '23_update_overlay.ps1') { Copy-Item -LiteralPath (Join-Path $Root "setup\$part23") -Destination (Join-Path $s23 $part23) }
  $out23 = Invoke-PsOut (Join-Path $s23 '23_update.ps1') @('-Branch', 'dev', '-SkipBuild', '-RepoUrl', (Join-Path $TempRoot 'no_repo')) @()
  $end23 = @((Read-Text (Join-Path $s23 'logs\23_update.log')).Split("`n") | Where-Object { $_ -match '^SETUP 23 ' }) | Select-Object -Last 1
  Check "14: a copy of step 23 without 28_git_find.ps1 and without git - SETUP 23 FAILED with the new stop, nothing else (code $($out23.Code), end '$end23')" (($out23.Code -eq 1) -and ($end23 -ceq "SETUP 23 FAILED: $($throw23.Substring(7, $throw23.Length - 8))") -and (-not [IO.Directory]::Exists((Join-Path $p23 '.git'))))

  "== 15. An install that failed and left files: the record 'failed', the next run refuses, the undo removes it (12.12, the review)"
  $c15 = New-GitCase 'failed_part' 'part:5'
  [void](Invoke-Step28 $c15)
  $before15 = Get-Sha $c15.State
  $run = Invoke-Step28 $c15
  Check "15: the next run with the record failed - FAILED undo first, the record unchanged, no installer call (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 28 FAILED: the last install of step 28 into $($c15.Target) failed (code 5) and left files there - run 28_git_undo.bat, then this step again. Nothing was changed.") -and ((Get-Sha $c15.State) -eq $before15) -and ((Get-Calls $c15).Count -eq 1))
  $c15m = New-GitCase 'mut_failed_state' 'part:5'
  Set-Mutant $StepSrc $c15m.Step 'the failure path keeps the record installing' @("    `$recordData.state = 'failed'", "    `$recordData.state = 'installing'")
  [void](Invoke-Step28 $c15m)
  $run = Invoke-Step28 $c15m
  Check "15 (proof): with the record left installing the next run says installed by this step (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like "SETUP 28 FINISHED: Git $Pinned installed by this step answers*"))
  $run = Invoke-Step28 $c15 @('-Undo')
  Check "15: the undo of that record (code 5, git.exe with the recorded print) - UNDO FINISHED, git.exe, the record and the installer gone (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 UNDO FINISHED: Git for Windows 2.56.1 removed from $($c15.Target)") -and (-not [IO.File]::Exists((Join-Path $c15.Target 'cmd\git.exe'))) -and (-not [IO.File]::Exists($c15.State)) -and (-not [IO.File]::Exists($c15.Installer)) -and ((Get-Calls $c15).Count -eq 2))
  $c15w = New-GitCase 'failed_wrong' 'wrong_version'
  [void](Invoke-Step28 $c15w)
  $run = Invoke-Step28 $c15w @('-Undo')
  Check "15: the undo of a record failed whose git.exe answers 2.40 - no version check, UNDO FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 UNDO FINISHED: Git for Windows 2.56.1 removed from $($c15w.Target)") -and (-not [IO.File]::Exists($c15w.State)) -and ((Get-Calls $c15w).Count -eq 2))
  $c15wm = New-GitCase 'mut_failed_undo' 'wrong_version'
  [void](Invoke-Step28 $c15wm)
  Set-Mutant $StepSrc $c15wm.Step 'the undo treats a failed record as an installed one' @("  if (`$ours.state -eq 'failed') {`r`n    # A failed install", "  if (`$false) {`r`n    # A failed install")
  $run = Invoke-Step28 $c15wm @('-Undo')
  Check "15 (proof): without the branch of a failed record its undo refuses by the version (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like '*answers git version 2.40.0.windows.1, not the Git*') -and [IO.File]::Exists($c15wm.State))
  $c15p = New-GitCase 'failed_print' 'part:5'
  [void](Invoke-Step28 $c15p)
  Set-PutAgain (Join-Path $c15p.Target 'cmd\git.exe')
  $before15p = Get-Sha $c15p.State
  $run = Invoke-Step28 $c15p @('-Undo')
  Check "15: the undo of a record failed with git.exe put there again - UNDO FAILED not the one step 28 installed, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq ('SETUP 28 UNDO FAILED: ' + ($notOurs -f $c15p.Target))) -and ((Get-Sha $c15p.State) -eq $before15p) -and ((Get-Calls $c15p).Count -eq 1))
  $c15u = New-GitCase 'failed_unins' 'unins:7'
  $run = Invoke-Step28 $c15u
  $state15u = Read-State $c15u
  $unins15u = Join-Path $c15u.Target 'unins000.exe'
  Check "15: code 7 with only the uninstaller left - FAILED a part may be installed, the record failed (code 7, no print of git.exe, the uninstaller with its print) (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 FAILED: the Git installer ended with code 7, its log is *A part may be installed*') -and ($state15u.state -eq 'failed') -and ($state15u.exit_code -eq 7) -and (-not $state15u.git_exe_print) -and ($state15u.uninstaller -eq $unins15u) -and ($state15u.uninstaller_print -ceq (Get-FilePrint $unins15u)))
  $run = Invoke-Step28 $c15u @('-Undo')
  Check "15: its undo runs the recorded uninstaller - UNDO FINISHED, the record gone (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 UNDO FINISHED: Git for Windows 2.56.1 removed from $($c15u.Target)") -and ((Get-Calls $c15u).Count -eq 2) -and (-not [IO.File]::Exists($c15u.State)))
  $c15c = New-GitCase 'failed_clean' 'code:4'
  $run = Invoke-Step28 $c15c
  Check "15: code 4 and nothing left in the target - no record (nothing to undo) (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like '*code 4, its log is *Nothing was installed.') -and (-not [IO.File]::Exists($c15c.State)))

  "== 16. The installer of an earlier run: asked before its git.exe, recognized by its path and its start"
  $c16 = New-GitCase 'alive'
  $linger = Start-Linger $c16.Installer 90000
  Start-Sleep -Milliseconds 700
  $pastUtc = (Get-Date).ToUniversalTime().AddMinutes(-5).ToString("yyyy-MM-dd'T'HH:mm:ss'Z'", [Globalization.CultureInfo]::InvariantCulture)
  $futureUtc = '2099-01-01T00:00:00Z'
  Set-Item function:Test-L2GitInstallerAlive (Get-Body $stepText 'Test-L2GitInstallerAlive').Body.GetScriptBlock()
  Check "16: Test-L2GitInstallerAlive - the process of the installer path started after the record - ours (PID $($linger.Id))" (Test-L2GitInstallerAlive $linger.Id $c16.Installer $pastUtc)
  Check '16: Test-L2GitInstallerAlive - the same process, another path - not ours' (-not (Test-L2GitInstallerAlive $linger.Id (Join-Path $c16.Inst 'other.exe') $pastUtc))
  Check '16: Test-L2GitInstallerAlive - started before the record (the id came to another program) - not ours' (-not (Test-L2GitInstallerAlive $linger.Id $c16.Installer $futureUtc))
  Check '16: Test-L2GitInstallerAlive - a started_utc that cannot be read - not ours' (-not (Test-L2GitInstallerAlive $linger.Id $c16.Installer 'not a time'))
  Check '16: Test-L2GitInstallerAlive - PID 4 (System, its path cannot be read) - not ours' (-not (Test-L2GitInstallerAlive 4 $c16.Installer $pastUtc))
  Check '16: Test-L2GitInstallerAlive - PID 0 - not ours' (-not (Test-L2GitInstallerAlive 0 $c16.Installer $pastUtc))
  $timeMutant = $stepText.Replace('  return ($procStart -ge $recordStart)', '  return $true')
  Set-Item function:Test-L2GitInstallerAlive (Get-Body $timeMutant 'Test-L2GitInstallerAlive').Body.GetScriptBlock()
  Check '16 (proof): without the start time a process started before the record is ours' (($timeMutant -ne $stepText) -and (Test-L2GitInstallerAlive $linger.Id $c16.Installer $futureUtc))
  $pathMutant = $stepText.Replace('  if (-not $procPath) { return $false }', '  if (-not $procPath) { return $true }')
  Set-Item function:Test-L2GitInstallerAlive (Get-Body $pathMutant 'Test-L2GitInstallerAlive').Body.GetScriptBlock()
  Check '16 (proof): with an unreadable path taken as ours PID 4 is the installer' (($pathMutant -ne $stepText) -and (Test-L2GitInstallerAlive 4 $c16.Installer $pastUtc))
  Remove-Item -LiteralPath 'function:Test-L2GitInstallerAlive'
  [void](Set-FakeGit (Join-Path $c16.Target 'cmd') $Pinned)
  Write-State $c16 'installing' $MySid $Pinned '' $linger.Id $pastUtc
  $before16 = Get-Sha $c16.State
  $run = Invoke-Step28 $c16
  Check "16: our record installing, its git.exe answers, its installer still runs - FAILED wait, the record unchanged, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 28 FAILED: the Git installer of an earlier run still runs (PID $($linger.Id)) - wait until it ends, then run this step again: it reads the result. Nothing was changed.") -and ((Get-Sha $c16.State) -eq $before16) -and ((Get-Calls $c16).Count -eq 0))
  $run = Invoke-Step28 $c16 @('-Undo')
  Check "16: the undo then - UNDO FAILED wait, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 UNDO FAILED: the Git installer of an earlier run still runs (PID $($linger.Id))*Nothing was changed.") -and ((Get-Sha $c16.State) -eq $before16) -and [IO.File]::Exists((Join-Path $c16.Target 'cmd\git.exe')))
  $c16m = New-GitCase 'mut_alive_first'
  $lingerM = Start-Linger $c16m.Installer 90000
  [void](Set-FakeGit (Join-Path $c16m.Target 'cmd') $Pinned)
  Write-State $c16m 'installing' $MySid $Pinned '' $lingerM.Id $pastUtc
  Set-Mutant $StepSrc $c16m.Step 'the installer of the earlier run asked after git.exe' @("    if ((`$ours.state -eq 'installing') -and (Test-L2GitInstallerAlive ([long]`$ours.installer_pid) `$InstallerFile ([string]`$ours.started_utc))) {", "    if (`$false) {")
  $run = Invoke-Step28 $c16m
  Check "16 (proof): with git.exe asked first the step says installed while the installer still runs (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like "SETUP 28 FINISHED: Git $Pinned installed by this step answers*"))
  $c16f = New-GitCase 'alive_future'
  $lingerF = Start-Linger $c16f.Installer 90000
  [void](Set-FakeGit (Join-Path $c16f.Target 'cmd') $Pinned)
  Write-State $c16f 'installing' $MySid $Pinned '' $lingerF.Id $futureUtc
  $run = Invoke-Step28 $c16f
  Check "16: the pid and the path of the record, the process started before the record - not ours: the record answers and is set to installed (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like "SETUP 28 FINISHED: Git $Pinned installed by this step answers*") -and ((Read-State $c16f).state -eq 'installed'))
  $c16s = New-GitCase 'alive_system'
  [void](Set-FakeGit (Join-Path $c16s.Target 'cmd') $Pinned)
  Write-State $c16s 'installing' $MySid $Pinned '' 4 $pastUtc
  $run = Invoke-Step28 $c16s
  Check "16: installer_pid 4 (System) in the record - not ours: set to installed (end '$($run.End)')" (($run.Code -eq 0) -and ((Read-State $c16s).state -eq 'installed'))
  foreach ($lingerProc in @($linger, $lingerM, $lingerF)) { try { $lingerProc.Kill(); [void]$lingerProc.WaitForExit(5000) } catch { } }

  "== 17. The undo again after an undo that gave up waiting for the copy of the uninstaller"
  $c17 = New-GitCase 'undo_late'
  $c17.Gone = 2
  [void](Invoke-Step28 $c17)
  Write-Text (Join-Path $c17.Inst 'fake_phase2_ms.txt') '5000'
  $run = Invoke-Step28 $c17 @('-Undo')
  Check "17: the copy of the uninstaller works 5 s, the undo waits 2 s - UNDO FAILED still there, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like '*is still there after 2 s*') -and [IO.File]::Exists($c17.State))
  $done17 = Wait-File (Join-Path $c17.Inst 'fake_phase2_done.txt') 20000
  $run = Invoke-Step28 $c17 @('-Undo')
  Check "17: the undo again after the copy finished ($done17) - UNDO FINISHED, the log line, the record, the installer and the empty folder gone, no uninstaller run (end '$($run.End)')" ($done17 -and ($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 UNDO FINISHED: Git for Windows 2.56.1 removed from $($c17.Target)") -and $run.Log.Contains('the uninstaller of an earlier undo finished its work after that undo ended.') -and (-not [IO.File]::Exists($c17.State)) -and (-not [IO.File]::Exists($c17.Installer)) -and (-not [IO.Directory]::Exists($c17.Target)) -and ((Get-Calls $c17).Count -eq 2))
  $c17s = New-GitCase 'undo_late_sid'
  [void](Invoke-Step28 $c17s)
  [void](Invoke-Step28 $c17s @('-Undo'))
  [void](Wait-File (Join-Path $c17s.Inst 'fake_phase2_done.txt') 20000)
  Write-State $c17s 'installed' 'S-1-5-21-1-2-3-1001'
  $run = Invoke-Step28 $c17s @('-Undo')
  Check "17: nothing of that Git left and a record of another SID - UNDO FAILED, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 UNDO FAILED: the record of step 28 * was made by another Windows user*') -and [IO.File]::Exists($c17s.State))
  $c17m = New-GitCase 'mut_undo_late'
  $c17m.Gone = 2
  [void](Invoke-Step28 $c17m)
  Write-Text (Join-Path $c17m.Inst 'fake_phase2_ms.txt') '5000'
  [void](Invoke-Step28 $c17m @('-Undo'))
  [void](Wait-File (Join-Path $c17m.Inst 'fake_phase2_done.txt') 20000)
  Set-Mutant $StepSrc $c17m.Step 'no end for an undo whose uninstaller finished late' @('  if ((-not [IO.File]::Exists($ourExe)) -and (@(Get-L2GitUninstallers $ourDir).Count -eq 0)) {', '  if ($false) {')
  $run = Invoke-Step28 $c17m @('-Undo')
  Check "17 (proof): without it the undo again refuses and the record stays (end '$($run.End)')" (($run.Code -eq 1) -and [IO.File]::Exists($c17m.State))

  "== 18. The global git config: only read, a WARNING with the path when the installer changed it"
  $c18 = New-GitCase 'config_touch'
  $marker18 = 'L2GITTEST-CONFIG-CONTENT'
  Write-Text $c18.Cfg[0] "[user]`n`tname = $marker18`n"
  Write-Text (Join-Path $c18.Inst 'fake_touch_config.txt') $c18.Cfg[0]
  $run = Invoke-Step28 $c18
  $cfgSha18 = Get-Sha $c18.Cfg[0]
  Check "18: the installer changed a watched config - FINISHED, the WARNING with the path, SHA-256 after, the others not there, no content in the log (end '$($run.End)')" (($run.Code -eq 0) -and $run.Log.Contains("WARNING: the git config $($c18.Cfg[0]) changed while the installer ran (it was there, now it is there)") -and $run.Log.Contains("Git config after: $($c18.Cfg[0]) - SHA-256 $cfgSha18") -and $run.Log.Contains("Git config before: $($c18.Cfg[1]) - not there") -and (-not $run.Log.Contains($marker18)))
  Check '18: only that file has a WARNING' (@($run.Log.Split("`n") | Where-Object { $_ -like 'WARNING: the git config *' }).Count -eq 1)
  $c18n = New-GitCase 'config_new'
  Write-Text (Join-Path $c18n.Inst 'fake_touch_config.txt') $c18n.Cfg[2]
  $run = Invoke-Step28 $c18n
  Check "18: the installer made a config that was not there - the WARNING says so (end '$($run.End)')" (($run.Code -eq 0) -and $run.Log.Contains("WARNING: the git config $($c18n.Cfg[2]) changed while the installer ran (it was not there, now it is there)"))
  $c18m = New-GitCase 'mut_config'
  Write-Text (Join-Path $c18m.Inst 'fake_touch_config.txt') $c18m.Cfg[0]
  Set-Mutant $StepSrc $c18m.Step 'the configs not compared' @('    if ($configAfter[$configPath] -cne $configBefore[$configPath]) {', '    if ($false) {')
  $run = Invoke-Step28 $c18m
  Check "18 (proof): without the comparison a changed config gives no WARNING (end '$($run.End)')" (($run.Code -eq 0) -and (-not $run.Log.Contains('WARNING: the git config')))
  Set-Item function:Get-L2GitConfigPaths (Get-Body $stepText 'Get-L2GitConfigPaths').Body.GetScriptBlock()
  $profileHere = [Environment]::GetFolderPath('UserProfile')
  $dataHere = [Environment]::GetFolderPath('CommonApplicationData')
  $GitConfigFiles = ''
  $env:XDG_CONFIG_HOME = 'C:\l2git-xdg'
  $cfgXdg = @(Get-L2GitConfigPaths)
  Remove-Item -LiteralPath 'Env:\XDG_CONFIG_HOME'
  $cfgPlain = @(Get-L2GitConfigPaths)
  $GitConfigFiles = 'none'
  $cfgNone = @(Get-L2GitConfigPaths)
  $GitConfigFiles = 'C:\a\x;C:\b\y'
  $cfgGiven = @(Get-L2GitConfigPaths)
  Remove-Item -LiteralPath 'function:Get-L2GitConfigPaths'
  Check "18: the default configs - %USERPROFILE%\.gitconfig, %XDG_CONFIG_HOME%\git\config, %PROGRAMDATA%\Git\config ($($cfgXdg -join ' | '))" (($cfgXdg -join '|') -eq ((Join-Path $profileHere '.gitconfig') + '|C:\l2git-xdg\git\config|' + (Join-Path $dataHere 'Git\config')))
  Check "18: without XDG_CONFIG_HOME - %USERPROFILE%\.config\git\config ($($cfgPlain[1]))" (($cfgPlain.Count -eq 3) -and ($cfgPlain[1] -eq (Join-Path $profileHere '.config\git\config')))
  Check '18: -GitConfigFiles none - no file; two paths - those two' (($cfgNone.Count -eq 0) -and (($cfgGiven -join '|') -eq 'C:\a\x|C:\b\y'))

  "== 19. One run at a time: the lock of step 28"
  $c19 = New-GitCase 'lock' 'hang'
  Write-Text (Join-Path $c19.Inst 'fake_hang_ms.txt') '12000'
  $first19 = Start-PsAsync $c19.Step (Get-Step28Args $c19 @() $FakeInstaller $FakeSha $FakeBytes) $c19.PathDirs
  $pidSeen19 = Wait-File (Join-Path $c19.Inst 'fake_pid.txt') 30000
  $second19 = Invoke-PsOut $c19.Step (Get-Step28Args $c19 @() $FakeInstaller $FakeSha $FakeBytes) $c19.PathDirs
  $undo19 = Invoke-PsOut $c19.Step (Get-Step28Args $c19 @('-Undo') $FakeInstaller $FakeSha $FakeBytes) $c19.PathDirs
  $log19 = Read-Text $c19.Log
  $firstAlive19 = -not $first19.HasExited
  Check "19: a second run while the first waits for its installer (first alive $firstAlive19) - exit 1, on the screen FAILED step 28 already runs, the PID of the first" ($pidSeen19 -and $firstAlive19 -and ($second19.Code -eq 1) -and $second19.Out.Contains("SETUP 28 FAILED: step 28 already runs (the lock $($c19.Lock) is held by PID $($first19.Id)) - wait until it ends, then run this step again. Nothing was changed."))
  Check "19: the undo then - exit 1, on the screen UNDO FAILED step 28 already runs (code $($undo19.Code))" (($undo19.Code -eq 1) -and $undo19.Out.Contains('SETUP 28 UNDO FAILED: step 28 already runs (the lock '))
  Check '19: the log of the first run is intact (its lines are there, none of the second ones), one installer call' ($log19.Contains('Written before the installer') -and (-not $log19.Contains('already runs')) -and ((Get-Calls $c19).Count -eq 1))
  $firstEnded19 = $first19.WaitForExit(60000)
  $log19 = Read-Text $c19.Log
  Check "19: the first run ends by itself - exit 0, FINISHED installed (ended $firstEnded19)" ($firstEnded19 -and ($first19.ExitCode -eq 0) -and $log19.Contains('SETUP 28 FINISHED: Git for Windows 2.56.1 '))
  $run = Invoke-Step28 $c19
  Check "19: the lock is free after the first run - the next run answers (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like "SETUP 28 FINISHED: Git $Pinned installed by this step answers*"))
  $c19m = New-GitCase 'mut_lock' 'hang'
  Write-Text (Join-Path $c19m.Inst 'fake_hang_ms.txt') '12000'
  Set-Mutant $StepSrc $c19m.Step 'no lock' @('  $stepLock = Enter-L2StepLock $LockFile "$PID"', '  $stepLock = $true')
  $first19m = Start-PsAsync $c19m.Step (Get-Step28Args $c19m @() $FakeInstaller $FakeSha $FakeBytes) $c19m.PathDirs
  [void](Wait-File (Join-Path $c19m.Inst 'fake_pid.txt') 30000)
  [void](Invoke-PsOut $c19m.Step (Get-Step28Args $c19m @() $FakeInstaller $FakeSha $FakeBytes) $c19m.PathDirs)
  $log19m = Read-Text $c19m.Log
  Check '19 (proof): without the lock the second run starts the log of the first anew' (-not $log19m.Contains('Written before the installer'))
  [void]$first19m.WaitForExit(60000)

  "== 20. One rule 'Git is there' for steps 28 and 01: a git without a folder cmd in a PATH entry"
  $useDirOff = @("  if (`$FoundIn -in @('path', 'machine-path', 'user-path')) { return [IO.Path]::GetDirectoryName(`$Exe) }`r`n", '')
  $c20 = New-GitCase 'user_shims'
  $shims20 = Set-FakeGit (Join-Path $c20.Dir 'scoop\shims') '2.49.0.windows.1'
  $c20.User = Split-Path -Parent $shims20
  $run = Invoke-Step28 $c20
  Check "20: step 28 with a git without a folder cmd in the user PATH - FINISHED nothing to install, nothing downloaded or run (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git 2.49.0.windows.1 answers ($shims20) - nothing to install") -and (& $noChange $c20))
  $c20m = New-GitCase 'mut_user_shims'
  $shims20m = Set-FakeGit (Join-Path $c20m.Dir 'scoop\shims') '2.49.0.windows.1'
  $c20m.User = Split-Path -Parent $shims20m
  Set-Mutant $FindSrc $c20m.Find 'a git of a PATH entry without cmd not used (step 28)' $useDirOff
  [void](Invoke-Step28 $c20m)
  Check "20 (proof): with that find file step 28 installs beside that git ($((Get-Calls $c20m).Count) installer call)" ((Get-Calls $c20m).Count -eq 1)
  $shims01 = Set-FakeGit (Join-Path $TempRoot 's01_shims\shims') '2.49.0.windows.1'
  $args20 = @('-GitRegistryRoots', 'none', '-GitKnownDirs', 'none', '-GitMachinePath', 'none', '-GitUserPath', (Split-Path -Parent $shims01))
  $s20 = New-Step01Case (Join-Path $TempRoot 's01_shims\proj') '1'
  $run = Invoke-PsOut $s20.Step $args20 @()
  Check "20: step 01 with the same git in the user PATH - step 28 not started, that folder in front of PATH, git: git version 2.49.0.windows.1, the step goes on (code $($run.Code))" ((-not [IO.File]::Exists((Join-Path $s20.Setup 'stand_ran.txt'))) -and $run.Out.Contains("  git found (user-path): $shims01 - $(Split-Path -Parent $shims01) put in front of PATH of this step") -and $run.Out.Contains('  git: git version 2.49.0.windows.1') -and $run.Out.Contains('SETUP 01 FAILED: Interlude folder not found'))
  $findMutant20 = Join-Path $TempRoot 'find_mutant20.ps1'
  Set-Mutant $FindSrc $findMutant20 'a git of a PATH entry without cmd not used (step 01)' $useDirOff
  $s20m = New-Step01Case (Join-Path $TempRoot 's01m_shims\proj') '1' $Step01Src $findMutant20
  $run = Invoke-PsOut $s20m.Step $args20 @()
  Check "20 (proof): with that find file step 01 starts step 28 and stops (code $($run.Code))" ([IO.File]::Exists((Join-Path $s20m.Setup 'stand_ran.txt')) -and $run.Out.Contains('step 28 did not install it'))
} finally {
  $env:PATH = $pathKeep
  foreach ($leftProc in $script:Started) { try { if (-not $leftProc.HasExited) { $leftProc.Kill() } } catch { } }
  foreach ($childFile in @(Get-ChildItem -LiteralPath $TempRoot -Recurse -Filter 'fake_child_pid.txt' -File -ErrorAction SilentlyContinue)) { Stop-FakeChild $childFile.DirectoryName }
  # The copies of the fake uninstaller still finishing their work (unins_phase2_*.exe of this run only).
  foreach ($phaseProc in @(Get-Process -ErrorAction SilentlyContinue | Where-Object { $procPath = $null; try { $procPath = $_.Path } catch { }; $procPath -and $procPath.StartsWith($TempRoot + '\', [StringComparison]::OrdinalIgnoreCase) })) { try { [void]$phaseProc.WaitForExit(10000) } catch { } }
  Remove-Item -LiteralPath 'Env:\L2GITTEST_NW', 'Env:\L2GITTEST_USER' -ErrorAction SilentlyContinue
  if ($null -ne $xdgKeep) { $env:XDG_CONFIG_HOME = $xdgKeep } else { Remove-Item -LiteralPath 'Env:\XDG_CONFIG_HOME' -ErrorAction SilentlyContinue }
}

""
$elapsed = [Math]::Round($Watch.Elapsed.TotalSeconds, 1)
if ($script:Failed -eq 0) {
  foreach ($made in @([IO.Directory]::GetFileSystemEntries($TempRoot))) { Remove-Item -LiteralPath $made -Recurse -Force }
  if ($CreatedTop) {
    $probe = $TempRoot
    while ($probe -and [IO.Directory]::Exists($probe) -and (@([IO.Directory]::GetFileSystemEntries($probe)).Count -eq 0)) {
      [IO.Directory]::Delete($probe)
      if ($probe -ieq $CreatedTop) { break }
      $probe = Split-Path -Parent $probe
    }
  }
  "ALL OK, $($script:Checks) ($elapsed s)"
  exit 0
}
"FAILED $($script:Failed) of $($script:Checks) ($elapsed s) - the cases are kept in $TempRoot"
exit 1
