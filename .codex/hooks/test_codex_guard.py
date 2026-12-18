"""Self-test of the Codex hooks of the litany layer (docs/litany/ADR-0080-codex-entry.md).

  python .codex/hooks/test_codex_guard.py

Runs codex_guard.py the way Codex does (event JSON on stdin as UTF-8 bytes, answer on stdout) on Codex-shaped inputs:
"Bash" with a string command, "apply_patch" with the patch in tool_input.command, MCP names. Every "ask" of guard.py must
come back as "deny" with the ask prefix (Codex has no "ask"). Then a crash inside the check (fail-closed) and the session
start hook (the [litany] and [codex] lines and the full text of the layer rules). Exit 0 = all ok.
"""
import json
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
GUARD = HERE / "codex_guard.py"
START = HERE / "codex_session_start.py"


def bash(command):
    return {"tool_name": "Bash", "tool_input": {"command": command}}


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
]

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
    for name, event in DENY + ALLOW:
        count += 1
        want = "deny" if (name, event) in DENY else "allow"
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

    for name, payload in [("bad JSON", b"{not json"), ("no tool_name", b"{}"), ("tool_input is a list", b'{"tool_name":"Bash","tool_input":[1]}'),
                          ("BOM + Cyrillic", "\ufeff".encode() + json.dumps(bash("cat 'Папка/.env'"), ensure_ascii=False).encode())]:
        count += 1
        code, out, _ = run(GUARD, payload)
        got = decision(out)[0] if out.strip() else "allow"
        if got != "deny":
            failed.append(f"fail-closed on {name}: got {got}")

    count += 1  # a crash inside the check must deny, not let the call through
    crash = ("import sys, runpy; sys.dont_write_bytecode = True; sys.argv = [sys.argv[1]]; sys.path.insert(0, r'%s');"
             "import guard; guard.check_command = lambda _: 1 / 0;"
             "runpy.run_path(sys.argv[0], run_name='__main__')") % (ROOT / ".claude" / "hooks")
    done = subprocess.run([sys.executable, "-c", crash, str(GUARD)], input=json.dumps(bash("git status")).encode(),
                          capture_output=True, timeout=30)
    try:
        got, reason = decision(done.stdout.decode("utf-8", "replace"))
    except Exception:
        got, reason = "unreadable", done.stdout
    if got != "deny" or "failed inside its check" not in reason:
        failed.append(f"crash inside the check: got {got} {reason}")

    count += 1
    code, out, err = run(START, b'{"hook_event_name":"SessionStart","source":"startup"}')
    rules_first = (ROOT / ".claude" / "rules" / "litany.md").read_bytes().decode("utf-8-sig").splitlines()[0].strip()
    needs = ["[litany] L2SinglePlayer", "[codex] guard:", "[codex] before any action", rules_first,
             "===== end of .claude/rules/litany.md ====="]
    missing = [n for n in needs if n not in out]
    if not any(line.startswith("[codex]") and ("is in line with" in line or "WARNING: changed after" in line)
               for line in out.splitlines()):  # the stamp was read (in line or stale), not "freshness unknown"
        missing.append("[codex] freshness line from agents_check.stale_sources()")
    if code != 0 or missing:
        failed.append(f"session start: exit {code}, missing {missing} {err.strip()[:300]}")

    for line in failed:
        print(f"FAIL {line}")
    print(f"CODEX GUARD TEST {'FAILED' if failed else 'ALL OK'} ({count} cases: deny {len(DENY)}, allow {len(ALLOW)},"
          f" fail-closed 5, session start 1; failed {len(failed)})")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
