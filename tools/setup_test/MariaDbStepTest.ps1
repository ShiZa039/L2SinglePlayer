# Harness of step 29 (setup\29_mariadb.ps1, 12.12, owner's quiz and the architect's note, ADR-0065): real runs of copies of the step on
# temporary folders - never the real msiexec, never a question of Windows for administrator rights, never the registry, the services,
# the processes or a database server of this PC, never the network.
#  - Fakes built here with Add-Type -OutputAssembly:
#      fake_msiexec.exe (WindowsApplication) - as msiexec: writes its command line (fake_calls.txt) and its arguments (fake_args.txt)
#        next to itself, the file of /l*v, the record of step 29 as it saw it at its start (fake_seen_state.txt); a PASSWORD property -
#        fake_password_prop.txt and code 96; no ALLOWREMOTEROOTACCESS= (empty) - code 97. By fake_mode.txt: ok, hang (sleeps
#        fake_hang_ms.txt ms, then ok), code:<n>. ok puts payload_mariadb.exe as <INSTALLDIR>\bin\mariadbd.exe and bin\mariadb.exe, the
#        state of the fake server (bin\fake_db.txt: port, version, mode, the hosts of root with the SHA-256 of their password - never
#        the password), <DATADIR>\my.ini, the TWO Uninstall keys of the real MSI (15.12: {product code} and "MariaDB 12.3 (x64)", both
#        with the DisplayName "MariaDB 12.3 (x64)") in the stand-in registry (fake_reg.txt; fake_keys.txt visible - only the second), the
#        service SERVICENAME in the stand-in services (fake_svc.txt; State from fake_svc_state.txt, Running by default) and starts
#        bin\mariadbd.exe --fake-listen <PORT> (its PID in fake_listen_pids.txt). REMOVE=ALL: stops that listener, removes both keys, the
#        service and bin; the data folder is removed unless CLEANUPDATA= is given empty (the MSI default is CLEANUPDATA=1).
#      fake_mariadb.exe (ConsoleApplication) - the listener (--fake-listen <port>: 127.0.0.1, ends at <bin>\fake_stop or after 10 min)
#        and the client (mariadb.exe): its arguments to fake_client_calls.txt, alarms to fake_alarm.txt (a password argument, -e, a
#        BOM at the start of stdin, --defaults-file / --no-defaults not first, a --defaults-file of an earlier run still on disk);
#        the login: --no-defaults - no password, --defaults-file - user / password of the file; ERROR 1045 when refused (fake_db.txt
#        mode deny_empty - an empty password always refused; anon - an empty password on localhost logs in as an anonymous user);
#        SQL from stdin: the hosts of root, ALTER USER, SELECT VERSION(), @@port, SELECT 1.
#  - The MSI stand-in (15.12, owner's quiz, ADR-0065) is a real small MSI database made here with the Windows Installer object: one table
#    Property with ProductCode (New-FakeMsi; others without the code, with a code that is no {GUID}, or no MSI at all). The step reads it
#    with its own function; nothing is installed from it - it goes to the fake msiexec only.
#  - The review of 15.12 (section 11c): the same MSI installed again by the user (the time of the data folder, Windows PID 4 as the PID of
#    an msiexec long gone), the service of the record taken by another server, a damaged MSI in the middle of the resume.
#  - Every run of the step goes through Invoke-Step29 only: it always gives the fake msiexec under -TempRoot, -NoElevate, the stand-in
#    registry / services / processes / servers of step 19 / listeners, a port range from 47300 up and paths under -TempRoot, checks that
#    before the start (REFUSED otherwise, no process) and never starts an http(s) / ftp address. The password goes into the stdin of the
#    step; the run is a wrapper script under the case that may replace a command first (Start-Process declined as by UAC - error 1223).
#  - The rules that cannot be run here without the real msiexec (RunAs only at msiexec, no PASSWORD on its line, CLEANUPDATA="" of the
#    undo, no password argument of the client) are parsed from the step; there is no mutant that makes the step ignore a stand-in.
#  - A fix is proven by a "mutant": a copy with that fix taken back - the check that passes on the step must fail on it.
# -TempRoot must be absent or empty, outside any project tree (no CLAUDE.md in it or above); a window with administrator rights is
# refused. When nothing failed only what this run made is removed, otherwise the cases are kept for a look.
# Result: ALL OK, N (exit 0); FAILED k of N (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\MariaDbStepTest.ps1 -TempRoot <folder>
param([Parameter(Mandatory)][string]$TempRoot)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$StepSrc = Join-Path $Root 'setup\29_mariadb.ps1'
$FindSrc = Join-Path $Root 'setup\19_find_mariadb.ps1'
$Utf8 = New-Object System.Text.UTF8Encoding($false)
$PsExe = Join-Path $PSHOME 'powershell.exe'
# The 32-bit PowerShell of 64-bit Windows (WOW64) - the refusal of the step is run in it for real.
$PsExe32 = Join-Path $env:SystemRoot 'SysWOW64\WindowsPowerShell\v1.0\powershell.exe'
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
if ((-not $refusal) -and ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { $refusal = 'this window runs with administrator rights (the harness never runs where a question of Windows would not be asked)' }
if ($refusal) { "REFUSED: -TempRoot $TempRoot - $refusal; give a new or empty folder outside the project. Nothing was done."; exit 1 }
$CreatedTop = $null
$probe = $TempRoot
while ($probe -and (-not [IO.Directory]::Exists($probe))) { $CreatedTop = $probe; $probe = Split-Path -Parent $probe }
[void][IO.Directory]::CreateDirectory($TempRoot)
$MySid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$Pinned = '12.3.4'
$FakeCode = '{9A8B7C6D-1234-4321-ABCD-0123456789AB}'
# The test password: a quote, a space and a # (the file of the login quotes it); never written to a file by the harness.
$TestPw = 'Kx7"mQ 2#vZ'
$PwLines = @($TestPw, $TestPw)
$script:NextPort = 47300
$script:Started = New-Object 'System.Collections.Generic.List[object]'
$script:RunNo = 0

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
function Get-TextSha {
  param([string]$Text)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { $digest = $hasher.ComputeHash($Utf8.GetBytes($Text)) } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}
function Get-FunctionNode {
  param([string]$ScriptText, [string]$FunctionName)
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseInput($ScriptText, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { return $null }
  return ($ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $FunctionName) }, $true) | Select-Object -First 1)
}
# PowerShell names are case-blind: in files dot-sourced together a script-scope name has one spelling in all of them, and inside one
# function one spelling per name (as GitStepTest and UpdateWizardTest).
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
$msiexecSource = @'
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading;
public static class L2FakeMsiexec {
  static UTF8Encoding U = new UTF8Encoding(false);
  static string Here;
  static string Read(string name, string fallback) {
    string p = Path.Combine(Here, name);
    return File.Exists(p) ? File.ReadAllText(p, Encoding.UTF8).Trim() : fallback;
  }
  static void Put(string file, string text) {
    Directory.CreateDirectory(Path.GetDirectoryName(file));
    File.WriteAllText(file, text, U);
  }
  static int Install(Dictionary<string, string> props) {
    string mode = Read("fake_mode.txt", "ok");
    if (mode.StartsWith("code:")) return int.Parse(mode.Substring(5));
    if (mode == "hang") Thread.Sleep(int.Parse(Read("fake_hang_ms.txt", "8000")));
    string target, data, svc, port, remote;
    if (!props.TryGetValue("INSTALLDIR", out target) || !props.TryGetValue("DATADIR", out data) || !props.TryGetValue("SERVICENAME", out svc) || !props.TryGetValue("PORT", out port)) return 95;
    if (!props.TryGetValue("ALLOWREMOTEROOTACCESS", out remote) || remote.Length != 0) return 97;
    string bin = Path.Combine(target, "bin");
    Directory.CreateDirectory(bin);
    File.Copy(Path.Combine(Here, "payload_mariadb.exe"), Path.Combine(bin, "mariadbd.exe"), true);
    File.Copy(Path.Combine(Here, "payload_mariadb.exe"), Path.Combine(bin, "mariadb.exe"), true);
    Put(Path.Combine(data, "my.ini"), "[mysqld]\r\ndatadir=" + data + "\r\nport=" + port + "\r\n");
    Put(Path.Combine(data, "ibdata1"), "fake data");
    Put(Path.Combine(bin, "fake_db.txt"), "port=" + port + "\nversion=" + Read("fake_version.txt", "12.3.4-MariaDB") + "\nmode=" + Read("fake_db_mode.txt", "normal") + "\nalterfail=" + Read("fake_alter_fail.txt", "0") + "\nhost:127.0.0.1=\nhost:::1=\nhost:localhost=\n");
    string uninstall = Path.Combine(Read("fake_reg.txt", ""), "Microsoft\\Windows\\CurrentVersion\\Uninstall");
    string code = Read("fake_code.txt", "{9A8B7C6D-1234-4321-ABCD-0123456789AB}");
    string key = Path.Combine(uninstall, code);
    string shownKey = Path.Combine(uninstall, "MariaDB 12.3 (x64)");
    if (Read("fake_keys.txt", "both") != "visible") {
      Put(Path.Combine(key, "DisplayName.value"), "MariaDB 12.3 (x64)");
      Put(Path.Combine(key, "DisplayVersion.value"), "12.3.4.0");
      Put(Path.Combine(key, "SystemComponent.value"), "1");
      Put(Path.Combine(key, "WindowsInstaller.value"), "1");
    }
    Put(Path.Combine(shownKey, "DisplayName.value"), "MariaDB 12.3 (x64)");
    Put(Path.Combine(shownKey, "UninstallString.value"), "msiexec.exe /I " + code);
    string svcDir = Path.Combine(Read("fake_svc.txt", ""), svc);
    Put(Path.Combine(svcDir, "DisplayName.value"), svc);
    Put(Path.Combine(svcDir, "PathName.value"), "\"" + Path.Combine(bin, "mariadbd.exe") + "\" \"--defaults-file=" + Path.Combine(data, "my.ini") + "\" \"" + svc + "\"");
    Put(Path.Combine(svcDir, "State.value"), Read("fake_svc_state.txt", "Running"));
    Put(Path.Combine(Here, "fake_target.txt"), target + "\n" + data + "\n" + svcDir + "\n" + key + "\n" + shownKey);
    if (!File.Exists(Path.Combine(Here, "fake_no_listen.txt"))) {
      ProcessStartInfo li = new ProcessStartInfo(Path.Combine(bin, "mariadbd.exe"), "--fake-listen " + port);
      // Through the shell: the listener inherits no handle (the output pipes of the step stay closable).
      li.UseShellExecute = true;
      li.WindowStyle = ProcessWindowStyle.Hidden;
      Process lp = Process.Start(li);
      File.AppendAllText(Path.Combine(Here, "fake_listen_pids.txt"), lp.Id + "\n", U);
      Thread.Sleep(400);
    }
    return int.Parse(Read("fake_ok_code.txt", "0"));
  }
  static int Uninstall(Dictionary<string, string> props) {
    string mode = Read("fake_undo_mode.txt", "ok");
    if (mode.StartsWith("code:")) return int.Parse(mode.Substring(5));
    string[] t = Read("fake_target.txt", "").Split('\n');
    if (t.Length < 5) return 1605;
    string target = t[0].Trim(), data = t[1].Trim(), svcDir = t[2].Trim(), key = t[3].Trim(), shownKey = t[4].Trim();
    foreach (string line in Read("fake_listen_pids.txt", "").Split('\n')) {
      int p;
      if (!int.TryParse(line.Trim(), out p)) continue;
      try { Process lp = Process.GetProcessById(p); if (lp.MainModule.FileName.StartsWith(target, StringComparison.OrdinalIgnoreCase)) { lp.Kill(); lp.WaitForExit(5000); } } catch { }
    }
    if (Directory.Exists(key)) Directory.Delete(key, true);
    if (Directory.Exists(shownKey)) Directory.Delete(shownKey, true);
    if (Directory.Exists(svcDir)) Directory.Delete(svcDir, true);
    string bin = Path.Combine(target, "bin");
    if (Directory.Exists(bin)) Directory.Delete(bin, true);
    string clean;
    bool keepData = props.TryGetValue("CLEANUPDATA", out clean) && clean.Length == 0;
    if (!keepData && Directory.Exists(data)) Directory.Delete(data, true);
    if (Directory.Exists(target) && Directory.GetFileSystemEntries(target).Length == 0) Directory.Delete(target);
    return 0;
  }
  public static int Main(string[] args) {
    string self = Process.GetCurrentProcess().MainModule.FileName;
    Here = Path.GetDirectoryName(self);
    File.AppendAllText(Path.Combine(Here, "fake_calls.txt"), Environment.CommandLine + "\n", U);
    File.WriteAllText(Path.Combine(Here, "fake_args.txt"), string.Join("\n", args), U);
    File.WriteAllText(Path.Combine(Here, "fake_pid.txt"), Process.GetCurrentProcess().Id.ToString(), U);
    string statePath = Read("fake_state_path.txt", "");
    if (statePath.Length > 0) File.WriteAllText(Path.Combine(Here, "fake_seen_state.txt"), File.Exists(statePath) ? File.ReadAllText(statePath, Encoding.UTF8) : "<none>", U);
    Dictionary<string, string> props = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
    string msi = null;
    string log = null;
    for (int i = 0; i < args.Length; i++) {
      string a = args[i];
      if (a.Equals("/i", StringComparison.OrdinalIgnoreCase) && i + 1 < args.Length) { msi = args[++i]; continue; }
      if (a.Equals("/l*v", StringComparison.OrdinalIgnoreCase) && i + 1 < args.Length) { log = args[++i]; continue; }
      if (a.StartsWith("/")) continue;
      int eq = a.IndexOf('=');
      if (eq > 0) props[a.Substring(0, eq)] = a.Substring(eq + 1);
    }
    if (log != null) Put(log, "fake msiexec log: " + Environment.CommandLine + "\n");
    if (msi == null || !File.Exists(msi)) return 1619;
    if (props.ContainsKey("PASSWORD")) { File.WriteAllText(Path.Combine(Here, "fake_password_prop.txt"), "a PASSWORD property was given", U); return 96; }
    string remove;
    if (props.TryGetValue("REMOVE", out remove)) return Uninstall(props);
    return Install(props);
  }
}
'@
$mariadbSource = @'
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
public static class L2FakeMariaDb {
  static UTF8Encoding U = new UTF8Encoding(false);
  // The ALTER USER (1-based, in one run of the client) that fails with ERROR 1396 after the earlier ones took effect; 0 - none.
  static int AlterFail = 0;
  static string Sha(string s) {
    SHA256 h = SHA256.Create();
    byte[] d = h.ComputeHash(U.GetBytes(s));
    StringBuilder b = new StringBuilder();
    foreach (byte x in d) b.Append(x.ToString("x2"));
    return b.ToString();
  }
  static int Listen(int port, string bin) {
    TcpListener l = new TcpListener(IPAddress.Loopback, port);
    l.Start();
    DateTime end = DateTime.UtcNow.AddMinutes(10);
    while (DateTime.UtcNow < end && !File.Exists(Path.Combine(bin, "fake_stop"))) {
      if (l.Pending()) { try { l.AcceptTcpClient().Close(); } catch { } }
      Thread.Sleep(50);
    }
    l.Stop();
    return 0;
  }
  static void Save(string file, int port, string version, string mode, List<string> order, Dictionary<string, string> hosts) {
    StringBuilder b = new StringBuilder();
    b.Append("port=" + port + "\nversion=" + version + "\nmode=" + mode + "\nalterfail=" + AlterFail + "\n");
    foreach (string h in order) b.Append("host:" + h + "=" + hosts[h] + "\n");
    File.WriteAllText(file, b.ToString(), U);
  }
  static int Fail(string text, StringBuilder outText) {
    Console.Out.Write(outText.ToString());
    Console.Out.Flush();
    Console.Error.Write(text + "\n");
    return 1;
  }
  public static int Main(string[] args) {
    string self = Process.GetCurrentProcess().MainModule.FileName;
    string bin = Path.GetDirectoryName(self);
    if (args.Length >= 2 && args[0] == "--fake-listen") return Listen(int.Parse(args[1]), bin);
    File.AppendAllText(Path.Combine(bin, "fake_client_calls.txt"), string.Join(" | ", args) + "\n", U);
    string alarm = Path.Combine(bin, "fake_alarm.txt");
    string seen = Path.Combine(bin, "fake_cnf_seen.txt");
    if (File.Exists(seen)) { foreach (string old in File.ReadAllLines(seen)) { if (old.Length > 0 && File.Exists(old)) File.AppendAllText(alarm, "LEFT " + old + "\n", U); } }
    string host = "localhost";
    string user = null;
    string cnf = null;
    int port = 3306;
    for (int i = 0; i < args.Length; i++) {
      string a = args[i];
      if (a == "--no-defaults") { if (i != 0) File.AppendAllText(alarm, "NO_DEFAULTS_NOT_FIRST\n", U); }
      else if (a.StartsWith("--defaults-file=")) { cnf = a.Substring(16); if (i != 0) File.AppendAllText(alarm, "DEFAULTS_FILE_NOT_FIRST\n", U); }
      else if (a.StartsWith("--host=")) host = a.Substring(7);
      else if (a.StartsWith("--port=")) port = int.Parse(a.Substring(7));
      else if (a.StartsWith("--user=")) user = a.Substring(7);
      else if (a.StartsWith("--password") || (a.StartsWith("-p") && !a.StartsWith("--"))) File.AppendAllText(alarm, "PASSWORD_ARG\n", U);
      else if (a == "-e" || a.StartsWith("--execute")) File.AppendAllText(alarm, "EXECUTE_ARG\n", U);
    }
    string password = null;
    if (cnf != null) {
      File.AppendAllText(seen, cnf + "\n", U);
      foreach (string line in File.ReadAllLines(cnf)) {
        string t = line.Trim();
        if (t.StartsWith("user=")) user = t.Substring(5);
        else if (t.StartsWith("password=")) {
          string v = t.Substring(9);
          if (v.Length >= 2 && v[0] == '"' && v[v.Length - 1] == '"') v = v.Substring(1, v.Length - 2).Replace("\\\"", "\"");
          password = v;
        }
      }
    }
    string stateFile = Path.Combine(bin, "fake_db.txt");
    Dictionary<string, string> hosts = new Dictionary<string, string>();
    List<string> order = new List<string>();
    int dbPort = 0;
    string version = "";
    string mode = "normal";
    foreach (string line in File.ReadAllLines(stateFile)) {
      if (line.StartsWith("port=")) dbPort = int.Parse(line.Substring(5));
      else if (line.StartsWith("version=")) version = line.Substring(8);
      else if (line.StartsWith("mode=")) mode = line.Substring(5);
      else if (line.StartsWith("alterfail=")) AlterFail = int.Parse(line.Substring(10));
      else if (line.StartsWith("host:")) { string rest = line.Substring(5); int eq = rest.LastIndexOf('='); hosts[rest.Substring(0, eq)] = rest.Substring(eq + 1); order.Add(rest.Substring(0, eq)); }
    }
    StringBuilder outText = new StringBuilder();
    if (port != dbPort) return Fail("ERROR 2003 (HY000): Can't connect to MariaDB server on '" + host + "' (10061)", outText);
    string acct = hosts.ContainsKey(host) ? host : "localhost";
    bool usesPw = !string.IsNullOrEmpty(password);
    bool ok = false;
    bool anon = false;
    if (user == "root" && hosts.ContainsKey(acct)) {
      string h = hosts[acct];
      ok = usesPw ? (h.Length > 0 && h == Sha(password)) : (h.Length == 0);
      if (mode == "deny_empty" && !usesPw) ok = false;
    }
    if (!ok && !usesPw && mode == "anon" && host == "localhost") { ok = true; anon = true; }
    if (!ok) return Fail("ERROR 1045 (28000): Access denied for user '" + user + "'@'" + host + "' (using password: " + (usesPw ? "YES" : "NO") + ")", outText);
    MemoryStream ms = new MemoryStream();
    Console.OpenStandardInput().CopyTo(ms);
    byte[] raw = ms.ToArray();
    if (raw.Length >= 3 && raw[0] == 0xEF && raw[1] == 0xBB && raw[2] == 0xBF) { File.AppendAllText(alarm, "BOM\n", U); return Fail("ERROR 1064 (42000) at line 1: You have an error in your SQL syntax", outText); }
    string input = U.GetString(raw);
    int alterNo = 0;
    foreach (string piece in input.Split(';')) {
      string st = piece.Trim();
      if (st.Length == 0) continue;
      Match m = Regex.Match(st, "^ALTER USER '([^']*)'@'([^']*)' IDENTIFIED BY '([^']*)'$");
      if (Regex.IsMatch(st, "^SELECT User, Host FROM mysql\\.user WHERE User='root'$", RegexOptions.IgnoreCase)) { foreach (string h in order) outText.Append("root\t" + h + "\n"); }
      else if (m.Success) {
        if (anon) return Fail("ERROR 1227 (42000) at line 1: Access denied; you need (at least one of) the CREATE USER privilege(s) for this operation", outText);
        alterNo++;
        if (alterNo == AlterFail) { Save(stateFile, dbPort, version, mode, order, hosts); return Fail("ERROR 1396 (HY000) at line " + alterNo + ": Operation ALTER USER failed", outText); }
        if (m.Groups[1].Value != "root" || !hosts.ContainsKey(m.Groups[2].Value)) { Save(stateFile, dbPort, version, mode, order, hosts); return Fail("ERROR 1396 (HY000) at line 1: Operation ALTER USER failed", outText); }
        hosts[m.Groups[2].Value] = Sha(m.Groups[3].Value);
      }
      else if (Regex.IsMatch(st, "^SELECT VERSION\\(\\), @@port$", RegexOptions.IgnoreCase)) outText.Append(version + "\t" + dbPort + "\n");
      else if (st == "SELECT 1") outText.Append("1\n");
      else { Save(stateFile, dbPort, version, mode, order, hosts); return Fail("ERROR 1064 (42000) at line 1: You have an error in your SQL syntax", outText); }
    }
    Save(stateFile, dbPort, version, mode, order, hosts);
    Console.Out.Write(outText.ToString());
    Console.Out.Flush();
    return 0;
  }
}
'@
$FakeMsiexec = Join-Path $Bin 'fake_msiexec.exe'
$FakeDb = Join-Path $Bin 'fake_mariadb.exe'
Add-Type -TypeDefinition $msiexecSource -OutputAssembly $FakeMsiexec -OutputType WindowsApplication
Add-Type -TypeDefinition $mariadbSource -OutputAssembly $FakeDb -OutputType ConsoleApplication
$FakeMsiexecSha = Get-Sha $FakeMsiexec
# A real small MSI database with the table Property only (mode 3 - create); nothing can be installed from it. $Code '' - no ProductCode.
function New-FakeMsi {
  param([string]$FilePath, [string]$Code)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($FilePath))
  $installer = New-Object -ComObject WindowsInstaller.Installer
  $database = $null
  try {
    $database = $installer.GetType().InvokeMember('OpenDatabase', 'InvokeMethod', $null, $installer, [object[]]@($FilePath, [int]3))
    $sqlLines = @('CREATE TABLE `Property` (`Property` CHAR(72) NOT NULL, `Value` CHAR(0) LOCALIZABLE PRIMARY KEY `Property`)', "INSERT INTO ``Property`` (``Property``, ``Value``) VALUES ('ProductName', 'MariaDB 12.3 (x64)')")
    if ($Code) { $sqlLines += "INSERT INTO ``Property`` (``Property``, ``Value``) VALUES ('ProductCode', '$Code')" }
    foreach ($sqlLine in $sqlLines) {
      $view = $database.GetType().InvokeMember('OpenView', 'InvokeMethod', $null, $database, [object[]]@([string]$sqlLine))
      try {
        [void]$view.GetType().InvokeMember('Execute', 'InvokeMethod', $null, $view, $null)
        [void]$view.GetType().InvokeMember('Close', 'InvokeMethod', $null, $view, $null)
      } finally { [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($view) }
    }
    [void]$database.GetType().InvokeMember('Commit', 'InvokeMethod', $null, $database, $null)
  } finally { foreach ($comPart in @($database, $installer)) { if ($comPart) { [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($comPart) } } }
}
$MsiSrcDir = Join-Path $TempRoot 'src'
$FakeMsiSrc = Join-Path $MsiSrcDir 'mariadb-12.3.4-winx64.msi'
New-FakeMsi $FakeMsiSrc $FakeCode
$FakeMsiSha = Get-Sha $FakeMsiSrc
$ShownKeyName = 'MariaDB 12.3 (x64)'
"== Fakes: fake_msiexec.exe ($FakeMsiexecSha), fake_mariadb.exe; the MSI stand-in $FakeMsiSha"

# A case: a project copy (setup\29_mariadb.ps1 or a mutant, 19_find_mariadb.ps1), the fake msiexec with its payload and modes, stand-in
# registry / services, empty lists of java processes, servers and listeners, the program folder under "Program Files" (a space), its
# own range of 10 ports.
function New-MariaCase {
  param([string]$Name, [string]$Mode = 'ok', [string]$DbMode = 'normal', [string]$StepSource = $StepSrc)
  $caseDir = Join-Path $TempRoot $Name
  $setupDir = Join-Path $caseDir 'proj\setup'
  [void][IO.Directory]::CreateDirectory((Join-Path $setupDir 'logs'))
  Copy-Item -LiteralPath $StepSource -Destination (Join-Path $setupDir '29_mariadb.ps1')
  Copy-Item -LiteralPath $FindSrc -Destination (Join-Path $setupDir '19_find_mariadb.ps1')
  $binDir = Join-Path $caseDir 'msi_bin'
  [void][IO.Directory]::CreateDirectory($binDir)
  Copy-Item -LiteralPath $FakeMsiexec -Destination (Join-Path $binDir 'fake_msiexec.exe')
  Copy-Item -LiteralPath $FakeDb -Destination (Join-Path $binDir 'payload_mariadb.exe')
  $regDir = Join-Path $caseDir 'reg'
  $svcDir = Join-Path $caseDir 'svc'
  [void][IO.Directory]::CreateDirectory($regDir)
  [void][IO.Directory]::CreateDirectory($svcDir)
  $stateAt = Join-Path $setupDir 'logs\29_mariadb_state.json'
  Write-Text (Join-Path $binDir 'fake_mode.txt') $Mode
  Write-Text (Join-Path $binDir 'fake_db_mode.txt') $DbMode
  Write-Text (Join-Path $binDir 'fake_reg.txt') $regDir
  Write-Text (Join-Path $binDir 'fake_svc.txt') $svcDir
  Write-Text (Join-Path $binDir 'fake_state_path.txt') $stateAt
  $procsAt = Join-Path $caseDir 'procs.json'
  $foundAt = Join-Path $caseDir 'found.json'
  $listenAt = Join-Path $caseDir 'listeners.txt'
  Write-Text $procsAt '[]'
  Write-Text $foundAt '[]'
  Write-Text $listenAt ''
  $portBase = $script:NextPort
  $script:NextPort += 10
  $instDir = Join-Path $caseDir 'Program Files\MariaDB 12.3'
  return [pscustomobject]@{ Name = $Name; Dir = $caseDir; Step = (Join-Path $setupDir '29_mariadb.ps1'); Setup = $setupDir; Bin = $binDir; Msiexec = (Join-Path $binDir 'fake_msiexec.exe')
    Reg = $regDir; Svc = $svcDir; Procs = $procsAt; Found = $foundAt; Listen = $listenAt; Inst = $instDir; Data = (Join-Path $instDir 'data'); DbBin = (Join-Path $instDir 'bin')
    MsiDir = (Join-Path $caseDir 'proj\backup\mariadb'); State = $stateAt; Log = (Join-Path $setupDir 'logs\29_mariadb.log'); LogDir = (Join-Path $setupDir 'logs')
    Lock = (Join-Path $setupDir 'logs\29_mariadb.lock'); PortFirst = $portBase; Timeout = 60; ServiceWait = 5 }
}
function Test-Under {
  param([string]$PathText)
  if (-not $PathText) { return $false }
  try { $fullText = [IO.Path]::GetFullPath($PathText) } catch { return $false }
  return $fullText.StartsWith($TempRoot + '\', [StringComparison]::OrdinalIgnoreCase)
}
function ConvertTo-PsLiteral {
  param($Value)
  if ($Value -is [bool]) { if ($Value) { return '$true' } else { return '$false' } }
  if (($Value -is [int]) -or ($Value -is [long])) { return "$Value" }
  if ($Value -is [array]) { return '@(' + ((@($Value) | ForEach-Object { ConvertTo-PsLiteral $_ }) -join ', ') + ')' }
  return "'" + ([string]$Value).Replace("'", "''") + "'"
}
# The only way the harness starts step 29 (Start-Step29; Invoke-Step29 starts and waits): the stand-ins always given; every check runs on
# the final arguments - after -Url / -Sha and -Extra are merged (12.12, the review) - and a failed one is REFUSED with no process.
# $Stdin - the lines of its input (the password); $Prelude - PowerShell run in the wrapper before the step (a replaced command); $Extra -
# parameters that replace the case's ones; $Bits32 - the 32-bit PowerShell of SysWOW64 instead of the 64-bit one.
function Start-Step29 {
  param($Case, [switch]$Undo, [string[]]$Stdin = @(), [string]$Prelude = '', [hashtable]$Extra = @{}, [string]$Url = $FakeMsiSrc, [string]$Sha = $FakeMsiSha, [switch]$Bits32)
  $stepArgs = [ordered]@{ MsiUrl = $Url; MsiSha256 = $Sha; MsiBytes = -1; MsiDir = $Case.MsiDir; InstallDir = $Case.Inst; StateFile = $Case.State; LogFile = $Case.Log
    LockFile = $Case.Lock; MsiexecCommand = $Case.Msiexec; NoElevate = $true; RegistryRoots = @($Case.Reg); ServicesRoot = $Case.Svc; ProcessFile = $Case.Procs
    FoundFile = $Case.Found; ListenersFile = $Case.Listen; PortFirst = $Case.PortFirst; PortLast = ($Case.PortFirst + 9); TimeoutSec = $Case.Timeout; ServiceWaitSec = $Case.ServiceWait }
  foreach ($extraKey in $Extra.Keys) { $stepArgs[$extraKey] = $Extra[$extraKey] }
  if ($Undo) { $stepArgs['Undo'] = $true }
  $finalUrl = [string]$stepArgs['MsiUrl']
  if ((-not $finalUrl) -or ($finalUrl -match '(?i)^\s*(https?|ftp)://')) { throw "REFUSED: the harness never starts step 29 with the address '$finalUrl' (a real download)" }
  foreach ($pathKey in 'MsiDir', 'InstallDir', 'StateFile', 'LogFile', 'LockFile', 'MsiexecCommand', 'ServicesRoot', 'ProcessFile', 'FoundFile', 'ListenersFile') {
    if (-not (Test-Under ([string]$stepArgs[$pathKey]))) { throw "REFUSED: -$pathKey '$($stepArgs[$pathKey])' is not under $TempRoot" }
  }
  if ((@($stepArgs.RegistryRoots).Count -eq 0) -or (@($stepArgs.RegistryRoots | Where-Object { -not (Test-Under $_) }).Count -gt 0)) { throw "REFUSED: -RegistryRoots must be stand-in folders under $TempRoot" }
  if ((-not [IO.File]::Exists($stepArgs.MsiexecCommand)) -or ((Get-Sha $stepArgs.MsiexecCommand) -ne $FakeMsiexecSha)) { throw "REFUSED: -MsiexecCommand '$($stepArgs.MsiexecCommand)' is not the fake msiexec of this harness" }
  if ($stepArgs.NoElevate -ne $true) { throw 'REFUSED: -NoElevate is not given' }
  if (($stepArgs.PortFirst -lt 40000) -or ($stepArgs.PortLast -lt $stepArgs.PortFirst) -or ($stepArgs.PortLast -gt 65000)) { throw "REFUSED: the ports $($stepArgs.PortFirst)...$($stepArgs.PortLast) are not the high range of the harness" }
  if (-not (Test-Under $Case.Step)) { throw "REFUSED: the step $($Case.Step) is not a copy under $TempRoot" }
  if (-not [IO.File]::Exists((Join-Path (Split-Path -Parent $Case.Step) '19_find_mariadb.ps1'))) { throw 'REFUSED: no 19_find_mariadb.ps1 next to the copy' }
  $hostExe = if ($Bits32) { $PsExe32 } else { $PsExe }
  if (-not [IO.File]::Exists($hostExe)) { throw "REFUSED: no PowerShell $hostExe" }
  $script:RunNo++
  $wrapper = Join-Path $Case.Dir ("run_{0:D3}.ps1" -f $script:RunNo)
  $argText = (@($stepArgs.Keys | ForEach-Object { "$_ = $(ConvertTo-PsLiteral $stepArgs[$_])" }) -join '; ')
  Write-Text $wrapper ("`$ErrorActionPreference = 'Continue'`r`n$Prelude`r`n`$stepArgs = @{ $argText }`r`n`$global:LASTEXITCODE = 0`r`n& $(ConvertTo-PsLiteral $Case.Step) @stepArgs`r`nexit `$LASTEXITCODE`r`n")
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $hostExe
  $info.Arguments = '-NoProfile -ExecutionPolicy Bypass -File "' + $wrapper + '"'
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  # No preamble of this console's input encoding in front of the password lines (as the step does for its client).
  $keptIn = $null
  if ([Console]::InputEncoding.GetPreamble().Length -gt 0) { $keptIn = [Console]::InputEncoding; [Console]::InputEncoding = $Utf8 }
  try { $proc = [Diagnostics.Process]::Start($info) } finally { if ($keptIn) { [Console]::InputEncoding = $keptIn } }
  $script:Started.Add($proc)
  $outTask = $proc.StandardOutput.ReadToEndAsync()
  $errTask = $proc.StandardError.ReadToEndAsync()
  try { foreach ($inLine in $Stdin) { $proc.StandardInput.Write($inLine + "`r`n") }; $proc.StandardInput.Close() } catch [IO.IOException] { }
  return @{ Proc = $proc; OutTask = $outTask; ErrTask = $errTask; Case = $Case }
}
function Wait-Step29 {
  param($Started)
  $proc = $Started.Proc
  if (-not $proc.WaitForExit(240000)) { try { $proc.Kill() } catch { }; return @{ Code = -1; End = 'TIMEOUT'; Log = (Read-Text $Started.Case.Log); Out = '' } }
  $outText = ''
  if ([Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]@($Started.OutTask, $Started.ErrTask), 20000)) { $outText = ($Started.OutTask.Result + $Started.ErrTask.Result).Replace("`r`n", "`n") }
  $logText = Read-Text $Started.Case.Log
  $endLine = @($logText.Split("`n") | Where-Object { $_ -match '^SETUP 29 ' }) | Select-Object -Last 1
  return @{ Code = $proc.ExitCode; End = "$endLine"; Log = $logText; Out = $outText; Pid = $proc.Id }
}
function Invoke-Step29 {
  param($Case, [switch]$Undo, [string[]]$Stdin = @(), [string]$Prelude = '', [hashtable]$Extra = @{}, [string]$Url = $FakeMsiSrc, [string]$Sha = $FakeMsiSha, [switch]$Bits32)
  return (Wait-Step29 (Start-Step29 $Case -Undo:$Undo -Stdin $Stdin -Prelude $Prelude -Extra $Extra -Url $Url -Sha $Sha -Bits32:$Bits32))
}
# The command lines of the fake msiexec, one per call (an unrolled list: pipe it, or wrap the call in @()).
function Get-Calls { param($Case) return @((Read-Text (Join-Path $Case.Bin 'fake_calls.txt')).Split("`n") | Where-Object { $_ }) }
function Get-FakeArgs { param($Case) return ,@((Read-Text (Join-Path $Case.Bin 'fake_args.txt')).Split("`n")) }
function Get-Alarms { param($Case) return (Read-Text (Join-Path $Case.DbBin 'fake_alarm.txt')) }
function Get-ClientCalls { param($Case) return ,@((Read-Text (Join-Path $Case.DbBin 'fake_client_calls.txt')).Split("`n") | Where-Object { $_ }) }
function Get-FakePid { param($Case) $pidText = Read-Text (Join-Path $Case.Bin 'fake_pid.txt'); if ($pidText -match '^\d+') { return [int]$pidText } return 0 }
function Read-State {
  param($Case)
  if (-not [IO.File]::Exists($Case.State)) { return $null }
  return (ConvertFrom-Json (Read-Text $Case.State))
}
function Write-State {
  param($Case, [hashtable]$Change = @{})
  $table = [ordered]@{ format = 1; state = 'installed'; root = 'set'; version = $Pinned; product_code = $FakeCode; service = 'MariaDB'; install_dir = $Case.Inst; data_dir = $Case.Data
    port = $Case.PortFirst; msi = (Join-Path $Case.MsiDir 'mariadb-12.3.4-winx64.msi'); sha256 = $FakeMsiSha; url = $FakeMsiSrc; user_sid = $MySid; msiexec_pid = 0
    started_utc = '2026-12-12T00:00:00Z'; finished_utc = '2026-12-12T00:01:00Z'; exit_code = 0; exe_print = '' }
  foreach ($changeKey in $Change.Keys) { $table[$changeKey] = $Change[$changeKey] }
  Write-Text $Case.State (ConvertTo-Json -InputObject $table)
}
# The hosts of root in the fake server: @{ host = sha of its password ('' - empty) }.
function Get-DbHosts {
  param($Case)
  $hostTable = [ordered]@{}
  foreach ($dbLine in (Read-Text (Join-Path $Case.DbBin 'fake_db.txt')).Split("`n")) {
    if ($dbLine -match '^host:(.+)=([0-9a-f]*)$') { $hostTable[$Matches[1]] = $Matches[2] }
  }
  return $hostTable
}
function Test-AllSet {
  param($Case)
  $hostTable = Get-DbHosts $Case
  $want = Get-TextSha $TestPw
  return (($hostTable.Count -eq 3) -and (@($hostTable.Values | Where-Object { $_ -ne $want }).Count -eq 0))
}
# A copy with a fix taken back: $Pairs - old text, new text, ...; each old text must be in the source exactly once (CRLF text).
function Set-Mutant {
  param([string]$SourceFile, [string]$CopyFile, [string]$Title, [string[]]$Pairs)
  $mutantText = ([IO.File]::ReadAllText($SourceFile)) -replace '\r?\n', "`r`n"
  $notFound = @()
  for ($i = 0; $i -lt $Pairs.Count; $i += 2) {
    $oldPart = $Pairs[$i] -replace '\r?\n', "`r`n"
    if ($mutantText.Split([string[]]@($oldPart), 'None').Count -ne 2) { $notFound += $Pairs[$i] } else { $mutantText = $mutantText.Replace($oldPart, ($Pairs[$i + 1] -replace '\r?\n', "`r`n")) }
  }
  [IO.File]::WriteAllText($CopyFile, $mutantText, $Utf8)
  Check "mutant '$Title': the fix is taken back in the copy$(if ($notFound) { '; not found: ' + ($notFound -join ' | ') })" ($notFound.Count -eq 0)
}
function New-MutantCase {
  param([string]$Name, [string]$Title, [string[]]$Pairs, [string]$Mode = 'ok', [string]$DbMode = 'normal')
  $mutantFile = Join-Path $TempRoot "$Name.ps1"
  # The line of the check goes to the screen, not into the returned case.
  Set-Mutant $StepSrc $mutantFile $Title $Pairs | Out-Host
  return (New-MariaCase $Name $Mode $DbMode $mutantFile)
}
# The step as it was before 15.12 (the fix taken back): the product is "exactly one Uninstall entry by its name", the record has no code.
$OldRulePairs = @(
  "product_code = `$msiCode; service", "product_code = ''; service",
  '    $ourProduct = @($codesNow | Where-Object { $_.Code -eq $ourCode })', '    $ourProduct = @(if ($ours.state -eq ''installed'') { $codesNow | Where-Object { $_.Code -eq $ours.product_code } } else { $codesNow })',
  '      if ($ourProduct.Count -eq 0) { throw "MariaDB 12.3 of the record is there only in part: ', '      if ($ourProduct.Count -ne 1) { throw "MariaDB 12.3 of the record is there only in part ($($ourProduct.Count) Uninstall entries): ',
  '  if (-not $productSeen) { throw "', '  if ($productsAfter.Count -ne 1) { throw "msiexec ended with code $($exitMeaning.Code), but there are $($productsAfter.Count) Uninstall entries MariaDB 12.3 - the step cannot tell its product. The record stays ''installing''. ')
# The case of the owner's virtual machine, made by the old step itself: the install went well, the record stayed 'installing' (root open,
# no product code). Then the step of the project takes the place of the old one. .OldRun - the run of the old step.
function New-VmCase {
  param([string]$Name)
  $vmCase = New-MutantCase $Name "the product by 'exactly one entry' ($Name)" $OldRulePairs
  $oldRun = Invoke-Step29 $vmCase -Stdin $PwLines
  Add-Member -InputObject $vmCase -NotePropertyName OldRun -NotePropertyValue $oldRun
  Add-Member -InputObject $vmCase -NotePropertyName OldStep -NotePropertyValue ([IO.File]::ReadAllText($vmCase.Step))
  Copy-Item -LiteralPath $StepSrc -Destination $vmCase.Step -Force
  return $vmCase
}
# What a refused run of the step writes: its log and its lock.
$StepOwnNames = @('29_mariadb.log', '29_mariadb.lock')
# The record of the case with some fields changed.
function Set-StateFields {
  param($Case, [hashtable]$Change)
  $stateNow = Read-State $Case
  foreach ($changeKey in $Change.Keys) { $stateNow.$changeKey = $Change[$changeKey] }
  Write-Text $Case.State (ConvertTo-Json -InputObject $stateNow)
}
function ConvertTo-StateTime { param([DateTime]$TimeUtc) return $TimeUtc.ToString('yyyy-MM-ddTHH:mm:ssZ', [Globalization.CultureInfo]::InvariantCulture) }
function Get-UninstallKey { param($Case, [string]$KeyName) return (Join-Path $Case.Reg "Microsoft\Windows\CurrentVersion\Uninstall\$KeyName") }
function Test-Free {
  param([string]$FilePath)
  try { $handle = New-Object IO.FileStream($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None); $handle.Dispose(); return $true } catch { return $false }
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
function Get-FilePrint {
  param([string]$FilePath)
  $fileInfo = New-Object IO.FileInfo($FilePath)
  if (-not $fileInfo.Exists) { return '' }
  return "$($fileInfo.Length)|$($fileInfo.CreationTimeUtc.Ticks)|$($fileInfo.LastWriteTimeUtc.Ticks)"
}
# The forms of the test password a file may carry: as typed, escaped as ConvertTo-Json and the file of the login write it (\"), and the
# \u0022 form of JSON (12.12, the review).
$SecretForms = @($TestPw, $TestPw.Replace('"', '\"'), $TestPw.Replace('"', '\u0022'))
# Files under the folder that carry a form of the test password (ASCII / UTF-8 or UTF-16 LE, both alignments). $Forms - which forms;
# $SkipTop - names of folders right under $Folder that are not looked at (a mutant that writes the password on purpose).
function Find-Secret {
  param([string]$Folder, [string[]]$Forms = $SecretForms, [string[]]$SkipTop = @())
  $latin = [Text.Encoding]::GetEncoding(28591)
  $hits = @()
  foreach ($scanned in @(Get-ChildItem -LiteralPath $Folder -Recurse -File -Force -ErrorAction SilentlyContinue)) {
    $topName = $scanned.FullName.Substring($Folder.TrimEnd('\').Length + 1).Split('\')[0]
    if ($SkipTop -contains $topName) { continue }
    $bytes = [IO.File]::ReadAllBytes($scanned.FullName)
    $asText = $latin.GetString($bytes)
    $wide = [Text.Encoding]::Unicode.GetString($bytes)
    $wideOdd = if ($bytes.Length -gt 1) { [Text.Encoding]::Unicode.GetString($bytes, 1, $bytes.Length - 1) } else { '' }
    foreach ($secretForm in $Forms) {
      if ($asText.Contains($secretForm) -or $wide.Contains($secretForm) -or $wideOdd.Contains($secretForm)) { $hits += $scanned.FullName; break }
    }
  }
  return $hits
}
# A print of every file under the folder (path -> SHA-256), but the files named in $SkipNames (the log and the lock of the step, the
# wrappers of the harness): "nothing was changed" is this print before and after.
function Get-TreePrint {
  param([string]$Folder, [string[]]$SkipNames = @())
  $print = @{}
  foreach ($seenFile in @(Get-ChildItem -LiteralPath $Folder -Recurse -File -Force -ErrorAction SilentlyContinue)) {
    if (($SkipNames -contains $seenFile.Name) -or ($seenFile.Name -like 'run_*.ps1')) { continue }
    $print[$seenFile.FullName] = Get-Sha $seenFile.FullName
  }
  foreach ($seenDir in @(Get-ChildItem -LiteralPath $Folder -Recurse -Directory -Force -ErrorAction SilentlyContinue)) { $print[$seenDir.FullName + '\'] = 'dir' }
  return $print
}
function Compare-TreePrint {
  param([hashtable]$Before, [hashtable]$After)
  $changed = @()
  foreach ($beforeKey in $Before.Keys) { if ((-not $After.ContainsKey($beforeKey)) -or ($After[$beforeKey] -ne $Before[$beforeKey])) { $changed += $beforeKey } }
  foreach ($afterKey in $After.Keys) { if (-not $Before.ContainsKey($afterKey)) { $changed += $afterKey } }
  return @($changed | Sort-Object)
}
$prelude1223 = "function Start-Process { throw (New-Object InvalidOperationException ('This command cannot be run due to the error: ' + (New-Object ComponentModel.Win32Exception 1223).Message + '.')) }"
$preludeBom = "try { [Console]::InputEncoding = [Text.Encoding]::UTF8 } catch { }`r`n[IO.File]::WriteAllText((Join-Path (Split-Path -Parent `$MyInvocation.MyCommand.Path) 'prelude_preamble.txt'), [string][Console]::InputEncoding.GetPreamble().Length)"

try {
  "== Static: the step parsed"
  $stepText = ([IO.File]::ReadAllText($StepSrc)) -replace '\r?\n', "`r`n"
  foreach ($parsed in @($StepSrc, $FindSrc, $PSCommandPath)) {
    $errs = $null; $tokens = $null
    [void][System.Management.Automation.Language.Parser]::ParseFile($parsed, [ref]$tokens, [ref]$errs)
    Check "$([IO.Path]::GetFileName($parsed)) parses (Parser::ParseFile, $($errs.Count) errors)" ($errs.Count -eq 0)
  }
  foreach ($asciiFile in @($StepSrc, (Join-Path $Root 'setup\29_mariadb.bat'), (Join-Path $Root 'setup\29_mariadb_undo.bat'), $PSCommandPath)) {
    Check "$([IO.Path]::GetFileName($asciiFile)): ASCII only" (-not ([IO.File]::ReadAllBytes($asciiFile) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  }
  foreach ($batName in '29_mariadb.bat', '29_mariadb_undo.bat') {
    $batRaw = [IO.File]::ReadAllText((Join-Path $Root "setup\$batName"))
    Check "${batName}: CRLF line ends only" (($batRaw -replace "`r`n", '') -notmatch "[`r`n]")
  }
  Check '29_mariadb.bat passes its arguments, 29_mariadb_undo.bat passes -Undo' (([IO.File]::ReadAllText((Join-Path $Root 'setup\29_mariadb.bat')) -match '"%~dp029_mariadb\.ps1" %\*') -and ([IO.File]::ReadAllText((Join-Path $Root 'setup\29_mariadb_undo.bat')) -match '"%~dp029_mariadb\.ps1" -Undo'))
  Check 'step 29: $LogFile = Join-Path $PSScriptRoot ''logs\29_mariadb.log'' (the form SetupFilesTest reads)' ($stepText -match "(?m)^\s*\`$LogFile\s*=\s*Join-Path \`$PSScriptRoot 'logs\\29_mariadb\.log'\r?$")
  Check 'step 29: the four end lines FINISHED / FAILED / UNDO FINISHED / UNDO FAILED' ($stepText.Contains('SETUP 29 FINISHED: ') -and $stepText.Contains('SETUP 29 FAILED: ') -and $stepText.Contains('SETUP 29 UNDO FINISHED: ') -and $stepText.Contains('SETUP 29 UNDO FAILED: '))
  Check 'step 29: the pinned release - address, SHA-256, size -1 (not known), version 12.3.4, file name, the real msiexec by default' ($stepText.Contains("'https://archive.mariadb.org/mariadb-12.3.4/winx64-packages/mariadb-12.3.4-winx64.msi'") -and $stepText.Contains("'5defb68d4d899dbd0900759af6cbe01a1dbeaf6b2322134c8fd4793c9b88ecac'") -and $stepText.Contains('[long]$MsiBytes = -1') -and $stepText.Contains("`$PinnedVersion = '12.3.4'") -and $stepText.Contains("`$MsiName = 'mariadb-12.3.4-winx64.msi'") -and $stepText.Contains("Join-Path `$env:SystemRoot 'System32\msiexec.exe'"))
  $forbidden = '(?i)SetEnvironmentVariable|\$env:\w+\s*=|Set-ItemProperty|New-ItemProperty|Remove-ItemProperty|\.SetValue\(|\.DeleteValue\(|CreateSubKey|DeleteSubKey|\breg(\.exe)?\s+(add|delete|import)\b|New-Item\b[^\r\n]*\bHK(CU|LM)|Remove-Item\b[^\r\n]*\bHK(CU|LM)|setx\b|\b(Stop|Start|Set|New|Restart|Remove)-Service\b|\bsc(\.exe)?\s+(stop|start|config|delete|create)\b|\bnet\s+(stop|start)\b'
  $badHits = @([regex]::Matches($stepText, $forbidden) | ForEach-Object { $_.Value })
  Check "step 29: never writes the registry, an environment variable or a service$(if ($badHits) { ': ' + ($badHits -join ', ') })" ($badHits.Count -eq 0)
  Check 'static (proof): a Stop-Service put into the step is found' ([regex]::IsMatch($stepText.Replace('function Log {', "function Log {`r`n  Stop-Service MariaDB"), $forbidden))

  # RunAs only at msiexec: two Start-Process calls, both with -FilePath $MsiexecExe; one with -Verb RunAs; the other one without a verb
  # and only under "if ($NoElevate)".
  $runAsOk = {
    param([string]$ScriptText)
    $tree = [System.Management.Automation.Language.Parser]::ParseInput($ScriptText, [ref]$null, [ref]$null)
    $starts = @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Start-Process') }, $true))
    if ($starts.Count -ne 2) { return $false }
    $withVerb = 0
    foreach ($startCall in $starts) {
      $elems = @($startCall.CommandElements)
      $fileArg = $null; $verbArg = $null
      for ($at = 1; $at -lt $elems.Count; $at++) {
        if (($elems[$at] -is [System.Management.Automation.Language.CommandParameterAst]) -and ($at + 1 -lt $elems.Count)) {
          if ($elems[$at].ParameterName -eq 'FilePath') { $fileArg = $elems[$at + 1].Extent.Text }
          if ($elems[$at].ParameterName -eq 'Verb') { $verbArg = $elems[$at + 1].Extent.Text }
        }
      }
      if ($fileArg -cne '$MsiexecExe') { return $false }
      if ($verbArg) {
        if ($verbArg -ne 'RunAs') { return $false }
        $withVerb++
      } else {
        $guard = $startCall.Parent
        while ($guard -and (-not ($guard -is [System.Management.Automation.Language.IfStatementAst]))) { $guard = $guard.Parent }
        if ((-not $guard) -or ($guard.Clauses[0].Item1.Extent.Text -ne '$NoElevate')) { return $false }
        $thenBlock = $guard.Clauses[0].Item2.Extent
        if (($startCall.Extent.StartOffset -lt $thenBlock.StartOffset) -or ($startCall.Extent.EndOffset -gt $thenBlock.EndOffset)) { return $false }
      }
    }
    return ($withVerb -eq 1)
  }
  Check 'step 29 (parsed): administrator rights only for msiexec - Start-Process -FilePath $MsiexecExe -Verb RunAs, the other Start-Process (no verb) only under if ($NoElevate)' (& $runAsOk $stepText)
  Check 'RunAs (proof): without -Verb RunAs the parsed check fails' (-not (& $runAsOk $stepText.Replace(' -Verb RunAs -PassThru', ' -PassThru')))
  Check 'RunAs (proof): a Start-Process of the client fails it too' (-not (& $runAsOk $stepText.Replace('$clientProc = [Diagnostics.Process]::Start($startInfo)', '$clientProc = Start-Process -FilePath $ClientExe -Verb RunAs -PassThru')))
  $lineOf = {
    param([string]$ScriptText, [string]$FunctionName)
    $fn = Get-FunctionNode $ScriptText $FunctionName
    if (-not $fn) { return '' }
    $assign = @($fn.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$argLine') }, $true))
    if ($assign.Count -ne 1) { return '' }
    return $assign[0].Right.Extent.Text
  }
  $installLine = & $lineOf $stepText 'Invoke-L2MariaInstall'
  $undoLine = & $lineOf $stepText 'Invoke-L2MariaUndo'
  Check "the msiexec line of the install (parsed): /i /qn /norestart /l*v INSTALLDIR DATADIR SERVICENAME PORT ALLOWREMOTEROOTACCESS=`"`", no PASSWORD" ($installLine.Contains('ALLOWREMOTEROOTACCESS=""') -and $installLine.Contains('/qn /norestart /l*v') -and $installLine.Contains('INSTALLDIR="') -and $installLine.Contains('DATADIR="') -and $installLine.Contains('SERVICENAME=') -and $installLine.Contains('PORT=') -and (-not ($installLine -match '(?i)PASSWORD')))
  Check 'the msiexec line of the undo (parsed): /i "<msi>" REMOVE=ALL CLEANUPDATA="" /qn /norestart /l*v - letter for letter' ($undoLine.Contains("'/i `"' + `$msiPath + '`" REMOVE=ALL CLEANUPDATA=`"`" /qn /norestart /l*v `"' + `$undoLog + '`"'"))
  # The client: no password argument anywhere in the step (strings), the SQL never on its command line.
  $stringValues = {
    param([string]$ScriptText)
    $tree = [System.Management.Automation.Language.Parser]::ParseInput($ScriptText, [ref]$null, [ref]$null)
    return @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or ($node -is [System.Management.Automation.Language.ExpandableStringExpressionAst]) }, $true) | ForEach-Object { $_.Value })
  }
  $pwArg = '(?i)--password|(?<![-\w])-p(?![A-Za-z])|(?<![-\w])-e\s|--execute'
  $argHits = @(& $stringValues $stepText | Where-Object { $_ -cmatch $pwArg })
  Check "no string of the step has --password, -p, -e or --execute (the password and the SQL never on a command line)$(if ($argHits) { ': ' + ($argHits -join ' | ') })" ($argHits.Count -eq 0)
  Check 'password argument (proof): a -p put into the client line is found' (@(& $stringValues $stepText.Replace('--user=root --batch', '--user=root -p --batch') | Where-Object { $_ -cmatch $pwArg }).Count -gt 0)
  $readOk = {
    param([string]$ScriptText)
    $tree = [System.Management.Automation.Language.Parser]::ParseInput($ScriptText, [ref]$null, [ref]$null)
    $reads = @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Read-Host') }, $true))
    $fn = Get-FunctionNode $ScriptText 'Read-L2MariaSecret'
    return (($reads.Count -eq 1) -and $fn -and ($fn.Extent.Text.Contains($reads[0].Extent.Text)) -and ($reads[0].Extent.Text -match '-AsSecureString'))
  }
  Check 'the password in the window - only Read-Host -AsSecureString in Read-L2MariaSecret (as steps 02 / 02a ask)' (& $readOk $stepText)
  Check 'Read-Host (proof): without -AsSecureString the check fails' (-not (& $readOk $stepText.Replace('Read-Host $Prompt -AsSecureString', 'Read-Host $Prompt')))
  # msiexec is never killed: .Kill() only in Invoke-L2MariaClient (the step's own client).
  $killOk = {
    param([string]$ScriptText)
    $tree = [System.Management.Automation.Language.Parser]::ParseInput($ScriptText, [ref]$null, [ref]$null)
    $kills = @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.InvokeMemberExpressionAst]) -and ($node.Member.Extent.Text -eq 'Kill') }, $true))
    $fn = Get-FunctionNode $ScriptText 'Invoke-L2MariaClient'
    return ($fn -and (@($kills | Where-Object { -not $fn.Extent.Text.Contains($_.Extent.Text) -or ($_.Expression.Extent.Text -ne '$clientProc') }).Count -eq 0))
  }
  Check 'msiexec is never killed: .Kill() only on $clientProc in Invoke-L2MariaClient (parsed)' (& $killOk $stepText)
  Check 'kill (proof): a $msiProc.Kill() is found' (-not (& $killOk $stepText.Replace('$recordData.msiexec_pid = $msiProc.Id', '$msiProc.Kill(); $recordData.msiexec_pid = $msiProc.Id')))
  # The order of the install: the MSI, its product code, then the password, then the record, then msiexec. Looked at from the start of
  # msiexec back: the branch of a record 'installing' (above it) reads the MSI and asks the password too.
  $orderOk = {
    param([string]$ScriptText)
    $fn = Get-FunctionNode $ScriptText 'Invoke-L2MariaInstall'
    if (-not $fn) { return $false }
    $calls = @($fn.FindAll({ param($node) $node -is [System.Management.Automation.Language.CommandAst] }, $true))
    $firstOf = { param($cmdName, $after) $hit = @($calls | Where-Object { ($_.GetCommandName() -eq $cmdName) -and ($_.Extent.StartOffset -gt $after) } | Sort-Object { $_.Extent.StartOffset }) | Select-Object -First 1; if ($hit) { $hit.Extent.StartOffset } else { -1 } }
    $startAt = & $firstOf 'Start-L2MariaMsiexec' 0
    $msiAt = @($calls | Where-Object { ($_.GetCommandName() -eq 'Get-L2MariaMsi') -and ($_.Extent.StartOffset -lt $startAt) } | ForEach-Object { $_.Extent.StartOffset } | Sort-Object) | Select-Object -Last 1
    if (-not $msiAt) { return $false }
    $codeAt = & $firstOf 'Get-L2MariaMsiCode' $msiAt
    $pwAt = & $firstOf 'Read-L2MariaRootPassword' $msiAt
    $saveAt = & $firstOf 'Save-L2MariaRecord' $msiAt
    return (($codeAt -gt $msiAt) -and ($pwAt -gt $codeAt) -and ($saveAt -gt $pwAt) -and ($startAt -gt $saveAt))
  }
  Check 'step 29 (parsed): Get-L2MariaMsi -> Get-L2MariaMsiCode -> Read-L2MariaRootPassword -> Save-L2MariaRecord (installing) -> Start-L2MariaMsiexec' (& $orderOk $stepText)
  $lateAsk = $stepText.Replace("  `$newPassword = Read-L2MariaRootPassword 'Nothing was installed.'`r`n", '').Replace("  return (Complete-L2MariaRoot `$recordData `$newPassword)", "  `$newPassword = Read-L2MariaRootPassword 'x'`r`n  return (Complete-L2MariaRoot `$recordData `$newPassword)")
  Check 'order (proof): the password asked after msiexec fails the parsed order' (($lateAsk -ne $stepText) -and (-not (& $orderOk $lateAsk)))
  $lateSave = $stepText.Replace("  Save-L2MariaRecord `$recordData`r`n  Log ""Written before msiexec", "  Log ""Written before msiexec").Replace("  `$recordData.msiexec_pid = `$msiProc.Id`r`n  Save-L2MariaRecord `$recordData", "  `$recordData.msiexec_pid = `$msiProc.Id")
  Check 'order (proof): without the saves before the start the parsed order fails' (($lateSave -ne $stepText) -and (-not (& $orderOk $lateSave)))
  $lateCode = $stepText.Replace("  `$msiCode = Get-L2MariaMsiCode `$msiPath`r`n", '').Replace("  `$recordData = [ordered]@{ format", "  `$msiCode = Get-L2MariaMsiCode `$msiPath`r`n  `$recordData = [ordered]@{ format")
  Check 'order (proof): the product code read after the password fails the parsed order' (($lateCode -ne $stepText) -and (-not (& $orderOk $lateCode)))
  "== Names of variables: no two spellings of one name in step 29 and 19_find_mariadb.ps1 it loads"
  $clashes = @(Get-NameClashes @($StepSrc, $FindSrc))
  Check "29_mariadb.ps1 + 19_find_mariadb.ps1: no name with two spellings$(if ($clashes) { ': ' + ($clashes -join '; ') })" ($clashes.Count -eq 0)
  $clashSpoil = Join-Path $TempRoot 'clash_spoil.ps1'
  Write-Text $clashSpoil ($stepText + "`r`nfunction Get-L2MariaSpoil {`r`n  param()`r`n  `$found = 1`r`n  `$Found = 2`r`n  return `$found`r`n}`r`n")
  Check 'names (proof): a function with $found and $Found is caught' (@(Get-NameClashes @($clashSpoil)).Count -gt 0)

  "== The functions of the step (taken from it by parsing)"
  foreach ($fnName in 'Test-L2MariaPasswordRule', 'Get-L2MariaExitMeaning', 'Select-L2MariaPort', 'Select-L2MariaServiceName', 'Get-L2MariaServiceExe', 'Test-L2MariaInside', 'Test-L2MariaFullPath', 'Get-L2MariaMsiCode', 'ConvertTo-L2MariaUtc', 'Test-L2MariaInstallTime', 'Get-L2MariaFolderMade') {
    Set-Item "function:$fnName" (Get-FunctionNode $stepText $fnName).Body.GetScriptBlock()
  }
  $cyrPw = -join @([char]0x043F, [char]0x0430, [char]0x0440, [char]0x043E, [char]0x043B, [char]0x044C, '1')
  $ruleCases = @(@('abcde', 'is shorter than 6 characters'), @('abcdef', ''), @("abc'def", "has ' or \"), @('abc\def', "has ' or \"), @('ab cd e', ''), @("abc`tdef", 'has a character other than English letters, digits, space and the signs of the keyboard'), @(('abc' + [char]0x7F + 'de'), 'has a character other than English letters, digits, space and the signs of the keyboard'), @($cyrPw, 'has a character other than English letters, digits, space and the signs of the keyboard'), @($TestPw, ''), @('~!@#$%^&*()_+=-`[]{};:"<>,./?|', ''))
  $ruleBad = @($ruleCases | Where-Object { (Test-L2MariaPasswordRule $_[0]) -cne $_[1] } | ForEach-Object { "$($_[0].Length) chars -> '$(Test-L2MariaPasswordRule $_[0])'" })
  Check "Test-L2MariaPasswordRule: 6+ characters, no ' and no \, only printable ASCII (space and keyboard signs allowed) - $($ruleCases.Count) cases$(if ($ruleBad) { ': ' + ($ruleBad -join '; ') })" ($ruleBad.Count -eq 0)
  $meanings = @((Get-L2MariaExitMeaning 0), (Get-L2MariaExitMeaning 3010), (Get-L2MariaExitMeaning 1603), (Get-L2MariaExitMeaning 1638), (Get-L2MariaExitMeaning -2147023293), (Get-L2MariaExitMeaning 1602), (Get-L2MariaExitMeaning 42))
  Check 'Get-L2MariaExitMeaning: 0 / 3010 success; 1603 fatal; 1638 another version; 0x80070643 is 1603; 1602 cancelled; 42 unknown in hex' ($meanings[0].Ok -and $meanings[1].Ok -and (-not $meanings[2].Ok) -and ($meanings[2].Text -eq 'a fatal error during the installation') -and ($meanings[3].Text -eq 'another version of MariaDB 12.3 is installed already') -and ($meanings[4].Code -eq 1603) -and ($meanings[5].Text -eq 'cancelled') -and ($meanings[6].Text -eq 'an unknown code, hex 0x0000002A'))
  $PortFirst = 3306
  $PortLast = 3315
  $ServiceNames = @('MariaDB', 'MariaDB_12.3', 'MariaDB_L2')
  Check 'Select-L2MariaPort: a listener on 3306, a stopped server on 3307 (its port as text) - 3308' ((Select-L2MariaPort @(3306, 80) @([pscustomobject]@{ Port = '3307'; Answers = $false })) -eq 3308)
  Check 'Select-L2MariaPort: nothing taken - 3306; all ten taken - 0' (((Select-L2MariaPort @() @()) -eq 3306) -and ((Select-L2MariaPort @(3306..3315) @()) -eq 0))
  Check 'Select-L2MariaServiceName: MariaDB taken by name, MariaDB_12.3 by a display name in other letters - MariaDB_L2; all taken - none' (((Select-L2MariaServiceName @([pscustomobject]@{ Name = 'MariaDB'; DisplayName = 'x' }, [pscustomobject]@{ Name = 'Other'; DisplayName = 'mariadb_12.3' })) -eq 'MariaDB_L2') -and ((Select-L2MariaServiceName @([pscustomobject]@{ Name = 'MariaDB'; DisplayName = 'MariaDB_12.3' }, [pscustomobject]@{ Name = 'MariaDB_L2'; DisplayName = 'y' })) -eq ''))
  Check 'Get-L2MariaServiceExe: the quoted program of a service line' ((Get-L2MariaServiceExe '"C:\Program Files\MariaDB 12.3\bin\mysqld.exe" "--defaults-file=C:\Program Files\MariaDB 12.3\data\my.ini" "MariaDB"') -eq 'C:\Program Files\MariaDB 12.3\bin\mysqld.exe')
  Check 'Test-L2MariaInside: below the folder only (not the folder, not a sibling with the same start)' ((Test-L2MariaInside 'C:\P\MariaDB 12.3\bin\x.exe' 'C:\P\MariaDB 12.3') -and (-not (Test-L2MariaInside 'C:\P\MariaDB 12.3' 'C:\P\MariaDB 12.3')) -and (-not (Test-L2MariaInside 'C:\P\MariaDB 12.30\bin\x.exe' 'C:\P\MariaDB 12.3')))
  Check "Test-L2MariaFullPath: a full path yes; relative, '..' and '/' no" ((Test-L2MariaFullPath 'C:\P\MariaDB 12.3') -and (-not (Test-L2MariaFullPath 'P\MariaDB')) -and (-not (Test-L2MariaFullPath 'C:\P\..\MariaDB')) -and (-not (Test-L2MariaFullPath 'C:/P/MariaDB')))

  $from = '2026-12-15T10:00:00Z'
  $till = '2026-12-15T10:02:00Z'
  $atUtc = { param([string]$Clock) [DateTime]::SpecifyKind([DateTime]::ParseExact("2026-12-15 $Clock", 'yyyy-MM-dd HH:mm:ss', [Globalization.CultureInfo]::InvariantCulture), [DateTimeKind]::Utc) }
  $timeCases = @(@('09:55:00', $from, $till, $true), @('09:54:59', $from, $till, $false), @('10:04:00', $from, $till, $true), @('10:04:01', $from, $till, $false),
    @('10:40:00', $from, $null, $true), @('10:40:01', $from, $null, $false), @('09:54:59', $from, $null, $false), @('10:40:00', $from, '', $true),
    @('10:01:00', (& $atUtc '10:00:00'), (& $atUtc '10:02:00').ToLocalTime(), $true), @('10:04:01', (& $atUtc '10:00:00').ToLocalTime(), (& $atUtc '10:02:00'), $false),
    @('10:01:00', 'yesterday', $till, $false), @('10:01:00', $null, $till, $false), @('10:01:00', $from, 'soon', $false))
  $timeBad = @($timeCases | Where-Object { (Test-L2MariaInstallTime (& $atUtc $_[0]) $_[1] $_[2] 1800) -ne $_[3] } | ForEach-Object { "$($_[0]) / $($_[1]) / $($_[2])" })
  Check "Test-L2MariaInstallTime: start - 5 min, end + 2 min, no end - start + 1800 s + 10 min, to the second; text or DateTime; an unreadable time - no ($($timeCases.Count) cases)$(if ($timeBad) { ': ' + ($timeBad -join '; ') })" ($timeBad.Count -eq 0)
  Check 'Test-L2MariaInstallTime: no time of the folder - no; Get-L2MariaFolderMade: no folder - nothing, a folder - its time' ((-not (Test-L2MariaInstallTime $null $from $till 1800)) -and ($null -eq (Get-L2MariaFolderMade (Join-Path $TempRoot 'no_such_folder'))) -and ((Get-L2MariaFolderMade $MsiSrcDir) -eq [IO.Directory]::GetCreationTimeUtc($MsiSrcDir)))
  $codeText = Get-L2MariaMsiCode $FakeMsiSrc
  Check "Get-L2MariaMsiCode: the product code of a real MSI database ($codeText), the file unchanged and free right after the read (no handle of it in this process)" (($codeText -ceq $FakeCode) -and (Test-Free $FakeMsiSrc) -and ((Get-Sha $FakeMsiSrc) -eq $FakeMsiSha))
  $codelessMsi = Join-Path $MsiSrcDir 'no_code.msi'
  New-FakeMsi $codelessMsi ''
  $oddCodeMsi = Join-Path $MsiSrcDir 'odd_code.msi'
  New-FakeMsi $oddCodeMsi 'MariaDB 12.3 (x64)'
  $textMsi = Join-Path $MsiSrcDir 'text.msi'
  Write-Text $textMsi 'not an MSI'
  $badMsis = @(@{ Name = 'msi_no_code'; File = $codelessMsi; Why = 'it has no ProductCode' }, @{ Name = 'msi_odd_code'; File = $oddCodeMsi; Why = "its ProductCode 'MariaDB 12.3 (x64)' is not a {GUID}" }, @{ Name = 'msi_text'; File = $textMsi; Why = 'Windows Installer does not read it as an MSI (' })
  foreach ($badMsi in $badMsis) {
    $codeError = ''
    try { [void](Get-L2MariaMsiCode $badMsi.File) } catch { $codeError = $_.Exception.Message }
    Check "Get-L2MariaMsiCode: $($badMsi.Name) - a stop with the reason, the file free ($codeError)" ($codeError.StartsWith("the product code of the MariaDB installer $($badMsi.File) cannot be read: $($badMsi.Why)") -and $codeError.Contains('This run installed nothing and changed nothing.') -and (Test-Free $badMsi.File))
  }
  # The same function without the release, the objects kept alive by the caller's scope (dot-sourced): the file stays held.
  $noRelease = (Get-FunctionNode $stepText 'Get-L2MariaMsiCode').Body.Extent.Text.Replace('[void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($comPart)', '$null')
  $heldCopy = Join-Path $MsiSrcDir 'held.msi'
  Copy-Item -LiteralPath $FakeMsiSrc -Destination $heldCopy
  $heldFree = & { . ([scriptblock]::Create($noRelease.Substring(1, $noRelease.Length - 2))) $heldCopy | Out-Null; Test-Free $heldCopy }
  Check 'Get-L2MariaMsiCode (proof): without FinalReleaseComObject the MSI stays held' (-not $heldFree)
  [GC]::Collect(); [GC]::WaitForPendingFinalizers()

  "== Guards of the harness (REFUSED before any process)"
  $guard = New-MariaCase 'guard'
  $guardText = ''
  try { [void](Invoke-Step29 $guard -Url 'https://archive.mariadb.org/mariadb-12.3.4/winx64-packages/mariadb-12.3.4-winx64.msi') } catch { $guardText = $_.Exception.Message }
  Check "an https address - REFUSED, no log ($guardText)" ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guard.Log)))
  $guardText = ''
  try { [void](Invoke-Step29 $guard -Url 'FTP://example.invalid/x.msi') } catch { $guardText = $_.Exception.Message }
  Check 'an FTP address in capitals - REFUSED' ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guard.Log)))
  $guardText = ''
  try { [void](Invoke-Step29 $guard -Extra @{ MsiUrl = ' http://example.invalid/x.msi' }) } catch { $guardText = $_.Exception.Message }
  Check 'an http address given through -Extra (after the merge, with a space in front) - REFUSED' ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guard.Log)))
  $guardText = ''
  try { [void](Invoke-Step29 $guard -Extra @{ LockFile = (Join-Path $env:SystemRoot 'Temp\29_mariadb.lock') }) } catch { $guardText = $_.Exception.Message }
  Check 'a lock file outside -TempRoot - REFUSED' ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guard.Log)))
  $guardText = ''
  try { [void](Invoke-Step29 $guard -Extra @{ MsiexecCommand = (Join-Path $env:SystemRoot 'System32\msiexec.exe') }) } catch { $guardText = $_.Exception.Message }
  Check 'the real msiexec - REFUSED' ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guard.Log)))
  $guardText = ''
  $otherMsiexec = Join-Path $guard.Dir 'msiexec.exe'
  Copy-Item -LiteralPath $FakeDb -Destination $otherMsiexec
  try { [void](Invoke-Step29 $guard -Extra @{ MsiexecCommand = $otherMsiexec }) } catch { $guardText = $_.Exception.Message }
  Check 'another program under -TempRoot as msiexec - REFUSED' ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guard.Log)))
  foreach ($badExtra in @(@{ NoElevate = $false }, @{ PortFirst = 3306 }, @{ ServicesRoot = (Join-Path $env:SystemRoot 'Temp') }, @{ RegistryRoots = @('HKLM:\SOFTWARE') }, @{ FoundFile = '' }, @{ ProcessFile = '' })) {
    $guardText = ''
    try { [void](Invoke-Step29 $guard -Extra $badExtra) } catch { $guardText = $_.Exception.Message }
    Check "$(($badExtra.Keys | ForEach-Object { "-$_ $($badExtra[$_])" }) -join ' ') - REFUSED" ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guard.Log)))
  }

  "== 1. A fresh install: nothing found, the program folder with a space; the input encoding with a BOM (as chcp 65001)"
  $c1 = New-MariaCase 'fresh'
  $port1 = $c1.PortFirst
  $run = Invoke-Step29 $c1 -Stdin $PwLines -Prelude $preludeBom
  $wantEnd1 = "SETUP 29 FINISHED: MariaDB 12.3.4 is installed in $($c1.Inst) (service MariaDB, port $port1, data $($c1.Data)); the root password is set - step 02 (the button of the wizard) asks for it now"
  Check "1: exit 0, the end line FINISHED with the folder, service, port, data (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq $wantEnd1))
  if ($run.End -cne $wantEnd1) { "        log tail: $(@($run.Log.Split("`n") | Select-Object -Last 6) -join ' // ')" }
  Check "1: the wrapper's console input encoding had a preamble (the BOM case is real here: $(Read-Text (Join-Path $c1.Dir 'prelude_preamble.txt')))" ((Read-Text (Join-Path $c1.Dir 'prelude_preamble.txt')) -eq '3')
  $calls1 = @(Get-Calls $c1)
  $msi1 = Join-Path $c1.MsiDir 'mariadb-12.3.4-winx64.msi'
  $msiLog1 = Join-Path $c1.LogDir '29_mariadb_msi.log'
  Check "1: one msiexec call ($($calls1.Count))" ($calls1.Count -eq 1)
  $args1 = Get-FakeArgs $c1
  $wantArgs1 = @('/i', $msi1, '/qn', '/norestart', '/l*v', $msiLog1, "INSTALLDIR=$($c1.Inst)", "DATADIR=$($c1.Data)", 'SERVICENAME=MariaDB', "PORT=$port1", 'ALLOWREMOTEROOTACCESS=')
  Check "1: msiexec gets each parameter as one argument ($($args1.Count) of $($wantArgs1.Count))" (($args1 -join '|') -ceq ($wantArgs1 -join '|'))
  if (($args1 -join '|') -cne ($wantArgs1 -join '|')) { "        got:  $($args1 -join ' | ')"; "        want: $($wantArgs1 -join ' | ')" }
  Check '1: the command line of msiexec has ALLOWREMOTEROOTACCESS="" and no PASSWORD; the fake saw no PASSWORD property' (($calls1.Count -ge 1) -and $calls1[0].Contains('ALLOWREMOTEROOTACCESS=""') -and (-not ($calls1[0] -match '(?i)PASSWORD')) -and (-not [IO.File]::Exists((Join-Path $c1.Bin 'fake_password_prop.txt'))))
  Check '1: msiexec wrote its log setup\logs\29_mariadb_msi.log of the case' ([IO.File]::Exists($msiLog1))
  $seen1 = Read-Text (Join-Path $c1.Bin 'fake_seen_state.txt')
  Check '1: the record was there with state installing and root open when msiexec started (by fact)' (($seen1 -match '"state":\s*"installing"') -and ($seen1 -match '"root":\s*"open"'))
  Check '1: that record already had the product code of the MSI (15.12)' ($seen1 -match ('"product_code":\s*"' + [regex]::Escape($FakeCode) + '"'))
  Check '1: msiexec made two Uninstall entries of one DisplayName, as the real one - the log says the code is there, 2 in all; the record has the code' ([IO.Directory]::Exists((Get-UninstallKey $c1 $FakeCode)) -and [IO.Directory]::Exists((Get-UninstallKey $c1 $ShownKeyName)) -and $run.Log.Contains("the Uninstall entry $FakeCode is there (entries MariaDB 12.3 in all: 2)") -and ((Read-State $c1).product_code -ceq $FakeCode))
  Check '1: the product code read before the password was asked (the log)' (($run.Log.IndexOf("The product code of the MSI: $FakeCode") -ge 0) -and ($run.Log.IndexOf("The product code of the MSI: $FakeCode") -lt $run.Log.IndexOf('== The new root password')))
  $state1 = Read-State $c1
  $pid1 = Get-FakePid $c1
  $fields1 = $state1 -and ($state1.format -eq 1) -and ($state1.state -eq 'installed') -and ($state1.root -eq 'set') -and ($state1.version -eq $Pinned) -and ($state1.product_code -eq $FakeCode) -and ($state1.service -eq 'MariaDB') -and ($state1.install_dir -eq $c1.Inst) -and ($state1.data_dir -eq $c1.Data) -and ($state1.port -eq $port1) -and ($state1.msi -ceq 'backup\mariadb\mariadb-12.3.4-winx64.msi') -and ($state1.sha256 -eq $FakeMsiSha) -and ($state1.url -eq $FakeMsiSrc) -and ($state1.user_sid -eq $MySid) -and ($state1.msiexec_pid -eq $pid1) -and ($state1.exit_code -eq 0) -and $state1.started_utc -and $state1.finished_utc
  Check "1: the record - installed, root set, every field (product $FakeCode, service, folders, port, msi as a path from the project folder ($($state1.msi)), sha256, url, sid, msiexec pid $pid1, exit 0, times)" $fields1
  Check "1: the record keeps the print of bin\mariadbd.exe ($($state1.exe_print))" ($state1.exe_print -and ($state1.exe_print -ceq (Get-FilePrint (Join-Path $c1.DbBin 'mariadbd.exe'))))
  Check '1: the password is set for every host of root (127.0.0.1, ::1, localhost - the fake keeps only SHA-256)' (Test-AllSet $c1)
  $clients1 = Get-ClientCalls $c1
  $emptyArgs = "--no-defaults | --protocol=TCP | --host=127.0.0.1 | --port=$port1 | --user=root | --batch | --skip-column-names"
  Check "1: the client - first an empty login exactly '--no-defaults --protocol=TCP --host=127.0.0.1 --port=N --user=root ...' ($($clients1.Count) calls)" (($clients1.Count -ge 1) -and ($clients1[0] -ceq $emptyArgs))
  Check '1: the client - a login with --defaults-file first (the new password), an empty one on localhost refused' ((@($clients1 | Where-Object { $_ -like '--defaults-file=*' }).Count -eq 1) -and (@($clients1 | Where-Object { $_ -like '--no-defaults | --protocol=TCP | --host=localhost | *' }).Count -eq 1))
  $alarms1 = Get-Alarms $c1
  Check "1: no alarm of the fake client (password argument, -e, BOM, --defaults-file not first or left on disk)$(if ($alarms1) { ': ' + $alarms1.Replace("`n", ' ') })" (-not $alarms1)
  Check "1: the --defaults-file was in setup\tmp\29_<PID>_<start> of the copy and is gone, the folder too" ((@($clients1 | Where-Object { $_ -match ('^--defaults-file=' + [regex]::Escape((Join-Path $c1.Setup 'tmp')) + '\\29_\d+_\d{17}\\root_[0-9a-f]{32}\.cnf') }).Count -eq 1) -and (@(Get-ChildItem -LiteralPath (Join-Path $c1.Setup 'tmp') -Force -ErrorAction SilentlyContinue).Count -eq 0))
  Check '1: the MSI stays in backup\mariadb (for the undo), no .part' ([IO.File]::Exists($msi1) -and (-not [IO.File]::Exists($msi1 + '.part')))
  Check '1: the log - written before msiexec, the empty password refused on both, the password not shown' ($run.Log.Contains('Written before msiexec: ') -and $run.Log.Contains('An empty password is refused on 127.0.0.1 and on localhost.') -and $run.Log.Contains('Password accepted (it is not shown and not written anywhere).'))
  Check '1: the output of the step and its log carry no password' ((-not $run.Out.Contains($TestPw)) -and (-not $run.Log.Contains($TestPw)))
  $run = Invoke-Step29 $c1
  Check "1: the same run again (no input) - FINISHED nothing to install, no second msiexec, no password asked (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 29 FINISHED: MariaDB 12.3.4 installed by this step is there (service MariaDB, port $port1, $($c1.Inst)) - nothing to install") -and ((Get-Calls $c1).Count -eq 1))

  "== 2. The undo of step 29: refusals first, nothing changed"
  $removeCalls = { param($Case) @(Get-Calls $Case | Where-Object { $_.Contains('REMOVE=ALL') }).Count }
  Write-Text $c1.Procs '[{"ProcessId": 4242, "CommandLine": "\"C:\\x\\java.exe\" -jar ..\\libs\\GameServer.jar"}]'
  $run = Invoke-Step29 $c1 -Undo
  Check "2: the Game server runs - UNDO FAILED with its PID, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 UNDO FAILED: the Login / Game server runs or may run (java PID 4242;*close the Login / Game windows*Nothing was changed.') -and ((& $removeCalls $c1) -eq 0) -and [IO.File]::Exists($c1.State))
  # Owner's quiz 12.12: a java.exe whose command line cannot be read (empty, or none at all) may be a server; another java is not.
  $unreadableJava = '[{"ProcessId": 4343, "CommandLine": ""}, {"ProcessId": 4344}, {"ProcessId": 4345, "CommandLine": "\"C:\\x\\java.exe\" -jar tool.jar"}]'
  Write-Text $c1.Procs $unreadableJava
  $run = Invoke-Step29 $c1 -Undo
  Check "2: a java.exe with an empty and one with no command line - UNDO FAILED naming both (not the third), nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 UNDO FAILED: the Login / Game server runs or may run (java PID 4343, 4344;*close the Login / Game windows*Nothing was changed.') -and ((& $removeCalls $c1) -eq 0) -and [IO.File]::Exists($c1.State))
  Write-Text $c1.Procs '[]'
  $run = Invoke-Step29 $c1 -Undo -Extra @{ ProcessFile = (Join-Path $c1.Dir 'no_such_procs.json') }
  Check "2: the list of processes cannot be read - UNDO FAILED, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 UNDO FAILED: the list of processes cannot be read*') -and ((& $removeCalls $c1) -eq 0))
  $keepRecord = [IO.File]::ReadAllText($c1.State)
  $tampers = @(
    @{ Title = 'a record of another Windows user'; Do = { Write-Text $c1.State ($keepRecord.Replace($MySid, 'S-1-5-21-1-2-3-1001')) }; End = 'SETUP 29 UNDO FAILED: the record of step 29 * was made by another Windows user (SID S-1-5-21-1-2-3-1001)*' },
    @{ Title = 'another product code in the record'; Do = { Write-Text $c1.State ($keepRecord.Replace($FakeCode, '{00000000-0000-0000-0000-000000000000}')) }; End = 'SETUP 29 UNDO FAILED: the Uninstall entry {00000000-0000-0000-0000-000000000000} of the record is not there*' },
    @{ Title = 'the service runs a program outside the folder'; Do = { Write-Text (Join-Path $c1.Svc 'MariaDB\PathName.value') '"C:\Other\bin\mariadbd.exe" "MariaDB"' }; End = 'SETUP 29 UNDO FAILED: the service MariaDB runs C:\Other\bin\mariadbd.exe, not a program inside*' },
    @{ Title = 'bin\mariadbd.exe is not the file of the record (its print differs; the running listener locks the file itself, so the record carries the other print)'; Do = { Write-Text $c1.State ($keepRecord.Replace($state1.exe_print, '10240|1|1')) }; End = 'SETUP 29 UNDO FAILED: *\bin\mariadbd.exe is not the one step 29 installed*' })
  $keepPath = Read-Text (Join-Path $c1.Svc 'MariaDB\PathName.value')
  $exe1 = Join-Path $c1.DbBin 'mariadbd.exe'
  foreach ($tamper in $tampers) {
    & $tamper.Do
    $recordBefore = [IO.File]::ReadAllText($c1.State)
    $run = Invoke-Step29 $c1 -Undo
    Check "2: $($tamper.Title) - UNDO FAILED, nothing run, the record unchanged (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like $tamper.End) -and ((& $removeCalls $c1) -eq 0) -and ([IO.File]::ReadAllText($c1.State) -ceq $recordBefore))
    Write-Text $c1.State $keepRecord
    Write-Text (Join-Path $c1.Svc 'MariaDB\PathName.value') $keepPath
  }
  Check '2: the print of bin\mariadbd.exe is still the one of the record for the next checks' ((Get-FilePrint $exe1) -ceq $state1.exe_print)
  $run = Invoke-Step29 $c1 -Undo -Prelude $prelude1223
  Check "2: the question of Windows declined - UNDO FAILED nothing was changed, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq 'SETUP 29 UNDO FAILED: Windows did not give the MariaDB installer administrator rights (the question was declined) - nothing was changed. Run the undo again and answer Yes.') -and ((& $removeCalls $c1) -eq 0) -and [IO.File]::Exists($c1.State))
  [IO.File]::Delete($msi1)
  $run = Invoke-Step29 $c1 -Undo -Sha ('0' * 64)
  Check "2: the MSI gone and the download is not the pinned file - UNDO FAILED, deleted, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 UNDO FAILED: the downloaded file is not the pinned mariadb-12.3.4-winx64.msi*') -and ((& $removeCalls $c1) -eq 0) -and (-not [IO.File]::Exists($msi1)) -and [IO.File]::Exists($c1.State))

  "== 3. The undo: the MSI downloaded again with its check, msiexec REMOVE=ALL CLEANUPDATA=`"`", the data folder stays"
  $run = Invoke-Step29 $c1 -Undo
  $wantUndo = "SETUP 29 UNDO FINISHED: MariaDB 12.3.4 removed (service MariaDB, $($c1.Inst)); the data folder $($c1.Data) stays - this step never deletes it: delete it yourself when you do not need that database"
  Check "3: UNDO FINISHED naming the data folder (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq $wantUndo))
  $undoArgs = Get-FakeArgs $c1
  $wantUndoArgs = @('/i', $msi1, 'REMOVE=ALL', 'CLEANUPDATA=', '/qn', '/norestart', '/l*v', (Join-Path $c1.LogDir '29_mariadb_msi_undo.log'))
  Check "3: msiexec of the undo - exactly /i <msi> REMOVE=ALL CLEANUPDATA=`"`" /qn /norestart /l*v <log> ($(@(Get-Calls $c1)[-1]))" ((($undoArgs -join '|') -ceq ($wantUndoArgs -join '|')) -and @(Get-Calls $c1)[-1].Contains('CLEANUPDATA=""'))
  Check "3: one msiexec call with REMOVE=ALL counted (the count the refusals above use: $(& $removeCalls $c1))" ((& $removeCalls $c1) -eq 1)
  Check '3: the MSI was downloaded again (log) and checked' ($run.Log.Contains('Downloading ') -and $run.Log.Contains('(pinned)'))
  Check '3: the data folder is there with its files; bin, the service and both Uninstall keys are gone' ((-not [IO.Directory]::Exists((Get-UninstallKey $c1 $ShownKeyName))) -and [IO.File]::Exists((Join-Path $c1.Data 'my.ini')) -and [IO.File]::Exists((Join-Path $c1.Data 'ibdata1')) -and (-not [IO.Directory]::Exists($c1.DbBin)) -and (-not [IO.Directory]::Exists((Join-Path $c1.Svc 'MariaDB'))) -and (-not [IO.Directory]::Exists((Join-Path $c1.Reg "Microsoft\Windows\CurrentVersion\Uninstall\$FakeCode"))))
  Check '3: the log names the data folder; the record and the MSI are removed' ($run.Log.Contains("the data folder $($c1.Data) stays (this step never touches it)") -and (-not [IO.File]::Exists($c1.State)) -and (-not [IO.File]::Exists($msi1)) -and (-not [IO.Directory]::Exists($c1.MsiDir)))
  $run = Invoke-Step29 $c1 -Undo
  Check "3: the undo again - UNDO FINISHED nothing to undo (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq 'SETUP 29 UNDO FINISHED: step 29 installed no MariaDB here - nothing to undo. A MariaDB you installed yourself is never removed by this step.'))
  $callsBefore = (Get-Calls $c1).Count
  $run = Invoke-Step29 $c1 -Stdin $PwLines
  Check "3: the install after the undo - FAILED, the data folder named, never touched, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 29 FAILED: $($c1.Inst) is not empty: its data folder $($c1.Data) is there (an earlier MariaDB 12.3 left it - an undo of step 29 keeps it). Step 29 never touches a data folder: move or delete it yourself if you do not need that database, then run this step again. Nothing was changed.") -and ((Get-Calls $c1).Count -eq $callsBefore) -and [IO.File]::Exists((Join-Path $c1.Data 'ibdata1')))
  $c3m = New-MutantCase 'mut_cleanupdata' 'CLEANUPDATA="" dropped from the undo' @('''" REMOVE=ALL CLEANUPDATA="" /qn', '''" REMOVE=ALL /qn')
  [void](Invoke-Step29 $c3m -Stdin $PwLines)
  [void](Invoke-Step29 $c3m -Undo)
  Check '3 (proof): without CLEANUPDATA="" the data folder is gone (the MSI default)' (-not [IO.Directory]::Exists($c3m.Data))
  $c3p = New-MutantCase 'mut_print' 'the print check of the undo off' @('  if ((-not $printNow) -or ($printNow -cne [string]$ours.exe_print)) {', '  if ($false) {')
  [void](Invoke-Step29 $c3p -Stdin $PwLines)
  $print3p = [string](Read-State $c3p).exe_print
  Write-Text $c3p.State ((Read-Text $c3p.State).Replace($print3p, '10240|1|1'))
  [void](Invoke-Step29 $c3p -Undo)
  Check "3 (proof): without the print check a mariadbd.exe other than the record's is removed by the undo (print $print3p)" ($print3p -and ((& $removeCalls $c3p) -gt 0))
  $c3j = New-MutantCase 'mut_java' 'a java.exe without a command line not counted' @('(-not "$($_.CommandLine)".Trim()) -or ', '')
  [void](Invoke-Step29 $c3j -Stdin $PwLines)
  Write-Text $c3j.Procs $unreadableJava
  [void](Invoke-Step29 $c3j -Undo)
  Check '3 (proof): without the rule of the quiz the undo runs while a java.exe with no readable command line is there' ((& $removeCalls $c3j) -gt 0)

  "== 4. What is there decides: a recommended server, MariaDB 12.3 of someone else, a folder that is not empty"
  $c4 = New-MariaCase 'recommended'
  Write-Text $c4.Found '[{"Product": "MariaDB", "Version": "12.0.2", "Dir": "C:\\Program Files\\MariaDB 12.0", "Port": 3306, "Answers": true, "TooOld": false, "Recommended": true}]'
  $run = Invoke-Step29 $c4
  Check "4: step 19 recommends MariaDB 12.0.2 - FINISHED nothing to install, nothing downloaded, no record, no msiexec (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq 'SETUP 29 FINISHED: nothing to install: MariaDB 12.0.2 (C:\Program Files\MariaDB 12.0, port 3306) can be used - step 02 (the button of the wizard) sets up the database on it') -and (-not [IO.Directory]::Exists($c4.MsiDir)) -and (-not [IO.File]::Exists($c4.State)) -and ((Get-Calls $c4).Count -eq 0))
  $c4b = New-MariaCase 'foreign_key'
  Write-Text (Join-Path $c4b.Reg 'Microsoft\Windows\CurrentVersion\Uninstall\{11111111-2222-3333-4444-555555555555}\DisplayName.value') 'MariaDB 12.3 (x64)'
  $run = Invoke-Step29 $c4b -Stdin $PwLines
  Check "4: an Uninstall entry MariaDB 12.3 not of this step - FAILED, nothing downloaded or run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: MariaDB 12.3 is registered on this PC (MariaDB 12.3 (x64) {11111111-2222-3333-4444-555555555555}), not by this step*Nothing was changed.') -and (-not [IO.Directory]::Exists($c4b.MsiDir)) -and ((Get-Calls $c4b).Count -eq 0))
  $c4c = New-MariaCase 'folder_busy'
  Write-Text (Join-Path $c4c.Inst 'readme.txt') 'someone else'
  $run = Invoke-Step29 $c4c -Stdin $PwLines
  Check "4: the program folder is not empty - FAILED, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 29 FAILED: $($c4c.Inst) is not empty - step 29 installs MariaDB only into an empty or new folder. Nothing was changed.") -and ((Get-Calls $c4c).Count -eq 0))

  "== 5. Only old servers: next to them; the port and the service name chosen"
  $c5 = New-MariaCase 'only_old'
  $p5 = $c5.PortFirst
  Write-Text $c5.Listen "$p5`r`n80`r`n"
  Write-Text $c5.Found ('[{"Product": "MySQL", "Version": "5.1", "Dir": "C:\\Program Files\\MySQL\\MySQL Server 5.1", "Port": ' + ($p5 + 1) + ', "Answers": false, "TooOld": true, "Recommended": false}]')
  foreach ($taken in @(@('MariaDB', 'MariaDB server of someone'), @('Other', 'MariaDB_12.3'))) {
    Write-Text (Join-Path $c5.Svc "$($taken[0])\DisplayName.value") $taken[1]
    Write-Text (Join-Path $c5.Svc "$($taken[0])\PathName.value") 'C:\elsewhere\x.exe'
    Write-Text (Join-Path $c5.Svc "$($taken[0])\State.value") 'Running'
  }
  $run = Invoke-Step29 $c5 -Stdin $PwLines
  Check "5: a listener on the first port, a stopped MySQL 5.1 on the second, MariaDB and MariaDB_12.3 taken - FINISHED on port $($p5 + 2), service MariaDB_L2 (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like "SETUP 29 FINISHED: MariaDB 12.3.4 is installed in * (service MariaDB_L2, port $($p5 + 2), data *") -and ((Get-FakeArgs $c5) -contains 'SERVICENAME=MariaDB_L2') -and ((Get-FakeArgs $c5) -contains "PORT=$($p5 + 2)"))
  $c5b = New-MariaCase 'no_port'
  Write-Text $c5b.Listen ((@($c5b.PortFirst..($c5b.PortFirst + 9)) | ForEach-Object { "$_" }) -join "`r`n")
  $run = Invoke-Step29 $c5b -Stdin $PwLines
  Check "5: every port of the range taken - FAILED before the download (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 29 FAILED: the ports $($c5b.PortFirst)...$($c5b.PortFirst + 9) are all taken (a listener, or a server of step 19). Nothing was changed.") -and (-not [IO.Directory]::Exists($c5b.MsiDir)))
  $c5c = New-MariaCase 'no_name'
  foreach ($taken in 'MariaDB', 'MariaDB_12.3', 'MariaDB_L2') { Write-Text (Join-Path $c5c.Svc "$taken\DisplayName.value") $taken }
  $run = Invoke-Step29 $c5c -Stdin $PwLines
  Check "5: every service name taken - FAILED before the download (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq 'SETUP 29 FAILED: the service names MariaDB, MariaDB_12.3, MariaDB_L2 are all taken on this PC. Nothing was changed.') -and (-not [IO.Directory]::Exists($c5c.MsiDir)))

  "== 6. The pinned file: SHA-256"
  $c6 = New-MariaCase 'badsha'
  $run = Invoke-Step29 $c6 -Stdin $PwLines -Sha ('0' * 64)
  Check "6: a wrong SHA-256 - FAILED not the pinned file, deleted, no record, msiexec not run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 29 FAILED: the downloaded file is not the pinned mariadb-12.3.4-winx64.msi (SHA-256 $FakeMsiSha, expected $('0' * 64); $((New-Object IO.FileInfo($FakeMsiSrc)).Length) bytes). The file was deleted, nothing was changed. If a second run says the same - tell the developers and do not install that file.") -and (@(Get-ChildItem -LiteralPath $c6.MsiDir -File).Count -eq 0) -and (-not [IO.File]::Exists($c6.State)) -and ((Get-Calls $c6).Count -eq 0))
  $c6m = New-MutantCase 'mut_sha' 'the check of the download off' @('  if (($gotSha -ne $wantSha) -or (($MsiBytes -ge 0) -and ($gotBytes -ne $MsiBytes))) {', '  if ($false) {')
  [void](Invoke-Step29 $c6m -Stdin $PwLines -Sha ('0' * 64))
  Check '6 (proof): without the check a wrong SHA-256 reaches msiexec' ((Get-Calls $c6m).Count -gt 0)
  # Both saves before the end of msiexec taken back (with the pid save left in, the fake could read the record a moment after the start).
  $c6s = New-MutantCase 'mut_record_late' 'the record saved only after msiexec ended' @("  Save-L2MariaRecord `$recordData`r`n  Log ""Written before msiexec", "  Log ""Written before msiexec", "  `$recordData.msiexec_pid = `$msiProc.Id`r`n  Save-L2MariaRecord `$recordData", "  `$recordData.msiexec_pid = `$msiProc.Id")
  [void](Invoke-Step29 $c6s -Stdin $PwLines)
  Check '6 (proof): without the save before the start msiexec sees no record' ((Read-Text (Join-Path $c6s.Bin 'fake_seen_state.txt')) -eq '<none>')

  "== 7. msiexec ends with an error; the question of Windows declined"
  foreach ($codeCase in @(@{ Code = 1603; Text = 'a fatal error during the installation' }, @{ Code = 1638; Text = 'another version of MariaDB 12.3 is installed already' })) {
    $cc = New-MariaCase "code$($codeCase.Code)" "code:$($codeCase.Code)"
    $run = Invoke-Step29 $cc -Stdin $PwLines
    Check "7: code $($codeCase.Code) - FAILED with its meaning and the log of msiexec, Nothing was installed, the record removed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 29 FAILED: the MariaDB installer ended with code $($codeCase.Code) ($($codeCase.Text)), its log is setup\logs\29_mariadb_msi.log. Nothing was installed.") -and (-not [IO.File]::Exists($cc.State)) -and ((Get-Calls $cc).Count -eq 1))
  }
  $c7u = New-MariaCase 'uac_declined'
  $run = Invoke-Step29 $c7u -Stdin $PwLines -Prelude $prelude1223
  Check "7: the question of Windows declined (error 1223) - FAILED nothing was installed, the record removed, msiexec not started (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq 'SETUP 29 FAILED: Windows did not give the MariaDB installer administrator rights (the question was declined) - nothing was installed. Run this step again and answer Yes.') -and (-not [IO.File]::Exists($c7u.State)) -and ((Get-Calls $c7u).Count -eq 0))
  Check '7: the record was written before the question (the log) and removed after it' ($run.Log.Contains('Written before msiexec: '))

  "== 8. A timeout: msiexec is not killed, the next run waits, then reads the result"
  $c8 = New-MariaCase 'hang' 'hang'
  $c8.Timeout = 2
  Write-Text (Join-Path $c8.Bin 'fake_hang_ms.txt') '15000'
  $run = Invoke-Step29 $c8 -Stdin $PwLines
  $pid8 = Get-FakePid $c8
  $alive8 = [bool](Get-Process -Id $pid8 -ErrorAction SilentlyContinue)
  Check "8: FAILED did not end in 2 s, not stopped, the record stays installing (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 29 FAILED: the MariaDB installer (msiexec, PID $pid8) did not end in 2 s; it was not stopped and the record stays 'installing' - when it ends, run this step again: it reads the result.") -and ((Read-State $c8).state -eq 'installing') -and ((Read-State $c8).msiexec_pid -eq $pid8))
  Check "8: msiexec (PID $pid8) still runs after the step ended" $alive8
  $run = Invoke-Step29 $c8
  Check "8: the next run while it runs - FAILED wait, nothing else (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 29 FAILED: the MariaDB installer of an earlier run still runs (msiexec, PID $pid8) - wait until it ends, then run this step again: it reads the result. Nothing was changed.") -and ((Get-Calls $c8).Count -eq 1))
  Check '8: the fake msiexec ends by itself' (Wait-Gone $pid8 45000)
  $run = Invoke-Step29 $c8 -Stdin $PwLines
  Check "8: after it ended - the record read to installed, only the password, FINISHED, no second msiexec (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: MariaDB 12.3.4 is installed in *') -and ((Get-Calls $c8).Count -eq 1) -and ((Read-State $c8).root -eq 'set') -and ((Read-State $c8).product_code -eq $FakeCode) -and (Test-AllSet $c8) -and $run.Log.Contains('The record of step 29 said installing; the product'))
  Check '8: the record had the product code - that run did not read the MSI' ($run.Log -notmatch '(?m)^(MSI: |Downloading |The product code of the MSI)')
  $c8m = New-MutantCase 'mut_kill' 'msiexec killed on the timeout' @("  if (-not `$msiProc.WaitForExit(`$TimeoutSec * 1000)) { throw ""the MariaDB installer (msiexec, PID `$(`$msiProc.Id)) did not end in `$TimeoutSec s; it was not stopped and the record stays 'installing'", "  if (-not `$msiProc.WaitForExit(`$TimeoutSec * 1000)) { `$msiProc.Kill(); throw ""the MariaDB installer (msiexec, PID `$(`$msiProc.Id)) did not end in `$TimeoutSec s; it was not stopped and the record stays 'installing'") 'hang'
  $c8m.Timeout = 2
  Write-Text (Join-Path $c8m.Bin 'fake_hang_ms.txt') '9000'
  [void](Invoke-Step29 $c8m -Stdin $PwLines)
  $pid8m = Get-FakePid $c8m
  Check '8 (proof): with the kill on the timeout msiexec is gone right after the step' (-not (Get-Process -Id $pid8m -ErrorAction SilentlyContinue))

  "== 9. The root password: refused empty login, a closed window, an anonymous account, the mutants"
  $c9 = New-MariaCase 'deny_empty' 'ok' 'deny_empty'
  $run = Invoke-Step29 $c9 -Stdin $PwLines
  $unknownEnd = 'SETUP 29 FAILED: MariaDB 12.3.4 is installed, but this step did not set the root password: root does not log in with an empty password. Run setup\02a_reset_root.bat (it sets a new root password), then step 02. The record stays - 29_mariadb_undo.bat removes this MariaDB.'
  Check "9: the empty password refused right after the install - FAILED run 02a then 02, the record installed with root unknown (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq $unknownEnd) -and ((Read-State $c9).state -eq 'installed') -and ((Read-State $c9).root -eq 'unknown'))
  $run = Invoke-Step29 $c9
  Check "9: the next run - the same FAILED, no msiexec, no password asked (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq $unknownEnd) -and ((Get-Calls $c9).Count -eq 1))
  $run = Invoke-Step29 $c9 -Undo
  Check "9: that record is good for the undo - UNDO FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 UNDO FINISHED: MariaDB 12.3.4 removed (service MariaDB, *'))
  $c9w = New-MariaCase 'window_closed'
  Write-Text (Join-Path $c9w.Bin 'fake_svc_state.txt') 'Stopped'
  $c9w.ServiceWait = 2
  $run = Invoke-Step29 $c9w -Stdin $PwLines
  Check "9: the service does not run after msiexec - FAILED, the record installed with root open (as a window closed after msiexec; end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: the service MariaDB does not run (state Stopped) after 2 s*The record stays (root without a password): run this step again - it only sets the password.') -and ((Read-State $c9w).state -eq 'installed') -and ((Read-State $c9w).root -eq 'open'))
  Write-Text (Join-Path $c9w.Svc 'MariaDB\State.value') 'Running'
  $run = Invoke-Step29 $c9w -Stdin $PwLines
  Check "9: the next run only sets the password - FINISHED, no second msiexec (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: MariaDB 12.3.4 is installed in *') -and ((Get-Calls $c9w).Count -eq 1) -and ((Read-State $c9w).root -eq 'set') -and (Test-AllSet $c9w))
  $c9a = New-MariaCase 'anonymous' 'ok' 'anon'
  $run = Invoke-Step29 $c9a -Stdin $PwLines
  Check "9: an empty password still logs in on localhost (an anonymous account) - FAILED not safe (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq 'SETUP 29 FAILED: an empty root password on localhost is not refused (it logs in) - a root or an anonymous account without a password is left, MariaDB is not safe to use. Run 29_mariadb_undo.bat, then this step again.'))
  $c9am = New-MutantCase 'mut_empty_check' 'the check of the empty password off' @('    if (-not (Test-L2MariaDenied $againRun)) {', '    if ($false) {') 'ok' 'anon'
  $run = Invoke-Step29 $c9am -Stdin $PwLines
  Check '9 (proof): without the check the anonymous account FINISHES' ($run.Code -eq 0)
  $c9h = New-MutantCase 'mut_one_host' 'ALTER USER for the first host only' @('$alterSql = (@($rootHosts | ForEach-Object {', '$alterSql = (@($rootHosts | Select-Object -First 1 | ForEach-Object {')
  $run = Invoke-Step29 $c9h -Stdin $PwLines
  Check '9 (proof): ALTER USER for one host - not every host set, no FINISHED' ((-not (Test-AllSet $c9h)) -and ($run.Code -ne 0))
  $c9c = New-MutantCase 'mut_cnf_left' 'the --defaults-file not removed after its use' @('  } finally { if ([IO.File]::Exists($cnfFile)) { [IO.File]::Delete($cnfFile) } }', '  } finally { }')
  [void](Invoke-Step29 $c9c -Stdin $PwLines)
  Check '9 (proof): without the removal the fake client finds the file of the login of an earlier call on disk' ((Get-Alarms $c9c) -match '(?m)^LEFT ')
  $c9b = New-MutantCase 'mut_bom' 'the BOM guard of the client stdin off' @('  if ([Console]::InputEncoding.GetPreamble().Length -gt 0) { $keptEncoding', '  if ($false) { $keptEncoding')
  $run = Invoke-Step29 $c9b -Stdin $PwLines -Prelude $preludeBom
  Check '9 (proof): without the guard the client gets a BOM in front of the SQL, no FINISHED' (((Get-Alarms $c9b) -match '(?m)^BOM') -and ($run.Code -ne 0))

  "== 10. The rules of the password and the input"
  $c10 = New-MariaCase 'pw_rules'
  $run = Invoke-Step29 $c10 -Stdin @('abc12', 'abc12', "abc'def", "abc'def", 'abc\def', 'abc\def')
  Check "10: short, ' and \ - three attempts, FAILED before the record and msiexec (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 29 FAILED: no password was accepted in 3 attempts (6+ characters: English letters, digits, signs; no ' and no \; the same twice). Nothing was installed. Run this step again.") -and (-not [IO.File]::Exists($c10.State)) -and ((Get-Calls $c10).Count -eq 0))
  Check '10: the log says why each attempt failed, never the password' ($run.Log.Contains('The password is shorter than 6 characters - type another one (attempt 1 of 3).') -and $run.Log.Contains("The password has ' or \ - type another one (attempt 2 of 3).") -and $run.Log.Contains("The password has ' or \ - type another one (attempt 3 of 3).") -and (-not $run.Log.Contains('abc12')))
  $c10b = New-MariaCase 'pw_retry'
  # A tab, not a Russian letter: the code page of the pipe could turn a letter into '?' (printable ASCII) - the rule is the function check above.
  $run = Invoke-Step29 $c10b -Stdin @("abc`tdefg", "abc`tdefg", 'goodpass1', 'goodpass2', $TestPw, $TestPw)
  Check "10: a control character, then two different, then a good one - FINISHED with the third (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: *') -and $run.Log.Contains('The password has a character other than English letters') -and $run.Log.Contains('The two passwords differ - type them again (attempt 2 of 3).') -and (Test-AllSet $c10b))
  $c10c = New-MariaCase 'pw_closed'
  $run = Invoke-Step29 $c10c
  Check "10: the input closed - FAILED no password was typed, nothing installed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: no password was typed: the input of this window is closed*Nothing was installed.') -and ((Get-Calls $c10c).Count -eq 0) -and (-not [IO.File]::Exists($c10c.State)))

  "== 11. The record: damaged, of another user, stale, in part"
  foreach ($badRecord in @(@{ Name = 'rec_text'; Text = '{ not json'; End = 'SETUP 29 FAILED: the record of step 29 (*) cannot be used: it cannot be read*' },
      @{ Name = 'rec_version'; Change = @{ version = '12.0.2' }; End = "SETUP 29 FAILED: the record of step 29 (*) cannot be used: it is damaged: version '12.0.2', this step installs 12.3.4*" },
      @{ Name = 'rec_msi'; Change = @{ msi = 'C:\Windows\x.msi' }; End = "SETUP 29 FAILED: the record of step 29 (*) cannot be used: it is damaged: msi 'C:\Windows\x.msi' is not inside*" },
      @{ Name = 'rec_sid'; Change = @{ user_sid = 'S-1-5-21-9-9-9-1001' }; End = 'SETUP 29 FAILED: the record of step 29 (*) was made by another Windows user (SID S-1-5-21-9-9-9-1001)*Nothing was changed.' })) {
    $cr = New-MariaCase $badRecord.Name
    if ($badRecord.Text) { Write-Text $cr.State $badRecord.Text } else { Write-State $cr $badRecord.Change }
    $recordBefore = [IO.File]::ReadAllText($cr.State)
    $run = Invoke-Step29 $cr -Stdin $PwLines
    Check "11: $($badRecord.Name) - FAILED, the record unchanged, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like $badRecord.End) -and ([IO.File]::ReadAllText($cr.State) -ceq $recordBefore) -and ((Get-Calls $cr).Count -eq 0))
  }
  $c11s = New-MariaCase 'rec_stale'
  Write-State $c11s @{ root = 'open'; product_code = '{22222222-0000-0000-0000-000000000000}' }
  $run = Invoke-Step29 $c11s -Stdin $PwLines
  Check "11: a record whose product and service are gone - removed, the install as from scratch, FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: MariaDB 12.3.4 is installed in *') -and $run.Log.Contains('neither the product MariaDB 12.3 nor the service MariaDB is there - the record is removed') -and ((Get-Calls $c11s).Count -eq 1) -and ((Read-State $c11s).product_code -eq $FakeCode))
  $c11p = New-MariaCase 'rec_part'
  Write-State $c11p @{ root = 'open' }
  Write-Text (Join-Path $c11p.Reg "Microsoft\Windows\CurrentVersion\Uninstall\$FakeCode\DisplayName.value") 'MariaDB 12.3 (x64)'
  $run = Invoke-Step29 $c11p -Stdin $PwLines
  Check "11: the product of the record there, its service not - FAILED in part, Settings - Apps with the WARNING about the data (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: MariaDB 12.3 of the record is there only in part: the Uninstall entry is there, the service MariaDB is not. Remove MariaDB 12.3 in Windows Settings - Apps (WARNING: that removes its data folder * too)*') -and ((Get-Calls $c11p).Count -eq 0))

  "== 11b. The product code of the MSI (15.12, the owner's virtual machine): two Uninstall entries, an 'installing' record without a code"
  $vm = New-VmCase 'vm_resume'
  $vmRecord = Read-State $vm
  Check "11b (proof): the step before the fix fails after a good install with two entries - the text of the virtual machine (end '$($vm.OldRun.End)')" (($vm.OldRun.Code -eq 1) -and ($vm.OldRun.End -like 'SETUP 29 FAILED: msiexec ended with code 0, but there are 2 Uninstall entries MariaDB 12.3 - the step cannot tell its product. The record stays ''installing''*'))
  Check '11b: the record as on the virtual machine - installing, root open, no product code; the MSI, both entries and the running service there' (($vmRecord.state -eq 'installing') -and ($vmRecord.root -eq 'open') -and ($vmRecord.product_code -ceq '') -and [IO.File]::Exists((Join-Path $vm.MsiDir 'mariadb-12.3.4-winx64.msi')) -and [IO.Directory]::Exists((Get-UninstallKey $vm $FakeCode)) -and [IO.Directory]::Exists((Get-UninstallKey $vm $ShownKeyName)) -and ((Read-Text (Join-Path $vm.Svc 'MariaDB\State.value')) -eq 'Running'))
  $vmStep = [IO.File]::ReadAllText($vm.Step)
  [IO.File]::WriteAllText($vm.Step, $vm.OldStep, $Utf8)
  $run = Invoke-Step29 $vm -Stdin $PwLines
  Check "11b (proof): the step before the fix refuses the next run too (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: MariaDB 12.3 of the record is there only in part (2 Uninstall entries)*') -and ((Read-State $vm).state -eq 'installing'))
  # Hours later, after a restart of Windows: the PID of that msiexec belongs to another process now (4 - System, its path not readable).
  $vmStart = [DateTime]::UtcNow.AddHours(-5)
  Set-StateFields $vm @{ started_utc = (ConvertTo-StateTime $vmStart); finished_utc = (ConvertTo-StateTime $vmStart.AddMinutes(2)); msiexec_pid = 4 }
  [IO.Directory]::SetCreationTimeUtc($vm.Data, $vmStart.AddMinutes(1))
  Set-Mutant $StepSrc $vm.Step 'the PID of msiexec looked at with an exit code in the record too' @('($null -eq $ours.exit_code) -and $ours.msiexec_pid', '$ours.msiexec_pid')
  $run = Invoke-Step29 $vm -Stdin $PwLines
  Check "11b (proof): without the look at the exit code a PID of another process is an endless wait (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: the MariaDB installer of an earlier run still runs (msiexec, PID 4)*') -and ((Read-State $vm).state -eq 'installing'))
  [IO.File]::WriteAllText($vm.Step, $vmStep, $Utf8)
  $run = Invoke-Step29 $vm -Stdin $PwLines
  Check "11b: the run of the fixed step - FINISHED, no second msiexec, the password asked and set, the record installed, root set, with the product code (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: MariaDB 12.3.4 is installed in *; the root password is set - step 02 *') -and (@(Get-Calls $vm).Count -eq 1) -and $run.Log.Contains('Password accepted') -and (Test-AllSet $vm) -and ((Read-State $vm).state -eq 'installed') -and ((Read-State $vm).root -eq 'set') -and ((Read-State $vm).product_code -ceq $FakeCode))
  Check '11b: the MSI of the first run was checked and read, not downloaded again' ($run.Log.Contains('is there, SHA-256 ') -and $run.Log.Contains("The product code of the MSI: $FakeCode") -and (-not $run.Log.Contains('Downloading ')))
  $run = Invoke-Step29 $vm -Undo
  Check "11b: the undo after it - UNDO FINISHED, both entries, the record and the MSI gone (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 UNDO FINISHED: MariaDB 12.3.4 removed *') -and (-not [IO.Directory]::Exists((Get-UninstallKey $vm $FakeCode))) -and (-not [IO.Directory]::Exists((Get-UninstallKey $vm $ShownKeyName))) -and (-not [IO.File]::Exists($vm.State)) -and (-not [IO.File]::Exists((Join-Path $vm.MsiDir 'mariadb-12.3.4-winx64.msi'))))
  $vmGet = New-VmCase 'vm_no_msi'
  [IO.Directory]::Delete($vmGet.MsiDir, $true)
  $run = Invoke-Step29 $vmGet -Stdin $PwLines
  Check "11b: the same without the MSI - downloaded again and checked, FINISHED, no second msiexec (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: MariaDB 12.3.4 is installed in *') -and $run.Log.Contains('Downloading ') -and $run.Log.Contains('(pinned)') -and (@(Get-Calls $vmGet).Count -eq 1) -and (Test-AllSet $vmGet) -and ((Read-State $vmGet).product_code -ceq $FakeCode))
  $vmLost = New-VmCase 'vm_no_entry'
  [IO.Directory]::Delete((Get-UninstallKey $vmLost $FakeCode), $true)
  $lostBefore = Read-Text $vmLost.State
  $run = Invoke-Step29 $vmLost -Stdin $PwLines
  Check "11b: the service there, the entry of our code not (one other entry) - FAILED in part naming the code, the record unchanged, nothing run, no password asked (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 29 FAILED: MariaDB 12.3 of the record is there only in part: the service MariaDB of $($vmLost.Inst) is there, its Uninstall entry $FakeCode is not (entries MariaDB 12.3 on this PC: 1). To use this database: run setup\02a_reset_root.bat (it sets a new root password), then step 02, and delete the record $($vmLost.State) - step 29 then forgets this MariaDB. To remove it: Windows Settings - Apps (WARNING: that removes its data folder * too), if MariaDB 12.3 is listed there. Nothing was changed.") -and ((Read-Text $vmLost.State) -ceq $lostBefore) -and (@(Get-Calls $vmLost).Count -eq 1) -and (-not $run.Log.Contains('== The new root password')))
  [IO.Directory]::Delete((Join-Path $vmLost.Svc 'MariaDB'), $true)
  $run = Invoke-Step29 $vmLost -Stdin $PwLines
  Check "11b: no entry of our code and no service, another entry MariaDB 12.3 - the record removed, then FAILED 'not by this step', nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 29 FAILED: MariaDB 12.3 is registered on this PC (MariaDB 12.3 (x64) $ShownKeyName), not by this step*Nothing was changed.") -and $run.Log.Contains('the record is removed, the step goes on as with no record') -and (-not [IO.File]::Exists($vmLost.State)) -and (@(Get-Calls $vmLost).Count -eq 1))
  $vmGone = New-VmCase 'vm_gone'
  [IO.Directory]::Delete($vmGone.MsiDir, $true)
  foreach ($goneKey in $FakeCode, $ShownKeyName) { [IO.Directory]::Delete((Get-UninstallKey $vmGone $goneKey), $true) }
  $run = Invoke-Step29 $vmGone -Stdin $PwLines
  Check "11b: no entry at all, the service there - FAILED in part, no MSI read or downloaded, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: MariaDB 12.3 of the record is there only in part: the service MariaDB of * is there, its Uninstall entry is not (entries MariaDB 12.3 on this PC: 0). To use this database: *') -and (-not [IO.Directory]::Exists($vmGone.MsiDir)) -and [IO.File]::Exists($vmGone.State))
  [IO.Directory]::Delete((Join-Path $vmGone.Svc 'MariaDB'), $true)
  $run = Invoke-Step29 $vmGone -Stdin $PwLines
  Check "11b: no entry and no service - the record removed with no download, the step goes on as with no record (here: the data folder stops it; end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: * is not empty: its data folder *') -and $run.Log.Contains('the record is removed, the step goes on as with no record') -and (-not [IO.File]::Exists($vmGone.State)) -and (-not [IO.Directory]::Exists($vmGone.MsiDir)))
  $vmSvc = New-VmCase 'vm_no_service'
  Write-Text (Join-Path $vmSvc.Svc 'MariaDB\PathName.value') '"C:\Other\bin\mysqld.exe" "MariaDB"'
  $run = Invoke-Step29 $vmSvc -Stdin $PwLines
  Check "11b: the entry of our code there, the service runs a program of another folder - FAILED, the record stays installing, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: the service MariaDB runs C:\Other\bin\mysqld.exe, not a program inside * - it is not the MariaDB of this step. Nothing was changed.') -and ((Read-State $vmSvc).state -eq 'installing') -and (@(Get-Calls $vmSvc).Count -eq 1))
  [IO.Directory]::Delete((Join-Path $vmSvc.Svc 'MariaDB'), $true)
  $run = Invoke-Step29 $vmSvc -Stdin $PwLines
  Check "11b: the entry of our code there, the service not - FAILED in part, the record stays installing, nothing run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: MariaDB 12.3 of the record is there only in part: the Uninstall entry is there, the service MariaDB is not.*') -and ((Read-State $vmSvc).state -eq 'installing') -and (@(Get-Calls $vmSvc).Count -eq 1))
  $oneKey = New-MariaCase 'visible_only'
  Write-Text (Join-Path $oneKey.Bin 'fake_keys.txt') 'visible'
  $run = Invoke-Step29 $oneKey -Stdin $PwLines
  Check "11b: msiexec ended with 0 but made no entry of the code - FAILED naming the code, the record stays installing with it (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 29 FAILED: msiexec ended with code 0, but the Uninstall entry $FakeCode (the product code of the MSI) is not there; other entries MariaDB 12.3: 1. The record stays 'installing'; see setup\logs\29_mariadb_msi.log.") -and ((Read-State $oneKey).state -eq 'installing') -and ((Read-State $oneKey).product_code -ceq $FakeCode))
  $upperCode = New-MariaCase 'code_case'
  Write-Text (Join-Path $upperCode.Bin 'fake_code.txt') $FakeCode.ToLowerInvariant()
  $run = Invoke-Step29 $upperCode -Stdin $PwLines
  Check "11b: the name of the entry in other letters than the code - the same product, FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: MariaDB 12.3.4 is installed in *'))
  foreach ($badMsi in $badMsis) {
    $badCase = New-MariaCase $badMsi.Name
    $run = Invoke-Step29 $badCase -Url $badMsi.File -Sha (Get-Sha $badMsi.File) -Stdin $PwLines
    Check "11b: $($badMsi.Name) with the right SHA-256 - FAILED before the password, no record, msiexec not run (end '$($run.End)')" (($run.Code -eq 1) -and $run.End.StartsWith("SETUP 29 FAILED: the product code of the MariaDB installer $(Join-Path $badCase.MsiDir 'mariadb-12.3.4-winx64.msi') cannot be read: $($badMsi.Why)") -and (-not $run.Log.Contains('== The new root password')) -and (-not [IO.File]::Exists($badCase.State)) -and (@(Get-Calls $badCase).Count -eq 0))
  }

  "== 11c. The review of 15.12: the same MSI installed again by the user, the service name taken by another server, a damaged MSI"
  $again = New-VmCase 'reinstalled'
  # Ours was removed and the same 12.3.4 installed by hand an hour later: the same code, folder and service, a younger data folder.
  $dataTime = [DateTime]::UtcNow.AddHours(1)
  [IO.Directory]::SetCreationTimeUtc($again.Data, $dataTime)
  $againRecord = Read-State $again
  $refusalEnd = "the install of the record started $($againRecord.started_utc) and ended $($againRecord.finished_utc) (UTC). If you installed this MariaDB yourself: delete the record $($again.State) and run step 02 with your root password. If you installed nothing yourself: run setup\02a_reset_root.bat (it sets a new root password), then step 02. Nothing was changed."
  $againBefore = Get-TreePrint $again.Dir $StepOwnNames
  $run = Invoke-Step29 $again -Stdin $PwLines
  $againDiff = @(Compare-TreePrint $againBefore (Get-TreePrint $again.Dir $StepOwnNames))
  Check "11c: a data folder younger than the install of the record - FAILED with both times and both ways out, no file of the record or of the server changed, no password asked (end '$($run.End)')$(if ($againDiff) { ' changed: ' + ($againDiff -join ', ') })" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 29 FAILED: the MariaDB 12.3 that is there now may not be the one this step installed: its data folder $($again.Data) was made $(ConvertTo-StateTime $dataTime), $refusalEnd") -and ($againDiff.Count -eq 0) -and (-not $run.Log.Contains('== The new root password')))
  [IO.Directory]::Move($again.Data, $again.Data + '_away')
  $run = Invoke-Step29 $again -Stdin $PwLines
  Check "11c: no data folder - the same FAILED, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and $run.End.EndsWith("its data folder $($again.Data) is not there or its time cannot be read, $refusalEnd") -and ((Read-State $again).state -eq 'installing'))
  [IO.Directory]::Move($again.Data + '_away', $again.Data)
  Set-StateFields $again @{ started_utc = 'yesterday' }
  $run = Invoke-Step29 $again -Stdin $PwLines
  Check "11c: a time of the record that cannot be read - the same FAILED, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like '*may not be the one this step installed*the install of the record started yesterday and ended *') -and ((Read-State $again).state -eq 'installing'))
  Set-StateFields $again @{ started_utc = $againRecord.started_utc }
  Set-Mutant $StepSrc $again.Step 'the time of the data folder not looked at' @('if (-not (Test-L2MariaInstallTime $dataMade $ours.started_utc $ours.finished_utc $TimeoutSec)) {', 'if ($false) {')
  $run = Invoke-Step29 $again -Stdin $PwLines
  Check "11c (proof): without the time the step takes the MariaDB of the user for its own and sets its root password (end '$($run.End)')" (($run.Code -eq 0) -and ((Read-State $again).state -eq 'installed') -and (Test-AllSet $again))
  # The record is stale (our install gone), its service name belongs to another server now.
  $takeName = {
    param($Case)
    Write-State $Case @{ state = 'installing'; root = 'open'; product_code = '' }
    Write-Text (Join-Path $Case.Svc 'MariaDB\DisplayName.value') 'MariaDB'
    Write-Text (Join-Path $Case.Svc 'MariaDB\PathName.value') '"C:\Other\bin\mysqld.exe" "--defaults-file=C:\Other\data\my.ini" "MariaDB"'
    Write-Text (Join-Path $Case.Svc 'MariaDB\State.value') 'Running'
  }
  $nameTaken = New-MariaCase 'name_taken'
  & $takeName $nameTaken
  $run = Invoke-Step29 $nameTaken -Stdin $PwLines
  Check "11c: no entry of ours, the service of the record runs a program of another folder - the record removed, the install as with no record under the next name, FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: MariaDB 12.3.4 is installed in * (service MariaDB_12.3, port *') -and $run.Log.Contains("and the service MariaDB runs C:\Other\bin\mysqld.exe - another server, not the one of $($nameTaken.Inst) - the record is removed, the step goes on as with no record.") -and ((Read-Text (Join-Path $nameTaken.Svc 'MariaDB\PathName.value')) -like '"C:\Other\*') -and ((Read-State $nameTaken).service -eq 'MariaDB_12.3'))
  $nameMutant = New-MutantCase 'mut_name_taken' 'a service of another folder taken for ours' @('$foreignService = [bool]$ourExe -and (-not (Test-L2MariaInside $ourExe $ourDir))', '$foreignService = $false')
  & $takeName $nameMutant
  $run = Invoke-Step29 $nameMutant -Stdin $PwLines
  Check "11c (proof): without it the name taken by another server is a dead end - FAILED in part (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: MariaDB 12.3 of the record is there only in part: *') -and (@(Get-Calls $nameMutant).Count -eq 0))
  $vmBad = New-VmCase 'vm_bad_msi'
  $badMsiAt = Join-Path $vmBad.MsiDir 'mariadb-12.3.4-winx64.msi'
  [IO.File]::AppendAllText($badMsiAt, 'damaged')
  $badBefore = Read-Text $vmBad.State
  $run = Invoke-Step29 $vmBad -Stdin $PwLines
  Check "11c: the resume with a damaged MSI - FAILED not the pinned file, the file deleted, the record unchanged, no password asked (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: the downloaded file is not the pinned mariadb-12.3.4-winx64.msi*') -and (-not [IO.File]::Exists($badMsiAt)) -and ((Read-Text $vmBad.State) -ceq $badBefore) -and (-not $run.Log.Contains('== The new root password')))
  $run = Invoke-Step29 $vmBad -Stdin $PwLines
  Check "11c: the next run downloads it again and goes to the end - FINISHED, no second msiexec (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: MariaDB 12.3.4 is installed in *') -and $run.Log.Contains('Downloading ') -and (@(Get-Calls $vmBad).Count -eq 1) -and (Test-AllSet $vmBad))

  "== 12. ALTER USER (the review 12.12): the record says set at once; a failed ALTER USER - an empty login decides open or unknown"
  $c12a = New-MariaCase 'alter_first'
  Write-Text (Join-Path $c12a.Bin 'fake_alter_fail.txt') '1'
  $run = Invoke-Step29 $c12a -Stdin $PwLines
  Check "12: the first ALTER USER fails (no account changed) - FAILED, root still open, the record root open (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq 'SETUP 29 FAILED: ALTER USER of root failed (ERROR 1396); root still logs in with an empty password. The record stays (root without a password): run this step again - it only sets the password.') -and ((Read-State $c12a).state -eq 'installed') -and ((Read-State $c12a).root -eq 'open'))
  $dbFile12 = Join-Path $c12a.DbBin 'fake_db.txt'
  Write-Text $dbFile12 ((Read-Text $dbFile12) -replace '(?m)^alterfail=\d+$', 'alterfail=0')
  $run = Invoke-Step29 $c12a -Stdin $PwLines
  Check "12: the next run only sets the password - FINISHED, every host set, no second msiexec (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: MariaDB 12.3.4 is installed in *') -and (Test-AllSet $c12a) -and (@(Get-Calls $c12a).Count -eq 1) -and ((Read-State $c12a).root -eq 'set'))
  $c12b = New-MariaCase 'alter_part'
  Write-Text (Join-Path $c12b.Bin 'fake_alter_fail.txt') '2'
  $run = Invoke-Step29 $c12b -Stdin $PwLines
  Check "12: the second ALTER USER fails after the first took effect - FAILED, may be set in part, 02a then 02, root unknown (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq 'SETUP 29 FAILED: ALTER USER of root failed (ERROR 1396), and root no longer logs in with an empty password: the root password may be set in part. Run setup\02a_reset_root.bat (it sets a new root password), then step 02. The record stays - 29_mariadb_undo.bat removes this MariaDB.') -and ((Read-State $c12b).root -eq 'unknown'))
  $c12c = New-MariaCase 'alter_then_stop'
  Write-Text (Join-Path $c12c.Setup 'tmp') 'a file where the folder setup\tmp goes'
  $run = Invoke-Step29 $c12c -Stdin $PwLines
  Check "12: ALTER USER passed, then setup\tmp cannot be made - FAILED, the record already says root set, every host set (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: *') -and ((Read-State $c12c).root -eq 'set') -and (Test-AllSet $c12c) -and $run.Log.Contains('account(s) of root - the record says root set.'))
  $c12m = New-MutantCase 'mut_alter_save' 'no save of root set right after ALTER USER' @("  `$RecordTable.root = 'set'`r`n  Save-L2MariaRecord `$RecordTable`r`n  Log ""ALTER USER ran for", "  Log ""ALTER USER ran for")
  Write-Text (Join-Path $c12m.Setup 'tmp') 'a file where the folder setup\tmp goes'
  [void](Invoke-Step29 $c12m -Stdin $PwLines)
  Check "12 (proof): without the save right after ALTER USER the stop leaves the record root $((Read-State $c12m).root) with the password set" (((Read-State $c12m).root -ne 'set') -and (Test-AllSet $c12m))
  $c12n = New-MutantCase 'mut_alter_probe' 'a failed ALTER USER always read as open' @('    if ($afterRun.Code -eq 0) {', '    if ($true) {')
  Write-Text (Join-Path $c12n.Bin 'fake_alter_fail.txt') '2'
  [void](Invoke-Step29 $c12n -Stdin $PwLines)
  Check "12 (proof): without the empty login after a failed ALTER USER a password set in part is recorded as open ($((Read-State $c12n).root))" ((Read-State $c12n).root -eq 'open')

  "== 13. A moved project: the record keeps the MSI as a path from the project folder"
  $moveCase = {
    param($Case, [string]$ProjDir)
    Copy-Item -LiteralPath (Join-Path $Case.Dir 'proj') -Destination $ProjDir -Recurse
    $moved = $Case.PSObject.Copy()
    $moved.Step = Join-Path $ProjDir 'setup\29_mariadb.ps1'
    $moved.Setup = Join-Path $ProjDir 'setup'
    $moved.MsiDir = Join-Path $ProjDir 'backup\mariadb'
    $moved.State = Join-Path $ProjDir 'setup\logs\29_mariadb_state.json'
    $moved.Log = Join-Path $ProjDir 'setup\logs\29_mariadb.log'
    $moved.LogDir = Join-Path $ProjDir 'setup\logs'
    $moved.Lock = Join-Path $ProjDir 'setup\logs\29_mariadb.lock'
    return $moved
  }
  $c13 = New-MariaCase 'moved'
  [void](Invoke-Step29 $c13 -Stdin $PwLines)
  $m13 = & $moveCase $c13 (Join-Path $c13.Dir 'proj_moved')
  $run = Invoke-Step29 $m13
  Check "13: the project in another folder - its record is taken, FINISHED nothing to install (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 29 FINISHED: MariaDB 12.3.4 installed by this step is there (service MariaDB, port $($c13.PortFirst), $($c13.Inst)) - nothing to install"))
  $run = Invoke-Step29 $m13 -Undo
  Check "13: the undo in the moved project - UNDO FINISHED, its MSI and record removed (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 UNDO FINISHED: MariaDB 12.3.4 removed *') -and (-not [IO.File]::Exists($m13.State)) -and (-not [IO.File]::Exists((Join-Path $m13.MsiDir 'mariadb-12.3.4-winx64.msi'))))
  $c13m = New-MutantCase 'mut_msi_full' 'the record keeps the full path of the MSI' @('msi = (Get-L2MariaShown $msiPath)', 'msi = $msiPath')
  [void](Invoke-Step29 $c13m -Stdin $PwLines)
  $m13m = & $moveCase $c13m (Join-Path $c13m.Dir 'proj_moved')
  $run = Invoke-Step29 $m13m
  Check "13 (proof): with a full path in the record the moved project is refused as damaged (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 29 FAILED: the record of step 29 (*) cannot be used: it is damaged: msi '*' is not inside*"))

  "== 14. A 32-bit PowerShell on 64-bit Windows (a real run in SysWOW64): a refusal before any change, install and undo"
  Check "14: the 32-bit PowerShell is there ($PsExe32) and Windows is 64-bit" ([IO.File]::Exists($PsExe32) -and [Environment]::Is64BitOperatingSystem)
  $keepNames = $StepOwnNames
  $c14 = New-MariaCase 'bits_fresh'
  $before14 = Get-TreePrint $c14.Dir $keepNames
  $run = Invoke-Step29 $c14 -Stdin $PwLines -Bits32
  $diff14 = @(Compare-TreePrint $before14 (Get-TreePrint $c14.Dir $keepNames))
  Check "14: install in 32-bit PowerShell - FAILED with how to run it 64-bit, nothing changed, no msiexec (end '$($run.End)')$(if ($diff14) { ' changed: ' + ($diff14 -join ', ') })" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: this PowerShell is 32-bit (*SysWOW64*) on 64-bit Windows*setup\29_mariadb.bat*System32\WindowsPowerShell\v1.0\powershell.exe -NoProfile -ExecutionPolicy Bypass -File setup\29_mariadb.ps1 in the project folder. Nothing was changed.') -and ($diff14.Count -eq 0) -and (@(Get-Calls $c14).Count -eq 0))
  $c14b = New-MariaCase 'bits_installed'
  [void](Invoke-Step29 $c14b -Stdin $PwLines)
  $before14b = Get-TreePrint $c14b.Dir $keepNames
  $run = Invoke-Step29 $c14b -Undo -Bits32
  $diff14b = @(Compare-TreePrint $before14b (Get-TreePrint $c14b.Dir $keepNames))
  Check "14: undo in 32-bit PowerShell - UNDO FAILED, the record, the MSI and the stand-ins as they were, no msiexec (end '$($run.End)')$(if ($diff14b) { ' changed: ' + ($diff14b -join ', ') })" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 UNDO FAILED: this PowerShell is 32-bit (*setup\29_mariadb_undo.bat*-File setup\29_mariadb.ps1 -Undo in the project folder. Nothing was changed.') -and ($diff14b.Count -eq 0) -and ((& $removeCalls $c14b) -eq 0) -and [IO.File]::Exists($c14b.State))
  $c14m = New-MutantCase 'mut_bits' 'the check of a 32-bit PowerShell off' @('  if (-not [Environment]::Is64BitProcess) {', '  if ($false) {')
  $before14m = Get-TreePrint $c14m.Dir $keepNames
  [void](Invoke-Step29 $c14m -Stdin $PwLines -Bits32)
  Check '14 (proof): without the check the 32-bit run changes the case (MSI, record, stand-ins)' (@(Compare-TreePrint $before14m (Get-TreePrint $c14m.Dir $keepNames)).Count -gt 0)

  "== 15. One run at a time: setup\logs\29_mariadb.lock"
  $waitFakeStart = {
    param($Case)
    $startClock = [Diagnostics.Stopwatch]::StartNew()
    while (($startClock.Elapsed.TotalSeconds -lt 40) -and (-not (Get-FakePid $Case))) { Start-Sleep -Milliseconds 200 }
    return [bool](Get-FakePid $Case)
  }
  $c15 = New-MariaCase 'lock' 'hang'
  Write-Text (Join-Path $c15.Bin 'fake_hang_ms.txt') '15000'
  $first15 = Start-Step29 $c15 -Stdin $PwLines
  Check '15: the first run reached msiexec (it holds the lock and waits)' (& $waitFakeStart $c15)
  $logBefore15 = Read-Text $c15.Log
  $stateBefore15 = Read-Text $c15.State
  $run = Invoke-Step29 $c15 -Stdin $PwLines
  Check "15: a second run - FAILED already runs with the PID of the first, the end line on the screen only ($(@($run.Out.Split("`n") | Where-Object { $_ -match '^SETUP 29 ' }) -join ' '))" (($run.Code -eq 1) -and $run.Out.Contains("SETUP 29 FAILED: step 29 already runs (the lock $($c15.Lock) is held by PID $($first15.Proc.Id)) - wait until it ends, then run this step again. Nothing was changed."))
  Check '15: the log and the record of the first run are as they were' ($logBefore15.Contains('Written before msiexec: ') -and ((Read-Text $c15.Log) -ceq $logBefore15) -and ((Read-Text $c15.State) -ceq $stateBefore15))
  $run = Wait-Step29 $first15
  Check "15: the first run ends FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 FINISHED: MariaDB 12.3.4 is installed in *'))
  $run = Invoke-Step29 $c15 -Undo
  Check "15: the lock is free when the first ended - the undo runs, UNDO FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 29 UNDO FINISHED: *'))
  $c15k = New-MariaCase 'lock_killed' 'hang'
  Write-Text (Join-Path $c15k.Bin 'fake_hang_ms.txt') '15000'
  $first15k = Start-Step29 $c15k -Stdin $PwLines
  [void](& $waitFakeStart $c15k)
  try { $first15k.Proc.Kill() } catch { }
  [void]$first15k.Proc.WaitForExit(10000)
  $run = Invoke-Step29 $c15k
  Check "15: the holder killed - the lock is free, the next run reads the record (wait for msiexec), not 'already runs' (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 29 FAILED: the MariaDB installer of an earlier run still runs*') -and (-not $run.Out.Contains('already runs')))
  [void](Wait-Gone (Get-FakePid $c15k) 45000)
  $c15m = New-MutantCase 'mut_lock' 'no lock' @('  $stepLock = Enter-L2StepLock $LockFile "$PID"', "  `$stepLock = 'no lock'") 'hang'
  Write-Text (Join-Path $c15m.Bin 'fake_hang_ms.txt') '15000'
  $first15m = Start-Step29 $c15m -Stdin $PwLines
  [void](& $waitFakeStart $c15m)
  $logBefore15m = Read-Text $c15m.Log
  [void](Invoke-Step29 $c15m -Stdin $PwLines)
  Check '15 (proof): without the lock a second run starts the log of the running one anew' ($logBefore15m -and ((Read-Text $c15m.Log) -cne $logBefore15m))
  [void](Wait-Step29 $first15m)

  "== 16. Texts: no advice of Settings - Apps without the warning about the data folder; step 19 with one server"
  $appsOk = {
    param([string]$ScriptText)
    $appsTexts = @(& $stringValues $ScriptText | Where-Object { $_ -like '*Settings - Apps*' })
    return (($appsTexts.Count -ge 4) -and (@($appsTexts | Where-Object { $_ -notlike '*Settings - Apps (WARNING: that removes its data folder * too*' }).Count -eq 0))
  }
  Check 'step 29: every text with Windows Settings - Apps warns that it removes the data folder too' (& $appsOk $stepText)
  Check 'Apps (proof): the text of an install that is not whole without the warning is caught' (-not (& $appsOk $stepText.Replace('is not whole. Remove MariaDB 12.3 in Windows Settings - Apps (WARNING: that removes its data folder $($ours.data_dir) too)', 'is not whole. Remove MariaDB 12.3 in Windows Settings - Apps')))
  $text19 = ([IO.File]::ReadAllText($FindSrc)) -replace '\r?\n', "`r`n"
  Check 'step 19: the note of a too old server names step 29' ($text19.Contains('cannot be used; install MariaDB 12 with step 29 (setup\29_mariadb.bat)'))
  # A copy of step 19 run on its own, with Get-L2MariaDb replaced by one too old server (nothing of this PC is read).
  $run19 = {
    param([string]$Name, [string]$SourceText)
    $dir19 = Join-Path $TempRoot "$Name\setup"
    $oneOld = "function Get-L2MariaDb { [pscustomobject]@{ Product = 'MySQL'; Version = '5.1.73'; Major = 5; Dir = 'C:\stand-in\MySQL Server 5.1'; Client = 'C:\stand-in\bin\mysql.exe'; Service = 'MySQL'; State = 'Stopped'; Ini = 'C:\stand-in\my.ini'; Port = 47999; Answers = `$false; Tested = `$false; TooOld = `$true; Recommended = `$false; Note = 'too old' } }`r`n"
    $anchor = "if (`$MyInvocation.InvocationName -ne '.') {"
    Write-Text (Join-Path $dir19 '19_find_mariadb.ps1') $SourceText.Replace($anchor, $oneOld + $anchor)
    $info19 = New-Object System.Diagnostics.ProcessStartInfo
    $info19.FileName = $PsExe
    $info19.Arguments = '-NoProfile -ExecutionPolicy Bypass -File "' + (Join-Path $dir19 '19_find_mariadb.ps1') + '"'
    $info19.UseShellExecute = $false
    $info19.CreateNoWindow = $true
    $info19.RedirectStandardOutput = $true
    $proc19 = [Diagnostics.Process]::Start($info19)
    $script:Started.Add($proc19)
    [void]$proc19.StandardOutput.ReadToEnd()
    [void]$proc19.WaitForExit(60000)
    return (Read-Text (Join-Path $dir19 'logs\19_find_mariadb.log'))
  }
  $log19 = & $run19 'find19' $text19
  Check 'step 19 with one too old server: the count 1 and the line to install MariaDB 12 with step 29' ($log19.Contains('== MariaDB / MySQL on this PC: 1 ==') -and $log19.Contains('None of them can be used. Install MariaDB 12 with step 29') -and $log19.Contains('SETUP 19 FINISHED'))
  $log19m = & $run19 'find19_mut' $text19.Replace('$servers = @(Get-L2MariaDb)', '$servers = Get-L2MariaDb')
  Check '19 (proof): without @() one server is no list - no count, no line about step 29' ((-not $log19m.Contains('on this PC: 1 ==')) -and (-not $log19m.Contains('None of them can be used')))

  "== 17. Secrets: the test password in no file under -TempRoot (logs, records, setup\tmp, wrappers, arguments of the fakes), in any form"
  $c17m = New-MutantCase 'mut_pw_record' 'the password written into the record' @("state = 'installing'; root = 'open'; version", "state = 'installing'; root = 'open'; note = `$newPassword; version")
  [void](Invoke-Step29 $c17m -Stdin $PwLines)
  $mutHits = @(Find-Secret $c17m.Dir)
  $rawHits = @(Find-Secret $c17m.Dir -Forms @($TestPw))
  Check "17 (proof): the password the mutant writes into the record is found - in its JSON form (\`" for `"), not as typed ($($mutHits.Count) / $($rawHits.Count))" (($mutHits -contains $c17m.State) -and ($rawHits.Count -eq 0))
  $secretHits = @(Find-Secret $TempRoot -SkipTop @('mut_pw_record'))
  $fileCount = @(Get-ChildItem -LiteralPath $TempRoot -Recurse -File -Force -ErrorAction SilentlyContinue).Count
  Check "17: no form of the test password (as typed, \`", \u0022; ASCII and UTF-16) in the files of every other case ($fileCount files)$(if ($secretHits) { ': ' + ($secretHits -join ', ') })" ($secretHits.Count -eq 0)
  $proofFile = Join-Path $TempRoot 'secret_proof.txt'
  [IO.File]::WriteAllText($proofFile, "x$($TestPw.Replace('"', '\"'))", [Text.Encoding]::Unicode)
  Check '17 (proof): the scan finds the escaped password written as UTF-16' (@(Find-Secret $TempRoot -SkipTop @('mut_pw_record')) -contains $proofFile)
  [IO.File]::Delete($proofFile)
  $leftTmp = @(Get-ChildItem -LiteralPath $TempRoot -Recurse -Filter '*.cnf' -File -Force -ErrorAction SilentlyContinue | Where-Object { $_.FullName -notlike '*mut_cnf_left*' })
  Check "17: no file of the login (*.cnf) left in any case but the mutant$(if ($leftTmp) { ': ' + (($leftTmp | ForEach-Object { $_.FullName }) -join ', ') })" ($leftTmp.Count -eq 0)
} catch {
  Check "the harness ran to its end (stopped at line $($_.InvocationInfo.ScriptLineNumber): $($_.Exception.Message))" $false
} finally {
  # The listeners of the fake servers, the hanging fakes and the runs of the step: stopped by PID, only programs under -TempRoot.
  foreach ($pidFile in @(Get-ChildItem -LiteralPath $TempRoot -Recurse -Include 'fake_listen_pids.txt', 'fake_pid.txt' -File -ErrorAction SilentlyContinue)) {
    foreach ($pidLine in ([IO.File]::ReadAllText($pidFile.FullName)).Split("`n")) {
      if ($pidLine.Trim() -notmatch '^\d+$') { continue }
      $leftProc = Get-Process -Id ([int]$pidLine.Trim()) -ErrorAction SilentlyContinue
      $leftPath = $null
      if ($leftProc) { try { $leftPath = $leftProc.Path } catch { $leftPath = $null } }
      if ($leftPath -and $leftPath.StartsWith($TempRoot + '\', [StringComparison]::OrdinalIgnoreCase)) { try { $leftProc.Kill(); [void]$leftProc.WaitForExit(5000) } catch { } }
    }
  }
  foreach ($stepProc in $script:Started) { try { if (-not $stepProc.HasExited) { $stepProc.Kill() } } catch { } }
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
