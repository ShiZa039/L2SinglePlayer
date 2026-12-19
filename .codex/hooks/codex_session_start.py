"""SessionStart hook of the litany layer for Codex (docs/litany/ADR-0080-codex-entry.md).

Builds the text the model gets at the start of a Codex session: the lines of .claude/hooks/session_start.py ("[litany] ..."),
the "[codex]" lines (guard, entry, freshness of AGENTS.md against CLAUDE.md and the layer rules) and the full text of
.claude/rules/litany.md, so the layer rules reach the model even when it does not open the file.

The text goes out as ONE JSON object {"hookSpecificOutput": {"hookEventName": "SessionStart", "additionalContext": <text>}},
UTF-8 bytes. Plain text is not safe (live probe 18.12, Codex 0.179): stdout that starts with "[" - and ours starts with
"[litany] ..." - is taken for JSON, fails to parse ("hook returned invalid session start JSON output") and the whole output is
dropped. The handler in .codex/hooks.json has "additionalContextLimit": 0: without it Codex cuts hook context at about 2 500
tokens and drops the middle of this text (the "Dangerous actions" and "Checks" parts of the rules); check:
python tools/litany/codex_probe.py.

No "[litany]" / "[codex]" line at the start of a Codex session = the project hooks are not trusted or not loaded (AGENTS.md,
section 0). Never fails: a broken part prints its state into the text, and the JSON is written in any case.
"""
import json
import os
import subprocess
import sys
from pathlib import Path

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "litany"))


def litany_lines() -> list[str]:
    script = ROOT / ".claude" / "hooks" / "session_start.py"
    env = dict(os.environ, CLAUDE_PROJECT_DIR=str(ROOT), PYTHONDONTWRITEBYTECODE="1")
    try:
        done = subprocess.run([sys.executable, str(script)], capture_output=True, timeout=10, env=env)
        text = done.stdout.decode("utf-8", "replace").strip()
        return text.splitlines() if text else [f"[litany] status unknown (session_start.py exit {done.returncode})"]
    except Exception as error:
        return [f"[litany] status unknown ({type(error).__name__})"]


def freshness_line() -> str:
    try:
        import agents_check  # tools/litany/agents_check.py - the same stamp rule as the layer check
        stale = agents_check.stale_sources()
    except Exception as error:
        return f"[codex] AGENTS.md freshness unknown ({type(error).__name__}) - read CLAUDE.md sections 1-6 and 8 in full"
    if not stale:
        return "[codex] AGENTS.md is in line with CLAUDE.md and .claude/rules/litany.md (stamp matches)"
    return ("[codex] WARNING: changed after the last AGENTS.md sync: " + ", ".join(stale)
            + " - their rules win over AGENTS.md; read them in full and tell the owner: python tools/litany/agents_check.py")


def context_text() -> str:
    lines = litany_lines()
    lines.append("[codex] guard: .codex/hooks/codex_guard.py = rules of .claude/hooks/guard.py, 'ask' = deny | entry: AGENTS.md"
                 " | ADR-0080")
    lines.append(freshness_line())
    lines.append("[codex] before any action: AGENTS.md section 0 - read CLAUDE.md sections 1-6 and 8 and docs/litany/HANDOFF.md,"
                 " the first answer starts with the receipt")
    rules = ROOT / ".claude" / "rules" / "litany.md"
    try:
        text = rules.read_bytes().decode("utf-8-sig").replace("\r\n", "\n").strip()
        lines += ["", "===== .claude/rules/litany.md - the layer rules, full text (they apply to Codex too) =====", text,
                  "===== end of .claude/rules/litany.md ====="]
    except Exception as error:
        lines.append(f"[codex] WARNING: .claude/rules/litany.md not read ({type(error).__name__}) - open it yourself")
    return "\n".join(lines) + "\n"


def main() -> None:
    try:
        sys.stdin.buffer.read()  # the event is not needed; read so the client never blocks on a full pipe
    except Exception:
        pass
    try:
        text = context_text()
    except Exception as error:
        text = (f"[codex] WARNING: codex_session_start.py failed while building the start text ({type(error).__name__}) - read"
                " AGENTS.md section 0, CLAUDE.md sections 1-6 and 8 and .claude/rules/litany.md yourself\n")
    payload = {"hookSpecificOutput": {"hookEventName": "SessionStart", "additionalContext": text}}
    sys.stdout.buffer.write(json.dumps(payload, ensure_ascii=False).encode("utf-8"))
    sys.stdout.buffer.flush()


if __name__ == "__main__":
    main()
