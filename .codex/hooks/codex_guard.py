"""PreToolUse guard of the litany layer for Codex (docs/litany/ADR-0080-codex-entry.md): the rules of .claude/hooks/guard.py.

Codex (0.178, docs read 18.12) reports shell commands as "Bash" with tool_input.command a string, file edits as "apply_patch"
with the patch text in tool_input.command (the paths are in its "*** Add/Update/Delete File:" and "*** Move to:" headers), MCP
tools as "mcp__<server>__<tool>". Codex has no "ask": such an answer marks the hook as failed and the call goes on - so every
"ask" of guard.py is a "deny" here (owner quiz 18.12): the owner runs such a command himself.
The rules live only in guard.py; this file maps the input and the answer. Fail-closed like guard.py; self-test:
.codex/hooks/test_codex_guard.py.
"""
import json
import re
import sys
from pathlib import Path

sys.dont_write_bytecode = True  # no __pycache__ beside the Claude guard
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / ".claude" / "hooks"))
import guard  # noqa: E402 - the path above first

SHELL_TOOLS = ("Bash", "shell", "local_shell", "exec_command", "unified_exec")  # Bash per the docs; the rest - older names
PATCH_PATH = re.compile(r"^\*\*\* (?:Add|Update|Delete) File: (.+?)\s*$|^\*\*\* Move to: (.+?)\s*$", re.M)
ASK_PREFIX = ("Codex cannot ask the owner (an 'ask' answer would let the call through), so this call is denied. Do not retry it"
              " and do not work around it: stop and give the owner the exact command - he runs it himself. Guard: ")


class Decision(Exception):
    """An answer of a guard.py check (it calls answer(), which here ends the check instead of the process)."""


def capture(decision: str, reason: str) -> None:
    raise Decision(decision, reason)


guard.answer = capture


def deny(reason: str) -> None:
    payload = {"hookSpecificOutput": {"hookEventName": "PreToolUse", "permissionDecision": "deny", "permissionDecisionReason": reason}}
    sys.stdout.buffer.write(json.dumps(payload, ensure_ascii=False).encode("utf-8"))
    sys.exit(0)


def command_text(tool_input: dict) -> str:
    command = tool_input.get("command")
    if isinstance(command, list):  # an argv list (older shell tool) - checked as one line
        return " ".join(str(part) for part in command)
    return str(command or tool_input.get("cmd") or "")


def check_patch(tool_input: dict) -> None:
    text = str(tool_input.get("command") or tool_input.get("patch") or tool_input.get("input") or "")
    paths = [first or second for first, second in PATCH_PATH.findall(text)]
    if not paths:
        deny("codex_guard.py found no file header in the patch (*** Add/Update/Delete File:) - a patch it cannot read is not allowed.")
    for path in paths:
        guard.check_path_tool("Edit", {"file_path": path})


def strings(value) -> list[str]:
    if isinstance(value, str):
        return [value]
    if isinstance(value, dict):
        value = list(value.values())
    if isinstance(value, list):
        return [text for item in value for text in strings(item)]
    return []


def check_other(tool_input: dict) -> None:
    """MCP and unknown tools: only the secret names, value by value (their text is free, the dangerous-command patterns would misfire)."""
    for text in strings(tool_input):
        value = re.sub(r"/+", "/", guard.norm(text).strip())
        if guard.SECRET_IN_COMMAND.search(value) or guard.SECRET_PATH.search(value) or guard.CLOUD_KEY_DIR.search(value):
            deny("The tool input names a secret file or the cloud key folder (CLAUDE.md 4a.1) - never opened.")


def main() -> None:
    try:
        event = json.loads(sys.stdin.buffer.read().decode("utf-8-sig"))  # bytes, UTF-8 (gotcha-hook-stdin-locale)
        tool = str(event["tool_name"])
        tool_input = event.get("tool_input") or {}
        if not isinstance(tool_input, dict):
            raise ValueError("tool_input is not an object")
    except Exception as error:
        deny(f"codex_guard.py could not read the hook input ({type(error).__name__}); run python .codex/hooks/test_codex_guard.py.")
    try:
        if tool in SHELL_TOOLS:
            guard.check_command({"command": command_text(tool_input)})
        elif tool == "apply_patch":
            check_patch(tool_input)
        else:
            check_other(tool_input)
    except Decision as decision:
        kind, reason = decision.args
        deny(ASK_PREFIX + reason if kind == "ask" else reason)
    except Exception as error:
        deny(f"codex_guard.py failed inside its check ({type(error).__name__}); run python .codex/hooks/test_codex_guard.py.")


if __name__ == "__main__":
    main()
