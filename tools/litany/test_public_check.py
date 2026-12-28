"""Self-test of tools/litany/public_check.py on throw-away git copies; the real repository and the network are never asked.

  python tools/litany/test_public_check.py [--tmp DIR]     DIR - where to make the temporary folder (kept when a case fails)

Every sample of personal data is made up and put together from parts, so that public_check.py does not stop at this file.
After the checks every rule is spoiled in a copy of the code (MUTANTS): the same checks must find each spoiled copy.
Exit 0 = all as expected; prints the numbers. Zero checked is a failure.
"""
import importlib.util
import os
import shutil
import subprocess
import sys
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
CODE = HERE / "public_check.py"
WORKERS = 4
SECONDS = 1800  # only against a run that never ends: a busy computer is no failure
Results = list[tuple[str, bool, str]]

AT = "@"
USER = "qz" + "tester"  # the Windows user name of the made-up computer
MAIL = "jane.roe" + AT + "mailbox.org"
HOME = "C:" + "\\Users\\"
WORD = "Зай" + "цев"
OWN = "1+tester" + AT + "users.noreply.github.com"  # the address of the commits made here
PASSWORD = "S3" + "cret-x"
BRANCH = "feature/some-work"
SAMPLES = {  # kind -> lines that must be found
    "an e-mail address": [MAIL, f"<{MAIL}>", f"mailto:{MAIL}.", "123+nick" + AT + "users.noreply.github.com"],
    "a Windows profile path": [HOME + "bob\\x", "c:" + "/users/bob/x", "C:" + "\\\\Users\\\\bob\\\\x", "/c" + "/Users/bob/x", "/mnt/c" + "/Users/bob"],
    "the Windows user name": [f"by {USER}.", f"C--Users-{USER}-x", USER.upper(), f"{USER}_backup"],
    "a key of the form sk-": ["k = sk-" + "ant-" + "a1B2" * 6],
    "a GitHub token": ["gh" + "p_" + "a1B2" * 9, "github" + "_pat_" + "a1B2" * 9],
    "a Google key": ["AI" + "za" + "a1B2" * 9],
    "a Slack token": ["xo" + "xb-" + "1234-abcd-5678"],
    "an Amazon key": ["AK" + "IA" + "ABCD1234" * 2],
    "a password": [f"Password = {PASSWORD}", f"`DB_PASSWORD={PASSWORD}`, then", f"password: '{PASSWORD}'", f"x?user=a&pwd={PASSWORD}"],
    "a private key": ["-----BEGIN " + "RSA PRIVATE KEY-----", "-----BEGIN " + "PRIVATE KEY-----"],
    "a word of the personal list, its line 2": [f"сказал {WORD}", f"у {WORD.upper()}а", f"({WORD.lower()})"],
    "a word of the personal list, its line 4": ["a Qx b"],
}
CLEAN = [
    "noreply" + AT + "anthropic.com", "someone" + AT + "example.com", "a" + AT + "mail.example.org", "git" + AT + "github.com:owner/name.git",
    HOME + "<имя>\\x", HOME + "%USERNAME%\\x", "%USERPROFILE%\\x", HOME + "$env:USERNAME", HOME + "Public\\x", "C:\\Users", HOME + "...\\x",
    "/api/" + "users/list", f"my{USER}s", "AK" + "IA-short", "Password =", "Password = <пароль>", "password: ***", "PASSWORD=` in `x`",
    "password: the user types it", "(using password: YES)", "set PASSWORD=%1", "PASSWORD=$pw", "password = os.environ", "password: ask(it)", "task-force-" + "a1B2" * 6, "sk-short", "aQxb", "Qxb", "под" + WORD.lower(), "@dataclass", "x" + AT + "2.0",
]


PASSWORD_FILES = [  # what a password looks like depends on the kind of the file: (name, the line, is it one); <pw> - the password
    ("a.ini", "DbPassword = my <pw> one", True), ("a.ini", "Password = changeme", False), ("a.py", 'password = "<pw>"', True),
    ("a.py", 'password: str = "<pw>"', True), ("a.json", '{"password": "<pw>"}', True), ("a.ps1", "$Password = '<pw>'", True),
    ("a.java", 'url = "jdbc:x;Password=<pw>;y=1"', True), ("a.py", "password = <pw>()", False), ("a.py", "password = <pw>", False),
    ("a.py", 'text = {"password": "Type the <pw> here"}', False), ("a.py", 'if password == "<pw>":', False),
    ("a.ps1", 'x "password=`"$pass`""', False), ("a.bat", "set PASSWORD=<pw>", True),
]


def load(path: Path):
    spec = importlib.util.spec_from_file_location("public_check_under_test", path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module  # dataclass looks its module up
    spec.loader.exec_module(module)
    return module


def write(path: Path, data: str | bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data if isinstance(data, bytes) else data.encode("utf-8"))


class Copy:
    """A throw-away git copy; push() is only the ref of what the fork has."""

    def __init__(self, root: Path) -> None:
        self.root = root
        self.mail = OWN
        root.mkdir(parents=True)
        self.git("init", "--quiet", f"--initial-branch={BRANCH}")
        write(root / "docs/notes.md", "one\ntwo\n")
        self.words("")
        self.commit("start")
        self.push()

    def git(self, *args: str) -> str:
        done = subprocess.run(["git", "-C", str(self.root), "-c", "user.name=Test", "-c", f"user.email={self.mail}", *args],
                              stdin=subprocess.DEVNULL, capture_output=True, timeout=SECONDS)
        if done.returncode:
            raise RuntimeError(f"git {args[0]}: {done.stderr.decode('utf-8', 'replace')}")
        return done.stdout.decode("utf-8", "replace").strip()

    def commit(self, message: str) -> str:
        self.git("add", "-A")
        self.git("commit", "--quiet", "--allow-empty", "-m", message)
        return self.git("rev-parse", "HEAD")[:9]

    def push(self, branch: str = BRANCH, remote: str = "fork") -> None:
        self.git("update-ref", f"refs/remotes/{remote}/{branch}", "HEAD")

    def words(self, text: str, ignored: bool = True) -> None:
        write(self.root / ".claude/private_words.txt", text)
        write(self.root / ".git/info/exclude", "/.claude/private_words.txt\n" if ignored else "")


def checks(code: Path, tmp: Path, spoiled: bool = False) -> Results:
    module = load(code)
    module.GIT_SECONDS = SECONDS
    out: Results = []

    def expect(name: str, ok: bool, detail: str = "") -> None:
        out.append((name, bool(ok), detail))
        if spoiled and not ok:  # a spoiled copy: the first check that notices it is enough
            print(f"NOTICED {name}")
            sys.exit(1)

    def look(copy: Copy) -> tuple[int, list[str], str]:
        """(the exit code, the finds, the whole answer)."""
        try:
            result, lines = module.check(copy.root)
        except module.CheckError as error:
            return 2, [], str(error)
        return result, [line for line in lines if " - " in line and ": ***" in line], "\n".join(lines)

    # what is looked for
    copy = Copy(tmp / "kinds")
    copy.words(f"# people\n{WORD}\n\nQx\n")
    rows = [(kind, text) for kind, texts in SAMPLES.items() for text in texts]
    write(copy.root / "docs/new.md", "".join(f"{text}\r\n" for _, text in rows))
    result, finds, answer = look(copy)
    for number, (kind, text) in enumerate(rows, 1):
        expect(f"found: {kind}, sample {number}", f"docs/new.md:{number} - {kind}: ***" in finds, answer)
    expect("a find is exit 1 and 'do not push'", result == 1 and "PUBLIC CHECK FAILED" in answer and "do not push" in answer, answer)
    secrets = [MAIL, "jane", "bob", USER, "a1B2", WORD.lower(), "1234-abcd"]
    expect("the answer repeats nothing of what was found", not [part for part in secrets if part.lower() in answer.lower()], answer)
    write(copy.root / "docs/new.md", "".join(f"{text}\n" for text in CLEAN))
    result, finds, answer = look(copy)
    expect("stand-ins, noreply, example.* and ordinary text are clean", result == 0 and "PUBLIC CHECK ALL OK" in answer, answer)
    for number, (name, text, is_one) in enumerate(PASSWORD_FILES, 1):
        write(copy.root / f"docs/{number}/{name}", text.replace("<pw>", PASSWORD) + "\n")
    _, finds, answer = look(copy)
    for number, (name, text, is_one) in enumerate(PASSWORD_FILES, 1):
        expect(f"a password in {name}: {text}", (f"docs/{number}/{name}:1 - a password: ***" in finds) == is_one, answer)
        shutil.rmtree(copy.root / f"docs/{number}")
    _, _, answer = look(copy)
    expect("the numbers: one file, all its lines", f"PUBLIC CHECK ALL OK (1 files, {len(CLEAN)} lines)" in answer, answer)

    # where it is looked for
    copy = Copy(tmp / "where")
    result, _, answer = look(copy)
    expect("nothing new - said in words, exit 0", result == 0 and "nothing to look at" in answer and "ALL OK" not in answer, answer)
    write(copy.root / "docs/notes.md", f"old {MAIL}\none\ntwo\n")
    copy.commit("published")
    copy.push()
    write(copy.root / "docs/notes.md", f"old {MAIL}\none\ntwo\nthree\n")
    result, _, answer = look(copy)
    expect("a line the fork already has is not looked at", result == 0 and "(1 files, 1 lines)" in answer, answer)
    write(copy.root / "docs/notes.md", f"old {MAIL}\none\nchanged {USER}\nthree\n")
    expect("not committed: file, line", look(copy)[1] == ["docs/notes.md:3 - the Windows user name: ***"], look(copy)[2])
    copy.git("add", "-A")
    expect("staged and on the disk is one find", look(copy)[1] == ["docs/notes.md:3 - the Windows user name: ***"], look(copy)[2])
    write(copy.root / "docs/notes.md", f"old {MAIL}\none\nchanged\nthree\n")
    expect("staged, but no longer on the disk", look(copy)[1] == ["docs/notes.md:3 - the Windows user name: *** (staged)"], look(copy)[2])
    copy.git("add", "-A")
    write(copy.root / "docs/notes.md", f"one\nchanged\nthree\n")
    expect("a line taken away is not a find", look(copy)[0] == 0, look(copy)[2])
    write(copy.root / "папка/новый файл.md", f"++ b/other.md\n{USER}\n")
    expect("a new file with a Cyrillic name and a space", look(copy)[1] == ["папка/новый файл.md:2 - the Windows user name: ***"], look(copy)[2])
    copy.commit("adds")
    expect("committed; a line that looks like a header", look(copy)[1] == ["папка/новый файл.md:2 - the Windows user name: ***"], look(copy)[2])
    sha = copy.git("rev-parse", "HEAD")[:9]
    write(copy.root / "папка/новый файл.md", "clean\n")
    copy.commit("takes away")
    expect("taken away by a later commit: the history goes out", look(copy)[1] == [
        f"{sha}:папка/новый файл.md:2 - the Windows user name: *** (in the history, the commit goes out too)"], look(copy)[2])
    copy.push("feature/other")
    expect("the same commits are in another branch of the fork - already public", look(copy)[0] == 0, look(copy)[2])
    copy.git("update-ref", "-d", "refs/remotes/fork/feature/other")
    copy.push("dev", "origin")
    expect("the same commits are in origin - already public", look(copy)[0] == 0, look(copy)[2])

    copy = Copy(tmp / "messages")
    sha = copy.commit(f"subject\n\nsaid by {MAIL}\n\nCo-Authored-By: X <noreply{AT}anthropic.com>")
    expect("the message of a new commit", look(copy)[1] == [f"message of the commit {sha}:3 - an e-mail address: ***"], look(copy)[2])
    copy.push()
    expect("the message is in the fork already", look(copy)[0] == 0, look(copy)[2])
    copy.commit("an empty commit")
    result, _, answer = look(copy)
    expect("an empty commit - nothing to look at, its message was looked at", result == 0 and "nothing to look at" in answer
           and "messages of 1 new commit(s) are clean" in answer and "ALL OK" not in answer, answer)
    copy.mail = MAIL
    write(copy.root / "docs/notes.md", "one\n")
    sha = copy.commit("from another mailbox")
    kind = "e-mail, not an address of the form *" + AT + "users.noreply.github.com: ***"
    want = [f"commit {sha} - author {kind}", f"commit {sha} - committer {kind}"]
    result, finds, answer = look(copy)
    expect("the mailbox of the author and of the committer: the commit, not the address", result == 1 and finds == want
           and MAIL not in answer, answer)
    copy.mail = OWN
    copy.git("commit", "--quiet", "--amend", "--reset-author", "-m", "now from GitHub's address")
    expect("the no-reply address of GitHub is clean", look(copy)[0] == 0, look(copy)[2])
    copy.git("commit", "--quiet", "--amend", f"--author=X <{MAIL}>", "-m", "somebody else's")
    expect("only the author", [line.split(" - ")[1][:6] for line in look(copy)[1]] == ["author"], look(copy)[2])

    # names of files and folders
    copy = Copy(tmp / "names")
    copy.words(f"{WORD}\n{WORD} old\n")
    write(copy.root / f"docs/{WORD.upper()} (1)/a.md", "")
    write(copy.root / f"docs/by_{WORD}_old.md", "x\n")
    result, finds, answer = look(copy)
    first = "a word of the personal list, its line 1: ***"
    expect("a name of a folder, of an empty file, with _ for spaces; the name is not shown", result == 1 and sorted(finds) == [
        f"the name docs/*** (1)/a.md - {first}", f"the name docs/by_***.md - {first}",
        f"the name docs/by_***.md - {first.replace('line 1', 'line 2')}"] and WORD.lower() not in answer.lower(), answer)
    sha = copy.commit("adds names")
    write(copy.root / f"docs/by_{WORD}_old.md", f"{USER}\n")
    expect("such a name is not shown with a find in the file either", f"docs/by_***.md:1 - the Windows user name: ***" in look(copy)[1]
           and WORD.lower() not in look(copy)[2].lower(), look(copy)[2])
    shutil.rmtree(copy.root / "docs")
    copy.commit("takes them away")
    expect("a name that is only in the history", f"the name {sha}:docs/*** (1)/a.md - {first} (in the history, the commit goes out too)"
           in look(copy)[1], look(copy)[2])
    copy.push()
    write(copy.root / f"docs/by_{WORD}_old.md", "x\n")
    copy.commit("back")
    copy.push()
    write(copy.root / f"docs/by_{WORD}_old.md", "y\n")
    expect("a name the fork already has is not a find", look(copy)[0] == 0, look(copy)[2])

    # no such branch in the fork
    copy = Copy(tmp / "no branch")
    write(copy.root / ".claude/rules/a.md", f"x\n{USER}\n")
    write(copy.root / "AGENTS.md", "entry\n")
    write(copy.root / "docs/outside.md", f"{USER}\n")
    copy.commit("published in origin")
    copy.git("update-ref", "-d", f"refs/remotes/fork/{BRANCH}")
    copy.push("dev", "origin")
    result, finds, answer = look(copy)
    expect("no branch in the fork: the whole files of the layer, the other published ones - not", finds == [
        ".claude/rules/a.md:2 - the Windows user name: ***"] and "all files of the layer" in answer, answer)
    write(copy.root / "docs/outside.md", f"{USER}\nnew {MAIL}\n")
    expect("no branch in the fork: other files - what is not published", "docs/outside.md:2 - an e-mail address: ***" in look(copy)[1], look(copy)[2])
    copy.git("checkout", "--quiet", "--detach")
    expect("no branch at all (detached) - the layer as a whole", ".claude/rules/a.md:2 - the Windows user name: ***" in look(copy)[1], look(copy)[2])

    # binary files, the list, what cannot be checked
    copy = Copy(tmp / "binary")
    write(copy.root / "docs/a.bin", b"\0\1" + (HOME + "bob\\x").encode("utf-16-le") + b"\n" + MAIL.encode() + b"\n")
    want = ["docs/a.bin:1 - a Windows profile path: ***"]
    expect("a binary file: a path is seen, an address is not looked for", look(copy)[1] == want, look(copy)[2])
    copy.commit("binary")
    expect("the same committed", look(copy)[1] == want, look(copy)[2])
    expect("a binary file is named: not opened", "NOT OPENED: docs/a.bin - binary or packed" in look(copy)[2], look(copy)[2])
    copy = Copy(tmp / "encodings")
    copy.words(f"{WORD}\n")
    text = f"first\r\nу {WORD}а\r\n{MAIL}\r\n"
    for name, data in (("le", b"\xff\xfe" + text.encode("utf-16-le")), ("be", b"\xfe\xff" + text.encode("utf-16-be")),
                       ("le no bom", text.encode("utf-16-le")), ("be no bom", text.encode("utf-16-be")), ("cp1251", text.encode("cp1251"))):
        path = copy.root / f"docs/{name}.txt"
        write(path, data)
        want = [f"docs/{name}.txt:2 - {first}", f"docs/{name}.txt:3 - an e-mail address: ***"]
        expect(f"{name}: a word and an address are seen", look(copy)[1] == want and "NOT OPENED" not in look(copy)[2], look(copy)[2])
        copy.commit(name)
        expect(f"{name}: the same committed", look(copy)[1] == want, look(copy)[2])
        copy.push()
    write(copy.root / "docs/b.bin", b"\0\1\2\3\n" + WORD.encode("utf-16-le") + b"\n\1" + WORD.encode("cp1251") + b"\n")
    expect("a binary file: a word in UTF-16 and in cp1251", look(copy)[1] == [f"docs/b.bin:{line} - {first}" for line in (2, 3)], look(copy)[2])
    copy = Copy(tmp / "packed")
    write(copy.root / "docs/report.docx", "PK packed\n")
    write(copy.root / "docs/new.md", "x\n")
    result, _, answer = look(copy)
    expect("a packed file is no find, but it is named", result == 0 and "NOT OPENED: docs/report.docx - binary or packed" in answer
           and "ALL OK" in answer, answer)
    copy = Copy(tmp / "list")
    (copy.root / ".claude/private_words.txt").unlink()
    result, _, answer = look(copy)
    expect("no personal list, nothing new - nothing to look at", result == 0 and "nothing to look at" in answer, answer)
    write(copy.root / "docs/new.md", "x\n")
    result, _, answer = look(copy)
    expect("no personal list - exit 3: not clean, and what to create", result == 3 and "NOT COMPLETE" in answer and "Create it" in answer
           and "an empty file" in answer and "ALL OK" not in answer, answer)
    expect("no personal list: the build of the clone is not clean either", module.file_problems(copy.root, []) == [module.NO_LIST])
    write(copy.root / "docs/new.md", f"{MAIL}\n")
    expect("no personal list, but a find - exit 1", look(copy)[0] == 1, look(copy)[2])
    (copy.root / "docs/new.md").unlink()
    copy.words("")
    tree = tmp / "list worktree"
    copy.git("worktree", "add", "--quiet", "-b", "feature/tree", str(tree), "HEAD")
    copy.words(f"{WORD}\n")
    copy.root, main = tree, copy.root
    write(tree / "docs/new.md", f"{WORD}\n")
    result, finds, answer = look(copy)
    expect("a worktree: the list of the main folder", result == 1 and f"docs/new.md:1 - {first}" in finds
           and "from the main folder of this worktree" in answer, answer)
    got = module.file_problems(tree, [("a.md", f"x\n{WORD}, {MAIL}\n".encode()), (f"{WORD}.md", b"ghp" + b"_" + b"a1B2" * 9)])
    expect("whole files for the build of the clone: the name, the line, the kind, not the word", got == [
        "a.md:2 - an e-mail address", f"a.md:2 - {first[:-5]}", f"the name ***.md - {first[:-5]}", "***.md:1 - a GitHub token"], f"{got}")
    expect("whole files that are clean", module.file_problems(tree, [("a.md", b"x\n")]) == [])
    copy.root = main
    copy.words(f"{WORD}\n", ignored=False)
    result, _, answer = look(copy)
    expect("a list git does not ignore is a find; its words are not shown", result == 1 and "git does not ignore the personal list" in answer
           and WORD.lower() not in answer.lower(), answer)
    copy.words("\ufeff# only a comment\n")
    result, _, answer = look(copy)
    expect("a list with a comment only", result == 0 and "personal list: 0 word(s)" in answer, answer)
    copy.words("")
    write(copy.root / ".claude/private_words.txt", WORD.encode("cp1251"))
    expect("a list that is not UTF-8 - exit 2", look(copy)[0] == 2 and "private_words.txt not read" in look(copy)[2], look(copy)[2])
    copy = Copy(tmp / "unread")
    write(copy.root / "docs/new.md", "x\n")
    whole = module.Path.read_bytes
    module.Path.read_bytes = lambda path: (_ for _ in ()).throw(PermissionError()) if path.name == "new.md" else whole(path)
    try:
        expect("a file that is not read - exit 2, its name", look(copy)[0] == 2 and "docs/new.md not read" in look(copy)[2], look(copy)[2])
    finally:
        module.Path.read_bytes = whole
    find_git, module.find_git = module.find_git, lambda root: None
    try:
        expect("no git - exit 2", look(copy)[:1] == (2,) and "git not found" in look(copy)[2], look(copy)[2])
    finally:
        module.find_git = find_git
    inside = Copy(tmp / "outer")
    inside.root = inside.root / "docs"
    expect("not the top of a git copy - exit 2", look(inside)[0] == 2, look(inside)[2])

    # the command itself
    def command(*args: str) -> tuple[int, str]:
        done = subprocess.run([sys.executable, str(code), *args], stdin=subprocess.DEVNULL, capture_output=True, timeout=SECONDS)
        return done.returncode, (done.stdout + done.stderr).decode("utf-8", "replace")

    result, answer = command("--root", str(copy.root))
    expect("command: clean - exit 0, the last line", result == 0 and answer.rstrip().endswith("PUBLIC CHECK ALL OK (1 files, 1 lines)"), answer)
    write(copy.root / "docs/new.md", f"{MAIL}\n")
    result, answer = command("--root", str(copy.root))
    expect("command: a find - exit 1", result == 1 and "docs/new.md:1 - an e-mail address: ***" in answer, answer)
    empty = tmp / "not git"
    empty.mkdir()
    result, answer = command("--root", str(empty))
    expect("command: not a git copy - exit 2, not clean", result == 2 and "PUBLIC CHECK NOT MADE" in answer and "Traceback" not in answer, answer)
    expect("command: a wrong argument - exit 2", command("--rot", "x")[0] == 2)
    return out


MUTANTS = [  # (what is spoiled, the text in public_check.py, the spoiled text)
    ("addresses", 'if local not in ("noreply", "git") and', "if False and"),
    ("noreply", '("noreply", "git")', '("git",)'),
    ("the domain example", r"(?:^|\.)example\.[a-z]+$|\.example$", "^$"),
    ("profile paths", 'if match[1].lower() not in STAND_INS:', "if False:"),
    ("stand-ins of a profile", 'if match[1].lower() not in STAND_INS:', "if True:"),
    ("the user name", 'len(name) >= 2 and', "False and"),
    ("the user name inside a word", 'rf"(?<![^\\W_]){re.escape(name)}(?![^\\W_])"', "re.escape(name)"),
    ("keys", "for kind, pattern in KEYS for", "for kind, pattern in () for"),
    ("the personal list", "for kind, pattern in words for", "for kind, pattern in () for"),
    ("a short word of the list inside a word", "WHOLE_WORD_BELOW = 4", "WHOLE_WORD_BELOW = 0"),
    ("a word of the list in the middle of a word", 'begin = r"(?<!\\w)" if', 'begin = "" if'),
    ("the find is shown", "{mask(row.path)}:{row.number} - {item.kind}: ***{place}", "{mask(row.path)}:{row.number} - {item.kind}: ***{item.value}{place}"),
    ("new files", "for name in sorted(new):", "for name in ():"),
    ("what is staged", '(" (staged)", staged,', '(" (staged)", [],'),
    ("the history", '(" (in the history, the commit goes out too)", old,', '(" (in the history, the commit goes out too)", [],'),
    ("commits public in origin", '"--glob=refs/remotes/fork/*", "--glob=refs/remotes/origin/*")', '"--glob=refs/remotes/fork/*")'),
    ("messages", "for sha, *body in messages:", "for sha, *body in ():"),
    ("the layer when the fork has no such branch", "new |= set(layer)", "pass"),
    ("a header is known by its look only", "elif plus and raw.startswith(b\"+\"):", "elif plus and raw.startswith(b\"+\") and not raw.startswith(b\"+++ \"):"),
    ("addresses in a binary file", "if not binary:", "if True:"),
    ("UTF-16 without a BOM", 'any(b"\\0" in line for line in lines)):\n        return ""', 'False):\n        return ""'),
    ("UTF-16 is a binary file", 'if text and usual >= 0.9 * len(text):', "if False:"),
    ("UTF-16 inside a binary file", "if binary:  # a piece", "if False:  # a piece"),
    ("cp1251", ', bare.decode("cp1251", "replace")]', "]"),
    ("a password", "for value in passwords(text, name)]", "for value in ()]"),
    ("a stand-in of a password", "if len(set(value)) < 3 or", "if False and"),
    ("a password that is read, not written", "return quoted or not re.match(", "return True or not re.match("),
    ("a bare word of a program is a password", "    if not program:\n        values", "    if True:\n        values"),
    ("a text to show is a password", 'not (program and " " in value.strip())]', "True]"),
    ("settings: the whole rest of the line", "PASS_LINE if suffix in SETTINGS else PASS_BARE", "PASS_BARE"),
    ("a password in a connection string", "for match in PASS_INLINE.finditer(text)", "for match in ()"),
    ("names of new files", "for commit, path in sorted(added):", "for commit, path in ():"),
    ("names of files in the history", "new.add((commit, path))", "new.add((commit, path)) if not commit else None"),
    ("_ in a name for a space", '(name, name.replace("_", " "))', "(name,)"),
    ("a name is shown", 'name = re.sub(re.escape(item.value)', 'name = name or re.sub(re.escape(item.value)'),
    ("the mailbox of a commit", "if mail and not mail.lower().endswith(NO_REPLY):", "if False:"),
    ("the no-reply address of GitHub", "if mail and not mail.lower().endswith(NO_REPLY):", "if mail:"),
    ("a packed file is not named", "if binary or Path(path).suffix.lower() in PACKED:", "if binary:"),
    ("a binary file is not named", "if binary or Path(path).suffix.lower() in PACKED:", "if Path(path).suffix.lower() in PACKED:"),
    ("a list that is not ignored", 'if home is not None and Git(home).run("check-ignore"', 'if False and Git(home).run("check-ignore"'),
    ("no personal list is clean", "if words is None and (changed or messages):", "if False:"),
    ("the list of the main folder", "return main if code == 0 and (main / WORDS).exists() else None", "return None"),
    ("the build of the clone without a list", "        return [NO_LIST]\n", "        return []\n"),
    ("a file not read passes", 'raise CheckError(f"{mask(name)} not read ({type(error).__name__})")', "return []"),
    ("nothing to look at is 'all ok'", "    if not changed:\n", "    if False:\n"),
    ("a failed check is clean", "code, lines = 2, [f\"PUBLIC CHECK NOT MADE", "code, lines = 0, [f\"PUBLIC CHECK NOT MADE"),
]


def noticed(folder: Path) -> tuple[bool, str]:
    """(did a check find the spoiled copy in the folder, which one or what happened). Each copy has its own process: a check
    changes Path. A run that broke off by itself (a busy computer) says nothing about the copy - it is made again."""
    text = ""
    for attempt in range(3):
        done = subprocess.run([sys.executable, __file__, "--spoiled", str(folder), str(attempt)], stdin=subprocess.DEVNULL, capture_output=True,
                              timeout=SECONDS)
        text = (done.stdout + done.stderr).decode("utf-8", "replace").strip()
        last = next((line for line in text.split("\n") if line.startswith("NOTICED ")), "")
        if last or done.returncode == 0:
            return bool(last), last or "no check noticed it"
    return False, f"broke off 3 times: {text[-600:]}"


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")
    if len(sys.argv) == 4 and sys.argv[1] == "--spoiled":
        checks(Path(sys.argv[2]) / "code" / CODE.name, Path(sys.argv[2]) / f"work {sys.argv[3]}", True)
        return
    if len(sys.argv) not in (1, 3) or (len(sys.argv) == 3 and sys.argv[1] != "--tmp"):
        print(__doc__)
        sys.exit(2)
    parent = sys.argv[2] if len(sys.argv) == 3 else None
    if parent:
        Path(parent).mkdir(parents=True, exist_ok=True)
    tmp = Path(tempfile.mkdtemp(prefix="public test ", dir=parent)).resolve()
    write(tmp / "gitconfig", "[core]\n\tautocrlf = false\n")
    os.environ.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=str(tmp / "gitconfig"), GIT_CEILING_DIRECTORIES=str(tmp),
                      USERNAME=USER, USERPROFILE=str(tmp / USER), HOME=str(tmp / USER))
    results = checks(CODE, tmp / "clean")
    checked = len(results)
    if all(ok for _, ok, _ in results):  # a spoiled copy proves something only next to a clean one that passes
        source = CODE.read_bytes().decode("utf-8").replace("\r\n", "\n")
        folders = {}
        for number, (name, old, new) in enumerate(MUTANTS):
            if source.count(old) != 1:
                results.append((f"spoiled: {name}", False, f"anchor found {source.count(old)} time(s), 1 expected"))
                continue
            folders[name] = tmp / f"mutant {number}"
            write(folders[name] / "code" / CODE.name, source.replace(old, new))
            shutil.copyfile(HERE / "rules_text.py", folders[name] / "code" / "rules_text.py")
        with ThreadPoolExecutor(WORKERS) as pool:
            for name, (found, text) in zip(folders, pool.map(noticed, folders.values())):
                results.append((f"spoiled: {name}" + (f" - {text[:90]}" if found else ""), found, text))
    failed = [result for result in results if not result[1]]
    for name, ok, detail in results:
        print(f"  {'ok  ' if ok else 'FAIL'} {name}" + ("" if ok else f" - {detail}"))
    print(f"PUBLIC CHECK TEST {'ALL OK' if results and not failed else 'FAILED'} ({checked} checks, {len(results) - checked} spoiled copies;"
          f" failed {len(failed)})")
    if failed or not results:
        print(f"temporary tree kept: {tmp}")
        sys.exit(1)

    def writable(function, path, _):  # git makes its object files read-only
        os.chmod(path, 0o700)
        function(path)
    shutil.rmtree(tmp, onerror=writable)


if __name__ == "__main__":
    main()
