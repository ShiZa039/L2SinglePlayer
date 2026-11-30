"""SessionStart hook: prints project, root, branch and commit so a session opened outside the project root is visible.

Plain stdout becomes context for the agent. No line from this hook at session start = the session is not in the root.
"""
import os
import subprocess
import sys


def git(root: str, *args: str) -> str | None:
    """Output of a git command; None when git could not answer (not the same as an empty answer)."""
    try:
        done = subprocess.run(["git", "-C", root, *args], capture_output=True, timeout=5)
    except Exception:
        return None
    if done.returncode != 0:
        return None
    return done.stdout.decode("utf-8", "replace").strip()


def main() -> None:
    root = os.environ.get("CLAUDE_PROJECT_DIR") or os.getcwd()
    branch = git(root, "branch", "--show-current") or "unknown"
    commit = git(root, "log", "-1", "--format=%h %s") or "unknown"
    status = git(root, "status", "--porcelain")
    tree = "unknown" if status is None else ("clean" if not status else "has uncommitted changes")
    lines = [
        f"[litany] L2SinglePlayer | root: {root} | branch: {branch} | commit: {commit}",
        f"[litany] tree: {tree} | rules: .claude/rules/litany.md | layer: docs/litany/README.md",
    ]
    if branch == "main":
        lines.append("[litany] WARNING: on main - it mirrors upstream; work on a branch (docs/litany/ADR-0001-litany-triage.md).")
    if " " in root or any(ord(ch) > 127 for ch in root):
        lines.append("[litany] WARNING: project path has spaces or non-ASCII - setup scripts need a plain path (README).")
    sys.stdout.buffer.write(("\n".join(lines) + "\n").encode("utf-8"))


if __name__ == "__main__":
    main()
