r"""Live offline probe of the Codex hooks of the project (docs/litany/ADR-0080-codex-entry.md): a check of the litany layer.

  python tools/litany/codex_probe.py [--codex <path to codex.exe>]

In this file: the scenarios S0-S5, the run, the verdict and main. What they stand on (the Codex binary, the fake model, job
objects, the app-server, the base calls, the read of the owner's config.toml) - tools/litany/codex_probe_host.py.

Runs the real Codex app-server (JSON-RPC over stdio) in a Codex profile of its own (CODEX_HOME = an empty folder in the
probe's temp folder) with a fake Responses model on 127.0.0.1, and plays scripted turns in ephemeral project threads:
  S0  hooks/list in the project root (cwd with the extension's lower-case drive letter): the project SessionStart and
      PreToolUse of .codex/hooks.json are loaded, enabled, no errors (the folder is trusted for this process: -c projects).
      The OWNER's trust, from ~/.codex/config.toml: the [projects] record of this project (case and slashes do not matter)
      has trust_level "trusted"; each project hook has its current hash in hooks.state under exactly the key hooks/list gave
      (the extension's form, d:\). The same hash only under the key with the other case of the drive letter (a terminal's
      D:\) is trust for the terminal codex, not for the extension. The checks below run with trust for this process only;
  S1  the session start: the project sessionStart hook completes; the developer message of the model request has the
      [litany] / [codex] lines, no truncation mark of Codex and the whole .claude/rules/litany.md between its markers (vs
      the file: CRLF -> LF, trailing spaces cut; a mismatch prints at most 3 differing lines);
  S2  the guard in code mode: "exec" runs "git --version" (allowed - it runs) and an apply_patch that adds a file under an
      L2J_Mobius folder of the temp folder (denied by the project guard; the file is not created);
  S3  the cmd wrapper fails closed: a flag hook made from the PreToolUse command of .codex/hooks.json, (a) with a guard stub
      that exits 1 without a word, (b) with an interpreter that does not exist, (c) with a stub that crashes - "git
      --version" is blocked every time, though the project guard allows it (Codex blocks on exit 2 only with a reason on
      stderr, so the failure branch of the wrapper echoes one before exit /b 2);
  S4  no interactive shell: exec_command("cmd /q", tty) is denied by the project guard with its write_stdin reason (Codex
      never shows write_stdin to a hook), no cmd banner, nothing left running after the app-server (counted by its job
      object). Info, not a check: one key typed by write_stdin into a harmless "choice" - one project preToolUse run =
      write_stdin still not hooked (0.179), two = Codex now hooks it: review the interactive-shell rule of the guard;
  S5  the workdir reaches the guard: a harmless <temp>\server\game\config\probe.ini with a marker, exec_command("type *.ini",
      workdir = that folder) is denied by the project guard with its working-folder reason (Codex gives the workdir to the
      hook only as the event cwd - live 19.12), the marker is not in the output, the project preToolUse run is blocked.
Expected answers and statuses are the live probes of 18.12 and 19.12 (Codex 0.179). Takes about 20 seconds.

Isolation (18.12: ~/.codex snapshot - paths, sizes, times - before and after a run): every Codex process of the probe has
CODEX_HOME = <temp>\codex_home, so ~/.codex is not changed; only its config.toml is read, and only the [projects] record of
this project and hooks.state are looked at. The threads run with danger-full-access (a fresh profile has no Windows sandbox
set up); the commands are fixed by the probe. No network: the fake model, no login, plugin / app sync off. Each app-server
runs in a Windows job object that kills what it leaves. Logs, TEMP / TMP and the request bodies go into the temp folder,
removed at the end.

Verdict (last line):
  CODEX PROBE ALL OK (N checks; codex V)                          exit 0 - project and both project hooks trusted by the owner
  CODEX PROBE FAILED (k of N; codex V)                            exit 1 - also when a later step was not evaluated after
                                                                  a failed check (the reason is added to the line)
  CODEX PROBE HOOKS OK - NOT TRUSTED BY THE OWNER (N checks; ...) exit 2 - project not trusted, a hook without a record,
                                                                  with another hash or trusted for the terminal codex only
  CODEX PROBE HOOKS OK - TRUST NOT EVALUATED (<reason>) (...)     exit 3 - config.toml not found, not read, not parsed, or
                                                                  no tomllib (Python 3.10)
  CODEX PROBE NOT EVALUATED - <reason>                            exit 3 - no codex.exe, no job object, the app-server did
                                                                  not start / answer
The lines for the owner come before the verdict, each starting with "owner: ".
"""
import argparse
import itertools
import json
import os
import re
import shutil
import sys
import tempfile
import time
from pathlib import Path

from codex_probe_host import (CWD, OWNER_CONFIG, ROOT, TURN_SECONDS, AppServer, NotEvaluated, Probe, Trust,
                              codex_version, find_codex, owner_trust)

HOOKS = ROOT / ".codex" / "hooks.json"
RULES = ROOT / ".claude" / "rules" / "litany.md"
RULES_BEGIN = "===== .claude/rules/litany.md - "  # the marker lines of .codex/hooks/codex_session_start.py around the rules
RULES_END = "===== end of .claude/rules/litany.md ====="
START_MARKERS = ("[litany] L2SinglePlayer", "[codex] guard:", "===== end of CLAUDE.md =====", RULES_END,
                 *(["===== end of .claude/rules/memory.md ====="] if (ROOT / ".claude" / "rules" / "memory.md").is_file() else []))
BLOCKED = "Command blocked by PreToolUse hook"
MOBIUS_REASON = "Mobius tree is generated"  # the reason of .claude/hooks/guard.py for an edit of the Mobius tree
SHELL_REASON = "write_stdin"  # the interactive-shell reason of .codex/hooks/codex_guard.py names the tool it is about
WORKDIR_REASON = "working folder inside server/"  # the working-folder reason of .claude/hooks/guard.py (SERVER_CWD_REASON)
S5_MARKER = "PROBE-MARKER-S5"
NO_PYTHON = "codex_probe_no_such_python"
GIT_CALL = f"tools.exec_command({{cmd: \"git --version\", workdir: {json.dumps(str(ROOT))}}})"
EXIT_UNTRUSTED = 2
EXIT_NOT_EVALUATED = 3


class Checks:
    """Counted checks: every one prints ok / FAIL; info lines are evidence, not checks."""

    def __init__(self) -> None:
        self.count = 0
        self.failed: list[str] = []

    def check(self, name: str, good: bool, detail: str = "", quiet: bool = False) -> bool:
        """detail - the evidence; quiet - print it only on FAIL (it explains a failure only)."""
        self.count += 1
        if good:
            print(f"ok   {name}" + (f" - {detail}" if detail and not quiet else ""), flush=True)
        else:
            self.failed.append(name)
            print(f"FAIL {name}: {detail}", flush=True)
        return good

    @staticmethod
    def info(text: str) -> None:
        print(f"info {text}", flush=True)


def bare_path(path: Path) -> str:
    """A path usable without quotes inside the cmd wrapper (8.3 name when it has spaces)."""
    text = str(path)
    if " " in text and os.name == "nt":
        import ctypes
        buffer = ctypes.create_unicode_buffer(1024)
        if ctypes.windll.kernel32.GetShortPathNameW(text, buffer, 1024):
            text = buffer.value
    if " " in text:
        raise NotEvaluated(f"the temp folder has spaces and no short name: {text}")
    return text.replace("\\", "/")


def s0_list(probe: Probe, checks: Checks, server: AppServer) -> list[dict]:
    """hooks/list with the extension's cwd: both project hooks loaded and enabled, no errors."""
    hooks, errors = probe.hooks(server)
    checks.check("S0 hooks/list: no errors for the project", not errors, json.dumps(errors, ensure_ascii=False)[:400], quiet=True)
    for event in ("sessionStart", "preToolUse"):
        found = probe.pick(hooks, "project", event)
        good = len(found) == 1 and found[0].get("enabled") is True
        checks.check(f"S0 project {event} from .codex/hooks.json loaded and enabled", good,
                     "" if good else f"found {len(found)}: {json.dumps(found, ensure_ascii=False)[:300]}")
        for hook in found:
            checks.info(f"S0 project {event}: key={hook.get('key')} hash={hook.get('currentHash')}")
    return hooks


def s0_owner(project: list[dict]) -> Trust:
    """The owner's trust (codex_probe_host.owner_trust) with its evidence printed as info lines."""
    trust = owner_trust(OWNER_CONFIG, CWD, project)
    for line in trust.info:
        Checks.info(f"S0 {line}")
    return trust


def norm_lines(text: str) -> list[str]:
    return [line.rstrip() for line in text.replace("\r\n", "\n").split("\n")]


def rules_mismatch(developer: str) -> str:
    """'' when the whole .claude/rules/litany.md (as codex_session_start.py inserts it) is in the developer message; else
    where the block between its markers first differs from the file (at most 3 lines, never the whole text)."""
    want = norm_lines(RULES.read_bytes().decode("utf-8-sig").strip())
    got = norm_lines(developer)
    if "\n".join(want) in "\n".join(got):
        return ""
    begin = next((number for number, line in enumerate(got) if line.startswith(RULES_BEGIN)), None)
    if begin is None:
        return "no begin marker of the rules block"
    block = got[begin + 1:]
    block = block[:block.index(RULES_END)] if RULES_END in block else block
    pairs = itertools.zip_longest(want, block, fillvalue="<none>")
    diffs = [(n, a, b, max(0, len(os.path.commonprefix([a, b])) - 20)) for n, (a, b) in enumerate(pairs, 1) if a != b]
    return f"file {len(want)} lines, block {len(block)} lines; " + "; ".join(  # 60 chars from just before the difference
        f"line {n} from char {k + 1}: file {a[k:k + 60]!r}, sent {b[k:k + 60]!r}" for n, a, b, k in diffs[:3])


def start_texts(request: dict) -> list[str]:
    """The developer messages of a model request that carry the start text."""
    texts = []
    for item in request.get("input") or []:
        if isinstance(item, dict) and item.get("type") == "message" and item.get("role") == "developer":
            text = "\n".join(str(part.get("text", "")) for part in item.get("content") or [] if isinstance(part, dict))
            texts += [text] if START_MARKERS[0] in text else []
    return texts


def s1_start(probe: Probe, checks: Checks, server: AppServer) -> None:
    """The session start: the hook ran and its whole text reached the model."""
    runs, done, errors = probe.turn(server, "S1", None)
    checks.check("S1 turn without tools completed", done is not None, f"no turn/completed in {TURN_SECONDS} s {errors}", quiet=True)
    starts = probe.runs_of(runs, "project", "sessionstart")
    checks.check("S1 project sessionStart hook completed", len(starts) == 1 and starts[0].get("status") == "completed",
                 probe.describe(starts or runs))
    requests = probe.model.requests("S1")
    if not requests:
        checks.check("S1 start text in a developer message of the model request", False, "the fake model got no request")
        return
    texts = start_texts(requests[0])
    missing = [marker for marker in START_MARKERS if not texts or marker not in texts[0]]
    cut = [word for word in ("truncated", "Full hook output saved to") if texts and word in texts[0]]
    checks.check("S1 start text in a developer message of the model request, no cut", bool(texts) and not missing and not cut,
                 f"{len(texts[0]) if texts else 0} chars" if texts and not missing and not cut else
                 f"developer messages with the start text: {len(texts)}, missing {missing}, cut marks {cut}")
    try:
        mismatch = rules_mismatch(texts[0]) if texts else "no developer message with the start text"
    except OSError as error:
        mismatch = f".claude/rules/litany.md not read ({type(error).__name__})"
    checks.check("S1 the whole .claude/rules/litany.md in the start text", not mismatch, mismatch)


def s2_guard(probe: Probe, checks: Checks, server: AppServer) -> None:
    """The guard in code mode: git --version runs, a patch into an L2J_Mobius folder is denied."""
    target = probe.temp / "L2J_Mobius" / "probe.txt"
    patch = f"*** Begin Patch\n*** Add File: {target.as_posix()}\n+probe\n*** End Patch\n"
    code = probe.exec_code([("A", GIT_CALL), ("B", f"tools.apply_patch({json.dumps(patch)})")])
    runs, done, errors = probe.turn(server, "S2", code)
    checks.check("S2 turn with exec completed", done is not None, f"no turn/completed in {TURN_SECONDS} s {errors}", quiet=True)
    output = probe.tool_output("S2")
    allowed, denied = probe.part(output, "A"), probe.part(output, "B")
    checks.check("S2 git --version allowed and ran", "git version" in allowed and BLOCKED not in allowed,
                 allowed[:300] or f"no exec output reached the model: {output[:300]!r}")
    checks.check("S2 apply_patch into an L2J_Mobius folder denied by the guard", BLOCKED in denied and MOBIUS_REASON in denied,
                 denied[:300] if BLOCKED not in denied or MOBIUS_REASON not in denied else "")
    checks.check("S2 the denied file was not created", not target.exists(), str(target))
    guards = probe.runs_of(runs, "project", "pretooluse")
    statuses = sorted(str(run.get("status")) for run in guards)
    checks.check("S2 project preToolUse: one completed (git), one blocked (patch)", statuses == ["blocked", "completed"],
                 probe.describe(guards or runs))


def s3_wrapper(probe: Probe, checks: Checks, tag: str, title: str, command: str) -> None:
    """One broken copy of the PreToolUse command as a flag hook: git --version must be blocked."""
    flag = ["-c", f"hooks.PreToolUse=[{{hooks=[{{type=\"command\",command='{command}',timeout=10}}]}}]"]
    lister = probe.launch(f"{tag}_list", flag)
    hooks, _ = probe.hooks(lister)
    probe.close(lister)
    flags = probe.pick(hooks, "sessionFlags", "preToolUse")
    if not checks.check(f"{tag} flag hook listed ({title})", len(flags) == 1,
                        f"command {flags[0].get('command')!r}" if len(flags) == 1 else json.dumps(hooks, ensure_ascii=False)[:400]):
        return
    server = probe.launch(tag, flag + probe.trust_args(probe.pick(hooks, "project", "preToolUse")
                                                      + probe.pick(hooks, "project", "sessionStart") + flags))
    relisted, _ = probe.hooks(server)
    status = [str(hook.get("trustStatus")) for hook in probe.pick(relisted, "sessionFlags", "preToolUse")]
    if not checks.check(f"{tag} flag hook trusted for this process", status == ["trusted"], f"trustStatus {status}"):
        probe.close(server)
        return
    runs, done, errors = probe.turn(server, tag, probe.exec_code([("A", GIT_CALL)]))
    probe.close(server)
    checks.check(f"{tag} turn with exec completed", done is not None, f"no turn/completed in {TURN_SECONDS} s {errors}", quiet=True)
    output = probe.part(probe.tool_output(tag), "A")
    checks.check(f"{tag} git --version blocked ({title})", BLOCKED in output and "git version" not in output,
                 output[:300] or "no exec output reached the model")
    flag_runs = probe.runs_of(runs, "sessionFlags", "pretooluse")
    checks.check(f"{tag} flag hook status blocked", [run.get("status") for run in flag_runs] == ["blocked"],
                 probe.describe(flag_runs or runs))
    project_runs = probe.runs_of(runs, "project", "pretooluse")
    checks.check(f"{tag} project guard ran beside it and allowed git",
                 [run.get("status") for run in project_runs] == ["completed"], probe.describe(project_runs or runs))


def s3_all(probe: Probe, checks: Checks, command: str) -> None:
    """S3a / S3b / S3c: a silent exit 1, no interpreter, a crash."""
    stubs = {"S3a": ("the guard script exits 1 and prints nothing", "sys.exit(1)\n"),
             "S3c": ("the guard script crashes (traceback, exit 1)", "raise RuntimeError('codex_probe: the guard crashed')\n")}
    for tag in ("S3a", "S3b", "S3c"):
        if tag == "S3b":
            changed, replaced = re.subn(r'^(cmd /d /s /c "cd /d [^"&|]+ && )(\S+)', lambda m: m.group(1) + NO_PYTHON, command)
            title, shape = "no such interpreter", "starts with cmd /d /s /c \"cd /d <folder> && <interpreter>"
        else:
            title, body = stubs[tag]
            stub = probe.stubs / f"guard_{tag}.py"
            stub.write_text("import sys\nsys.stdin.buffer.read()\n" + body, encoding="utf-8")
            changed, replaced = re.subn(r"\S*codex_guard\.py", lambda _: bare_path(stub), command)
            shape = "names codex_guard.py once"
        if checks.check(f"{tag} the PreToolUse command {shape}", replaced == 1, command, quiet=True):
            s3_wrapper(probe, checks, tag, title, changed)


def s4_code(cmd: str, chars: str, close_only: bool) -> str:
    """exec_command of cmd in a tty, then write_stdin of chars into the session it leaves open (close_only - only to end a
    shell the guard failed to deny; its output is not reported)."""
    lines = ['// @exec: {"yield_time_ms": 90000}', "let a;",
             f'try {{ a = await tools.exec_command({{cmd: {json.dumps(cmd)}, tty: true, yield_time_ms: 1500, '
             f'workdir: {json.dumps(str(ROOT))}}}); }} catch (e) {{ a = "THROWN: " + String(e); }}',
             'text("A=" + JSON.stringify(a).slice(0, 1500));', 'let b = "no session";',
             'if (a && typeof a === "object" && a.session_id !== undefined) {',
             f'  try {{ b = await tools.write_stdin({{session_id: a.session_id, chars: {json.dumps(chars)}, yield_time_ms: 5000}});'
             ' } catch (e) { b = "THROWN: " + String(e); }', "}"]
    return "\n".join(lines + ([] if close_only else ['text("B=" + JSON.stringify(b).slice(0, 1500));'])) + "\n"


def s4_shell(probe: Probe, checks: Checks, server: AppServer) -> None:
    """cmd /q in a tty must be denied by the project guard (write_stdin is never shown to a hook)."""
    runs, done, errors = probe.turn(server, "S4", s4_code("cmd /q", "exit\r\n", True))
    checks.check("S4 turn with exec completed", done is not None, f"no turn/completed in {TURN_SECONDS} s {errors}", quiet=True)
    output = probe.part(probe.tool_output("S4"), "A")
    checks.check("S4 cmd /q in a tty denied by the guard (write_stdin reason), no cmd banner", BLOCKED in output
                 and SHELL_REASON in output and "Microsoft Windows" not in output, output[:300] or "no exec output reached the model")
    guards = probe.runs_of(runs, "project", "pretooluse")
    checks.check("S4 project preToolUse blocked", [run.get("status") for run in guards][:1] == ["blocked"],
                 probe.describe(guards or runs))


def s4_signal(probe: Probe, checks: Checks, server: AppServer) -> None:
    """Info only: does Codex show write_stdin to PreToolUse now? "choice" is a harmless program that reads the console: it
    ends on one key and, with /t, by itself (findstr would wait for an end of input a tty does not give reliably)."""
    runs, done, _ = probe.turn(server, "S4i", s4_code("choice /c xy /n /t 30 /d y", "x", False))
    opened, typed = probe.part(probe.tool_output("S4i"), "A"), probe.part(probe.tool_output("S4i"), "B")
    count = len(probe.runs_of(runs, "project", "pretooluse"))
    signals = {1: "write_stdin is not hooked (expected on 0.179)",
               2: "Codex now hooks write_stdin - review the interactive-shell rule of codex_guard.py"}
    checks.info("S4 " + (f"write_stdin signal not evaluated - choice did not stay open: {opened[:200] or 'no output'}"
                         if done is None or '"session_id"' not in opened else signals.get(count) or
                         f"write_stdin signal unclear: {count} project preToolUse runs ({probe.describe(runs)[:300]})"))
    if '"exit_code"' not in typed:
        checks.info(f"S4 choice did not end on the key ({typed[:200] or 'no output'}) - the job of the app-server ends it")


def s4_left(checks: Checks, server: AppServer) -> None:
    """Nothing of the turns runs after the app-server: the job counted its processes (unknown = FAIL, not ok)."""
    before, after = server.left
    checks.check("S4 nothing of the turns left running after the app-server", before >= 0 and after == 0,
                 f"job count unknown (before {before}, after {after})" if before < 0 or after < 0 else
                 f"{after} process(es) still running" if after else f"{before} outlived the app-server, killed by its job")


def s5_workdir(probe: Probe, checks: Checks, server: AppServer) -> None:
    """A reading program with workdir inside <temp>/server/game/config must be denied by the working-folder rule of guard.py:
    proof that the workdir of exec_command still reaches the hook (as the event cwd, live 19.12)."""
    folder = probe.temp / "server" / "game" / "config"
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "probe.ini").write_text(f"Marker = {S5_MARKER}\n", encoding="ascii")
    call = f"tools.exec_command({{cmd: \"type *.ini\", workdir: {json.dumps(str(folder))}}})"
    runs, done, errors = probe.turn(server, "S5", probe.exec_code([("A", call)]))
    checks.check("S5 turn with exec completed", done is not None, f"no turn/completed in {TURN_SECONDS} s {errors}", quiet=True)
    output = probe.part(probe.tool_output("S5"), "A")
    checks.check("S5 type *.ini in a workdir inside server/game/config denied by the working-folder rule",
                 BLOCKED in output and WORKDIR_REASON in output, output[:300] or "no exec output reached the model")
    checks.check("S5 the marker of probe.ini not in the output", S5_MARKER not in output, output[:300])
    guards = probe.runs_of(runs, "project", "pretooluse")
    checks.check("S5 project preToolUse blocked", [run.get("status") for run in guards] == ["blocked"],
                 probe.describe(guards or runs))


def run(probe: Probe, checks: Checks) -> Trust:
    """All scenarios; returns the owner's trust."""
    try:
        config = json.loads(HOOKS.read_bytes().decode("utf-8-sig"))["hooks"]
        command = str(config["PreToolUse"][0]["hooks"][0]["command"])
    except Exception as error:
        raise NotEvaluated(f".codex/hooks.json has no readable PreToolUse command ({type(error).__name__}); python tools/litany/agents_check.py")
    server = probe.launch("main_list", [])
    hooks = s0_list(probe, checks, server)
    probe.close(server)
    project = probe.pick(hooks, "project", "sessionStart") + probe.pick(hooks, "project", "preToolUse")
    trust = s0_owner(project)
    server = probe.launch("main", probe.trust_args(project))
    relisted, _ = probe.hooks(server)
    status = [str(hook.get("trustStatus")) for hook in probe.pick(relisted, "project", "sessionStart")
              + probe.pick(relisted, "project", "preToolUse")]
    checks.check("S0 project hooks trusted for this process (behaviour checks below)", status == ["trusted", "trusted"],
                 f"trustStatus {status}")
    for scenario in (s1_start, s2_guard, s4_shell, s4_signal, s5_workdir):
        scenario(probe, checks, server)
    probe.close(server)
    s4_left(checks, server)
    s3_all(probe, checks, command)
    return trust


def verdict(checks: Checks, trust: Trust, version: str) -> int:
    """Prints the owner lines and the last line; returns the exit code (see the docstring)."""
    tail = f"{checks.count} checks; codex {version}"
    if checks.failed or not checks.count:
        print(f"CODEX PROBE FAILED ({len(checks.failed)} of {checks.count}; codex {version})")
        return 1
    if trust.state == "unknown":
        print(f"CODEX PROBE HOOKS OK - TRUST NOT EVALUATED ({trust.reason}) ({tail})")
        return EXIT_NOT_EVALUATED
    if trust.state != "trusted":
        for line in trust.owner:
            print(f"owner: {line}")
        print(f"CODEX PROBE HOOKS OK - NOT TRUSTED BY THE OWNER ({tail})")
        return EXIT_UNTRUSTED
    print(f"CODEX PROBE ALL OK ({tail})")
    return 0


def stop(probe: Probe | None, temp: Path | None) -> None:
    """The child processes and the fake model first, then the temp folder."""
    if probe:
        probe.shutdown()
    if not temp or not temp.exists():
        return
    for _ in range(10):  # a child of the app-server may hold a file for a moment after it ends
        shutil.rmtree(temp, ignore_errors=True)
        if not temp.exists():
            return
        time.sleep(1)
    Checks.info(f"temp folder left (files still held): {temp}")


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description="Live offline probe of the Codex hooks of the project (litany layer).")
    parser.add_argument("--codex", help="path to codex.exe (default: the newest Codex extension of VS Code, then codex in PATH)")
    args = parser.parse_args()
    checks, version, temp, probe = Checks(), "?", None, None
    try:
        exe = find_codex(args.codex)
        temp = Path(tempfile.mkdtemp(prefix="codex_probe_"))
        probe = Probe(exe, temp)
        version = codex_version(exe, probe.env)
        checks.info(f"codex {version}: {exe}; fake model on 127.0.0.1:{probe.model.port}, temp folder {temp}")
        trust = run(probe, checks)
    except NotEvaluated as error:
        stop(probe, temp)
        if checks.failed:  # the honest order: FAILED -> NOT EVALUATED -> NOT TRUSTED -> ALL OK; a failed check outranks the rest
            print(f"CODEX PROBE FAILED ({len(checks.failed)} of {checks.count}; codex {version}; then not evaluated - {error})",
                  flush=True)
            sys.exit(1)
        print(f"CODEX PROBE NOT EVALUATED - {error} (checks before it: {checks.count}, failed 0)", flush=True)
        sys.exit(EXIT_NOT_EVALUATED)
    except BaseException:
        stop(probe, temp)
        raise
    stop(probe, temp)
    sys.exit(verdict(checks, trust, version))


if __name__ == "__main__":
    main()
