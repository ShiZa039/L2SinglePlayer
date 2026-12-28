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
    result["LITANY_DEV_CHECK"] = "off"  # the trees here are no copies of the repository; the network is never asked
    return result


def hook(root: Path) -> tuple[int, str]:
    done = subprocess.run([sys.executable, str(HOOK)], capture_output=True, timeout=60, cwd=root,
                          env={**env(), "CLAUDE_PROJECT_DIR": str(root)})
    return done.returncode, (done.stdout + done.stderr).decode("utf-8", "replace")


# The generator runs on a copy of the layer (LAYER), so its record .claude/litany-clone.json never lands in the real
# project; git is stubbed there (the copy is no repository): commit abc1234, sources clean. CLONE_TEST_EXTRA (JSON list of
# [source, payload, target, transform]) appends entries to the file table: a file kind the real table does not have yet.
WRAPPER = (
    "import json, os, sys\n"
    "from pathlib import Path\n"
    "layer = Path(sys.argv[1])\n"
    "sys.path.insert(0, str(layer / 'tools' / 'litany'))\n"
    "import clone_build as cb\n"
    "cb.ROOT = layer\n"
    "cb.git = lambda *args: 'abc1234' if args[0] == 'rev-parse' else ''\n"
    "if os.environ.get('CLONE_TEST_NO_SELF_TEST'):\n"
    "    cb.self_test = lambda *args: True\n"
    "extra = json.loads(os.environ.get('CLONE_TEST_EXTRA', '[]'))\n"
    "if extra:\n"
    "    table = cb.entries\n"
    "    cb.entries = lambda: [*table(), *(cb.Entry(*item) for item in extra)]\n"
    "sys.argv = ['clone_build.py', *sys.argv[2:]]\n"
    "cb.main()\n"
)
LAYER_PARTS = (".claude/settings.json", ".codex/hooks.json", ".codex/hooks", ".claude/hooks", ".claude/agents", ".claude/skills", ".claude/rules", "docs/litany",
               "tools/litany/clone_src", "tools/litany/clone_build.py", "tools/litany/module_map.py", "tools/litany/team_check.py",
               "tools/litany/rules_text.py", "tools/litany/agents_check.py", "tools/litany/public_check.py")
WORDS = ".claude/private_words.txt"  # the personal list of the copy is made up; the real one is never read here
LAYER = Path()


def copy_layer(target: Path) -> Path:
    for rel in LAYER_PARTS:
        source, dest = ROOT / rel, target / rel
        if source.is_dir():
            shutil.copytree(source, dest, ignore=shutil.ignore_patterns("__pycache__"))
        else:
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(source, dest)
    write(target / WORDS, "")
    return target


def gen(*args: str, layer: Path | None = None, extra: list[list] | None = None, self_test: bool = True) -> tuple[int, str]:
    run_env = env()
    run_env.pop("CLONE_TEST_NO_SELF_TEST", None)
    if not self_test:
        run_env["CLONE_TEST_NO_SELF_TEST"] = "1"
    run_env.pop("CLONE_TEST_EXTRA", None)
    if extra:
        run_env["CLONE_TEST_EXTRA"] = json.dumps(extra)
    done = subprocess.run([sys.executable, "-c", WRAPPER, str(layer or LAYER), *args], capture_output=True, timeout=1800, env=run_env)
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


def refuse_case(name: str, tmp: Path, wants: tuple[str, ...], extra: list[list] | None = None, into: Path | None = None) -> None:
    """A build that step 24 would spoil silently: code 1, every want in the output, no traceback, nothing written.

    into None = a fresh folder (no setup/ may appear); otherwise an existing build that must stay byte for byte.
    """
    record_path = LAYER / ".claude/litany-clone.json"
    record = record_path.read_bytes() if record_path.is_file() else None
    if into is None:
        into = Path(tempfile.mkdtemp(prefix="refused_", dir=tmp))
        before = None
    else:
        before = snapshot(into)
    code, output = gen("build", "--out", str(into), extra=extra)
    unchanged = not (into / "setup").exists() if before is None else snapshot(into) == before
    record_kept = (record_path.read_bytes() if record_path.is_file() else None) == record
    missing = [want for want in wants if want not in output]
    expect(name, code == 1 and not missing and "Traceback" not in output and unchanged and record_kept,
           f"exit {code}, missing {missing}, nothing written {unchanged}, record kept {record_kept}: {output.strip()[-400:]}")


def swap(path: Path, data: bytes) -> bytes:
    """Writes data to path; returns the old bytes for restore."""
    original = path.read_bytes()
    write(path, data)
    return original


def step24_cases(tmp: Path, out: Path) -> None:
    """Step 24 reads each file as UTF-8, writes CRLF and fills {{PROJECT_ROOT}} with a raw path: the build refuses what it would spoil."""
    settings = LAYER / ".claude/settings.json"
    original = settings.read_bytes()
    if b"${CLAUDE_PROJECT_DIR}" not in original:
        raise AssertionError(f"no ${{CLAUDE_PROJECT_DIR}} in {settings}")
    write(settings, original.replace(b"${CLAUDE_PROJECT_DIR}", b"{{PROJECT_ROOT}}"))
    refuse_case("refuse: {{PROJECT_ROOT}} in settings.json - placeholder in a non-.md file, file named", tmp,
                ("claude/settings.json: placeholder {{PROJECT_ROOT}} in a non-.md file", "${CLAUDE_PROJECT_DIR}", "raw path"))
    write(settings, original)

    hook_file = LAYER / ".claude/hooks/session_start.py"
    original = swap(hook_file, hook_file.read_bytes() + b'PROJECT = r"{{PROJECT_ROOT}}"\n')
    refuse_case("refuse: {{PROJECT_ROOT}} in a Python hook - file named", tmp,
                ("claude/hooks/session_start.py: placeholder {{PROJECT_ROOT}} in a non-.md file",))
    write(hook_file, original)

    # The root transform turns a root literal into the placeholder: in a .json entry that is the same breakage.
    write(LAYER / "tools/litany/clone_src/extra.json", '{"kb": "D:\\\\L2Offline\\\\kb"}\n')
    refuse_case("refuse: root transform puts the placeholder into a .json entry - file named", tmp,
                ("claude/extra.json: placeholder {{PROJECT_ROOT}} in a non-.md file",),
                extra=[["tools/litany/clone_src/extra.json", "claude/extra.json", ".claude/extra.json", "root"]])
    (LAYER / "tools/litany/clone_src/extra.json").unlink()

    write(LAYER / "tools/litany/clone_src/run.sh", "echo hi\n")
    refuse_case("refuse: a .sh file in the build - extension named", tmp, ("tools/run.sh: extension .sh is not one of .md, .py, .json",),
                extra=[["tools/litany/clone_src/run.sh", "tools/run.sh", "tools/litany/run.sh", "asis"]])
    refuse_case("refuse: a file without extension in the build - extension (none)", tmp,
                ("tools/run: extension (none) is not one of",),
                extra=[["tools/litany/clone_src/run.sh", "tools/run", "tools/litany/run", "asis"]])
    (LAYER / "tools/litany/clone_src/run.sh").unlink()

    write(LAYER / "tools/litany/clone_src/NOTES.txt", "notes\n")
    refuse_case("refuse: a doc without target (like README.md) with extension .txt - named", tmp,
                ("NOTES.txt: extension .txt is not one of",),
                extra=[["tools/litany/clone_src/NOTES.txt", "NOTES.txt", None, "asis"]])
    (LAYER / "tools/litany/clone_src/NOTES.txt").unlink()

    agent = sorted((LAYER / ".claude/agents").glob("*.md"))[0]
    rel = f".claude/agents/{agent.name}"
    original = swap(agent, agent.read_bytes() + "\nстрока в cp1251\n".encode("cp1251"))
    refuse_case("refuse: a source in cp1251 - BuildError naming the file, no traceback, the old build untouched", tmp,
                (f"build FAILED: {rel}: not UTF-8 at byte", "step 24 reads every file of the build as UTF-8 text"), into=out)
    write(agent, original)

    module_map = LAYER / "tools/litany/module_map.py"
    original = swap(module_map, module_map.read_bytes() + b"# \xed\xa0\x80 surrogate\n")
    refuse_case("refuse: an encoded surrogate (not strict UTF-8) in a .py source - file named", tmp,
                ("tools/litany/module_map.py: not UTF-8 at byte",))
    write(module_map, original)

    team = LAYER / "docs/litany/TEAM.md"
    original = swap(team, team.read_bytes() + b"binary\x00tail\n")
    refuse_case("refuse: NUL in a source - BuildError naming the file", tmp,
                (f"docs/litany/TEAM.md: contains NUL at byte {len(original) + 6}", "binary file"))
    write(team, original)

    registry = LAYER / "docs/litany/README.md"
    original = swap(registry, b"\x00" + registry.read_bytes())
    refuse_case("refuse: NUL in the layer registry read for the index - file named", tmp, ("docs/litany/README.md: contains NUL at byte 0",))
    write(registry, original)

    plain = (out / "setup/litany/docs/TEAM.md").read_bytes()  # the same source built without a BOM
    original = swap(team, b"\xef\xbb\xbf" + team.read_bytes())
    bom_out = Path(tempfile.mkdtemp(prefix="bom_", dir=tmp))
    code, output = gen("build", "--out", str(bom_out))
    built = bom_out / "setup/litany/docs/TEAM.md"
    data = built.read_bytes() if built.is_file() else b""
    expect("build: a source with a UTF-8 BOM is accepted, the build file has no BOM", code == 0 and data == plain
           and not data.startswith(b"\xef\xbb\xbf"), f"exit {code}: {output.strip()[-300:]}")
    write(team, original)


def codex_cases(tmp: Path, out: Path) -> None:
    """The Codex part: .codex/hooks.json with its own placeholder (the root with "/"), the hooks and the two tools it needs."""
    payload = out / "setup/litany"
    manifest = json.loads((payload / "MANIFEST.json").read_bytes())
    files = {item["path"]: item for item in manifest["files"]}
    wanted = {"codex/hooks.json": ".codex/hooks.json", "codex/hooks/codex_guard.py": ".codex/hooks/codex_guard.py",
              "codex/hooks/codex_session_start.py": ".codex/hooks/codex_session_start.py",
              "codex/hooks/test_codex_guard.py": ".codex/hooks/test_codex_guard.py", "tools/rules_text.py": "tools/litany/rules_text.py",
              "tools/agents_check.py": "tools/litany/agents_check.py"}
    got = {path: files[path]["target"] for path in wanted if path in files}
    expect("codex: the 4 files of .codex and the 2 tools are in the build with their targets", got == wanted, f"{got}")
    expect("codex: the probe of a real Codex stays with the layer owner", not [path for path in files if "codex_probe" in path])

    text = (payload / "codex/hooks.json").read_bytes().decode("utf-8")
    expect("codex: hooks.json has {{PROJECT_ROOT_SLASH}} in both commands, no owner's root, flag true, named in MANIFEST",
           text.count("{{PROJECT_ROOT_SLASH}}/.codex/hooks") == 2 and "l2offline" not in text.lower()
           and files["codex/hooks.json"]["placeholder"] is True and manifest.get("placeholder_slash") == "{{PROJECT_ROOT_SLASH}}", text)
    commands = [hook["command"] for groups in json.loads(text.replace("{{PROJECT_ROOT_SLASH}}", "E:/My Games (2)/Проект"))["hooks"].values()
                for group in groups for hook in group["hooks"]]
    expect("codex: hooks.json with a root with a space filled in is JSON, the commands name it whole", len(commands) == 2
           and all("E:/My Games (2)/Проект/.codex/hooks" in command for command in commands), f"{commands}")

    hooks = LAYER / ".codex/hooks.json"
    original = hooks.read_bytes()
    write(hooks, original.replace(b"D:/L2Offline", b"C:/Other"))
    refuse_case("refuse: hooks.json without the project root - nothing to fill, file named", tmp,
                (".codex/hooks.json: no project root to replace",))
    write(hooks, original.replace(b'"timeout": 20,', b'"timeout": 20'))
    refuse_case("refuse: hooks.json that is not JSON - file named", tmp, ("codex/hooks.json: is not JSON once the root is filled in",))
    write(hooks, original)
    agent = sorted((LAYER / ".claude/agents").glob("*.md"))[0]
    kept = swap(agent, agent.read_bytes() + b"\n{{PROJECT_ROOT_SLASH}}\n")
    refuse_case("refuse: {{PROJECT_ROOT_SLASH}} outside a .json - file named", tmp,
                (f"claude/agents/{agent.name}: placeholder {{{{PROJECT_ROOT_SLASH}}}} in a non-.json file",))
    write(agent, kept)

    # A guard of Codex that does not work after the install must not leave the owner's tree as an installable build.
    start = LAYER / ".codex/hooks/codex_guard.py"
    kept = swap(start, b"import sys\nsys.exit(0)\n")
    bad = Path(tempfile.mkdtemp(prefix="codex_bad_", dir=tmp))
    code, output = gen("build", "--out", str(bad))
    left = json.loads((bad / "setup/litany/MANIFEST.json").read_bytes()).get("format")
    expect("build: a Codex guard that lets everything through - code 1, MANIFEST not installable (format 0)", code == 1 and left == 0
           and "CODEX GUARD TEST FAILED" in output, f"exit {code}, format {left}: {output.strip()[-300:]}")
    write(start, kept)


def personal_cases(tmp: Path, out: Path) -> None:
    """Personal data in the payload: the words of the list, a key, no list; build and check, each spoiled in a copy."""
    team, words = LAYER / "docs/litany/TEAM.md", LAYER / WORDS
    text = team.read_bytes()
    written, record = snapshot(out), (LAYER / ".claude/litany-clone.json").read_bytes()
    for name, line, want in (("a word of the personal list", "said by Vasilek", "a word of the personal list, its line 2"),
                             ("a key", "AK" + "IA" + "ABCD1234" * 2, "an Amazon key"),
                             ("a password", "Pass" + "word = S3" + "cret-x", "a password"),
                             ("an address", "to jane" + "@" + "mailbox.org", "an e-mail address")):
        write(words, "# made up\nvasilek\n")
        write(team, line.encode() + b"\r\n" + text)
        refuse_case(f"build: {name} in a source - refused, the file, the line, the kind", tmp, (f"docs/TEAM.md:1 - {want}",))
    for name in ("refused quiet", "spoiled build"):
        (tmp / name).mkdir()
    code, output = gen("build", "--out", str(tmp / "refused quiet"))
    expect("build: what was found is not printed", code == 1 and "mailbox" not in output and "jane" not in output, output.strip()[-300:])
    write(team, text)
    words.unlink()
    refuse_case("build: no personal list - refused, what to create", tmp, ("there is no personal list", "Create it", "an empty file"))
    code, output = gen("check", "--out", str(out))
    expect("check: no personal list - failed", code == 1 and "there is no personal list" in output and "check FAILED" in output, output.strip()[-400:])
    write(words, "# made up\nПроект\n")
    code, output = gen("check", "--out", str(out))
    expect("check: a word added to the list after the build - failed, a file and a line named", code == 1
           and "a word of the personal list, its line 2" in output and "check FAILED" in output, output.strip()[-400:])
    script = LAYER / "tools/litany/clone_build.py"
    original = edit_text(script, "    personal = privacy_problems(texts)\n", "    personal = []\n")
    code, output = gen("check", "--out", str(out))
    expect("check (proof): without the look at personal data the same build passes", code == 0 and "check OK" in output, output.strip()[-400:])
    write(script, original)
    edit_text(script, "    problems = privacy_problems([(", "    problems = [] and privacy_problems([(")
    code, output = gen("build", "--out", str(tmp / "spoiled build"), self_test=False)
    expect("build (proof): without the look at personal data it is built", code == 0 and "build OK" in output, output.strip()[-400:])
    write(script, original)
    write(LAYER / ".claude/litany-clone.json", record)
    write(words, "")
    expect("personal data: the good build is untouched", snapshot(out) == written)


def clean_build_case(tmp: Path) -> None:
    """The real tree as it is (an unedited copy): the build passes the step-24 checks, flags fit the extensions."""
    layer = copy_layer(tmp / "layer_clean")
    out = tmp / "gen_clean"
    out.mkdir(parents=True, exist_ok=True)
    code, output = gen("build", "--out", str(out), layer=layer)
    manifest_path = out / "setup/litany/MANIFEST.json"
    files = json.loads(manifest_path.read_bytes()).get("files", []) if code == 0 and manifest_path.is_file() else []
    suffixes = sorted({Path(item["path"]).suffix for item in files})
    flagged = sorted(item["path"] for item in files if item["placeholder"] and not item["path"].endswith(".md") and item["path"] != "codex/hooks.json")
    expect(f"build: the real tree (unedited copy) builds - {len(files)} files, extensions {suffixes}", code == 0 and files
           and set(suffixes) <= {".md", ".py", ".json"} and not flagged and "build OK" in output,
           f"exit {code}, placeholder outside .md {flagged}: {output.strip()[-400:]}")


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

    personal_cases(tmp, out)
    step24_cases(tmp, out)
    codex_cases(tmp, out)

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
    clean_build_case(tmp)
    failed = [result for result in RESULTS if not result[1]]
    for name, ok, detail in RESULTS:
        say(f"  {'ok  ' if ok else 'FAIL'} {name}" + ("" if ok else f" - {detail}"))
    say(f"clone self-test: {len(RESULTS)} checked, failed {len(failed)}" + (" - ALL OK" if not failed and RESULTS else ""))
    if not failed and RESULTS:
        shutil.rmtree(tmp, ignore_errors=True)
    else:
        say(f"temporary tree kept: {tmp.as_posix()}")
    sys.exit(0 if not failed and RESULTS else 1)


if __name__ == "__main__":
    main()
