"""Self-test of tools/litany/rules_text.py, of the two start hooks that use it and of tools/litany/agents_check.py.

  python tools/litany/test_rules_text.py [--claude FILE] [--tmp DIR]
    --claude FILE   the real CLAUDE.md to cut (default: the one of this project)
    --tmp DIR       temporary folders inside DIR (kept when a case fails); default - the system temp

What is checked: the required text (the real file and made-up ones: a renamed heading, a missing or doubled section, Latin
letters, CRLF, a fenced block, a point that does not separate), the record of seen rules (first start, two sessions, 24 hours, a
damaged record, a big change), the rules of dev against a throw-away bare repository instead of GitHub (newer, the same, own
edits, no network, a fetch that hangs, no git ...), the entry AGENTS.md. After that every rule is spoiled in a copy of the code
(MUTANTS): the same checks must find each spoiled copy. The real repository and the network are never asked.
Exit 0 = all as expected; prints the numbers. Zero checked is a failure.
"""
import importlib.util
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
RULES = ROOT / "tools" / "litany" / "rules_text.py"
AGENTS = ROOT / "tools" / "litany" / "agents_check.py"
START_HOOK = ROOT / ".codex" / "hooks" / "codex_session_start.py"
TITLE_2, TITLE_7 = "Правила против галлюцинаций", "Окружение"  # the words of the real CLAUDE.md the hook knows its two parts by
POINT_3 = "3. Вызывать ядро Mobius разрешено"
HOUR = 3600
NOW = 1_800_000_000.0
Results = list[tuple[str, bool, str]]


def load(path: Path, name: str):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def write(path: Path, data: str | bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data if isinstance(data, bytes) else data.encode("utf-8"))


def made_up(**changes: str) -> str:
    """A small CLAUDE.md with every section; changes: n2="..." puts another text instead of section 2 ("" - no such section)."""
    parts = {"intro": "# Rules\n\nintroduction\n"}
    for number in ("1", "2", "3", "4", "4а", "4б", "5", "6", "7", "8", "9"):
        parts["n" + number] = f"## {number}. Title {number}\n\n1. rule {number}-one\n2. rule {number}-two\n"
    parts["n2"] = f"## 2. {TITLE_2}\n\n1. alpha\n2. beta\n{POINT_3} gamma AiHunt.java\n   gamma tail\n4. delta\n"
    parts["n7"] = f"## 7. {TITLE_7}\n\n- environment line\n"
    parts.update(changes)
    return "\n".join(text for text in parts.values() if text)


# --- the required text ------------------------------------------------------------------------------------------------

def text_checks(rt, claude: Path) -> Results:
    out: Results = []

    def expect(name: str, ok: bool, detail: str = "") -> None:
        out.append((f"text: {name}", bool(ok), detail))

    real, reason = rt.read_rules(claude)
    expect("the real CLAUDE.md is read", real is not None, reason)
    if real is not None:
        body, warnings = rt.required_text(real)
        lines, sections = real.split("\n"), rt.sections(real)
        covered = [index for section in sections for index in range(section.start, section.end)]
        expect("the sections cover every line of the real file once", covered == list(range(len(lines))))
        missing = rt.missing_sections(real)
        expect("the real file: a warning per missing section and no other", len(warnings) == len(missing), f"{warnings}")
        given = body.split("\n")
        kept = [line for section in sections if section.number not in ("2", "7") for line in lines[section.start:section.end]]
        rest = iter(given)
        lost = [line for line in kept if line.strip() and not any(line == other for other in rest)]
        expect(f"the real file: every line of the required sections is given in order ({len(kept)} lines)", kept and not lost, f"{lost[:3]}")
        split = next((section for section in sections if section.number == "2"), None)
        point = rt.split_point(lines, split) if split else None
        expect("the real file: point 3 of section 2 stands apart", point is not None)
        if point:
            around = lines[split.start:point[0]] + lines[point[1]:split.end]
            expect("the real file: the other points of section 2 are given, the inside of point 3 is not",
                   all(line in given for line in around) and not any(line in given for line in lines[point[0] + 1:point[1]] if len(line) > 60))
        expect("the real file: section 7 is a line that says how to look it up", "[not given here: section 7, lines " in body
               and 'rg -n -F "hunt_fixes_test" CLAUDE.md' in body and 'rg -n -F "AiHunt.java" CLAUDE.md' in body)

    plain = made_up()
    body, warnings = rt.required_text(plain)
    expect("made up: no warning; sections 1-6, 8, 9 whole, 7 and 2.3 as lines", not warnings and "rule 9-two" in body
           and "rule 4б-two" in body and "introduction" in body and "gamma tail" not in body and "environment line" not in body
           and "4. delta" in body and "2. beta" in body, f"{warnings}")
    expect("CRLF and LF give the same text", rt.required_text(rt.lf(plain.replace("\n", "\r\n"))) == (body, warnings))
    crlf = tempfile.mkdtemp(prefix="crlf_")
    try:
        write(Path(crlf) / "CLAUDE.md", b"\xef\xbb\xbf" + plain.replace("\n", "\r\n").encode("utf-8"))
        expect("a file with a BOM and CRLF is read as the same text", rt.read_rules(Path(crlf) / "CLAUDE.md")[0] == plain)
    finally:
        shutil.rmtree(crlf, ignore_errors=True)
    renamed = plain.replace("## 5. Title 5", "## 5. Quite another name")
    expect("a renamed heading is found by its number", rt.required_text(renamed)[1] == [] and "rule 5-two" in rt.required_text(renamed)[0])
    latin = plain.replace("## 4а.", "## 4a.").replace("## 4б.", "## 4B.")
    expect("4a / 4B in Latin letters are 4а / 4б", rt.required_text(latin)[1] == [], f"{rt.required_text(latin)[1]}")
    _, warnings = rt.required_text(made_up(n6=""))
    expect("a missing section is named in a warning", len(warnings) == 1 and "no section 6 " in warnings[0], f"{warnings}")
    _, warnings = rt.required_text(made_up(n7=""))
    expect("a missing section 7 is named too", len(warnings) == 1 and "no section 7 " in warnings[0], f"{warnings}")
    body, warnings = rt.required_text(plain + "\n## 10. New one\n\nnew rule\n\n## Without a number\n\nloose rule\n")
    expect("sections the hook does not know are given in full, with warnings", "new rule" in body and "loose rule" in body
           and len(warnings) == 2, f"{warnings}")
    body, warnings = rt.required_text(plain + f"\n## 7. {TITLE_7}\n\nsecond environment\n")
    expect("a second section 7 is given in full, with a warning", "second environment" in body and len(warnings) == 1, f"{warnings}")
    for name, broken in (("point 4 is gone", "1. alpha\n2. beta\n3. gamma\n   gamma tail\n"),
                         ("two points 3", "1. alpha\n2. beta\n3. gamma\n   gamma tail\n3. again\n4. delta\n"),
                         ("a point 3 again later", "1. alpha\n2. beta\n3. gamma\n   gamma tail\n4. delta\n3. again\n"),
                         ("the order is broken", "1. alpha\n3. gamma\n   gamma tail\n2. beta\n4. delta\n")):
        body, warnings = rt.required_text(made_up(n2=f"## 2. {TITLE_2}\n\n" + broken.replace("3. gamma", f"{POINT_3} gamma")))
        expect(f"point 3 does not separate ({name}) - the section whole, with a warning", "gamma tail" in body and len(warnings) == 1
               and "did not separate" in warnings[0], f"{warnings}")
    # the number alone is not enough: a rule put in at the number of a reference part must not vanish
    shifted = plain.replace("## 9.", "## 10.").replace("## 8.", "## 9.").replace("## 7.", "## 8.").replace(
        f"## 8. {TITLE_7}", f"## 7. New rules\n\n- never do this\n\n## 8. {TITLE_7}")
    body, warnings = rt.required_text(shifted)
    expect("a new section 7, the old ones moved down: all is given in full, with a warning", "never do this" in body and "environment line" in body
           and "rule 9-two" in body and "not given here: section" not in body and any('is headed "New rules"' in line for line in warnings), f"{warnings}")
    body, warnings = rt.required_text(plain.replace(f"## 7. {TITLE_7}", "## 7. The machine"))
    expect("section 7 under another heading - in full, one warning", "environment line" in body and len(warnings) == 1
           and 'headed "The machine", not' in warnings[0], f"{warnings}")
    body, warnings = rt.required_text(plain.replace(f"## 2. {TITLE_2}", "## 2. Core calls"))
    expect("section 2 under another heading - in full, one warning", "gamma tail" in body and len(warnings) == 1
           and 'headed "Core calls", not' in warnings[0], f"{warnings}")
    body, warnings = rt.required_text(plain.replace("2. beta\n", "2. beta\n3. never do that\n").replace("4. delta", "5. delta").replace(
        POINT_3, "4." + POINT_3[2:]))
    expect("a new point 3 in section 2 - in full, one warning", "never do that" in body and "gamma tail" in body and len(warnings) == 1
           and "begin with" in warnings[0], f"{warnings}")
    noted = plain.replace(f"## 7. {TITLE_7}", f"## 7. {TITLE_7} (12.12)")
    expect("a remark in brackets after the heading changes nothing", rt.required_text(noted)[1] == []
           and "environment line" not in rt.required_text(noted)[0], f"{rt.required_text(noted)[1]}")
    fenced = made_up(n3="## 3. Title 3\n\n```text\n## 7. not a heading\n```\nrule after the fence\n")
    body, warnings = rt.required_text(fenced)
    expect("a heading inside a fenced block is no heading", "## 7. not a heading" in body and "rule after the fence" in body
           and not warnings, f"{warnings}")
    body, warnings = rt.required_text("no headings at all\n")
    expect("a file without sections is given whole, a warning per section", "no headings at all" in body
           and len(warnings) == len(rt.EXPECTED), f"{len(warnings)}")
    return out


# --- what changed since the last starts -------------------------------------------------------------------------------

def seen_checks(rt, tmp: Path) -> Results:
    out: Results = []

    def expect(name: str, ok: bool, detail: str = "") -> None:
        out.append((f"seen: {name}", bool(ok), detail))

    def fresh(name: str) -> Path:
        root = tmp / name
        write(root / ".codex/hooks.json", "{}")
        write(root / "CLAUDE.md", made_up())
        write(root / ".claude/rules/litany.md", "# layer\n\nlayer rule\n")
        return root

    def start(root: Path, hours: float = 0) -> str:
        return "\n".join(rt.changes_lines(root, NOW + hours * HOUR))

    root = fresh("a")
    first = start(root)
    record = root / ".codex/local/rules_seen.json"
    expect("the first start makes a snapshot and says so", "first start here - a snapshot of CLAUDE.md, .claude/rules/litany.md" in first
           and "RULES CHANGED" not in first and json.loads(record.read_bytes())["format"] == 1, first)
    expect("the record is out of git by its own .gitignore", b"\n*\n" in (root / ".codex/local/.gitignore").read_bytes())
    expect("the second start without changes: one line", start(root, 1) == "[codex] rules: no change since the last starts", start(root, 1))
    write(root / "CLAUDE.md", made_up().replace("\n", "\r\n"))
    expect("the same text with CRLF is no change", start(root, 1) == "[codex] rules: no change since the last starts")

    changed = made_up().replace("rule 8-two", "rule 8-two, now stricter").replace("gamma tail", "gamma tail, new")
    write(root / "CLAUDE.md", changed)
    text = start(root, 2)
    expect("a change is shown: file, sections with counts, the lines", "RULES CHANGED: CLAUDE.md" in text
           and 'section 8 "Title 8" +1 -1' in text and "section 2 point 3 +1 -1" in text and "- 2. rule 8-two" in text
           and "+ 2. rule 8-two, now stricter" in text and '@@ CLAUDE.md, section 8 "Title 8", line ' in text, text)
    expect("the second session at the same time gets it too", "now stricter" in start(root, 2.1))
    expect("23 hours later it is still shown", "now stricter" in start(root, 25))
    write(root / ".claude/rules/litany.md", "# layer\n\nlayer rule, newer\n")
    text = start(root, 25.5)
    expect("a change of the layer rules is shown beside it", "RULES CHANGED: .claude/rules/litany.md" in text and "now stricter" in text, text)
    text = start(root, 26.5)
    expect("24 hours after the first showing it is over, the later change is not", "now stricter" not in text
           and "layer rule, newer" in text, text)
    expect("after everything is shown - one line again", start(root, 60) == "[codex] rules: no change since the last starts", start(root, 60))
    expect("no temporary file is left", not list((root / ".codex/local").glob("*.tmp")))

    write(root / "CLAUDE.md", changed.replace("rule 1-one", "rule 1-one A"))
    start(root, 61)
    write(root / "CLAUDE.md", changed)
    expect("a change taken back is no change", start(root, 62) == "[codex] rules: no change since the last starts", start(root, 62))
    write(root / "CLAUDE.md", changed.replace("rule 1-one", "rule 1-one A"))
    start(root, 63)
    write(root / "CLAUDE.md", changed.replace("rule 1-one", "rule 1-one B"))
    text = start(root, 64)
    expect("two changes in a row are shown against the oldest unread text", "- 1. rule 1-one\n" in text and "rule 1-one B" in text
           and "rule 1-one A" not in text, text)
    for step in range(12):
        write(root / "CLAUDE.md", changed.replace("rule 1-one", f"rule 1-one step {step}"))
        text = start(root, 65 + step / 10)
    versions = json.loads(record.read_bytes())["files"]["CLAUDE.md"]
    expect("the record does not grow without end and keeps the oldest unread text", len(versions) <= rt.MAX_VERSIONS
           and "- 1. rule 1-one\n" in text and "step 11" in text, f"{len(versions)}: {text[-300:]}")

    for name, data in (("cut", b'{"format": 1, "files": {'), ("of another format", b'{"format": 2, "files": {}}'),
                       ("without versions", b'{"format": 1, "files": {"CLAUDE.md": []}}'), ("not text", b"\xff\xfe\x00")):
        root = fresh(f"damaged {name}")
        start(root)
        write(root / ".codex/local/rules_seen.json", data)
        write(root / "CLAUDE.md", changed)
        text = start(root, 1)
        expect(f"a damaged record ({name}) - a line, a new snapshot, nothing raised", "record of the last start was damaged" in text
               and "first start here" in text and start(root, 2) == "[codex] rules: no change since the last starts", text)

    root = fresh("big")
    start(root)
    big = "".join(f"- line {number} {'x' * 90}\n" for number in range(600))
    write(root / "CLAUDE.md", made_up(n5="## 5. Title 5\n\n" + big, n9="## 9. Title 9\n\nshort change\n"))
    text = start(root, 1)
    expect("a change over the limit: the shown part fits, the rest is named with a command", len(text.encode("utf-8")) < rt.SHOW_LIMIT + 3000
           and "not shown, over 20 KB: CLAUDE.md - " in text and "rules_text.py changes" in text and "line 5 x" in text
           and 'section 9 "Title 9"' in text.split("not shown, over")[1], text[-400:])

    root = fresh("gone")
    start(root)
    (root / ".claude/rules/litany.md").unlink()
    text = start(root, 1)
    expect("a rule file that is gone is a warning, not a crash", "WARNING: .claude/rules/litany.md not read (FileNotFoundError)" in text, text)
    root = fresh("memory")
    quiet = start(root) + start(root, 1)
    write(root / ".claude/rules/memory.md", "# memory\n\nfact one\n")
    appeared = start(root, 2)
    write(root / ".claude/rules/memory.md", "# memory\n\nfact two\n")
    changed = start(root, 3)
    (root / ".claude/rules/memory.md").unlink()
    gone = start(root, 4)
    expect("no memory.md, before it and after it - not a word about it", "memory.md" not in quiet + gone, quiet + gone)
    expect("memory.md that appeared is recorded, a change in it is shown", "a snapshot of .claude/rules/memory.md is made" in appeared
           and "RULES CHANGED: .claude/rules/memory.md" in changed and "fact two" in changed, appeared + changed)
    root = tmp / "bare"
    write(root / "CLAUDE.md", made_up())
    text = start(root)
    expect("no folder .codex - nothing is written, a line says it", "not tracked here" in text and not (root / ".codex").exists(), text)
    root = fresh("locked")
    write(root / ".codex/local", "a file on the place of the folder")
    text = start(root)
    expect("a record that cannot be written is a line, not a crash", "the record was not written" in text, text)
    return out


# --- the rules of dev -------------------------------------------------------------------------------------------------

class Repos:
    """A throw-away 'GitHub': the bare repository origin.git, the author's tree (seed) and the copies of the developers."""

    def __init__(self, tmp: Path) -> None:
        self.tmp = tmp
        self.origin, self.seed = tmp / "origin.git", tmp / "seed"
        self.git(tmp, "init", "--quiet", "--bare", "--initial-branch=dev", str(self.origin))
        self.git(tmp, "init", "--quiet", "--initial-branch=dev", str(self.seed))
        self.git(self.seed, "remote", "add", "origin", str(self.origin))
        write(self.seed / "setup/litany/MANIFEST.json", "{}\n")
        self.publish("CLAUDE.md", made_up())

    def git(self, folder: Path, *args: str) -> str:
        done = subprocess.run(["git", "-C", str(folder), "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false",
                               "-c", "core.autocrlf=false", *args], capture_output=True, timeout=60, stdin=subprocess.DEVNULL)
        if done.returncode != 0:
            raise AssertionError(f"git {args}: {done.stderr.decode('utf-8', 'replace')}")
        return done.stdout.decode("utf-8", "replace").strip()

    def commit(self, folder: Path, rel: str, text: str) -> None:
        write(folder / rel, text)
        self.git(folder, "add", "--all")
        self.git(folder, "commit", "--quiet", "-m", f"{rel} in {folder.name}")  # the name: two equal commits of one second are one commit

    def publish(self, rel: str, text: str) -> None:
        self.commit(self.seed, rel, text)
        self.git(self.seed, "push", "--quiet", "origin", "HEAD:dev")

    def copy(self, name: str) -> Path:
        folder = self.tmp / name
        self.git(self.tmp, "clone", "--quiet", str(self.origin), str(folder))
        self.git(folder, "switch", "--quiet", "-c", "feature/x")
        (folder / ".codex").mkdir()
        write(folder / ".git/info/exclude", "/.codex/\n/.claude/\n/tools/\n")
        return folder


SLEEPER = ("import os, sys, time\nbeat = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'beat')\nend = time.time() + 12\n"
           "while time.time() < end:\n    open(beat, 'w').write(str(time.time()))\n    time.sleep(0.1)\n")


def dev_checks(rt, tmp: Path) -> Results:
    out: Results = []

    def expect(name: str, ok: bool, detail: str = "") -> None:
        out.append((f"dev: {name}", bool(ok), detail))

    tmp.mkdir(parents=True, exist_ok=True)
    repos = Repos(tmp)
    root = repos.copy("one")
    text = lambda folder, minutes=0.0: "\n".join(rt.dev_lines(folder, NOW + minutes * 60))
    got = text(root)
    expect("the same rules - one short line", got == "[litany] dev: your branch has the rules of origin/dev (fetched now)", got)

    newer = made_up().replace("rule 8-two", "rule 8-two of dev")
    repos.publish("CLAUDE.md", newer)
    repos.publish("setup/litany/claude/rules/litany.md", "# layer\n")
    repos.publish("src/other.txt", "not a rule\n")
    head = repos.git(root, "rev-parse", "HEAD")
    got = text(root, 5)
    expect("5 minutes after a fetch there is no new one", "(fetched 5 min ago)" in got and "NEWER" not in got, got)
    got = text(root, 11)
    expect("newer rules in dev: commits, sections, the layer, how to look, 'offer to merge'", "NEWER RULES in origin/dev" in got
           and "(2 commit(s); fetched now)" in got and 'CLAUDE.md - section 8 "Title 8" +1 -1' in got
           and "setup/litany - 1 file(s)" in got and "git diff HEAD...origin/dev -- CLAUDE.md AGENTS.md setup/litany" in got
           and "offer to merge" in got and "other.txt" not in got, got)
    expect("the check moves neither the branch nor the files", repos.git(root, "rev-parse", "HEAD") == head
           and repos.git(root, "status", "--porcelain") == "")

    repos.commit(root, "CLAUDE.md", made_up().replace("rule 1-one", "rule 1-one of mine"))
    got = text(root, 12)
    expect("own edits are not news of dev", "section 8" in got and "section 1" not in got, got)
    repos.git(root, "merge", "--quiet", "--no-edit", "origin/dev")
    got = text(root, 13)
    expect("after the merge own edits alone - no news", "your branch has the rules of origin/dev" in got, got)
    twin = repos.copy("twin")
    repos.publish("CLAUDE.md", newer.replace("rule 3-one", "rule 3-one of dev"))
    repos.commit(twin, "CLAUDE.md", newer.replace("rule 3-one", "rule 3-one of dev"))
    got = text(twin)
    expect("the twin commit is not the one of dev", repos.git(twin, "rev-parse", "HEAD") != repos.git(twin, "rev-parse", "origin/dev"))
    expect("the same text that came another way is no news", "your branch has the rules of origin/dev" in got, got)

    record = root / ".codex/local/dev_fetch.json"
    before = record.read_bytes()
    repos.git(root, "remote", "set-url", "origin", str(tmp / "nowhere.git"))
    got = text(root, 40)
    expect("no network - the old copy of dev is compared, the reason is named, no success is recorded", "NOT fetched now: " in got
           and "compared with the old copy of dev, last commit " in got and record.read_bytes() == before, got)

    beat = tmp / "ssh/beat"
    write(tmp / "ssh/sleeper.py", SLEEPER)
    repos.git(root, "remote", "set-url", "origin", "ssh://someone:SECRET" + "@host.invalid/a/b.git")
    old_ssh, old_seconds = os.environ.get("GIT_SSH_COMMAND"), rt.FETCH_SECONDS
    os.environ["GIT_SSH_COMMAND"] = f'"{Path(sys.executable).as_posix()}" "{(tmp / "ssh/sleeper.py").as_posix()}"'
    rt.FETCH_SECONDS = 1.5
    started = time.monotonic()
    try:
        got = text(root, 80)
        took = time.monotonic() - started
        time.sleep(0.5)
        last = beat.read_bytes() if beat.is_file() else b"never started"
        time.sleep(0.6)
        dead = beat.is_file() and beat.read_bytes() == last
    finally:
        rt.FETCH_SECONDS = old_seconds
        os.environ.pop("GIT_SSH_COMMAND")
        if old_ssh is not None:
            os.environ["GIT_SSH_COMMAND"] = old_ssh
    expect("a fetch that hangs is cut in time and its children are dead", "NOT fetched now: no answer in 2 s" in got and took < 6 and dead,
           f"{took:.1f} s, children dead {dead}: {got}")
    write(root / "setup/23_update.ps1", "$RepoUrl = 'https://github.com/main/repo.git'\n")
    rt.FETCH_SECONDS = 1.5
    try:
        repos.git(root, "remote", "set-url", "origin", "https://someone:SECRET@127.0.0.1:9/fork/repo.git")
        got = text(root, 90)
    finally:
        rt.FETCH_SECONDS = old_seconds
    expect("an origin that is not the main repository is named, a login and a token are not", "SECRET" not in got and "someone" not in got
           and "origin is https://127.0.0.1:9/fork/repo.git, not the main repository https://github.com/main/repo.git" in got, got)
    expect("the https and the ssh address of one repository are the same", rt.repo_name("git@GitHub.com:Main/Repo.git")
           == rt.repo_name("https://u:t" + "@github.com/main/repo") == rt.repo_name("ssh://git@github.com/main/repo.git/"))
    asks = rt.run([sys.executable, "-c", "import os,sys; print(os.environ['GIT_TERMINAL_PROMPT'], os.environ['GCM_INTERACTIVE'],"
                                         " repr(sys.stdin.read()))"], 20)
    expect("git is not let to ask for a password", asks.out.strip() == "0 never ''", f"{asks}")

    repos.git(root, "remote", "remove", "origin")
    got = text(root, 100)
    expect("no remote origin - a line with the reason", "not checked - this git copy has no remote 'origin'" in got, got)
    zipped = tmp / "zip"
    write(zipped / "CLAUDE.md", made_up())
    old = os.environ.get("GIT_CEILING_DIRECTORIES")
    os.environ["GIT_CEILING_DIRECTORIES"] = str(tmp)
    try:
        got = text(zipped)
    finally:
        os.environ.pop("GIT_CEILING_DIRECTORIES")
        if old is not None:
            os.environ["GIT_CEILING_DIRECTORIES"] = old
    expect("a folder from a ZIP - a line with the reason", "not a git copy (a ZIP?)" in got and "23_update" in got, got)
    write(twin / "inner/CLAUDE.md", made_up())
    got = text(twin / "inner")
    expect("a ZIP inside another repository - not compared with that one", "not the top of its git copy" in got, got)
    lone = tmp / "lone.git"
    repos.git(tmp, "init", "--quiet", "--bare", str(lone))
    repos.git(twin, "remote", "set-url", "origin", str(lone))
    repos.git(twin, "update-ref", "-d", "refs/remotes/origin/dev")
    got = text(twin, 50)
    expect("origin without a branch dev - a line with the reason", "no branch dev of origin here" in got, got)
    find = rt.find_git
    rt.find_git = lambda _: None
    try:
        got = text(root)
    finally:
        rt.find_git = find
    expect("no git - a line with the reason", "not checked - git not found" in got, got)
    os.environ["LITANY_DEV_CHECK"] = "off"
    got = text(root)
    del os.environ["LITANY_DEV_CHECK"]
    expect("LITANY_DEV_CHECK=off - no check", got == "[litany] dev: not checked - LITANY_DEV_CHECK=off", got)
    return out


# --- where the session is opened ------------------------------------------------------------------------------------------

def place_checks(hook, tmp: Path) -> Results:
    out: Results = []
    tmp.mkdir(parents=True, exist_ok=True)
    repos = Repos(tmp)
    root = repos.copy("Проект (1)")
    (root / "src/deep").mkdir(parents=True)
    (root / "core").mkdir()
    repos.git(root / "core", "init", "--quiet")
    repos.git(root, "worktree", "add", "--quiet", "-b", "feature/y", str(root / "trees/inside"))
    repos.git(root, "worktree", "add", "--quiet", "-b", "feature/z", str(tmp / "outside"))
    clone = root / "backup/clone"
    repos.git(tmp, "clone", "--quiet", str(repos.origin), str(clone))
    copied, tree_copy = tmp / "copied", tmp / "copied worktree"
    shutil.copytree(root / ".git", copied / ".git")
    write(copied / "CLAUDE.md", made_up())
    shutil.copytree(tmp / "outside", tree_copy)
    zips = [tmp / "zip one", tmp / "zip two"]
    for folder in zips:
        write(folder / "CLAUDE.md", made_up())
        (folder / "src").mkdir()

    def expect(name: str, owner: Path, opened: Path | None, other: Path | None) -> None:
        """owner - the project of the hook file, opened - the folder of the session; other - the copy to be named, None - no line."""
        hook.ROOT = owner
        got = hook.place_lines({} if opened is None else {"cwd": str(opened)})
        ok = not got if other is None else (len(got) == 1 and f"taken from {owner}, " in got[0] and f"opened in {other} (" in got[0]
                                            and f"24_litany.bat again in {other}," in got[0])
        out.append((f"place: {name}", ok, f"{got}"))

    expect("the project itself", root, root, None)
    expect("the same folder in other letters", root, Path(str(root).swapcase()), None)
    expect("a folder inside it", root, root / "src/deep", None)
    expect("another repository inside it (the core)", root, root / "core", None)
    expect("a worktree of the same repository inside", root, root / "trees/inside", None)
    expect("a worktree of the same repository outside", root, tmp / "outside", None)
    expect("the hook of a worktree, the main folder", tmp / "outside", root, None)
    expect("the event names no folder", root, None, None)
    expect("the event names a folder that is gone", root, tmp / "gone", None)
    expect("a copy of the project folder", root, copied, copied)
    expect("another clone, even inside the project", root, clone, clone)
    expect("a copy of a worktree folder", tmp / "outside", tree_copy, tree_copy)
    expect("copies from a ZIP: the same one", zips[0], zips[0] / "src", None)
    expect("copies from a ZIP: another one, a folder inside", zips[0], zips[1] / "src", zips[1])
    return out


# --- the two start hooks ----------------------------------------------------------------------------------------------

def hook_checks(_, tmp: Path) -> Results:
    out: Results = []

    def expect(name: str, ok: bool, detail: str = "") -> None:
        out.append((f"hooks: {name}", bool(ok), detail))

    tmp.mkdir(parents=True, exist_ok=True)
    repos = Repos(tmp)
    root = repos.copy("project")
    for rel in (".claude/hooks/session_start.py", ".claude/hooks/guard.py", ".claude/rules/litany.md", ".codex/hooks/codex_session_start.py",
                "tools/litany/rules_text.py"):
        write(root / rel, (ROOT / rel).read_bytes())
    repos.publish("CLAUDE.md", made_up().replace("rule 8-two", "rule 8-two of dev"))
    env = {name: value for name, value in os.environ.items() if name not in ("LITANY_DEV_CHECK", "LITANY_STATE_DIR")}
    env["CLAUDE_PROJECT_DIR"] = str(root)

    def start(rel: str, event: bytes = b"{}") -> tuple[str, float]:
        begun = time.monotonic()
        done = subprocess.run([sys.executable, str(root / rel)], input=event, capture_output=True, timeout=60, env=env, cwd=root)
        return (done.stdout + done.stderr).decode("utf-8", "replace"), time.monotonic() - begun

    got, took = start(".claude/hooks/session_start.py")
    expect("Claude: the line about dev stands under the others, CLAUDE.md itself is not repeated", "[litany] L2SinglePlayer" in got
           and got.count("NEWER RULES in origin/dev") == 1 and 'section 8 "Title 8" +1 -1' in got and "rule 9-two" not in got, got[-600:])
    raw, _ = start(".codex/hooks/codex_session_start.py")
    try:
        got = json.loads(raw)["hookSpecificOutput"]["additionalContext"]
    except Exception:
        got = raw
    expect("Codex: one JSON; dev once, the snapshot, the sections of CLAUDE.md, the layer rules", got.count("NEWER RULES in origin/dev") == 1
           and "a snapshot of CLAUDE.md" in got and "rule 9-two" in got and "environment line" not in got
           and got.rstrip().endswith("===== end of .claude/rules/litany.md =====") and "memory.md" not in got.split("===== CLAUDE.md")[0], got[-600:])
    moved = tmp / "moved here"
    write(moved / "CLAUDE.md", made_up())
    raw, _ = start(".codex/hooks/codex_session_start.py", json.dumps({"cwd": str(moved)}).encode())
    got = json.loads(raw)["hookSpecificOutput"]["additionalContext"]
    expect("Codex: a session in a copied folder - told so before the rules", f"opened in {moved}" in got.split("===== CLAUDE.md")[0]
           and "rule 9-two" in got, got[:900])
    raw, _ = start(".codex/hooks/codex_session_start.py", b"not json")
    expect("Codex: an event that is not JSON - the text is still given", "rule 9-two" in raw and "was copied" not in raw, raw[:400])
    write(root / ".claude/rules/memory.md", "# memory\r\n\r\nfact one\r\n")
    got = json.loads(start(".codex/hooks/codex_session_start.py")[0])["hookSpecificOutput"]["additionalContext"]
    expect("Codex: memory.md of this copy is given whole, after the layer rules, and named in the first lines", got.rstrip().endswith(
           "# memory\n\nfact one\n===== end of .claude/rules/memory.md =====") and "===== end of .claude/rules/litany.md =====" in got
           and ".claude/rules/litany.md and .claude/rules/memory.md; then AGENTS.md" in got, got[-600:])
    write(root / "CLAUDE.md", made_up().replace("rule 5-one", "rule 5-one from Claude"))
    got = json.loads(start(".codex/hooks/codex_session_start.py")[0])["hookSpecificOutput"]["additionalContext"]
    expect("Codex: a rule changed by somebody else is shown at the next start and is already in the text",
           "RULES CHANGED: CLAUDE.md" in got and got.count("rule 5-one from Claude") == 2, got[:900])
    (root / "CLAUDE.md").unlink()
    got = json.loads(start(".codex/hooks/codex_session_start.py")[0])["hookSpecificOutput"]["additionalContext"]
    expect("Codex: no CLAUDE.md - a loud line, the rest stands", "[codex] WARNING: CLAUDE.md not read (FileNotFoundError)" in got
           and "===== end of .claude/rules/litany.md =====" in got, got[:900])
    (root / "tools/litany/rules_text.py").unlink()
    got, _ = start(".claude/hooks/session_start.py")
    expect("Claude: no rules_text.py - the hook works without the line", "[litany] L2SinglePlayer" in got and "] dev:" not in got
           and "Traceback" not in got, got[-400:])
    got = json.loads(start(".codex/hooks/codex_session_start.py")[0])["hookSpecificOutput"]["additionalContext"]
    expect("Codex: no rules_text.py - told to read CLAUDE.md itself", "rules_text.py is not loaded" in got
           and "read its sections 1-6, 8 and 9 in full yourself" in got, got[:900])
    return out


# --- agents_check.py --------------------------------------------------------------------------------------------------

def agents_checks(script: Path, tmp: Path) -> Results:
    out: Results = []
    entry = "# entry\n\nRules: `docs/rules.md`, `.claude/rules/litany.md`, `.codex/hooks`, `setup\\logs\\24.log`, `server/game/x.txt`.\n"
    manifest = json.dumps({"files": [{"target": ".claude/rules/litany.md"}, {"target": ".codex/hooks/codex_guard.py"}, {"target": None}]})
    number = iter(range(1000))

    def tree(**files: str) -> Path:
        root = tmp / f"With space {next(number)}"
        base = {"AGENTS.md": entry, "CLAUDE.md": made_up(), "docs/rules.md": "x\n", "setup/litany/MANIFEST.json": manifest}
        for rel, text in {**base, **{key.replace("__", "/"): value for key, value in files.items()}}.items():
            if text:
                write(root / rel, text)
        return root

    def expect(name: str, root: Path, want: str | None, note: str = "") -> None:
        """want - the one problem, None - all is well; note - a part of the only NOTE line, '' - there must be none."""
        done = subprocess.run([sys.executable, str(script), "--root", str(root)], capture_output=True, timeout=600)
        got = (done.stdout + done.stderr).decode("utf-8", "replace")
        notes = [line for line in got.splitlines() if line.startswith("NOTE ")]
        noted = len(notes) == 1 and note in notes[0] if note else not notes
        ok = noted and ((done.returncode == 0 and "AGENTS CHECK OK" in got) if want is None else
                        (done.returncode == 1 and want in got and "AGENTS CHECK FAILED (1 problem(s)" in got))
        out.append((f"agents: {name}", ok, f"exit {done.returncode}: {got.strip()[-500:]}"))

    def hooks(guard: str = "", start: str = "", **handler) -> Path:
        """A tree with the layer installed; guard / start - another command with {ROOT}, handler - other keys of the start hook."""
        root = tree()
        place = root.as_posix()
        good = "cmd /d /s /c \"cd /d {ROOT}/.codex/hooks && python codex_guard.py || (echo blocked - no guard 1>&2 & exit /b 2)\""
        write(root / ".codex/hooks/codex_guard.py", "x\n")
        write(root / ".codex/hooks/codex_session_start.py", "x\n")
        first = {"type": "command", "command": (start or 'python "{ROOT}/.codex/hooks/codex_session_start.py"').replace("{ROOT}", place),
                 "timeout": 20, "additionalContextLimit": 0, **handler}
        first = {key: value for key, value in first.items() if value is not None}
        write(root / ".codex/hooks.json", json.dumps({"hooks": {"SessionStart": [{"hooks": [first]}], "PreToolUse": [
            {"hooks": [{"type": "command", "command": (guard or good).replace("{ROOT}", place), "timeout": 15}]}]}}))
        return root

    expect("a copy without the layer - paths of step 24, of the logs and of the server are known", tree(), None)
    expect("no AGENTS.md", tree(**{"AGENTS.md": ""}), "there is no AGENTS.md")
    expect("AGENTS.md over 16 KiB", tree(**{"AGENTS.md": entry + "x" * 16384}), "over the budget 16384")
    expect("the stamp of the former digest", tree(**{"AGENTS.md": entry + "<!-- agents-sync: CLAUDE.md=1 -->\n"}), "'agents-sync' of the former digest")
    expect("a path that does not exist", tree(**{"AGENTS.md": entry + "`docs/gone.md`\n"}), "does not exist: docs/gone.md")
    expect("a file of the layer that step 24 does not install", tree(**{"AGENTS.md": entry + "`.claude/rules/gone.md`\n"}), "does not exist: .claude/rules/gone.md")
    expect("no section 6 in CLAUDE.md", tree(**{"CLAUDE.md": made_up(n6="")}), "0 headings '## 6.'")
    expect("two sections 8 in CLAUDE.md", tree(**{"CLAUDE.md": made_up() + "\n## 8. Again\n"}), "2 headings '## 8.'")
    expect("point 3 of section 2 does not separate", tree(**{"CLAUDE.md": made_up(n2=f"## 2. {TITLE_2}\n\n1. a\n2. b\n3. c\n")}), "point 3 of section 2")
    expect("section 7 under another heading", tree(**{"CLAUDE.md": made_up(n7="## 7. New rules\n\n- x\n")}), 'section 7 (line')
    expect("another point 3 in section 2", tree(**{"CLAUDE.md": made_up().replace(POINT_3, "3. Never")}), "point 3 of section 2")
    expect("no CLAUDE.md", tree(**{"CLAUDE.md": ""}), "CLAUDE.md not read (FileNotFoundError)")
    expect("the layer installed on a path with a space", hooks(), None)
    expect("hooks.json is broken", tree(**{".codex/hooks.json": "{"}), ".codex/hooks.json does not parse")
    tail = " || (echo blocked 1>&2 & exit /b 2)\""
    for name, command in (("the script only as an argument", 'cmd /d /s /c "cd /d {ROOT}/.codex/hooks && python -c pass codex_guard.py' + tail),
                          ("an argument after it", 'cmd /d /s /c "cd /d {ROOT}/.codex/hooks && python codex_guard.py --help' + tail),
                          ("the guard of another folder", 'cmd /d /s /c "cd /d {ROOT}/docs && python codex_guard.py' + tail),
                          ("no reason on stderr", 'cmd /d /s /c "cd /d {ROOT}/.codex/hooks && python codex_guard.py || exit /b 2"'),
                          ("no wrapper", 'python "{ROOT}/.codex/hooks/codex_guard.py"')):
        expect(f"the guard command: {name}", hooks(guard=command), "PreToolUse command is not exactly")
    expect("the start command with an option", hooks(start='python -c pass "{ROOT}/.codex/hooks/codex_session_start.py"'), "SessionStart command is not exactly")
    expect("no additionalContextLimit", hooks(additionalContextLimit=None), 'without "additionalContextLimit": 0 (got None)')
    expect("additionalContextLimit false", hooks(additionalContextLimit=False), 'without "additionalContextLimit": 0 (got False)')
    narrow = hooks()
    data = json.loads((narrow / ".codex/hooks.json").read_bytes())
    data["hooks"]["PreToolUse"][0]["matcher"] = "^Bash$"
    write(narrow / ".codex/hooks.json", json.dumps(data))
    expect("a matcher without apply_patch", narrow, "does not fire on apply_patch")

    def with_own(event: str, group: dict, drop: str = "") -> Path:
        """The good hooks.json with one more group of handlers; drop - the event our own handler is taken out of."""
        root = hooks()
        data = json.loads((root / ".codex/hooks.json").read_bytes())
        if drop:
            data["hooks"][drop] = []
        data["hooks"].setdefault(event, []).append(group)
        write(root / ".codex/hooks.json", json.dumps(data))
        return root

    own = {"type": "command", "command": "node my_own.js"}
    expect("a handler of the developer's own beside ours", with_own("PreToolUse", {"matcher": "^Bash$", "hooks": [own]}), None, "of your own on PreToolUse")
    expect("his own start handler without the text limit", with_own("SessionStart", {"hooks": [own]}), None, "of your own on SessionStart")
    expect("his own handler of another event", with_own("Stop", {"hooks": [own]}), None, "of your own on Stop")
    expect("his own handler instead of the guard", with_own("PreToolUse", {"hooks": [own]}, "PreToolUse"),
           "has no PreToolUse handler of the rules layer", "of your own on PreToolUse")
    removed = tree()
    write(removed / ".claude/litany-install.json", "{}")
    expect("the layer is installed, the developer took hooks.json away - a note, no problem", removed, None, "Codex gets neither the rules nor the guard")
    return out


# --- every rule spoiled -----------------------------------------------------------------------------------------------

MUTANTS = {  # group -> (what is spoiled, the text in the code, its replacement)
    "text": [
        ("point 3 cut out without looking at its neighbours", "if before != SPLIT_POINT - 1 or after != SPLIT_POINT + 1:", "if False:"),
        ("section 7 by its number alone", "if section.number == REFERENCE and not titled(section, REFERENCE_TITLE):", "if False:"),
        ("section 2 by its number alone", "return section.title == title or", "return title == SPLIT_TITLE or section.title == title or"),
        ("point 3 by its number alone", 'if not POINT.sub("", lines[points[place][1]]).startswith(SPLIT_START):', "if False:"),
        ("a remark after the heading makes it another one", 'or section.title.startswith(title + " (")', ""),
        ("two points 3 - the first one is taken", "if len(places) != 1:", "if not places:"),
        ("missing sections are not named", "for number in missing_sections(text):", "for number in ():"),
        ("Latin letters are other sections", 'LETTERS = {"a": "а", "b": "б"}', "LETTERS = {}"),
        ("headings in a fenced block count", "result.append(not fence and not match)", "result.append(True)"),
        ("a second section 7 is cut out too", 'if repeated:\n            warnings', 'if repeated and section.number != REFERENCE:\n            warnings'),
        ("section 7 given whole", 'REFERENCE = "7"', 'REFERENCE = "none"'),
        ("section 8 taken for reference", 'REFERENCE = "7"', 'REFERENCE = "8"'),
        ("new sections are dropped", "        parts += body\n", "        parts += body if section.number in EXPECTED or not section.start else []\n"),
        ("CRLF is left in the text", 'return text.replace("\\r\\n", "\\n").replace("\\r", "\\n")', "return text"),
    ],
    "seen": [
        ("a copy without memory.md is told about it at every start",
         "if name == MEMORY and not (root / name).exists():\n            continue\n        text, reason = read_rules(root / name)\n        if text is None:",
         "text, reason = read_rules(root / name)\n        if text is None:"),
        ("a change is shown once", "SHOW_HOURS = 24 ", "SHOW_HOURS = 0 "),
        ("a change is shown for days", "SHOW_HOURS = 24 ", "SHOW_HOURS = 240 "),
        ("shown against the last text, not the oldest unread", 'hunks(after[name][0]["text"], text)', 'hunks(after[name][-2 if len(after[name]) > 1 else 0]["text"], text)'),
        ("the oldest unread text is dropped first", "kept.pop(1)", "kept.pop(0)"),
        ("the record grows without end", "while len(kept) > MAX_VERSIONS:", "while False:"),
        ("a damaged record is read as no record, silently", "    if broken:\n        lines.append(", "    if False:\n        lines.append("),
        ("another format is taken for ours", 'data["format"] != SEEN_FORMAT', "False"),
        ("no limit on the shown text", "if rest or cost + size > room:", "if False:"),
        ("what did not fit is not named", "    for name, left in rest:\n", "    for name, left in ():\n"),
        ("the record is not hidden from git", "if not ignore.exists():", "if False:"),
    ],
    "dev": [
        ("own edits are taken for news", 'self.files(f"{base}..{DEV_REF}")', 'self.files(f"HEAD..{DEV_REF}")'),
        ("the same text that came another way is news", "newer = [name for name in ahead if name in differ]", "newer = ahead"),
        ("a fetch at every start", "age < FETCH_PAUSE_SECONDS", "age < 0"),
        ("no fetch for a day", "FETCH_PAUSE_SECONDS = 600", "FETCH_PAUSE_SECONDS = 86400"),
        ("a failed fetch passes for a good one", "        if done.code != 0:\n            return f\"NOT fetched now: {short_reason(done)}\"\n", ""),
        ("the token of the address is printed", 'return re.sub(r"(?<=://)[^/\\s\'\\"]*@", "", text)', "return text"),
        ("only git is killed, not its children", "            kill_tree(process)\n", "            process.kill()\n"),
        ("a folder inside another repository is compared with it", "if not same_folder(top.out.strip(), self.root):", "if False:"),
        ("another origin is not named", "if main and repo_name(origin) != repo_name(main)", "if False"),
        ("git may ask for a password", '"GIT_TERMINAL_PROMPT": "0"', '"GIT_TERMINAL_PROMPT": "1"'),
    ],
    "agents": [
        ("the size is not checked", "if len(raw) > BUDGET_BYTES:", "if False:"),
        ("the old stamp passes", "if OLD_STAMP in text:", "if False:"),
        ("sections are not checked", "if numbers.count(number) != 1:", "if False:"),
        ("the words of the two parts are not checked", "        if uncut:\n", "        if False:\n"),
        ("handlers of the developer's own are a problem", "            if OUR_SCRIPTS[event] not in command", "            if False and OUR_SCRIPTS[event] not in command"),
        ("our handler may be missing", "return problems or [", "return problems or [] and ["),
        ("a bad handler is only a note", "            good += not any(found)\n", "            good += 1\n"),
        ("hooks.json taken away without a word", 'if not hooks and (root / ".claude"', 'if False and (root / ".claude"'),
        ("any path passes", "    if (root / rel).exists() or rel in targets:\n", "    if True:\n"),
        ("targets of step 24 are unknown", "return set(files) | {", "return set() and {"),
        ("the command is searched, not matched whole", "match = form.fullmatch(command)", "match = form.search(command.replace(' --help', ''))"),
        ("the folder of the guard is not compared", ".resolve() == own and", ".resolve() != Path('x') and"),
        ("false passes for 0", "if type(limit) is int and limit == 0:", "if limit == 0:"),
    ],
    "place": [
        ("no line about another copy", "    if os.path.samefile(top, ROOT):\n", "    if True:\n"),
        ("a worktree is another copy", "if here and own and here[2] == own[2] and here[1] != own[1]:", "if False:"),
        ("a copied worktree is a worktree", "here[2] == own[2] and here[1] != own[1]:", "here[2] == own[2]:"),
        ("any repository inside is another project", '(top / "CLAUDE.md").is_file()), place', '(top / ".git").exists()), place'),
        ("a folder inside a ZIP copy is another copy", "top = project_top(folder.resolve())", "top = folder.resolve()"),
    ],
}


def spoiled(source: Path, old: str, new: str, folder: Path) -> Path:
    text = source.read_bytes().decode("utf-8").replace("\r\n", "\n")
    if text.count(old) != 1:
        raise AssertionError(f"mutant anchor found {text.count(old)} time(s), 1 expected: {old!r}")
    folder.mkdir(parents=True)
    write(folder / source.name, text.replace(old, new))
    if source == AGENTS:
        shutil.copyfile(RULES, folder / RULES.name)
    return folder / source.name


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")
    args = dict(zip(sys.argv[1::2], sys.argv[2::2]))
    if len(sys.argv) % 2 == 0 or set(args) - {"--claude", "--tmp"}:
        print(__doc__)
        sys.exit(2)
    claude = Path(args.get("--claude", ROOT / "CLAUDE.md")).resolve()
    parent = args.get("--tmp")
    if parent:
        Path(parent).mkdir(parents=True, exist_ok=True)
    tmp = Path(tempfile.mkdtemp(prefix="rules test ", dir=parent)).resolve()
    for name in ("LITANY_DEV_CHECK", "LITANY_STATE_DIR"):  # the checks set them themselves
        os.environ.pop(name, None)
    os.environ.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=str(tmp / "gitconfig"))
    write(tmp / "gitconfig", "")
    groups = {"text": lambda code, _: text_checks(load(code, "rt_text"), claude), "seen": lambda code, at: seen_checks(load(code, "rt_seen"), at),
              "dev": lambda code, at: dev_checks(load(code, "rt_dev"), at), "agents": agents_checks,
              "place": lambda code, at: place_checks(load(code, "start_hook"), at)}
    sources = {"agents": AGENTS, "place": START_HOOK}
    results: Results = []
    for name, work in groups.items():
        results += work(sources.get(name, RULES), tmp / name)
    results += hook_checks(None, tmp / "hooks")
    checked = len(results)
    if all(ok for _, ok, _ in results):  # a spoiled copy proves something only next to a clean one that passes
        for group, mutants in MUTANTS.items():
            for number, (name, old, new) in enumerate(mutants):
                folder = tmp / f"mutant {group} {number}"
                code = spoiled(sources.get(group, RULES), old, new, folder / "code")
                try:
                    caught = [case for case, ok, _ in groups[group](code, folder / "work") if not ok]
                except Exception as error:
                    caught = [f"raised {type(error).__name__}"]
                results.append((f"spoiled {group}: {name} - found", bool(caught), "no check noticed it"))
    failed = [result for result in results if not result[1]]
    for name, ok, detail in results:
        print(f"  {'ok  ' if ok else 'FAIL'} {name}" + ("" if ok else f" - {detail}"))
    print(f"real CLAUDE.md: {claude} ({claude.stat().st_size if claude.is_file() else 0} bytes)")
    print(f"RULES TEXT TEST {'ALL OK' if results and not failed else 'FAILED'} ({checked} checks, {len(results) - checked} spoiled copies;"
          f" failed {len(failed)})")
    if failed or not results:
        print(f"temporary tree kept: {tmp}")
        sys.exit(1)
    remove_tree(tmp)


def remove_tree(folder: Path) -> None:
    def writable(function, path, _):  # git makes its object files read-only
        os.chmod(path, 0o700)
        function(path)
    try:
        shutil.rmtree(folder, onerror=writable)
    except OSError as error:
        print(f"the temporary tree was not removed ({type(error).__name__}): {folder}")


if __name__ == "__main__":
    main()
