"""Looks for personal data in what a push of this branch would add to the public fork. Run before every push to the fork.

  python tools/litany/public_check.py [--root DIR]      DIR - another copy of the project (default: the one of this file)

What is looked at - only what is added, against refs/remotes/fork/<current branch> as this copy knows it (no network: run
"git fetch fork" first):
  - every file that differs from it, committed or not, and new files git does not ignore;
  - what is staged, when it is not the same as the file on the disk;
  - the commits that are in no branch of the fork or of origin: a line taken away by a later commit still goes out with the
    history (a merge commit itself is not opened, the commits it brings are), and their author and committer e-mails;
  - the messages of the commits that are not in fork/<branch>;
  - the names of new files and folders.
No such branch in the fork: all files of the layer (LAYER) as a whole, and the rest as above against HEAD.
What is looked for: e-mail addresses, Windows profile paths, the Windows user name of this computer, keys, tokens and passwords,
and the words of the personal list .claude/private_words.txt (UTF-8, one per line, "#" - a comment). The list stays on this
computer: git must ignore it. A git worktree without its own list uses the one of the main folder.
UTF-8, UTF-16 and cp1251 are read. A binary file is searched as raw bytes, but not for e-mail addresses and passwords (random
bytes look like them); what is packed inside it, and inside archives, office files and PDF, is not seen - such files are named:
NOT OPENED. The names of authors in git are not looked at, only their addresses.

The answer never repeats what was found: "file:line - kind", for the personal list - the number of its line.
Exit 0 = nothing found or nothing to look at, 1 = found, 2 = the check could not be made (no git, a file not read ...),
3 = there is no personal list, so people and projects were not looked for. 2 and 3 are not "clean".
tools/litany/clone_build.py checks the build of the clone with the same rules (file_problems).
"""
import os
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Iterable

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
from rules_text import find_git  # noqa: E402

LAYER = (".claude", ".codex", "docs/litany", "tools/litany", "AGENTS.md")
WORDS = ".claude/private_words.txt"
NO_LIST = (f"there is no personal list {WORDS} on this computer, so names of people and projects were not looked for. Create it: one"
           " word per line, UTF-8; an empty file says that there are no such words")
GIT_SECONDS = 120
WHOLE_WORD_BELOW = 4  # a shorter word of the list is looked for as a whole word, a longer one also with another ending
COMMON_USERS = {"user", "admin", "administrator", "root", "runner", "owner"}  # such a user name says nothing about a person
STAND_INS = {"public", "default", "all", "user", "username", "name", "you", "имя", "...", "…"}  # not a real profile folder
NO_REPLY = "@users.noreply.github.com"
EMAIL = re.compile(r"(?<![\w.+-])([\w.+-]+)@((?:[\w-]+\.)+[^\W\d_]{2,})(?![\w-])")
PROFILE = re.compile(r"(?i)(?:(?<![a-z])[a-z]:|(?<![\w.])/(?:mnt/|cygdrive/)?[a-z])[\\/]+Users[\\/]+([^\\/\s\"'`<>|*?:;,()\[\]{}$%]+)")
KEYS = (
    ("a key of the form sk-", re.compile(r"(?<![\w-])sk-[A-Za-z0-9_-]{16,}")),
    ("a GitHub token", re.compile(r"(?<![A-Za-z0-9])(?:gh[opsur]_[A-Za-z0-9]{16,}|github_pat_[A-Za-z0-9_]{16,})")),
    ("a Google key", re.compile(r"(?<![\w-])AIza[A-Za-z0-9_-]{20,}")),
    ("a Slack token", re.compile(r"(?<![\w-])xox[a-z]-[A-Za-z0-9-]{8,}")),
    ("an Amazon key", re.compile(r"(?<![A-Za-z0-9])(?:AKIA|ASIA)[A-Z0-9]{16}(?![A-Za-z0-9])")),
    ("a private key", re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY")),
)
# A password written as it is. In a program only a quoted text is one (a bare word is a name or a call); in settings the whole rest
# of the line; elsewhere one word. The last form is a part of an address or of a connection string, inside any text.
PASS = r"(?i:password|passwd|pwd)"
PASS_SET = PASS + r"[\"'\]]?\s*(?::\s*[\w.\[\]]+\s+=\s|:(?![:=])|:?=(?![=>~]))\s*"
PASS_QUOTED = re.compile(PASS_SET + r"[A-Za-z@$`\\]?(\"[^\"]+\"|'[^']+')")
PASS_BARE = re.compile(PASS_SET + r"([^\s\"'`]+?)(?=\s*(?:$|[`\"';,)&|#]))")
PASS_LINE = re.compile(PASS_SET + r"([^\s\"'].*?)(?=\s*$|\s+[#;])")
PASS_INLINE = re.compile(r"[;?&\"']" + PASS + r"=([^\s;&\"'`]+)")
PROGRAMS = {".py", ".java", ".js", ".mjs", ".ts", ".tsx", ".jsx", ".cs", ".rs", ".c", ".h", ".cpp", ".hpp", ".go", ".kt", ".php", ".rb",
            ".ps1", ".psm1", ".sql"}
SETTINGS = {".ini", ".cnf", ".conf", ".cfg", ".env", ".properties"}
NOT_PASSWORDS = {"none", "null", "nil", "true", "false", "empty", "string", "str", "text", "password", "passwd", "pwd", "secret", "changeme",
                 "change_me", "change-me", "example", "sample", "test", "your_password", "your-password", "yourpassword", "required",
                 "optional", "yes", "no", "пароль"}
PACKED = {".zip", ".7z", ".rar", ".gz", ".tgz", ".bz2", ".xz", ".tar", ".jar", ".docx", ".xlsx", ".pptx", ".odt", ".ods", ".pdf"}
CONTROL = re.compile(rb"[\0-\x08\x0e-\x1a\x1c-\x1f]")


class CheckError(Exception):
    """The check could not be made."""


@dataclass(frozen=True)
class Row:
    """One added line; commit - '' for the files as they are now."""
    commit: str
    path: str
    number: int
    raw: bytes


@dataclass(frozen=True)
class Found:
    kind: str
    value: str  # never printed: it tells the same find in two places from two finds


@dataclass(frozen=True)
class Hit:
    row: Row
    found: Found


Words = list[tuple[str, re.Pattern[str]]]
Find = Callable[[Iterable[str], bool, str], list[Found]]


class Git:
    def __init__(self, root: Path) -> None:
        self.root = root
        self.exe = find_git(root)
        if not self.exe:
            raise CheckError("git not found")

    def run(self, *args: str) -> tuple[int, bytes, str]:
        env = {**os.environ, "GIT_TERMINAL_PROMPT": "0", "GIT_OPTIONAL_LOCKS": "0", "LC_ALL": "C"}
        try:
            done = subprocess.run([self.exe, "-C", str(self.root), "-c", "core.quotepath=false", *args], stdin=subprocess.DEVNULL,
                                  capture_output=True, timeout=GIT_SECONDS, env=env)
        except (OSError, subprocess.TimeoutExpired) as error:
            raise CheckError(f"git {args[0]} did not run ({type(error).__name__})")
        return done.returncode, done.stdout, done.stderr.decode("utf-8", "replace").strip()

    def out(self, *args: str) -> bytes:
        code, out, err = self.run(*args)
        if code != 0:
            reason = next((line for line in err.splitlines() if line.startswith(("fatal:", "error:"))), f"exit {code}")
            raise CheckError(f"git {args[0]}: {reason}")
        return out

    def names(self, *args: str) -> list[str]:
        return [name for name in self.out(*args).decode("utf-8", "replace").split("\0") if name]

    def has(self, ref: str) -> bool:
        return self.run("rev-parse", "--verify", "--quiet", f"{ref}^{{commit}}")[0] == 0


# --- reading ----------------------------------------------------------------------------------------------------------

def patch_rows(patch: bytes) -> tuple[list[Row], set[str], set[tuple[str, str]]]:
    """The added lines, the files and the new files (commit, name) of a patch (git diff / git log -p with -U0). The lengths in
    "@@" tell the lines of a file from the headers: an added line may itself look like a header."""
    rows: list[Row] = []
    files: set[str] = set()
    new: set[tuple[str, str]] = set()
    commit = path = ""
    minus = plus = number = 0
    for raw in patch.split(b"\n"):
        if minus and raw.startswith(b"-"):
            minus -= 1
        elif plus and raw.startswith(b"+"):
            rows.append(Row(commit, path, number, raw[1:]))
            plus, number = plus - 1, number + 1
        elif raw.startswith(b"@@ "):
            hunk = re.match(rb"@@ -\d+(?:,(\d+))? \+(\d+)(?:,(\d+))? @@", raw)
            if not hunk:
                raise CheckError("an answer of git not understood")
            minus, number, plus = int(hunk[1] or 1), int(hunk[2]), int(hunk[3] or 1)
        elif raw.startswith(b"diff --git "):  # "a/NAME b/NAME", the same name twice: renames are off
            both = raw[11:]
            path = both[len(both) // 2 + 1:].decode("utf-8", "replace").strip('"').removeprefix("b/")
            files.add(path)
        elif raw.startswith(b"new file mode "):
            new.add((commit, path))
        elif raw.startswith(b"COMMIT "):
            commit = raw[7:].decode("ascii")[:9]
    if minus or plus:
        raise CheckError("an answer of git was cut off")
    return rows, files, new


def data_rows(name: str, data: bytes) -> list[Row]:
    lines = data.split(b"\n")
    if lines[-1] == b"":
        lines.pop()
    return [Row("", name, number, line) for number, line in enumerate(lines, 1)]


def whole_file(root: Path, name: str, mask: Callable[[str], str]) -> list[Row]:
    path = root / name
    try:
        data = os.readlink(path).encode("utf-8") if path.is_symlink() else path.read_bytes()
    except OSError as error:
        raise CheckError(f"{mask(name)} not read ({type(error).__name__})")
    return data_rows(name, data)


def wide_text(line: bytes, encoding: str) -> str:
    """A line of UTF-16 cut at the byte 0A: the other half of the line end is at the edge of a neighbour."""
    if len(line) % 2:
        line = line[1:] if encoding == "utf-16-le" and line[:1] == b"\0" else line[:-1]
    return line.decode(encoding, "replace").strip("\ufeff\r")


def wide_encoding(lines: list[bytes]) -> str:
    """utf-16-le or utf-16-be when the lines read as text in it (with a BOM or without), else ''."""
    if not lines or not (lines[0].startswith((b"\xff\xfe", b"\xfe\xff")) or any(b"\0" in line for line in lines)):
        return ""
    for encoding in ("utf-16-le", "utf-16-be"):
        text = "".join(wide_text(line, encoding) for line in lines)
        usual = sum(0x20 <= ord(char) < 0x250 or 0x400 <= ord(char) < 0x530 or 0x2010 <= ord(char) < 0x2123 or char == "\t" for char in text)
        if text and usual >= 0.9 * len(text):
            return encoding
    return ""


def readings(lines: list[bytes]) -> tuple[bool, list[tuple[str, ...]]]:
    """(binary, for every line - all texts it may be)."""
    wide = wide_encoding(lines)
    if wide:
        return False, [(wide_text(line, wide),) for line in lines]
    binary = any(CONTROL.search(line) for line in lines)
    result = []
    for line in lines:
        bare = line.rstrip(b"\r")
        try:
            texts = [bare.decode("utf-8")]
        except UnicodeDecodeError:
            texts = [bare.decode("utf-8", "replace"), bare.decode("cp1251", "replace")]
        if binary:  # a piece of it may be UTF-16
            texts += [part.decode(encoding, "replace") for part in (line, line[1:]) for encoding in ("utf-16-le", "utf-16-be")]
        result.append(tuple(texts))
    return binary, result


# --- what is looked for -----------------------------------------------------------------------------------------------

def user_names() -> list[str]:
    names = {os.environ.get("USERNAME") or os.environ.get("USER") or "", Path(os.path.expanduser("~")).name}
    return sorted(name for name in names if len(name) >= 2 and name.lower() not in COMMON_USERS)


def word_pattern(word: str) -> re.Pattern[str]:
    begin = r"(?<!\w)" if re.match(r"\w", word) else ""
    end = r"(?!\w)" if len(word) < WHOLE_WORD_BELOW and re.search(r"\w$", word) else ""
    return re.compile(begin + re.escape(word) + end, re.I)


def list_home(root: Path) -> Path | None:
    """The folder whose .claude has the personal list: this one, or for a git worktree the main one; None - there is no list."""
    if (root / WORDS).exists():
        return root
    if not find_git(root):
        return None
    code, out, _ = Git(root).run("rev-parse", "--git-common-dir")
    main = (root / out.decode("utf-8", "replace").strip()).resolve().parent
    return main if code == 0 and (main / WORDS).exists() else None


def personal_words(home: Path) -> Words:
    """The personal list as (kind to print, pattern)."""
    try:
        text = (home / WORDS).read_bytes().decode("utf-8-sig")
    except (OSError, UnicodeDecodeError) as error:
        raise CheckError(f"{WORDS} not read ({type(error).__name__})")
    words = []
    for number, line in enumerate(text.splitlines(), 1):
        word = line.strip()
        if word and not word.startswith("#"):
            words.append((f"a word of the personal list, its line {number}", word_pattern(word)))
    return words


def is_password(value: str, quoted: bool) -> bool:
    """Not a stand-in (<password>, ***), not a variable or a call that reads it, not a name of a file, not one or two characters."""
    value = value.strip(" \"'`\\")
    if len(set(value)) < 3 or value.lower() in NOT_PASSWORDS or re.match(r"[<{$%(\[…]|!\w+!$|\.{0,2}[\\/]|[A-Za-z]:[\\/]", value):
        return False
    return quoted or not re.match(r"[\w.]+\(|(?:os|sys|process|env|config|settings|self|this|system|request|args)\.", value, re.I)


def passwords(text: str, name: str) -> list[str]:
    leaf = name.rpartition("/")[2].lower()
    suffix = leaf if leaf.startswith(".") and leaf.count(".") == 1 else Path(leaf).suffix
    program = suffix in PROGRAMS
    values = [value for value in (match[1][1:-1] for match in PASS_QUOTED.finditer(text))
              if is_password(value, True) and not (program and " " in value.strip())]  # words with spaces in a program: a text to show
    if not program:
        values += [match[1] for match in (PASS_LINE if suffix in SETTINGS else PASS_BARE).finditer(text) if is_password(match[1], False)]
    return values + [match[1] for match in PASS_INLINE.finditer(text) if is_password(match[1], False)]


def finder(words: Words) -> Find:
    users = [re.compile(rf"(?<![^\W_]){re.escape(name)}(?![^\W_])", re.I) for name in user_names()]

    def find(texts: Iterable[str], binary: bool, name: str) -> list[Found]:
        """name - of the file the text is in: what a password looks like depends on it."""
        found = []
        for text in texts:
            found += [Found(kind, match[0]) for kind, pattern in KEYS for match in pattern.finditer(text)]
            if not binary:
                for match in EMAIL.finditer(text):
                    local, domain = match[1].lower(), match[2].lower()
                    # git@host:owner/name is the address of a repository, not a mailbox
                    if local not in ("noreply", "git") and not re.search(r"(?:^|\.)example\.[a-z]+$|\.example$", domain):
                        found.append(Found("an e-mail address", match[0].lower()))
                found += [Found("a password", value) for value in passwords(text, name)]
            for match in PROFILE.finditer(text):
                if match[1].lower() not in STAND_INS:
                    found.append(Found("a Windows profile path", match[1].lower()))
            found += [Found("the Windows user name", match[0].lower()) for pattern in users for match in pattern.finditer(text)]
            found += [Found(kind, match[0].lower()) for kind, pattern in words for match in pattern.finditer(text)]
        return list(dict.fromkeys(found))
    return find


def name_finds(name: str, find: Find) -> list[Found]:
    return find((name, name.replace("_", " ")), False, "")


def masker(find: Find) -> Callable[[str], str]:
    def mask(name: str) -> str:
        """The name of a file without what was found in it."""
        for item in sorted(name_finds(name, find), key=lambda item: -len(item.value)):
            name = re.sub(re.escape(item.value).replace(r"\ ", "[ _]"), "***", name, flags=re.I)
        return name
    return mask


def row_hits(rows: list[Row], find: Find) -> tuple[list[Hit], set[str]]:
    """What is found in the lines, and the files whose inside was not seen."""
    groups: dict[tuple[str, str], list[Row]] = {}
    for row in rows:
        groups.setdefault((row.commit, row.path), []).append(row)
    hits: list[Hit] = []
    closed: set[str] = set()
    for (_, path), group in groups.items():
        binary, texts = readings([row.raw for row in group])
        if binary or Path(path).suffix.lower() in PACKED:
            closed.add(path)
        hits += [Hit(row, item) for row, variants in zip(group, texts) for item in find(variants, binary, path)]
    return hits, closed


def file_problems(root: Path, files: Iterable[tuple[str, bytes]]) -> list[str]:
    """The same check for whole files given as (name, bytes): the build of the clone. No personal list - a problem too."""
    home = list_home(root)
    if home is None:
        return [NO_LIST]
    find = finder(personal_words(home))
    mask = masker(find)
    problems = []
    for name, data in files:
        problems += [f"the name {mask(name)} - {item.kind}" for item in name_finds(name, find)]
        problems += [f"{mask(name)}:{hit.row.number} - {hit.found.kind}" for hit in row_hits(data_rows(name, data), find)[0]]
    return problems


# --- the push ---------------------------------------------------------------------------------------------------------

def check(root: Path) -> tuple[int, list[str]]:
    git = Git(root)
    top = git.out("rev-parse", "--show-toplevel").decode("utf-8", "replace").strip()
    if not os.path.samefile(top, root):
        raise CheckError("this folder is not the top of its git copy")
    if not git.has("HEAD"):
        raise CheckError("no commit here yet")
    home = list_home(root)
    words = None if home is None else personal_words(home)
    find = finder(words or [])
    mask = masker(find)

    branch = git.out("branch", "--show-current").decode("utf-8", "replace").strip()
    fork = f"refs/remotes/fork/{branch}"
    known = bool(branch) and git.has(fork)
    base = fork if known else "HEAD"
    diff = ("diff", "-U0", "--text", "--no-color", "--no-ext-diff", "--no-textconv", "--no-renames", "--submodule=short",
            "--src-prefix=a/", "--dst-prefix=b/")
    # --glob and not --remotes=fork: it must also work when there is no such remote
    unpublished = ("HEAD", "--not", "--glob=refs/remotes/fork/*", "--glob=refs/remotes/origin/*")
    now, files, names = patch_rows(git.out(*diff, base, "--"))
    new = set(git.names("ls-files", "-z", "--others", "--exclude-standard"))
    if not known:
        layer = [name for name in git.names("ls-files", "-z", "--", *LAYER) if os.path.lexists(root / name)]
        now = [row for row in now if row.path not in set(layer)]
        new |= set(layer)
    for name in sorted(new):
        if not (root / name).is_dir():  # a nested git copy is listed as a folder: git does not take its files
            now += whole_file(root, name, mask)
            files.add(name)
            names.add(("", name))
    staged, staged_files, staged_names = patch_rows(git.out(*diff, "--cached", base, "--"))
    old, old_files, old_names = patch_rows(git.out("log", "--no-merges", "--format=COMMIT %H", "-p", "--root", *diff[1:], *unpublished, "--"))
    mine = ("HEAD", "--not", fork) if known else unpublished
    messages = [part.strip("\n").split("\n", 1) for part in
                git.out("log", "-z", "--format=%H%n%B", *mine, "--").decode("utf-8", "replace").split("\0") if part.strip()]
    people = [line.split("\0") for line in
              git.out("log", "--format=%H%x00%ae%x00%ce", *unpublished, "--").decode("utf-8", "replace").splitlines()]

    against = f"fork/{mask(branch)}" if known else f"all files of the layer, there is no fork/{mask(branch) or '<no branch>'} here"
    if known:
        against += f" ({git.out('rev-parse', '--short', fork).decode().strip()}, as fetched last)"
    notes = [f"compared with {against}; new commits: {len(messages)}"]
    if words is not None:
        notes.append(f"personal list: {len(words)} word(s)" + ("" if os.path.samefile(home, root) else ", from the main folder of this worktree"))
    problems = []
    if home is not None and Git(home).run("check-ignore", "--quiet", "--", WORDS)[0] != 0:
        problems.append(f"{WORDS} - git does not ignore the personal list: add it to .git/info/exclude")
    bare_list = bool(problems)  # its own words would only repeat it
    closed: set[str] = set()
    seen: set[tuple[str, Found]] = set()
    named: set[tuple[str, Found]] = set()
    for place, rows, added in (("", now, names), (" (staged)", staged, staged_names),
                               (" (in the history, the commit goes out too)", old, old_names)):
        for commit, path in sorted(added):
            for item in name_finds(path, find):
                if (path, item) not in named:
                    problems.append(f"the name {commit + ':' if commit else ''}{mask(path)} - {item.kind}: ***{place}")
                    named.add((path, item))
        hits, not_opened = row_hits(rows, find)
        closed |= not_opened
        fresh: set[tuple[str, Found]] = set()
        for row, item in ((hit.row, hit.found) for hit in hits):
            if (row.path, item) in seen or (bare_list and row.path == WORDS):
                continue
            head = f"{row.commit}:" if row.commit else ""
            problems.append(f"{head}{mask(row.path)}:{row.number} - {item.kind}: ***{place}")
            fresh.add((row.path, item))
            if row.commit:
                seen.add((row.path, item))
        seen |= fresh
    for sha, *body in messages:
        for number, text in enumerate("".join(body).split("\n"), 1):
            problems += [f"message of the commit {sha[:9]}:{number} - {item.kind}: ***" for item in find((text,), False, "")]
    for sha, *mails in people:
        for who, mail in zip(("author", "committer"), mails):
            if mail and not mail.lower().endswith(NO_REPLY):
                problems.append(f"commit {sha[:9]} - {who} e-mail, not an address of the form *{NO_REPLY}: ***")

    looked = {(row.path, row.number, row.raw) for row in [*now, *staged, *old]}  # the same line staged and on the disk is one
    changed = files | staged_files | old_files
    count = f"{len(changed)} files, {len(looked)} lines"
    if closed:
        notes.append(f"NOT OPENED: {', '.join(sorted(mask(name) for name in closed))} - binary or packed, only the raw bytes were looked at:"
                     " look inside yourself")
    if problems:
        return 1, [*notes, *problems, f"PUBLIC CHECK FAILED ({count}; found {len(problems)}) - do not push"]
    if words is None and (changed or messages):
        return 3, [*notes, f"PUBLIC CHECK NOT COMPLETE ({count}): {NO_LIST} - this is not a clean result, do not push"]
    if not changed:
        return 0, [*notes, "PUBLIC CHECK: nothing to look at - no file differs from what is published"
                   + (f"; the messages of {len(messages)} new commit(s) are clean" if messages else "")]
    return 0, [*notes, f"PUBLIC CHECK ALL OK ({count})"]


def main() -> int:
    args = sys.argv[1:]
    if args and (len(args) != 2 or args[0] != "--root"):
        lines, code = [__doc__], 0 if args[0] in ("-h", "--help") else 2
    else:
        try:
            code, lines = check(Path(args[1]).resolve() if args else Path(__file__).resolve().parents[2])
        except Exception as error:
            reason = str(error) if isinstance(error, CheckError) else f"{type(error).__name__}"
            code, lines = 2, [f"PUBLIC CHECK NOT MADE: {reason} - this is not a clean result, do not push"]
    sys.stdout.buffer.write(("\n".join(lines) + "\n").encode("utf-8", "replace"))
    sys.stdout.buffer.flush()
    return code


if __name__ == "__main__":
    sys.exit(main())
