"""Self-test of the litany clone sync: the clone lines of .claude/hooks/session_start.py and tools/litany/clone_build.py.

Runs both as subprocesses on throw-away trees, like the client and the owner do.
  python tools/litany/test_clone_build.py              temporary folders in the system temp
  python tools/litany/test_clone_build.py --tmp DIR    temporary folders inside DIR (kept when a case fails)
Exit 0 = all cases as expected; prints the number checked. Zero checked is a failure.
"""
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
HOOK = ROOT / ".claude" / "hooks" / "session_start.py"
GEN = ROOT / "tools" / "litany" / "clone_build.py"
RESULTS: list[tuple[str, bool, str]] = []


def say(line: str = "") -> None:
    sys.stdout.buffer.write((line + "\n").encode("utf-8"))
    sys.stdout.buffer.flush()


def expect(name: str, ok: bool, detail: str = "") -> None:
    RESULTS.append((name, ok, detail))


def lf_sha(data: bytes) -> str:
    return hashlib.sha256(data.replace(b"\r\n", b"\n")).hexdigest()


def digest(files: list[dict]) -> str:
    text = "".join(f"{item['path']} {item['sha256']}\n" for item in sorted(files, key=lambda item: item["path"]))
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def write(path: Path, data: str | bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data if isinstance(data, bytes) else data.encode("utf-8"))


def write_json(path: Path, data: dict) -> None:
    write(path, json.dumps(data, ensure_ascii=False, indent=2) + "\n")


def env() -> dict[str, str]:
    result = dict(os.environ)
    result["PYTHONDONTWRITEBYTECODE"] = "1"
    return result


def hook(root: Path) -> tuple[int, str]:
    done = subprocess.run([sys.executable, str(HOOK)], capture_output=True, timeout=60, cwd=root,
                          env={**env(), "CLAUDE_PROJECT_DIR": str(root)})
    return done.returncode, (done.stdout + done.stderr).decode("utf-8", "replace")


# The generator runs on a copy of the layer (LAYER), so its record .claude/litany-clone.json never lands in the real
# project; git is stubbed there (the copy is no repository): commit abc1234, sources clean.
WRAPPER = (
    "import sys\n"
    "from pathlib import Path\n"
    "layer = Path(sys.argv[1])\n"
    "sys.path.insert(0, str(layer / 'tools' / 'litany'))\n"
    "import clone_build as cb\n"
    "cb.ROOT = layer\n"
    "cb.git = lambda *args: 'abc1234' if args[0] == 'rev-parse' else ''\n"
    "sys.argv = ['clone_build.py', *sys.argv[2:]]\n"
    "cb.main()\n"
)
LAYER_PARTS = (".claude/settings.json", ".claude/hooks", ".claude/agents", ".claude/skills", ".claude/rules", "docs/litany",
               "tools/litany/clone_src", "tools/litany/clone_build.py", "tools/litany/module_map.py", "tools/litany/team_check.py")
LAYER = Path()


def copy_layer(target: Path) -> Path:
    for rel in LAYER_PARTS:
        source, dest = ROOT / rel, target / rel
        if source.is_dir():
            shutil.copytree(source, dest, ignore=shutil.ignore_patterns("__pycache__"))
        else:
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(source, dest)
    return target


def gen(*args: str) -> tuple[int, str]:
    done = subprocess.run([sys.executable, "-c", WRAPPER, str(LAYER), *args], capture_output=True, timeout=600, env=env())
    return done.returncode, (done.stdout + done.stderr).decode("utf-8", "replace")


def edit_text(path: Path, old: str, new: str) -> str:
    """Replaces one anchor in a CRLF or LF file; returns the original text for restore."""
    original = path.read_bytes().decode("utf-8")
    text = original.replace("\r\n", "\n")
    if text.count(old) != 1:
        raise AssertionError(f"anchor {old!r} not unique in {path}")
    write(path, text.replace(old, new))
    return original


def clone_lines(output: str) -> list[str]:
    return [line for line in output.splitlines() if line.startswith("[litany] clone:")]


def hook_case(name: str, root: Path, want: str | None) -> None:
    """want None = no clone line at all; otherwise exactly one clone line containing want."""
    code, output = hook(root)
    lines = clone_lines(output)
    alive = code == 0 and "[litany] L2SinglePlayer" in output
    ok = alive and (not lines if want is None else len(lines) == 1 and want in lines[0])
    expect(name, ok, f"exit {code}, clone lines {lines}" + ("" if alive else f", output {output.strip()[-300:]}"))


# --- the clone side -------------------------------------------------------------------------------------------------

CLONE_FILES = {  # target -> (payload path, kind, text)
    ".claude/rules/litany.md": ("claude/rules/litany.md", "rules", "# rules\nline one\n"),
    ".claude/agents/a.md": ("claude/agents/a.md", "rules", "# agent a\n"),
    "docs/litany/README.md": ("docs/README.md", "state", "# registry\n"),
}
GENERATED = ("docs/litany/module-map.md", "# map\n")


def make_clone(root: Path) -> dict:
    """A tree right after setup/24_litany: manifest, install record and installed files with their hashes."""
    if root.exists():
        shutil.rmtree(root)
    manifest_files, install_files = [], []
    for target, (path, kind, text) in CLONE_FILES.items():
        write(root / target, text)
        write(root / "setup" / "litany" / path, text)
        sha = lf_sha(text.encode("utf-8"))
        manifest_files.append({"path": path, "target": target, "kind": kind, "sha256": sha})
        install_files.append({"target": target, "path": path, "kind": kind, "installed_sha256": sha, "proposed_sha256": None,
                              "base": f".claude/litany-base/{path}.base"})
    manifest_files.append({"path": "README.md", "target": None, "kind": "doc", "sha256": lf_sha(b"# readme\n")})
    write(root / GENERATED[0], GENERATED[1])
    install_files.append({"target": GENERATED[0], "path": None, "kind": "generated",
                          "installed_sha256": lf_sha(GENERATED[1].encode("utf-8")), "proposed_sha256": None, "base": None})
    manifest = {"format": 1, "built": "2026-12-05T10:00:00Z", "source_commit": "abc1234", "files": manifest_files}
    write_json(root / "setup" / "litany" / "MANIFEST.json", manifest)
    install = {"format": 1, "installed": "2026-12-05T10:05:00Z", "root": str(root), "payload_built": manifest["built"],
               "payload_commit": "abc1234", "payload_digest": digest(manifest_files), "exclude_added": True,
               "files": install_files, "backups": []}
    write_json(root / ".claude" / "litany-install.json", install)
    return install


def clone_cases(tmp: Path) -> None:
    root = tmp / "clone"
    make_clone(root)
    hook_case("clone: right after install - no clone line (no git in the tree)", root, None)

    write(root / ".claude/rules/litany.md", "# rules\nline one\nmy edit\n")
    hook_case("clone: edited rules file - you edited 1", root, "you edited 1 ")

    install = json.loads((root / ".claude/litany-install.json").read_bytes())
    install["files"][0]["proposed_sha256"] = lf_sha((root / ".claude/rules/litany.md").read_bytes())
    write_json(root / ".claude/litany-install.json", install)
    hook_case("clone: edit already proposed (proposed_sha256 = current) - no line", root, None)

    make_clone(root)
    write(root / "docs/litany/README.md", "# registry\nnew debt\n")
    write(root / GENERATED[0], "# map\nregenerated\n")
    hook_case("clone: state and generated files edited - no line", root, None)

    make_clone(root)
    (root / ".claude/agents/a.md").unlink()
    hook_case("clone: installed rules file deleted - you edited 1", root, "you edited 1 ")

    install = json.loads((root / ".claude/litany-install.json").read_bytes())
    for item in install["files"]:
        if item["target"] == ".claude/agents/a.md":
            item["proposed_sha256"] = "deleted"
    write_json(root / ".claude/litany-install.json", install)
    hook_case("clone: deletion already proposed (proposed_sha256 = deleted) - no line", root, None)

    make_clone(root)
    manifest = json.loads((root / "setup/litany/MANIFEST.json").read_bytes())
    manifest["files"][0]["sha256"] = "0" * 64
    manifest["built"] = "2026-12-06T08:00:00Z"
    write_json(root / "setup/litany/MANIFEST.json", manifest)
    hook_case("clone: other digest in setup/litany - newer build", root, "newer build (2026-12-06T08:00:00Z)")

    make_clone(root)
    write(root / ".claude/litany-install.json", '{"format": 1, "files": [')
    hook_case("clone: broken install JSON - status unknown", root, "status unknown (JSONDecodeError)")

    make_clone(root)
    path = root / ".claude/rules/litany.md"
    write(path, path.read_bytes().replace(b"\n", b"\r\n"))
    hook_case("clone: CRLF in an installed file, same text - no line", root, None)


# --- the source side ------------------------------------------------------------------------------------------------

def make_source(root: Path) -> None:
    if root.exists():
        shutil.rmtree(root)
    write(root / "tools/litany/clone_build.py", "# stand-in of the generator\n")
    tracked = {"docs/litany/TEAM.md": "# team\n", ".claude/rules/litany.md": "# rules\n"}
    files = []
    for rel, text in tracked.items():
        write(root / rel, text)
        files.append({"path": rel.replace("docs/litany/", "docs/").replace(".claude/", "claude/"), "sha256": lf_sha(text.encode()),
                      "tracks": [{"path": rel, "sha256": lf_sha(text.encode())}]})
    files[1]["tracks"].append({"path": "docs/litany/TEAM.md", "sha256": lf_sha(b"# team\n")})  # the same path twice counts once
    write_json(root / "setup/litany/MANIFEST.json", {"format": 1, "built": "2026-12-05T10:00:00Z", "files": files})


def source_cases(tmp: Path) -> None:
    root = tmp / "source"
    make_source(root)
    hook_case("source: right after build - no clone line", root, None)

    write(root / "docs/litany/TEAM.md", "# team\nedited\n")
    hook_case("source: tracked file edited - 1 layer source file(s)", root, "1 layer source file(s)")

    make_source(root)
    write_json(root / "setup/litany/proposals/PROPOSAL.json", {"format": 1, "files": [{"path": "a"}, {"path": "b"}]})
    hook_case("source: PROPOSAL.json with 2 entries - (2 file(s))", root, "(2 file(s))")

    hook_case("source: proposals line names --out .", root, "proposals --out .")

    (root / "tools/litany/clone_build.py").unlink()
    write(root / "docs/litany/TEAM.md", "# team\nedited\n")
    hook_case("source: no clone_build.py - no clone line", root, None)

    record_cases(tmp)


def make_owner(tmp: Path) -> tuple[Path, Path]:
    """The owner's tree as it really is: generator here, the build in another tree named by .claude/litany-clone.json."""
    owner, branch = tmp / "owner", tmp / "clone branch"
    for folder in (owner, branch):
        if folder.exists():
            shutil.rmtree(folder)
    make_source(owner)
    write(branch / "setup/litany/MANIFEST.json", (owner / "setup/litany/MANIFEST.json").read_bytes())
    shutil.rmtree(owner / "setup")
    write_json(owner / ".claude/litany-clone.json", {"format": 1, "out": str(branch), "built": "2026-12-05T10:00:00Z"})
    return owner, branch


def record_cases(tmp: Path) -> None:
    owner, branch = make_owner(tmp)
    hook_case("source by litany-clone.json: fresh build - no clone line", owner, None)

    write(owner / "docs/litany/TEAM.md", "# team\nedited\n")
    hook_case("source by litany-clone.json: tracked file edited - changed", owner, "1 layer source file(s) changed")

    owner, branch = make_owner(tmp)
    write_json(branch / "setup/litany/proposals/PROPOSAL.json", {"format": 1, "files": [{"path": "a"}]})
    hook_case("source by litany-clone.json: proposals in the build - --out <out>", owner,
              f"(1 file(s)) - review: python tools/litany/clone_build.py proposals --out {branch}")

    owner, branch = make_owner(tmp)
    shutil.rmtree(branch / "setup")
    hook_case("source by litany-clone.json: the build is gone - no clone line", owner, None)

    owner, branch = make_owner(tmp)
    (owner / ".claude/litany-clone.json").unlink()
    write(owner / "docs/litany/TEAM.md", "# team\nedited\n")
    hook_case("source: no litany-clone.json and no build here - no clone line", owner, None)

    owner, branch = make_owner(tmp)
    write(owner / ".claude/litany-clone.json", '{"format": 1, "out": ')
    hook_case("source: broken litany-clone.json - status unknown", owner, "status unknown (JSONDecodeError)")


# --- the generator --------------------------------------------------------------------------------------------------

def snapshot(folder: Path) -> dict[str, str]:
    return {p.relative_to(folder).as_posix(): lf_sha(p.read_bytes()) for p in sorted(folder.rglob("*")) if p.is_file()}


def make_proposal(payload: Path) -> None:
    manifest = json.loads((payload / "MANIFEST.json").read_bytes())
    sha = {item["path"]: item["sha256"] for item in manifest["files"]}
    folder = payload / "proposals"
    rules = (payload / "claude/rules/litany.md").read_bytes().decode("utf-8") + "\n- a rule from the author\n"
    agent = "---\nname: new-role\n---\nnew role\n"
    write(folder / "files/claude/rules/litany.md", rules)
    write(folder / "files/claude/agents/new-role.md", agent.replace("\n", "\r\n"))  # git may hand it out with CRLF
    write(folder / "changes.diff", "for people\n")
    write_json(folder / "PROPOSAL.json", {
        "format": 1, "created": "2026-12-06T09:00:00Z", "payload_built": manifest["built"], "payload_commit": manifest["source_commit"],
        "payload_digest": digest(manifest["files"]), "placeholder": "{{PROJECT_ROOT}}",
        "files": [
            {"path": "claude/rules/litany.md", "target": ".claude/rules/litany.md", "kind": "rules", "status": "modified",
             "base_sha256": sha["claude/rules/litany.md"], "sha256": lf_sha(rules.encode("utf-8"))},
            {"path": "claude/agents/new-role.md", "target": ".claude/agents/new-role.md", "kind": "rules", "status": "new",
             "base_sha256": None, "sha256": lf_sha(agent.encode("utf-8"))},
            {"path": "tools/team_check.py", "target": "tools/litany/team_check.py", "kind": "rules", "status": "deleted",
             "base_sha256": sha["tools/team_check.py"], "sha256": None},
        ],
    })


def generator_cases(tmp: Path) -> None:
    out = tmp / "gen"
    out.mkdir(parents=True, exist_ok=True)
    payload = out / "setup" / "litany"
    # The owner's root in other letter cases and forms: in a rule file (agent) and in the rakes of the registry.
    agent = sorted((LAYER / ".claude/agents").glob("*.md"))[0]
    edit_text(agent, "\n## Запрещено", "\nTest paths: d:\\l2offline\\tools, D:/L2OFFLINE/src, D:\\\\L2Offline\\\\kb.\n\n## Запрещено")
    edit_text(LAYER / "docs/litany/README.md", "\n## Грабли проекта\n",
              "\n## Грабли проекта\n\n- 2026-12-06 — test rake: all outside d:\\L2offline stays outside — rule — test.\n")
    code, output = gen("build", "--out", str(out))
    hook_text = (payload / "claude/hooks/session_start.py").read_bytes().decode("utf-8") if code == 0 else ""
    expect("build: layer copy builds, patch P1 applied, clone logic shipped", code == 0
           and 'if branch in ("main", "stage", "dev"):' in hook_text and 'if branch == "main":' not in hook_text
           and "def clone_lines" in hook_text, f"exit {code}: {output.strip()[-400:]}")
    if code != 0:
        return
    manifest = json.loads((payload / "MANIFEST.json").read_bytes())
    kinds = {item["path"]: item["kind"] for item in manifest["files"]}
    keys = list(manifest["files"][0])
    expect("build: MANIFEST kinds and key order", kinds.get("docs/README.md") == "state" and kinds.get("README.md") == "doc"
           and {kind for path, kind in kinds.items() if path not in ("docs/README.md", "README.md")} == {"rules"}
           and keys == ["path", "target", "kind", "sha256", "placeholder", "source", "tracks"], f"{kinds} {keys}")

    texts = {p.relative_to(payload).as_posix(): p.read_bytes() for p in payload.rglob("*") if p.is_file()}
    bare_lf = sorted(rel for rel, data in texts.items() if data.count(b"\n") != data.count(b"\r\n") or b"\r\n" not in data)
    expect("build: every file of the build (MANIFEST too) is written with CRLF", not bare_lf, f"not CRLF: {bare_lf}")

    left = sorted(rel for rel, data in texts.items() if "l2offline" in data.decode("utf-8").lower()
                  and rel not in ("claude/hooks/test_guard.py", "docs/ADR-0001-litany-triage.md"))
    agent_text = texts.get(f"claude/agents/{agent.name}", b"").decode("utf-8")
    expect("build: the root in any case and form (D:\\X, D:/X, D:\\\\X) is replaced, payload keeps none of it", not left
           and "Test paths: {{PROJECT_ROOT}}\\tools, {{PROJECT_ROOT}}/src, {{PROJECT_ROOT}}\\\\kb." in agent_text, f"root left in {left}")

    placeholders = {item["path"]: item["placeholder"] for item in manifest["files"]}
    registry = texts.get("docs/README.md", b"").decode("utf-8")
    expect("build: the registry snapshot (state) gets the placeholder, flag true", placeholders.get("docs/README.md") is True
           and "all outside {{PROJECT_ROOT}} stays outside" in registry, f"placeholder {placeholders.get('docs/README.md')}")

    record_path = LAYER / ".claude/litany-clone.json"
    record = json.loads(record_path.read_bytes()) if record_path.is_file() else {}
    expect("build: .claude/litany-clone.json names the out and the build", record == {"format": 1, "out": str(out.resolve()),
           "built": manifest["built"]}, f"record {record}")

    prestart = LAYER / "docs/litany/prestart-litany.md"
    original = prestart.read_bytes()
    write(prestart, original + "\nd:\\l2offline\\x\n".encode("utf-8"))
    bad_out = tmp / "gen_bad"
    bad_out.mkdir(exist_ok=True)
    code, output = gen("build", "--out", str(bad_out))
    expect("build: the root in lower case left in an as-is file - code 1, file named", code == 1
           and "docs/prestart-litany.md: the owner's project root" in output and not (bad_out / "setup").exists(),
           f"exit {code}: {output.strip()[-300:]}")
    write(prestart, original)

    code, output = gen("proposals", "--out", str(out))
    expect("proposals: none - code 0, 'no proposals'", code == 0 and "no proposals" in output, f"exit {code}: {output.strip()}")

    make_proposal(payload)
    code, output = gen("proposals", "--out", str(out))
    expect("proposals: modified + new + deleted - code 0, diff and our source shown", code == 0
           and "+- a rule from the author" in output and "our source: tools/litany/clone_src/litany.md" in output
           and "new file - choose its source" in output and "--- payload/tools/team_check.py" in output
           and "3 file(s): 3 based on the current build" in output, f"exit {code}: {output.strip()[-600:]}")

    code, output = gen("check", "--out", str(out))
    expect("check: proposals pending, code still 0", code == 0 and "proposals pending: 3 file(s)" in output, f"exit {code}: {output.strip()}")

    spoiled = payload / "proposals/files/claude/rules/litany.md"
    good = spoiled.read_bytes()
    write(spoiled, good + b"spoiled\n")
    code, output = gen("proposals", "--out", str(out))
    expect("proposals: proposed file does not match its sha256 - code 1, file named", code == 1
           and "claude/rules/litany.md" in output and "does not match" in output, f"exit {code}: {output.strip()[-400:]}")
    write(spoiled, good)

    before = snapshot(payload)
    code, output = gen("build", "--out", str(out))
    expect("build: proposals pending, no key - code 1, nothing changed", code == 1 and "--proposals-done" in output
           and snapshot(payload) == before, f"exit {code}: {output.strip()[-300:]}")

    code, output = gen("build", "--out", str(out), "--bogus")
    expect("usage: unknown argument - code 2, nothing changed", code == 2 and snapshot(payload) == before, f"exit {code}")

    code, output = gen("build", "--out", str(out), "--proposals-done")
    expect("build --proposals-done - code 0, proposals/ gone", code == 0 and not (payload / "proposals").exists(),
           f"exit {code}: {output.strip()[-300:]}")
    code, output = gen("check", "--out", str(out))
    expect("check after the rebuild - code 0", code == 0 and "proposals pending" not in output, f"exit {code}: {output.strip()}")

    record_path.unlink(missing_ok=True)
    code, output = gen("build", "--out", str(LAYER))
    expect("build into the layer root itself - code 0, no litany-clone.json", code == 0 and not record_path.exists(),
           f"exit {code}: {output.strip()[-300:]}")


def main() -> None:
    args = sys.argv[1:]
    if args and (len(args) != 2 or args[0] != "--tmp"):
        say("usage: test_clone_build.py [--tmp DIR]")
        sys.exit(2)
    parent = None
    if args:
        parent = Path(args[1]).resolve()
        parent.mkdir(parents=True, exist_ok=True)
    tmp = Path(tempfile.mkdtemp(prefix="clone_test_", dir=parent))
    global LAYER
    LAYER = copy_layer(tmp / "layer")
    clone_cases(tmp)
    source_cases(tmp)
    generator_cases(tmp)
    failed = [result for result in RESULTS if not result[1]]
    for name, ok, detail in RESULTS:
        say(f"  {'ok  ' if ok else 'FAIL'} {name}" + ("" if ok else f" - {detail}"))
    say(f"clone self-test: {len(RESULTS)} checked, failed {len(failed)}")
    if not failed and RESULTS:
        shutil.rmtree(tmp, ignore_errors=True)
    else:
        say(f"temporary tree kept: {tmp.as_posix()}")
    sys.exit(0 if not failed and RESULTS else 1)


if __name__ == "__main__":
    main()
