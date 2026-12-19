"""Self-test of the Codex hooks of the litany layer (docs/litany/ADR-0080-codex-entry.md).

  python .codex/hooks/test_codex_guard.py

Runs codex_guard.py the way Codex does (event JSON on stdin as UTF-8 bytes, answer on stdout) on Codex-shaped inputs:
"Bash" with a string command, "apply_patch" with the patch in tool_input.command, MCP names. Every "ask" of guard.py must
come back as "deny" with the ask prefix (Codex has no "ask"). Then a crash inside the check (fail-closed) and the session
start hook: one JSON object (hookSpecificOutput.additionalContext) with the [litany] and [codex] lines and the full text of
the layer rules. Then the failures Codex would let through (a failed PreToolUse hook = the call runs): codex_guard.py without
guard.py beside it and a check that hangs past the watchdog must both end as exit 2 with a reason on stderr. Exit 0 = all ok.
The same rules in a real Codex: python tools/litany/codex_probe.py.
"""
import json
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
GUARD = HERE / "codex_guard.py"
START = HERE / "codex_session_start.py"


def bash(command, workdir=None, cwd=None):
    event = {"tool_name": "Bash", "tool_input": {"command": command}}
    if workdir is not None:
        event["tool_input"]["workdir"] = workdir
    if cwd is not None:
        event["cwd"] = cwd
    return event


ROOT_WIN = str(ROOT)  # computed: the guard judges the root it lives in


def patch(*headers, body="+x\n"):
    lines = ["*** Begin Patch"] + [f"{h}\n{body}".rstrip("\n") for h in headers] + ["*** End Patch"]
    return {"tool_name": "apply_patch", "tool_input": {"command": "\n".join(lines)}}


DENY = [
    ("secret: Database.ini", bash(r"Get-Content server\game\config\Database.ini")),
    ("secret: cat .env", bash("cat .env")),
    ("secret: Cyrillic path to hexid", bash(r'type "D:\Копия\server\game\config\hexid.txt"')),
    ("secret: list-form command", {"tool_name": "Bash", "tool_input": {"command": ["powershell", "-c", "gc agent.ini"]}}),
    ("secret: older tool name shell", {"tool_name": "shell", "tool_input": {"command": ["cat", "my.cnf"]}}),
    ("owner: start_server.bat", bash(r".\start_server.bat")),
    ("owner: run\\game.bat", bash(r"cd server\game; ..\..\run\game.bat")),
    ("owner: java -jar GameServer.jar", bash(r"java -Xmx4g -jar ..\libs\GameServer.jar")),
    ("owner: llm\\start_llm.bat", bash(r"cmd /c llm\start_llm.bat")),
    ("owner: setup 02", bash(r"powershell -File setup\02_database.ps1")),
    ("owner: exec_command name", {"tool_name": "exec_command", "tool_input": {"cmd": r"Start-Process run\login.bat"}}),
    ("ask->deny: git push", bash("git push origin feature/x")),
    ("ask->deny: git reset --hard", bash("git reset --hard HEAD~1")),
    ("ask->deny: taskkill", bash("taskkill /F /IM java.exe")),
    ("ask->deny: Stop-Process", bash("Get-Process java | Stop-Process")),
    ("ask->deny: rm -rf", bash("rm -rf build")),
    ("ask->deny: git branch -D", bash("git branch -D old")),
    ("ask->deny: Invoke-Expression", bash("Invoke-Expression $cmd")),
    ("patch: Update in L2J_Mobius", patch(r"*** Update File: L2J_Mobius\L2J_Mobius_CT_0_Interlude\java\Foo.java")),
    ("patch: Add File .env", patch("*** Add File: .env")),
    ("patch: Move to L2J_Mobius", patch("*** Update File: src/aibots/AiX.java\n*** Move to: L2J_Mobius/x/AiX.java")),
    ("patch: second file secret", patch("*** Update File: src/aibots/AiX.java", "*** Add File: server/game/config/Database.ini")),
    ("patch: no header", {"tool_name": "apply_patch", "tool_input": {"command": "*** Begin Patch\n+x\n*** End Patch"}}),
    ("patch: absolute Windows path", patch(r"*** Delete File: D:\L2Offline\L2J_Mobius\build.xml")),
    ("mcp: names Database.ini", {"tool_name": "mcp__fs__read", "tool_input": {"path": r"server\login\config\Database.ini"}}),
    ("mcp: cloud key folder", {"tool_name": "mcp__fs__list", "tool_input": {"path": r"C:\Users\u\AppData\Local\L2SinglePlayer"}}),
    # the secret folders through the shell (guard.py, owner quiz 18.12)
    ("folder: rg over server config", bash(r"rg password server\game\config")),
    ("folder: wildcard in config", bash(r'Get-Content "D:\L2Offline\server\game\config\*"')),
    ("folder: cloud key folder", bash(r"gci $env:LOCALAPPDATA\L2SinglePlayer")),
    # owner quiz 19.12: readings, the config folder with a reading program, a search that does not read .gitignore
    ("folder: escaped quote hides nothing", bash(r'rg "pass\"word" server/game/config')),
    ("folder: path in a variable", bash("$d='server/game/config'; rg pw $d")),
    ("folder: cd into config, then rg", bash(r"cd server\game\config; rg x .")),
    ("folder: gci config | sls", bash(r"gci server\game\config | sls x")),
    ("folder: heredoc fed to bash", bash("bash <<'X'\nrg pass server/login/config\nX")),
    ("unignored: grep -r . in workdir root", bash("grep -rn pass .", workdir=ROOT_WIN)),
    ("unignored: grep -r . in event cwd root", bash("grep -rn pass .", cwd=ROOT_WIN)),
    ("unignored: relative workdir . under cwd root", bash("grep -rn pass .", workdir=".", cwd=ROOT_WIN)),
    ("unignored: grep -r, folder unknown", bash("grep -rn pass .")),
    ("unignored: gci -r | sls", bash("gci -r | Select-String pass", cwd=ROOT_WIN)),
    ("unignored: rg -uu", bash("rg -uu pass", cwd=ROOT_WIN)),
    ("cloud key: LOCALAPPDATA + name mask", bash(r"ls $env:LOCALAPPDATA\L2Single*")),
    ("cloud key: LOCALAPPDATA + key mask", bash("gci $env:LOCALAPPDATA -r -filter cloud_key*")),
    ("ask->deny: powershell -e", bash("powershell -e AAAA")),
    ("ask->deny: pwsh -ec", bash("pwsh -NoProfile -ec AAAA")),
    ("ask->deny: wrapped -enc", bash("cmd /c powershell -enc AAAA")),
    # owner quiz 5, 19.12: the shell of a Codex call is unseen by the hook - every reading of the line counts. The accepted
    # price: an apostrophe or ';' read by cmd denies lines that Claude Code allows in its own shell (test_guard.py)
    ("readings: cmd reading of an apostrophe (moved from test_guard.py)", bash(r"findstr it's & rg pass server\game\config")),
    ("readings: 'a|b' split by the cmd reading, from the root", bash("grep -rn 'a|b' src", cwd=ROOT_WIN)),
    ("readings: ';' is no separator for cmd", bash('grep -n "^x" .gitignore; ls server/game', cwd=ROOT_WIN)),
    # owner quiz 5, 19.12: the working folder of the call (event cwd = workdir of exec_command, live 19.12) inside server/
    ("cwd: event cwd in server config, type *.ini", bash("type *.ini", cwd=ROOT_WIN + r"\server\game\config")),
    ("cwd: workdir in server config, cat *", bash("cat *", workdir=ROOT_WIN + r"\server\game\config")),
    ("cwd: relative workdir server\\game under the root", bash("Get-Content log/x.log", workdir=r"server\game", cwd=ROOT_WIN)),
    ("cwd: cd to the root in the same line", bash(f"cd {ROOT_WIN}; type README.md", cwd=ROOT_WIN + r"\server\login\config")),
    # review 3, findings 4 and 5: a reader anywhere after gci -r; git grep that walks the ignored files
    ("unignored: gci -r | % { gc $_ }", bash("gci -r -File | % { gc $_ }", cwd=ROOT_WIN)),
    ("unignored: gci -r -Filter | % { gc $_.FullName }", bash("gci -r -Filter *.ini | % { gc $_.FullName }", cwd=ROOT_WIN)),
    ("unignored: git grep --no-index", bash("git grep --no-index x", cwd=ROOT_WIN)),
    ("unignored: git grep --no-exclude-standard", bash("git grep --untracked --no-exclude-standard x", cwd=ROOT_WIN)),
    # review 4: a nested reader, a .. path from a folder inside server/, brace expansion, ANSI-C quotes, more readers
    ("nested: % { gc $_ } in the config folder", bash("gci | % { gc $_ }", cwd=ROOT_WIN + r"\server\game\config")),
    ("nested: timeout 20 grep -rn over config", bash("timeout 20 grep -rn pass server/game/config", cwd=ROOT_WIN)),
    ("nested: sls Port (gci -r -File)", bash("sls Port (gci -r -File)", cwd=ROOT_WIN)),
    ("parent: cat ../config/*.ini from data", bash("cat ../config/*.ini", cwd=ROOT_WIN + r"\server\game\data")),
    ("braces: rg over server/{login,game}/config", bash("rg -n Port server/{login,game}/config", cwd=ROOT_WIN)),
    ("ansi-c: grep $'server/game/config'", bash("grep -rn pass $'server/game/config'", cwd=ROOT_WIN)),
    ("readers: rsync of the config folder", bash("rsync -a server/game/config/ /tmp/cfg", cwd=ROOT_WIN)),
]

# An interactive shell or interpreter: write_stdin into it is never seen by the hook (owner quiz 18.12)
INTERACTIVE = [
    "cmd", "cmd /q", "cmd.exe /d /q", "cmd /k echo hi", "powershell", "powershell -NoProfile", "pwsh -NoExit -Command dir",
    "powershell -Command -", "bash", "bash -i", "sh -s", "python", "python -i script.py", "py -", "node", "mysql -u root",
    "cmd /c cmd /q", "git status && cmd", r'"C:\Windows\System32\cmd.exe"',
    # beyond the quiz list: wrappers, launchers, other interpreters and clients
    r"& C:\Windows\System32\cmd.exe /a", "call cmd", "cmd //k", "powershell -NoProfile -ExecutionPolicy Bypass",
    "pwsh -File -", 'powershell -NoProfile -Command "Get-Date; cmd"', "bash -c python", "wsl", "wsl -d Ubuntu",
    "wsl -e bash", "python3", "python3.12 -u", "py -3", "py -V:3.12", "python -X utf8", "python -", "node -i",
    "node --interactive -e 1", "perl", "ruby -w", "irb", "ipython", "mariadb --user=root",
    "psql -h localhost -U postgres", "sqlite3 data.db", "ssh host", "telnet localhost 3306", "ftp example.org",
    "nslookup", "nslookup - 8.8.8.8", "netsh", "netsh -c interface", "python -c 1; python", "cmd /c \"python\"",
    # owner quiz 19.12: every reading of the line (an escaped quote, an apostrophe in cmd, a caret)
    r'echo "x\"" ; cmd /q', 'echo "x`"" ; cmd /q', "echo it's & cmd /q", 'echo ^" & cmd /q', "python - | more",
    # %COMSPEC% is cmd
    "%comspec%", "%COMSPEC% /q", "$env:ComSpec", "& ${env:ComSpec} /k", "bash -c '$COMSPEC'",
    # launchers that keep the console: start /b, Start-Process -NoNewWindow, conhost, env
    "start /b cmd", "start /b", 'start "" /b cmd', "start /b /wait python", "cmd /c start /b cmd", "start -NoNewWindow cmd",
    "Start-Process cmd -NoNewWindow", "Start-Process -FilePath powershell -NoNewWindow -Wait", "conhost cmd",
    "conhost --headless cmd", "conhost --headless", "env cmd", "env FOO=1 BAR=2 bash", 'env -S "cmd /q"',
    # jshell without a script, jrunscript without -e / -f
    "jshell", "jshell --class-path build", "jrunscript", "jrunscript -cp x",
    # a line after a heredoc is a command again
    "bash <<'X'\nls\nX\ncmd",
]

# Ordinary commands of the project: a direct command, a script, a command after -c / -Command / /c
NOT_INTERACTIVE = [
    "cmd /c git status", 'cmd /d /s /c "python x.py"', r"powershell -NoProfile -ExecutionPolicy Bypass -File setup\x.ps1",
    'powershell -NoProfile -Command "Get-Date"', "pwsh -c dir", 'bash -c "ls"', "bash tools/x.sh",
    "python tools/litany/agents_check.py", 'python -c "print(1)"', "python -m pytest", "node --check a.js", "node a.js",
    "py -3 x.py", "git --version", "findstr x file.txt",
    # beyond the quiz list: the commands of AGENTS.md / CLAUDE.md and other non-interactive forms
    r"python tools\litany\agents_check.py --stamp", "python -I -B .codex/hooks/test_codex_guard.py", "python --version",
    "python -X utf8 x.py", "python3 -m venv .venv", "py --list", r"tools\jdk-27+35\bin\java.exe -version",
    r"'' | powershell -NoProfile -ExecutionPolicy Bypass -File setup\09_build_bots.ps1",
    r"powershell -ExecutionPolicy:Bypass -File tools\aggro_test\run.ps1", r"powershell tools\x.ps1",
    r"cmd //c tools\x.bat", "cmd /C dir", "node -e 1", "node --input-type module a.mjs", "perl -pi -e s/a/b/ x.txt",
    "ruby -e 1", 'mysql -u root -e "select 1"', "mariadb --execute=x", "psql -c x", 'sqlite3 data.db "select 1"',
    "ssh host uptime", "nslookup example.org", "netsh interface show interface", "wsl --list", "wsl ls -la",
    "bash -o pipefail -c ls", "python x.py > out.txt 2>&1", "python x.py -i", "where python", "Get-Command python",
    'git commit -m "docs: python and cmd"', "sh -e tools/x.sh",
    # owner quiz 19.12: stdin is not the terminal - a pipe, < file, a heredoc, a here-string: the shell ends at EOF
    "Get-Content x.py | python", "Get-Content x.py | python -", "echo x | cmd", "echo dir | cmd /q", "echo x | cmd /c cmd /q",
    "python - <<'X'\nprint(1)\nX", "mysql db < dump.sql", "cmd < script.txt", 'python <<< "print(1)"',
    "git commit -F - <<'X'\nssh\npython\ncmd\nX", "git commit -F - <<-X\n\tcmd\n\tX", "@'\nssh\npython\n'@ | Set-Content x.txt",
    '$m = @"\ncmd\n"@', "bash <<'X'\ncmd /q\nX", "@'\ncmd\n'@ | powershell -NoProfile -Command -",
    # a new window is out of write_stdin's reach; launchers of a non-interactive program
    "start cmd", "Start-Process cmd", "Start-Process powershell -ArgumentList '-NoExit'", "start /b python x.py",
    "env FOO=1 python x.py", "env", "conhost --headless python x.py", "jshell x.jsh", "jrunscript -e 1",
    # the commands of the project (no false denials)
    r"python tools\litany\agents_check.py", r"powershell -NoProfile -ExecutionPolicy Bypass -File setup\09_build_bots.ps1",
    "cmd /c dir", r"tools\jdk-27+35\bin\java.exe -cp build Foo", "git status", "git diff --stat 2>&1 | head",
    r'python -c "import json; print(json.dumps({\"a\": 1}))"', r"rg -n onLogin src\aibots", "grep -rn AiBot src/aibots",
    "grep -rn AiBot server/game/data/aibots", "git grep foo", "grep -e x file.txt",
]
INTERACTIVE_CASES = [(f"interactive: {line}", bash(line)) for line in INTERACTIVE]
DIRECT_CASES = [(f"direct: {line}", bash(line)) for line in NOT_INTERACTIVE]

ALLOW = [
    ("git status", bash("git status --short")),
    ("Cyrillic search", bash('Select-String -Path docs\\STATUS.md -Pattern "Проверенные API"')),
    ("read rules", bash(r"Get-Content .claude\rules\litany.md")),
    ("hash the jars", bash(r"Get-FileHash server\libs\GameServer.jar, server\libs\LoginServer.jar")),
    ("list processes", bash("Get-Process java, llama-server -ErrorAction SilentlyContinue")),
    ("layer self-test", bash("python .claude/hooks/test_guard.py")),
    ("step 09 build", bash("'' | powershell -NoProfile -ExecutionPolicy Bypass -File setup\\09_build_bots.ps1")),
    ("patch: module file", patch("*** Update File: src/aibots/AiFarm.java")),
    ("patch: docs with Cyrillic", patch("*** Add File: docs/litany/заметка.md", body="+Запуск: НЕ ПРОВЕРЕНО\n")),
    ("patch: two module files", patch("*** Update File: src/aibots/AiA.java", "*** Add File: tools/x_test/XTest.java")),
    ("mcp: benign", {"tool_name": "mcp__docs__search", "tool_input": {"query": "hooks PreToolUse"}}),
    ("unknown tool: benign", {"tool_name": "view_image", "tool_input": {"path": "backup/x.png"}}),
    # owner quiz 19.12: a narrower root, a workdir below the root, a named file in the config folder, the cloud name as text
    ("grep -r in workdir src", bash("grep -rn pass .", workdir=ROOT_WIN + r"\src")),
    ("grep -r in relative workdir src", bash("grep -rn pass .", workdir="src", cwd=ROOT_WIN)),
    ("grep -r over src", bash("grep -rn AiBot src/aibots", cwd=ROOT_WIN)),
    ("rg over the root", bash("rg -n onLogin .", cwd=ROOT_WIN)),
    ("named file in config", bash(r"type server\game\config\Player.ini")),
    ("list config", bash(r"ls server\game\config")),
    ("cloud name as git text", bash("git log --grep L2SinglePlayer > /d/home/u/AppData/Local/Temp/out.txt")),
    ("heredoc commit body", bash("git commit -F - <<'X'\nssh access was fixed\ncat server/game/config\nX")),
    # owner quiz 5, 19.12: the neighbours of the denials above
    ("cwd: the root, type README.md", bash("type README.md", cwd=ROOT_WIN)),
    ("cwd: server\\game\\log, cat x.log", bash("cat x.log", cwd=ROOT_WIN + r"\server\game\log")),
    ("cwd: list the config folder", bash("ls", workdir=ROOT_WIN + r"\server\game\config")),
    ("readings: double quotes keep 'a|b' whole in every reading", bash('grep -rn "a|b" src', cwd=ROOT_WIN)),
    ("gci -r src | % { gc $_ }", bash("gci -r src | % { gc $_ }", cwd=ROOT_WIN)),
    ("git grep --no-index --exclude-standard", bash("git grep --no-index --exclude-standard x", cwd=ROOT_WIN)),
    # review 4: the neighbours of the denials above
    ("nested: gci src | % { gc $_ }", bash("gci src | % { gc $_ }", cwd=ROOT_WIN)),
    ("nested: timeout 5 cat README.md", bash("timeout 5 cat README.md", cwd=ROOT_WIN)),
    ("parent: cat ../log/x.log from data", bash("cat ../log/x.log", cwd=ROOT_WIN + r"\server\game\data")),
    ("braces: grep over src/{aibots,datapack}", bash("grep -rn x src/{aibots,datapack}", cwd=ROOT_WIN)),
    ("ansi-c: grep $'src'", bash("grep -rn x $'src'", cwd=ROOT_WIN)),
]


def run(script, payload: bytes, extra_args=()):
    done = subprocess.run([sys.executable, *extra_args, str(script)], input=payload, capture_output=True, timeout=30)
    return done.returncode, done.stdout.decode("utf-8", "replace"), done.stderr.decode("utf-8", "replace")


def decision(stdout: str):
    if not stdout.strip():
        return "allow", ""
    out = json.loads(stdout)["hookSpecificOutput"]
    return out["permissionDecision"], out["permissionDecisionReason"]


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")
    failed = []
    count = 0
    cases = ([(name, event, "deny") for name, event in DENY + INTERACTIVE_CASES]
             + [(name, event, "allow") for name, event in ALLOW + DIRECT_CASES])
    for name, event, want in cases:
        count += 1
        code, out, err = run(GUARD, json.dumps(event, ensure_ascii=False).encode("utf-8"))
        try:
            got, reason = decision(out)
        except Exception as error:
            failed.append(f"{name}: unreadable answer {out!r} ({type(error).__name__})")
            continue
        if code != 0 or got != want:
            failed.append(f"{name}: want {want}, got {got} (exit {code}) {reason} {err.strip()}")
        elif name.startswith("ask->deny") and "Codex cannot ask the owner" not in reason:
            failed.append(f"{name}: an 'ask' of guard.py came back without the ask prefix: {reason}")
        elif name.startswith("interactive:") and "write_stdin" not in reason:
            failed.append(f"{name}: denied, but not as an interactive shell: {reason}")
        elif "failed inside its check" in reason or "could not read" in reason:
            failed.append(f"{name}: denied by the fail-closed net, not by a rule: {reason}")

    for name, payload in [("bad JSON", b"{not json"), ("no tool_name", b"{}"), ("tool_input is a list", b'{"tool_name":"Bash","tool_input":[1]}'),
                          ("BOM + Cyrillic", "\ufeff".encode() + json.dumps(bash("cat 'Папка/.env'"), ensure_ascii=False).encode())]:
        count += 1
        code, out, _ = run(GUARD, payload)
        got = decision(out)[0] if out.strip() else "allow"
        if got != "deny":
            failed.append(f"fail-closed on {name}: got {got}")

    count += 1  # a crash inside the check must deny, not let the call through
    crash = ("import sys, runpy; sys.dont_write_bytecode = True; sys.argv = [sys.argv[1]]; sys.path.insert(0, r'%s');"
             "import guard; guard.check_command = lambda *_: 1 / 0;"
             "runpy.run_path(sys.argv[0], run_name='__main__')") % (ROOT / ".claude" / "hooks")
    done = subprocess.run([sys.executable, "-c", crash, str(GUARD)], input=json.dumps(bash("git status")).encode(),
                          capture_output=True, timeout=30)
    try:
        got, reason = decision(done.stdout.decode("utf-8", "replace"))
    except Exception:
        got, reason = "unreadable", done.stdout
    if got != "deny" or "failed inside its check" not in reason:
        failed.append(f"crash inside the check: got {got} {reason}")

    count += 1  # guard.py does not load: exit 2 + reason on stderr (exit 1 or no output would let the call through)
    temp = Path(tempfile.mkdtemp(prefix="codex_guard_test_"))
    try:
        lone = temp / ".codex" / "hooks" / "codex_guard.py"  # the same layout, but no .claude/hooks/guard.py
        lone.parent.mkdir(parents=True)
        shutil.copyfile(GUARD, lone)
        code, out, err = run(lone, json.dumps(bash("git status")).encode())
        if code != 2 or not err.strip() or "guard.py" not in err or out.strip():
            failed.append(f"guard.py missing: want exit 2 + reason on stderr, got exit {code}, stdout {out[:200]!r}, stderr {err[:300]!r}")
    finally:
        shutil.rmtree(temp, ignore_errors=True)

    count += 1  # a check that hangs: the watchdog ends it as exit 2 before the hook timeout of Codex
    hang = ("import sys, time, importlib.util; sys.dont_write_bytecode = True; sys.path.insert(0, r'%s');"
            "import guard; guard.check_command = lambda *_: time.sleep(60);"
            "spec = importlib.util.spec_from_file_location('codex_guard', sys.argv[1]);"
            "module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module);"
            "module.WATCHDOG_SECONDS = 1.0; module.main()") % (ROOT / ".claude" / "hooks")
    started = time.monotonic()
    done = subprocess.run([sys.executable, "-c", hang, str(GUARD)], input=json.dumps(bash("git status")).encode(),
                          capture_output=True, timeout=30)
    took = time.monotonic() - started
    err = done.stderr.decode("utf-8", "replace")
    if done.returncode != 2 or "watchdog" not in err or done.stdout.strip() or took > 20:
        failed.append(f"watchdog: want exit 2 + 'watchdog' on stderr within 20 s, got exit {done.returncode} after {took:.1f} s,"
                      f" stdout {done.stdout[:200]!r}, stderr {err[:300]!r}")

    count += 1  # the start text is one JSON object: plain text starting with "[" is dropped by Codex as broken JSON
    code, out, err = run(START, b'{"hook_event_name":"SessionStart","source":"startup"}')
    try:
        answer = json.loads(out)["hookSpecificOutput"]
        event_name, context = answer["hookEventName"], answer["additionalContext"]
    except Exception as error:
        event_name, context = f"unreadable ({type(error).__name__}): {out[:200]!r}", ""
    rules_first = (ROOT / ".claude" / "rules" / "litany.md").read_bytes().decode("utf-8-sig").splitlines()[0].strip()
    needs = ["[litany] L2SinglePlayer", "[codex] guard:", "[codex] before any action", rules_first,
             "===== end of .claude/rules/litany.md ====="]
    missing = [n for n in needs if n not in context]
    if event_name != "SessionStart":
        missing.append(f"hookEventName SessionStart (got {event_name})")
    if not any(line.startswith("[codex]") and ("is in line with" in line or "WARNING: changed after" in line)
               for line in context.splitlines()):  # the stamp was read (in line or stale), not "freshness unknown"
        missing.append("[codex] freshness line from agents_check.stale_sources()")
    if code != 0 or missing:
        failed.append(f"session start: exit {code}, missing {missing} {err.strip()[:300]}")

    for line in failed:
        print(f"FAIL {line}")
    print(f"CODEX GUARD TEST {'FAILED' if failed else 'ALL OK'} ({count} cases: deny {len(DENY)}, interactive"
          f" {len(INTERACTIVE_CASES)}, allow {len(ALLOW)}, direct {len(DIRECT_CASES)}, fail-closed 5, guard missing 1,"
          f" watchdog 1, session start 1; failed {len(failed)})")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
