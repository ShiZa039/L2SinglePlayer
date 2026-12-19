"""Check of the Codex entry of the litany layer (docs/litany/ADR-0080-codex-entry.md).

  python tools/litany/agents_check.py           check; exit 0 = all ok, 1 = a problem (printed), 2 = bad arguments
  python tools/litany/agents_check.py --stamp   AGENTS.md was brought in line with CLAUDE.md and .claude/rules/litany.md:
                                                write their hashes into its stamp line, then check

What it checks:
  - AGENTS.md fits the Codex budget: project_doc_max_bytes is 32 KiB by default and the global ~/.codex/AGENTS.md shares it,
    so the limit here is BUDGET_BYTES; a file over it is cut by Codex without a word (gotcha-two-agent-configs, the digest);
  - the stamp line of AGENTS.md matches CLAUDE.md and .claude/rules/litany.md (LF-normalised SHA-256): a source changed after
    the digest was written = the digest may be stale - re-read the changed rules, bring AGENTS.md in line, --stamp;
  - every project path AGENTS.md names in backticks exists (a renamed file would send Codex nowhere);
  - .codex/hooks.json parses, has SessionStart and a PreToolUse that fires on Bash and apply_patch, and its commands name
    scripts that exist (quoted or not: the PreToolUse command names its script inside the cmd wrapper);
  - every SessionStart handler has "additionalContextLimit": 0 - without it Codex cuts the start text at about 2 500 tokens and
    drops its middle (live probe 18.12, Codex 0.179);
  - the commands have exactly one form, nothing added (an option before the script, an argument after it, another
    interpreter would pass a looser check and guard nothing):
      PreToolUse    cmd /d /s /c "python <ROOT>/.codex/hooks/codex_guard.py || (echo <reason> 1>&2 & exit /b 2)"
      SessionStart  python "<ROOT>/.codex/hooks/codex_session_start.py"
    (python, python.exe or py; the path absolute and resolving to the script of the project). The PreToolUse wrapper is
    needed because a hook that fails (no Python, exit 1, a timeout) lets the call through in Codex, only a JSON deny or exit 2
    WITH a reason on stderr blocks (exit 2 with an empty stderr is "failed" and the call runs), and Codex does not start hook
    commands through cmd itself (live probe 18.12). The behaviour in a real Codex: python tools/litany/codex_probe.py.
"""
import hashlib
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
AGENTS = ROOT / "AGENTS.md"
HOOKS = ROOT / ".codex" / "hooks.json"
SOURCES = ("CLAUDE.md", ".claude/rules/litany.md")
BUDGET_BYTES = 28 * 1024  # bytes of UTF-8 on disk (CRLF); Codex default 32 KiB minus room for a global AGENTS.md
STAMP_RE = re.compile(r"<!-- agents-sync: (.*?) -->")
PATH_RE = re.compile(r"`((?:\.claude|\.codex|docs|tools|setup|src|kb|llm|run|server)[\\/][^`*<>|\s]+)`")
SCRIPT_RE = re.compile(r'"([^"]+?\.py)"|([^\s"]+?\.py)(?=[\s"]|$)')  # a quoted path or a bare one (inside the cmd wrapper)
INTERPRETER = r"(?:python|python\.exe|py)"
# The one allowed form of each command (fullmatch); group 1 - the script path. The reason has no cmd metacharacters.
HOOK_FORMS = {
    "PreToolUse": (re.compile(r'cmd /d /s /c "' + INTERPRETER + r' ([^\s"]+) \|\| \(echo ([^"&|<>()^%!\r\n]*[^"&|<>()^%!\s]) 1>&2'
                              r' & exit /b 2\)"'), "codex_guard.py",
                   'cmd /d /s /c "python <ROOT>/.codex/hooks/codex_guard.py || (echo <reason> 1>&2 & exit /b 2)"'),
    "SessionStart": (re.compile(INTERPRETER + r' "([^"]+)"'), "codex_session_start.py",
                     'python "<ROOT>/.codex/hooks/codex_session_start.py"')}


def lf_sha(path: Path) -> str:
    return hashlib.sha256(path.read_bytes().replace(b"\r\n", b"\n")).hexdigest()[:16]


def stamp_text() -> str:
    return " ".join(f"{name}={lf_sha(ROOT / name)}" for name in SOURCES)


def stamped(agents_text: str) -> dict[str, str]:
    match = STAMP_RE.search(agents_text)
    if not match:
        return {}
    return dict(part.split("=", 1) for part in match.group(1).split() if "=" in part)


def stale_sources() -> list[str]:
    """Sources whose hash differs from the stamp of AGENTS.md (all of them when there is no stamp)."""
    marks = stamped(AGENTS.read_bytes().decode("utf-8-sig"))
    return [name for name in SOURCES if marks.get(name) != lf_sha(ROOT / name)]


def write_stamp() -> None:
    raw = AGENTS.read_bytes().decode("utf-8-sig")
    line = f"<!-- agents-sync: {stamp_text()} -->"
    if not STAMP_RE.search(raw):
        raise SystemExit("agents_check: AGENTS.md has no stamp line '<!-- agents-sync: ... -->' to update")
    AGENTS.write_bytes(STAMP_RE.sub(lambda _: line, raw, count=1).encode("utf-8"))
    print(f"stamp written: {line}")


def form_problem(event: str, command: str) -> str:
    """'' when the command of the event has its one allowed form (HOOK_FORMS) and runs the project's own script."""
    if event not in HOOK_FORMS:
        return ""
    form, script, shape = HOOK_FORMS[event]
    match = form.fullmatch(command)
    own = (ROOT / ".codex" / "hooks" / script).resolve()
    if match and Path(match.group(1)).is_absolute() and Path(match.group(1)).resolve() == own:
        return ""
    return (f".codex/hooks.json: {event} command is not exactly {shape} ({own}): {command!r}"
            + (" - a guard that fails or is bypassed would let the call through" if event == "PreToolUse" else ""))


def hook_problems(event: str, hook: dict) -> tuple[int, list[str]]:
    """(checks, problems) of one handler: an existing script, the one form of the command, the start text limit."""
    command = str(hook.get("command", ""))
    scripts = [quoted or bare for quoted, bare in SCRIPT_RE.findall(command)]
    problems = []
    if not scripts or not all(Path(script).is_file() for script in scripts):
        problems.append(f".codex/hooks.json: {event} command names no existing script: {command!r}")
    problems += [problem for problem in [form_problem(event, command)] if problem]
    if event == "SessionStart":
        limit = hook.get("additionalContextLimit")
        if type(limit) is not int or limit != 0:  # type check: JSON false would pass "== 0"
            problems.append(f".codex/hooks.json: SessionStart handler without \"additionalContextLimit\": 0 (got {limit!r})"
                            " - Codex would cut the middle of the start text")
    return 2 + (event == "SessionStart"), problems


def check_hooks(problems: list[str]) -> int:
    try:
        hooks = json.loads(HOOKS.read_bytes().decode("utf-8-sig"))["hooks"]
    except Exception as error:
        problems.append(f".codex/hooks.json does not parse ({type(error).__name__})")
        return 1
    checked = 1
    for event in ("SessionStart", "PreToolUse"):
        checked += 1
        if not hooks.get(event):
            problems.append(f".codex/hooks.json has no {event}")
    for group in hooks.get("PreToolUse", []):
        matcher = group.get("matcher") or ""
        for tool, names in (("Bash", ("Bash",)), ("apply_patch", ("apply_patch", "Edit", "Write"))):  # Edit / Write alias apply_patch
            checked += 1
            if matcher not in ("", "*") and not any(re.search(matcher, name) for name in names):
                problems.append(f".codex/hooks.json: PreToolUse matcher {matcher!r} does not fire on {tool}")
    for event, groups in hooks.items():
        for group in groups:
            for hook in group.get("hooks", []):
                count, found = hook_problems(event, hook)
                checked += count
                problems += found
    return checked


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")
    args = sys.argv[1:]
    if args not in ([], ["--stamp"]):
        print(__doc__)
        sys.exit(2)
    if args == ["--stamp"]:
        write_stamp()
    problems: list[str] = []
    raw = AGENTS.read_bytes()
    checked = 1
    if len(raw) > BUDGET_BYTES:
        problems.append(f"AGENTS.md is {len(raw)} bytes, over the budget {BUDGET_BYTES} - Codex would cut the rest silently")
    text = raw.decode("utf-8-sig")
    for name in stale_sources():
        problems.append(f"{name} changed after the AGENTS.md sync - re-read it, bring AGENTS.md in line, then --stamp")
    checked += len(SOURCES)
    paths = sorted(set(PATH_RE.findall(text)))
    for rel in paths:
        if not (ROOT / rel.replace("\\", "/").rstrip("/.,")).exists():
            problems.append(f"AGENTS.md names a path that does not exist: {rel}")
    checked += len(paths)
    checked += check_hooks(problems)
    for problem in problems:
        print(f"FAIL {problem}")
    if problems:
        print(f"AGENTS CHECK FAILED ({len(problems)} of {checked} checks; AGENTS.md {len(raw)} bytes, paths {len(paths)})")
        sys.exit(1)
    print(f"AGENTS CHECK OK ({checked} checks; AGENTS.md {len(raw)} of {BUDGET_BYTES} bytes, paths {len(paths)})")


if __name__ == "__main__":
    main()
