"""Builds the clone of the litany layer: the rules for Claude Code and Codex, a passive folder setup/litany of the shared repo.

The clone is installed by the step setup/24_litany (it reads MANIFEST.json; the hash contract below must not change).
  python tools/litany/clone_build.py build --out DIR      write DIR/setup/litany/** and DIR/setup/litany/MANIFEST.json
  python tools/litany/clone_build.py build --out DIR --proposals-done
                                                          the author's proposals are ported: remove proposals/ and build
  python tools/litany/clone_build.py check --out DIR      read-only: payload and tracked sources still match the manifest, no
                                                          personal data in the payload
  python tools/litany/clone_build.py proposals --out DIR  read-only: show the author's proposals (setup/litany/proposals)
  python tools/litany/clone_build.py -h | --help          this text
Exit 0 = done / all matches, 1 = build failed or a mismatch, 2 = usage error (nothing is written).
Hash: SHA-256 of the file bytes with every CRLF turned into LF (git may hand the files out with CRLF).
build and check look for personal data, keys and passwords in the payload with the rules of tools/litany/public_check.py: the
personal list .claude/private_words.txt must be there (an empty file = no such words).
Files of the build are written with CRLF. A successful build into another tree writes .claude/litany-clone.json here
({"format": 1, "out": ..., "built": ...}): the start hook of this layer finds the build by it.
"""
import difflib
import hashlib
import json
import re
import shutil
import subprocess
import sys
import tempfile
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
from public_check import CheckError, file_problems  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
GENERATOR = "tools/litany/clone_build.py"
PLACEHOLDER = "{{PROJECT_ROOT}}"
# Step 24 reads every file of the build as UTF-8 text, turns its line ends into CRLF and fills the placeholder with a raw
# path (D:\Work\Proj): only these kinds survive it, and only .md may hold the placeholder (JSON and Python strings break).
# .codex/hooks.json needs the root itself (Codex fills no variable in a hook command): its own placeholder, filled with the
# path written with "/" (D:/Work/Proj) - no backslash, so the JSON stays whole.
PAYLOAD_SUFFIXES = (".md", ".py", ".json")
PLACEHOLDER_SUFFIX = ".md"
PLACEHOLDER_SLASH = "{{PROJECT_ROOT_SLASH}}"
PLACEHOLDER_SLASH_SUFFIX = ".json"
SAMPLE_ROOT = "D:/With Space (1)/Проект"  # the JSON must parse with such a root too
UTF8_BOM = b"\xef\xbb\xbf"
# The owner's project root in any letter case, as D:\X, D:/X or D:\\X (inside JSON).
ROOT_RE = re.compile(r"D:(?:\\\\|\\|/)L2Offline", re.I)
MANIFEST = "MANIFEST.json"
PROPOSALS = "proposals"
PROPOSAL = "PROPOSAL.json"
PROPOSAL_STATUSES = ("modified", "new", "deleted")
FORMAT = 1
FORMAT_IN_PROGRESS = 0  # written before the guard self-test; check and the installer refuse it, a rebuild accepts it
STATE_PAYLOAD = "docs/README.md"  # the author's registry (debts, rakes): edits there are expected
# Payload files allowed to keep the owner's root: literal history and test data, copied as they are.
ROOT_ALLOWED = {"docs/ADR-0001-litany-triage.md", "claude/hooks/test_guard.py"}
CLONE_RECORD = Path(".claude") / "litany-clone.json"  # under ROOT: where the last clone build went (read by the start hook)
TEMPLATE_TOKEN = re.compile(r"\{\{[^{}]*\}\}")
USERS_DIR = re.compile(r"[\\/]users[\\/]", re.I)
RAKES_DROP = {"Живой раздел. Формат: дата — что случилось — правило — источник.", "Слой эти места не трогает: файлы автора."}
USAGE = "usage: clone_build.py build --out DIR [--proposals-done] | check --out DIR | proposals --out DIR | -h | --help"


class BuildError(Exception):
    pass


@dataclass(frozen=True)
class Patch:
    name: str
    old: str
    new: str


@dataclass
class Entry:
    source: str
    payload: str
    target: str | None
    transform: str  # "asis", "root", "slash", "readme", "index"
    patches: tuple[Patch, ...] = ()
    extra_tracks: tuple[str, ...] = ()
    text: str = ""
    tracks: list[dict[str, str]] = field(default_factory=list)

    @property
    def kind(self) -> str:
        if self.payload == STATE_PAYLOAD:
            return "state"
        return "doc" if self.target is None else "rules"


P1 = Patch(
    "P1",
    '    if branch == "main":\n'
    '        lines.append("[litany] WARNING: on main - it mirrors upstream; work on a branch (docs/litany/ADR-0001-litany-triage.md).")\n',
    '    if branch in ("main", "stage", "dev"):\n'
    '        lines.append(f"[litany] WARNING: on {branch} - work goes to a feature/* or fix/* branch from dev; dev only through a PR (CLAUDE.md 8).")\n',
)
SKILL_PATCHES = (
    Patch(
        "S1",
        "Рецепт компиляции и список харнессов — в `docs/litany/HANDOFF.md`, раздел «Как здесь собирать и проверять».",
        "Рецепт компиляции и список харнессов — в `docs/litany/HANDOFF.md`, раздел «Как здесь собирать и проверять»"
        " (файла ещё нет — его создаёт первое закрытие, шаг 5).",
    ),
    Patch(
        "S2",
        "Владелец этой копии — не автор; автор принимает работу через PR и должен видеть, что и почему менялось.",
        "Журнал нужен второму участнику проекта и тебе самому через месяц: что и почему менялось и чем проверено.",
    ),
    Patch("S3", "что проверить автору.", "что проверить второму участнику."),
    # Owner quiz 11.12: checking step numbers against a fresh dev before a PR is this copy's chore, not the author's; the ADR range
    # here is this copy's own (quiz 28.12, ADR-2006), the ranges of all three are in CLAUDE.md section 9.
    Patch(
        "S4",
        "- Новый ADR и новый раздел архитектуры — из диапазона владельца копии: ADR 2001–2999, разделы 19… (решение владельца\n"
        "  28.12, ADR-2006); свой следующий — `git fetch origin`, затем `python tools/dev_docs_test/dev_docs.py next`. Номера шагов\n"
        "  `setup\\NN_*` не поделены: перед PR сверь их со свежим `origin/dev` (`git ls-tree --name-only origin/dev setup/`), занятый\n"
        "  автором — сдвинь свой во всех ссылках, отдельным коммитом до слияния `dev`.\n",
        "",
    ),
    # Owner quiz 11.12 (incoming 18): this copy rebuilds the clone at session close; the author's close sends his rule edits back.
    Patch(
        "S5",
        "Клон слоя для автора (решение владельца 11.12): запусти `python .claude/hooks/session_start.py` и найди строки `[litany] clone:`.\n"
        "\n"
        "- `… layer source file(s) changed since the clone build …` — после коммита слоя (сборка из незакоммиченных исходников\n"
        "  помечается «с незакоммиченными правками») пересобери клон: `python tools/litany/clone_build.py build --out <корень>`, где\n"
        "  корень — поле `out` в `.claude/litany-clone.json`, затем `check --out <корень>`. Правился генератор — ещё\n"
        "  `python tools/litany/test_clone_build.py --tmp <пустая временная папка>`. Покажи владельцу `git -C <корень> status --short`\n"
        "  и `git -C <корень> diff --stat` и предложи коммит в ветке клона — по тем же правилам коммита.\n"
        "- `… proposals from the author …` — покажи их (`python tools/litany/clone_build.py proposals --out <корень>`) и разбери с\n"
        "  владельцем квизом; в слой сам не переноси. Перенесено — сборка с `--proposals-done`.\n",
        "Правки правил слоя — владельцу копии (решение владельца копии 11.12): запусти `python .claude/hooks/session_start.py`.\n"
        "Есть строка `[litany] clone: you edited N installed rule file(s)` — до коммита закрытия запусти\n"
        "`powershell -NoProfile -ExecutionPolicy Bypass -File setup\\24_litany.ps1 -Propose` с закрытым вводом (итог и причина\n"
        "отказа — в конце `setup\\logs\\24_litany.log`), покажи `setup\\litany\\proposals\\changes.diff` и включи папку\n"
        "`setup\\litany\\proposals\\` в коммит. Секреты, чужие и большие файлы шаг не берёт — они названы в логе.\n",
    ),
)
TEAM_PATCHES = (
    Patch(
        "T1",
        "**ГОТОВО** — 2026-12-01, вторая сессия из корня проекта: в списке типов все 6 ролей (проверено 6 из 6).",
        "**НЕ ОЦЕНЕНО на этой машине** — проверяет первая сессия после установки клона (у владельца копии — ГОТОВО 2026-12-01, 6 из 6).",
    ),
    Patch(
        "T2",
        "**ГОТОВО** — 2026-12-01, коммит `2026f71` + незакоммиченное дерево: 6 из 6 ролей запустились и сдали блок"
        " `Файлы / Сводка / Не проверено / Блокеры` (итоги — «Пробный запуск», таблица результатов) |",
        "**НЕ ОЦЕНЕНО на этой машине** — первая сессия после установки клона прогоняет «Пробный запуск»"
        " (у владельца копии — ГОТОВО 2026-12-01, 6 из 6; его итоги — таблица результатов ниже) |",
    ),
    Patch("T3", "Первая сессия после 2026-12-01 прогоняет", "Первая сессия после установки клона прогоняет"),
    Patch(
        "T4",
        "### Результаты пробного запуска 2026-12-01",
        "### Результаты пробного запуска у владельца копии, 2026-12-01 (для сравнения)",
    ),
)


def say(line: str = "") -> None:
    sys.stdout.buffer.write((line + "\n").encode("utf-8"))
    sys.stdout.buffer.flush()


def lf_hash(data: bytes) -> str:
    return hashlib.sha256(data.replace(b"\r\n", b"\n")).hexdigest()


def lf_text(path: Path, name: str | None = None) -> str:
    """The text with LF ends; raises BuildError naming the file when it is not strict UTF-8 (a BOM is allowed) or holds NUL."""
    data = path.read_bytes()
    label = name or path.as_posix()
    skip = len(UTF8_BOM) if data.startswith(UTF8_BOM) else 0
    try:
        text = data[skip:].decode("utf-8")
    except UnicodeDecodeError as error:
        raise BuildError(f"{label}: not UTF-8 at byte {error.start + skip} ({error.reason});"
                         " step 24 reads every file of the build as UTF-8 text")
    if "\0" in text:
        raise BuildError(f"{label}: contains NUL at byte {data.index(bytes(1))};"
                         " a binary file can not go into the build")
    return text.replace("\r\n", "\n")


def read_text(rel: str) -> str:
    path = ROOT / rel
    if not path.is_file():
        raise BuildError(f"source missing: {rel}")
    return lf_text(path, rel)


def read_json(path: Path) -> dict:
    if not path.is_file():
        raise BuildError(f"no {path.as_posix()}")
    try:
        data = json.loads(path.read_bytes().decode("utf-8-sig"))
    except ValueError as error:
        raise BuildError(f"{path.name} is unreadable: {error}")
    if not isinstance(data, dict):
        raise BuildError(f"{path.name} is not a JSON object")
    return data


def safe_rel(rel: object, where: str) -> str:
    """A relative forward-slash path that stays inside its folder; raises otherwise."""
    parts = rel.split("/") if isinstance(rel, str) else [""]
    if not rel or rel.startswith("/") or ":" in rel or "\\" in rel or ".." in parts or "" in parts:
        raise BuildError(f"{where} lists a path outside the folder: {rel!r}")
    return rel


def entries() -> list[Entry]:
    """The file table; agents and skills are listed from the disk, so a new profile needs no change here."""
    result = [
        Entry(".claude/settings.json", "claude/settings.json", ".claude/settings.json", "asis"),
        Entry(".claude/hooks/guard.py", "claude/hooks/guard.py", ".claude/hooks/guard.py", "asis"),
        Entry(".claude/hooks/test_guard.py", "claude/hooks/test_guard.py", ".claude/hooks/test_guard.py", "asis"),
        Entry(".claude/hooks/session_start.py", "claude/hooks/session_start.py", ".claude/hooks/session_start.py", "asis", (P1,)),
        Entry("tools/litany/clone_src/litany.md", "claude/rules/litany.md", ".claude/rules/litany.md", "asis",
              extra_tracks=(".claude/rules/litany.md",)),
        Entry(".codex/hooks.json", "codex/hooks.json", ".codex/hooks.json", "slash"),
        Entry(".codex/hooks/codex_guard.py", "codex/hooks/codex_guard.py", ".codex/hooks/codex_guard.py", "asis"),
        Entry(".codex/hooks/codex_session_start.py", "codex/hooks/codex_session_start.py", ".codex/hooks/codex_session_start.py", "asis"),
        Entry(".codex/hooks/test_codex_guard.py", "codex/hooks/test_codex_guard.py", ".codex/hooks/test_codex_guard.py", "asis"),
        Entry("docs/litany/TEAM.md", "docs/TEAM.md", "docs/litany/TEAM.md", "asis", TEAM_PATCHES),
        Entry("docs/litany/ADR-0001-litany-triage.md", "docs/ADR-0001-litany-triage.md", "docs/litany/ADR-0001-litany-triage.md", "asis"),
        Entry("docs/litany/ADR-0005-agent-team.md", "docs/ADR-0005-agent-team.md", "docs/litany/ADR-0005-agent-team.md", "asis"),
        Entry("docs/litany/prestart-litany.md", "docs/prestart-litany.md", "docs/litany/prestart-litany.md", "asis"),
        Entry("tools/litany/clone_src/layer_index.md", STATE_PAYLOAD, "docs/litany/README.md", "index",
              extra_tracks=("docs/litany/README.md",)),
        Entry("tools/litany/module_map.py", "tools/module_map.py", "tools/litany/module_map.py", "asis"),
        Entry("tools/litany/team_check.py", "tools/team_check.py", "tools/litany/team_check.py", "asis"),
        Entry("tools/litany/rules_text.py", "tools/rules_text.py", "tools/litany/rules_text.py", "asis"),
        Entry("tools/litany/agents_check.py", "tools/agents_check.py", "tools/litany/agents_check.py", "asis"),
        Entry("tools/litany/clone_src/README.md", "README.md", None, "readme"),
    ]
    agents = sorted((ROOT / ".claude" / "agents").glob("*.md"))
    if not agents:
        raise BuildError("no profiles in .claude/agents")
    for path in agents:
        result.append(Entry(f".claude/agents/{path.name}", f"claude/agents/{path.name}", f".claude/agents/{path.name}", "root"))
    skills = sorted((ROOT / ".claude" / "skills").glob("*/SKILL.md"))
    if not skills:
        raise BuildError("no skills in .claude/skills")
    for path in skills:
        name = path.parent.name
        patches = SKILL_PATCHES if name == "close-session" else ()
        result.append(Entry(f".claude/skills/{name}/SKILL.md", f"claude/skills/{name}/SKILL.md", f".claude/skills/{name}/SKILL.md",
                            "root", patches))
    return result


def git(*args: str) -> str:
    try:
        done = subprocess.run(["git", "-C", str(ROOT), *args], capture_output=True, timeout=30)
    except Exception as error:
        raise BuildError(f"git {' '.join(args[:2])} could not run: {error}")
    if done.returncode != 0:
        raise BuildError(f"git {' '.join(args[:2])} failed: {done.stderr.decode('utf-8', 'replace').strip()}")
    return done.stdout.decode("utf-8", "replace").strip()


def apply_patches(text: str, patches: tuple[Patch, ...], source: str) -> str:
    for patch in patches:
        found = text.count(patch.old)
        if found != 1:
            raise BuildError(f"patch {patch.name}: anchor found {found} time(s) in {source}, exactly 1 expected")
        text = text.replace(patch.old, patch.new)
    return text


def replace_root(text: str, token: str = PLACEHOLDER) -> tuple[str, int]:
    return ROOT_RE.subn(token, text)


def section_body(text: str, heading: str, source: str) -> str:
    match = re.search(r"^## " + re.escape(heading) + r"[ \t]*\n(.*?)(?=^## |\Z)", text, re.S | re.M)
    if not match:
        raise BuildError(f"{source}: no section '## {heading}'")
    lines = [line for line in match.group(1).split("\n") if line.strip() not in RAKES_DROP]
    while lines and not lines[0].strip():
        lines.pop(0)
    while lines and not lines[-1].strip():
        lines.pop()
    if not lines:
        raise BuildError(f"{source}: section '## {heading}' is empty")
    return "\n".join(lines)


def fill(text: str, token: str, value: str, source: str) -> str:
    if token not in text:
        raise BuildError(f"template {source}: no {token}")
    return text.replace(token, value)


def render(entry: Entry, stamp: str) -> int:
    """Sets entry.text; returns the number of root literals replaced by the placeholder."""
    text = apply_patches(read_text(entry.source), entry.patches, entry.source)
    replaced = 0
    if entry.transform == "root":
        text, replaced = replace_root(text)
    elif entry.transform == "slash":
        text, replaced = replace_root(text, PLACEHOLDER_SLASH)
        if not replaced:
            raise BuildError(f"{entry.source}: no project root to replace - its commands must name the hooks by the full path")
    elif entry.transform in ("readme", "index"):
        text = fill(text, "{{BUILD_STAMP}}", stamp, entry.source)
    if entry.transform == "index":
        layer = read_text("docs/litany/README.md")
        text = fill(text, "{{RAKES}}", section_body(layer, "Грабли проекта", "docs/litany/README.md"), entry.source)
        text = fill(text, "{{PROPOSALS}}", section_body(layer, "Предложения автору", "docs/litany/README.md"), entry.source)
        text, replaced = replace_root(text)
    entry.text = text
    entry.tracks = []
    for rel in (entry.source, *entry.extra_tracks):
        path = ROOT / rel
        if not path.is_file():
            raise BuildError(f"tracked source missing: {rel}")
        entry.tracks.append({"path": rel, "sha256": lf_hash(path.read_bytes())})
    return replaced


def privacy_problems(files: list[tuple[str, bytes]]) -> list[str]:
    """Personal data in the payload files (name, bytes): the rules of public_check.py and any path through a users folder."""
    problems = [f"{name}: a users folder path" for name, data in files if USERS_DIR.search(data.decode("utf-8", "replace"))]
    try:
        return problems + file_problems(ROOT, files)
    except CheckError as error:
        return [*problems, f"personal data not looked for: {error}"]


def check_payload(items: list[Entry]) -> list[str]:
    problems = privacy_problems([(entry.payload, entry.text.encode("utf-8")) for entry in items])
    for entry in items:
        suffix = Path(entry.payload).suffix
        if suffix not in PAYLOAD_SUFFIXES:
            problems.append(f"{entry.payload}: extension {suffix or '(none)'} is not one of {', '.join(PAYLOAD_SUFFIXES)};"
                            " step 24 reads every file of the build as UTF-8 text with CRLF")
        if PLACEHOLDER in entry.text and suffix != PLACEHOLDER_SUFFIX:
            problems.append(f"{entry.payload}: placeholder {PLACEHOLDER} in a non-{PLACEHOLDER_SUFFIX} file - use"
                            " ${CLAUDE_PROJECT_DIR} in settings and hooks; step 24 fills a raw path")
        if PLACEHOLDER_SLASH in entry.text and suffix != PLACEHOLDER_SLASH_SUFFIX:
            problems.append(f"{entry.payload}: placeholder {PLACEHOLDER_SLASH} in a non-{PLACEHOLDER_SLASH_SUFFIX} file")
        if suffix == ".json":
            try:
                json.loads(entry.text.replace(PLACEHOLDER_SLASH, SAMPLE_ROOT))
            except ValueError as error:
                problems.append(f"{entry.payload}: is not JSON once the root is filled in ({error})")
        for token in sorted(set(TEMPLATE_TOKEN.findall(entry.text)) - {PLACEHOLDER, PLACEHOLDER_SLASH}):
            problems.append(f"{entry.payload}: template token {token} left")
        if entry.payload not in ROOT_ALLOWED and ROOT_RE.search(entry.text):
            problems.append(f"{entry.payload}: the owner's project root is left in the text")
    return problems


def manifest_paths(payload_dir: Path) -> list[str]:
    """Paths listed by an existing manifest; raises when the manifest is unreadable or a path leaves the folder."""
    data = read_json(payload_dir / MANIFEST)
    return [safe_rel(item.get("path", ""), f"old {MANIFEST}") for item in data.get("files", [])]


def clear_old(payload_dir: Path) -> None:
    """Removes a previous build; refuses when the folder holds any file the old manifest does not list.

    The folder proposals/ is not judged here: build refuses or removes it before (see build).
    """
    if not payload_dir.exists():
        return
    present = sorted(p.relative_to(payload_dir).as_posix() for p in payload_dir.rglob("*") if p.is_file())
    present = [rel for rel in present if rel.split("/")[0] != PROPOSALS]
    listed: list[str] = []
    if (payload_dir / MANIFEST).is_file():
        try:
            listed = manifest_paths(payload_dir)
        except (BuildError, AttributeError) as error:
            raise BuildError(f"old {MANIFEST} is unreadable ({error}); nothing removed")
    foreign = [rel for rel in present if rel != MANIFEST and rel not in listed]
    if foreign:
        raise BuildError(f"{payload_dir} holds files not in its {MANIFEST}; nothing removed:\n" + "\n".join(f"  - {rel}" for rel in foreign))
    for rel in [*listed, MANIFEST]:
        (payload_dir / rel).unlink(missing_ok=True)
    for folder in sorted((p for p in payload_dir.rglob("*") if p.is_dir()), key=lambda p: len(p.parts), reverse=True):
        if not any(folder.iterdir()):
            folder.rmdir()


def manifest_text(items: list[Entry], built: str, commit: str, dirty: bool, file_format: int) -> str:
    files = []
    for entry in sorted(items, key=lambda e: e.payload):
        files.append({
            "path": entry.payload,
            "target": entry.target,
            "kind": entry.kind,
            "sha256": lf_hash(entry.text.encode("utf-8")),
            "placeholder": PLACEHOLDER in entry.text or PLACEHOLDER_SLASH in entry.text,
            "source": entry.source,
            "tracks": entry.tracks,
        })
    data = {
        "format": file_format,
        "generator": GENERATOR,
        "built": built,
        "source_commit": commit,
        "source_dirty": dirty,
        "placeholder": PLACEHOLDER,
        "placeholder_slash": PLACEHOLDER_SLASH,
        "files": files,
    }
    return json.dumps(data, ensure_ascii=False, indent=2) + "\n"


def crlf_bytes(text: str) -> bytes:
    """Text files of the build are written as git checks them out (.gitattributes: text=auto eol=crlf); hashes ignore it."""
    return text.replace("\r\n", "\n").replace("\n", "\r\n").encode("utf-8")


def record_build(out: Path, built: str) -> None:
    """Tells the start hook of this layer where the clone build lives; a build into the layer root needs no record."""
    if out.resolve() == ROOT.resolve():
        return
    record = ROOT / CLONE_RECORD
    record.parent.mkdir(parents=True, exist_ok=True)
    data = {"format": FORMAT, "out": str(out.resolve()), "built": built}
    record.write_bytes((json.dumps(data, ensure_ascii=False) + "\n").encode("utf-8"))
    say(f"clone record: {record.as_posix()}")


def run_test(name: str, test: Path) -> bool:
    done = subprocess.run([sys.executable, str(test)], capture_output=True, timeout=300)
    say(f"{name}: python {test.as_posix()} -> exit {done.returncode}")
    for line in (done.stdout + done.stderr).decode("utf-8", "replace").replace("\r\n", "\n").rstrip().split("\n"):
        say(f"  | {line}")
    return done.returncode == 0


def self_test(payload_dir: Path, items: list[Entry]) -> bool:
    """The guard where it lies in the payload, then the Codex hooks in a copy laid out as step 24 lays it, on a path with a space
    (the hooks find each other and the root by the places of the installed files)."""
    good = run_test("guard self-test", payload_dir / "claude" / "hooks" / "test_guard.py")
    with tempfile.TemporaryDirectory(prefix="litany self test ") as name:
        root = Path(name).resolve()
        for entry in items:
            if entry.target is not None:
                text = entry.text.replace(PLACEHOLDER_SLASH, root.as_posix()).replace(PLACEHOLDER, str(root))
                path = root / entry.target
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(crlf_bytes(text))
        return run_test("Codex guard self-test", root / ".codex" / "hooks" / "test_codex_guard.py") and good


def build(out: Path, proposals_done: bool) -> int:
    payload_dir = out / "setup" / "litany"
    proposals_dir = payload_dir / PROPOSALS
    if proposals_dir.exists() and not proposals_done:
        say("build FAILED: proposals from the author are pending - review them (proposals), port by a quiz,"
            " then build --proposals-done")
        return 1
    now = datetime.now(timezone.utc)
    commit = git("rev-parse", "--short", "HEAD")
    items = entries()
    sources = sorted({rel for entry in items for rel in (entry.source, *entry.extra_tracks)} | {"docs/litany/README.md"})
    dirty = bool(git("status", "--porcelain", "--untracked-files=all", "--", *sources))
    stamp = f"{now:%Y-%m-%d} (слой {commit}{', с незакоммиченными правками' if dirty else ''})"
    replaced = sum(render(entry, stamp) for entry in items)
    patches = sum(len(entry.patches) for entry in items)
    problems = check_payload(items)
    if problems:
        raise BuildError("payload checks failed:\n" + "\n".join(f"  - {line}" for line in problems))
    if proposals_dir.exists():
        shutil.rmtree(proposals_dir)
        say(f"proposals removed (ported): {proposals_dir.as_posix()}")
    clear_old(payload_dir)
    for entry in items:
        path = payload_dir / entry.payload
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(crlf_bytes(entry.text))
    built = now.strftime("%Y-%m-%dT%H:%M:%SZ")
    manifest = payload_dir / MANIFEST
    manifest.write_bytes(crlf_bytes(manifest_text(items, built, commit, dirty, FORMAT_IN_PROGRESS)))
    say(f"files: {len(items)} | root replaced by {PLACEHOLDER}: {replaced} | patches applied: {patches} of {patches}")
    say(f"source: {commit}{' (uncommitted changes in the sources)' if dirty else ''}")
    if not self_test(payload_dir, items):
        say(f"build FAILED: a guard self-test of the payload failed; {MANIFEST} left with format {FORMAT_IN_PROGRESS} (not installable)")
        return 1
    manifest.write_bytes(crlf_bytes(manifest_text(items, built, commit, dirty, FORMAT)))
    say(f"manifest: {manifest.as_posix()}")
    record_build(out, built)
    say("build OK")
    return 0


def pending_count(proposals_dir: Path) -> str:
    try:
        return str(len(read_json(proposals_dir / PROPOSAL).get("files", [])))
    except BuildError:
        return f"? ({PROPOSAL} missing or unreadable)"


def check(out: Path) -> int:
    payload_dir = out / "setup" / "litany"
    manifest = payload_dir / MANIFEST
    if not manifest.is_file():
        say(f"check FAILED: no {manifest.as_posix()}")
        return 1
    try:
        data = read_json(manifest)
        manifest_paths(payload_dir)
    except (BuildError, AttributeError) as error:
        say(f"check FAILED: {MANIFEST} is unreadable: {error}")
        return 1
    if data.get("format") != FORMAT:
        say(f"check FAILED: {MANIFEST} format {data.get('format')!r}, {FORMAT} expected")
        return 1
    edited, changed, texts, payloads, tracked = [], [], [(MANIFEST, manifest.read_bytes())], 0, 0
    for item in data.get("files", []):
        path = payload_dir / item["path"]
        payloads += 1
        if not path.is_file():
            edited.append(f"{item['path']} (missing)")
        else:
            texts.append((item["path"], path.read_bytes()))
            if lf_hash(texts[-1][1]) != item.get("sha256"):
                edited.append(item["path"])
        for track in item.get("tracks", []):
            tracked += 1
            source = ROOT / track["path"]
            if not source.is_file() or lf_hash(source.read_bytes()) != track.get("sha256"):
                changed.append(track["path"])
    if edited:
        say("payload edited by hand:")
        for rel in edited:
            say(f"  - {rel}")
    if changed:
        say("source changed since build - rebuild:")
        for rel in sorted(set(changed)):
            say(f"  - {rel}")
    if (payload_dir / PROPOSALS).exists():
        say(f"proposals pending: {pending_count(payload_dir / PROPOSALS)} file(s)")
    personal = privacy_problems(texts)
    if personal:
        say("personal data in the payload:")
        for line in personal:
            say(f"  - {line}")
    say(f"checked {payloads} payload files, {tracked} tracked sources")
    ok = payloads > 0 and not edited and not changed and not personal
    say("check OK" if ok else "check FAILED")
    return 0 if ok else 1


def proposed_text(folder: Path, rel: str, item: dict) -> str:
    """The proposed text of one entry; raises when the file disagrees with its record."""
    path = folder / "files" / rel
    if item.get("status") == "deleted":
        if item.get("sha256") is not None or path.exists():
            raise BuildError(f"{rel}: status deleted, but sha256 is set or proposals/files/{rel} exists")
        return ""
    if not path.is_file():
        raise BuildError(f"{rel}: no proposals/files/{rel}")
    if lf_hash(path.read_bytes()) != item.get("sha256"):
        raise BuildError(f"{rel}: proposals/files/{rel} does not match its sha256 in {PROPOSAL}")
    return lf_text(path)


def proposals(out: Path) -> int:
    payload_dir = out / "setup" / "litany"
    folder = payload_dir / PROPOSALS
    if not folder.exists():
        say("no proposals")
        return 0
    data = read_json(folder / PROPOSAL)
    if data.get("format") != FORMAT:
        raise BuildError(f"{PROPOSAL} format {data.get('format')!r}, {FORMAT} expected")
    current = {item["path"]: item for item in read_json(payload_dir / MANIFEST).get("files", [])}
    errors, total, on_current = [], 0, 0
    for item in data.get("files", []):
        try:
            rel = safe_rel(item.get("path", ""), PROPOSAL)
            if item.get("status") not in PROPOSAL_STATUSES:
                raise BuildError(f"{rel}: status {item.get('status')!r} is not one of {', '.join(PROPOSAL_STATUSES)}")
            new_text = proposed_text(folder, rel, item)
        except BuildError as error:
            errors.append(str(error))
            continue
        total += 1
        known = current.get(rel)
        based = (known or {}).get("sha256") == item.get("base_sha256")
        on_current += based
        if item["status"] == "new":
            source = "new file - choose its source"
        else:
            source = known["source"] if known else "not in the current build"
        say(f"== {rel} [{item['status']}] - {'based on the current build' if based else 'based on an older build'}"
            f" - our source: {source}")
        old_path = payload_dir / rel
        old_text = lf_text(old_path) if old_path.is_file() else ""
        for line in difflib.unified_diff(old_text.splitlines(), new_text.splitlines(), f"payload/{rel}",
                                         f"proposals/files/{rel}", lineterm=""):
            say(line)
    for line in errors:
        say(f"  - {line}")
    say(f"{total} file(s): {on_current} based on the current build")
    if errors:
        say(f"proposals FAILED: {len(errors)} entry(ies) do not match their files")
        return 1
    return 0


def parse(args: list[str]) -> tuple[str, Path, bool] | None:
    if len(args) not in (3, 4) or args[0] not in ("build", "check", "proposals") or args[1] != "--out":
        return None
    if not args[2] or args[2].startswith("-"):
        return None
    if len(args) == 4 and (args[0] != "build" or args[3] != "--proposals-done"):
        return None
    return args[0], Path(args[2]).resolve(), len(args) == 4


def main() -> None:
    args = sys.argv[1:]
    if args in (["-h"], ["--help"]):
        say(__doc__.rstrip())
        sys.exit(0)
    parsed = parse(args)
    if parsed is None:
        say(USAGE)
        sys.exit(2)
    command, out, proposals_done = parsed
    if not out.is_dir():
        say(f"--out must be an existing folder: {out.as_posix()}")
        say(USAGE)
        sys.exit(2)
    try:
        if command == "build":
            code = build(out, proposals_done)
        elif command == "check":
            code = check(out)
        else:
            code = proposals(out)
    except BuildError as error:
        say(f"{command} FAILED: {error}")
        code = 1
    sys.exit(code)


if __name__ == "__main__":
    main()
