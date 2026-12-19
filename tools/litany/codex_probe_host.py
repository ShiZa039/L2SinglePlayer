r"""The host side of the live Codex probe (tools/litany/codex_probe.py; docs/litany/ADR-0080-codex-entry.md): what the
scenarios stand on, no scenario itself.

In this file: the Codex binary (find_codex, codex_version), the fake Responses model on 127.0.0.1 (FakeModel), a Windows
job object around every app-server (Job; no job object = the probe is not evaluated), one app-server over JSON-RPC
(AppServer), the base methods of a probe run (Probe: launch / close / hooks / pick / trust_args / turn / runs_of / describe /
tool_output / part / exec_code) and the owner's trust read from ~/.codex/config.toml (owner_trust: only the [projects] record
of this project and the hooks.state table are looked at; printed are keys, trust_level and whether a hash matches). Isolation
of the Codex processes - the docstring of codex_probe.py. Only stdlib; Python 3.10 runs it, config.toml needs tomllib (3.11+).
"""
import http.server
import json
import os
import re
import shutil
import subprocess
import threading
import time
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
# The trust key of a project hook is its path as the client gives it, and it is case-sensitive: the VS Code extension passes
# "d:\L2Offline" (lower-case drive letter), Python and a terminal give "D:\L2Offline" - another key (probe 18.12). The probe
# asks with the extension's form, so the keys hooks/list gives are the ones the owner must trust in the extension.
CWD = str(ROOT)[0].lower() + str(ROOT)[1:] if str(ROOT)[1:2] == ":" else str(ROOT)
# The key of [projects] is the whole path in lower case: an untrusted project makes the app-server print
# "add d:\l2offline as a trusted project" and hooks/list gives no project hooks (probe 18.12, Codex 0.179).
PROJECT_KEY = str(ROOT).lower()
OWNER_CONFIG = Path(os.environ.get("CODEX_HOME") or Path.home() / ".codex") / "config.toml"
PROVIDER = "codexprobe"
RPC_SECONDS = 60  # seconds: one JSON-RPC answer of the app-server
TURN_SECONDS = 150  # seconds: one scripted turn (hooks, fake model, tools)
NO_TOMLLIB = "python 3.11+ needed to read config.toml"
PROJECT_UNTRUSTED = "the project is not trusted in Codex - hooks of the project are not loaded at all"


class NotEvaluated(Exception):
    """The probe could not run (no Codex, no job object, the app-server did not start or answer)."""


# ---------------------------------------------------------------------------------------------------------------- Codex binary
def version_key(path: Path) -> tuple:
    match = re.search(r"openai\.chatgpt-([\d.]+)", str(path))
    return tuple(int(part) for part in match.group(1).split(".") if part) if match else ()


def find_codex(given: str | None) -> Path:
    """--codex, else the newest Codex extension of VS Code, else codex in PATH."""
    if given:
        path = Path(given)
        if not path.is_file():
            raise NotEvaluated(f"--codex {given} is not a file")
        return path
    extensions = Path(os.environ.get("USERPROFILE") or Path.home()) / ".vscode" / "extensions"
    found = sorted(extensions.glob("openai.chatgpt-*/bin/windows-x86_64/codex.exe"), key=version_key)
    if found:
        return found[-1]
    on_path = shutil.which("codex")
    if on_path:
        return Path(on_path)
    raise NotEvaluated("codex.exe not found (no Codex extension in VS Code, no codex in PATH); give --codex <path>")


def codex_version(exe: Path, env: dict) -> str:
    """env - with the probe's CODEX_HOME: even --version makes helper aliases in <CODEX_HOME>/tmp/arg0-windows (18.12)."""
    try:
        done = subprocess.run([str(exe), "--version"], capture_output=True, timeout=60, env=env)
    except Exception as error:
        raise NotEvaluated(f"{exe} --version did not run ({type(error).__name__}: {error})")
    text = done.stdout.decode("utf-8", "replace").strip()
    match = re.search(r"\d+\.\d+\.\d+\S*", text)
    if done.returncode != 0 or not match:
        raise NotEvaluated(f"{exe} --version: exit {done.returncode}, {text[:200]!r}")
    return match.group(0)


# ---------------------------------------------------------------------------------------------------------------- fake model
def sse(events: list[dict]) -> bytes:
    return "".join(f"event: {event['type']}\ndata: {json.dumps(event)}\n\n" for event in events).encode("utf-8")


class FakeModel:
    """A Responses endpoint on 127.0.0.1: the first request of a scenario with code gets one "exec" call, every other request a
    plain final message. Every request body is saved (file) and kept (memory) with the tag of the scenario."""
    USAGE = {"input_tokens": 1, "input_tokens_details": None, "output_tokens": 1, "output_tokens_details": None, "total_tokens": 2}

    def __init__(self, folder: Path) -> None:
        self.folder = folder
        self.lock = threading.Lock()
        self.tag, self.code = "", None
        self.bodies: list[tuple[str, dict]] = []
        model = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_POST(self) -> None:
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                if not self.path.rstrip("/").endswith("/responses"):
                    return self.do_GET()
                payload = model.answer(body)
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

            def do_GET(self) -> None:
                self.send_response(404)
                self.end_headers()

            def log_message(self, *args) -> None:
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.port = self.server.server_address[1]
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def scenario(self, tag: str, code: str | None) -> None:
        with self.lock:
            self.tag, self.code = tag, code

    @staticmethod
    def call_id(tag: str) -> str:
        return f"call_probe_{tag}"

    def answer(self, body: bytes) -> bytes:
        try:
            request = json.loads(body.decode("utf-8"))
        except Exception:
            request = {}
        with self.lock:
            tag, code = self.tag, self.code
            self.bodies.append((tag, request))
            number = len(self.bodies)
        (self.folder / f"req_{number:02d}_{tag}.json").write_bytes(body)
        items = request.get("input") if isinstance(request.get("input"), list) else []
        answered = any(isinstance(item, dict) and item.get("type") == "custom_tool_call_output"
                       and item.get("call_id") == self.call_id(tag) for item in items)
        rid = f"resp_{number}"
        if code and not answered:
            item = {"type": "custom_tool_call", "id": f"ctc_{number}", "call_id": self.call_id(tag), "name": "exec",
                    "input": code, "status": "completed"}
        else:
            item = {"type": "message", "id": f"msg_{number}", "role": "assistant", "status": "completed",
                    "content": [{"type": "output_text", "text": "probe done", "annotations": []}]}
        return sse([{"type": "response.created", "response": {"id": rid}},
                    {"type": "response.output_item.done", "output_index": 0, "item": item},
                    {"type": "response.completed", "response": {"id": rid, "usage": self.USAGE}}])

    def requests(self, tag: str) -> list[dict]:
        with self.lock:
            return [request for got, request in self.bodies if got == tag]

    def stop(self) -> None:
        self.server.shutdown()
        self.server.server_close()


# ---------------------------------------------------------------------------------------------------------------- app-server
class Job:
    """A Windows job object around one app-server: every process it starts (hooks, shells, git) is in the job, and closing it
    kills what still runs (JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE) - also when the probe dies. Without it a child outlived the
    app-server (probe 18.12: the git ls-remote of the plugin sync) and held the temp folder. error != '' - no job."""

    def __init__(self, proc: subprocess.Popen) -> None:
        self.handle, self.error = None, ""
        if os.name != "nt":
            self.error = "not Windows"
            return
        import ctypes
        from ctypes import wintypes as w
        self.c, self.k32 = ctypes, ctypes.WinDLL("kernel32", use_last_error=True)
        for name, args in (("CreateJobObjectW", "LPVOID LPCWSTR"), ("AssignProcessToJobObject", "HANDLE HANDLE"),
                           ("SetInformationJobObject", "HANDLE INT LPVOID DWORD"), ("TerminateJobObject", "HANDLE UINT"),
                           ("QueryInformationJobObject", "HANDLE INT LPVOID DWORD LPVOID"), ("CloseHandle", "HANDLE")):
            getattr(self.k32, name).argtypes = tuple(getattr(w, kind) for kind in args.split())
        self.k32.CreateJobObjectW.restype = w.HANDLE
        handle = self.k32.CreateJobObjectW(None, None)
        # JOBOBJECT_EXTENDED_LIMIT_INFORMATION (class 9); a wrong size is refused by SetInformationJobObject (ERROR_BAD_LENGTH)
        limits = self.struct((ctypes.c_int64, "t1 t2"), (ctypes.c_uint32, "LimitFlags"), (ctypes.c_size_t, "w1 w2"),
                             (ctypes.c_uint32, "a1"), (ctypes.c_size_t, "a2"), (ctypes.c_uint32, "p1 p2"),
                             (ctypes.c_uint64, "i1 i2 i3 i4 i5 i6"), (ctypes.c_size_t, "m1 m2 m3 m4"))
        limits.LimitFlags = 0x2000
        if not handle or not self.k32.SetInformationJobObject(handle, 9, ctypes.byref(limits), ctypes.sizeof(limits)) \
                or not self.k32.AssignProcessToJobObject(handle, int(proc._handle)):
            self.error = f"job setup error {ctypes.get_last_error()}"
            if handle:
                self.k32.CloseHandle(handle)
            return
        self.handle = handle

    def struct(self, *groups: tuple) -> object:
        fields = [(name, kind) for kind, names in groups for name in names.split()]
        return type("JobInfo", (self.c.Structure,), {"_fields_": fields})()

    def active(self) -> int:
        """Processes of the job still running (JOBOBJECT_BASIC_ACCOUNTING_INFORMATION, class 1); -1 = unknown."""
        info = self.struct((self.c.c_int64, "u1 u2 u3 u4"), (self.c.c_uint32, "f1 f2 ActiveProcesses f3")) if self.handle else None
        if not info or not self.k32.QueryInformationJobObject(self.handle, 1, self.c.byref(info), self.c.sizeof(info), None):
            return -1
        return int(info.ActiveProcesses)

    def close(self) -> tuple[int, int]:
        """Kill what is left; (processes running before, after) - -1 = unknown."""
        if not self.handle:
            return -1, -1
        before = after = self.active()
        self.k32.TerminateJobObject(self.handle, 1)
        for _ in range(20):  # termination is asynchronous: up to 2 s for the count to reach 0
            after = self.active()
            if after == 0:
                break
            time.sleep(0.1)
        self.k32.CloseHandle(self.handle)
        self.handle = None
        return before, after


class AppServer:
    """One codex app-server process in its job object; JSON-RPC lines over stdio."""

    def __init__(self, exe: Path, label: str, args: list[str], env: dict, logs: Path) -> None:
        self.label = label
        self.stderr_path = logs / f"{label}.stderr.txt"
        self.stderr_file = open(self.stderr_path, "wb")
        try:
            self.proc = subprocess.Popen([str(exe), "app-server", "--log-dir", str(logs / label), *args], cwd=str(ROOT), env=env,
                                         stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=self.stderr_file)
        except Exception as error:
            self.stderr_file.close()
            raise NotEvaluated(f"the app-server did not start ({type(error).__name__}: {error})")
        self.job = Job(self.proc)
        if self.job.error:  # a part of the probe: without it "nothing is left running" cannot be shown
            self.proc.kill()
            self.proc.wait(timeout=10)
            self.stderr_file.close()
            raise NotEvaluated(f"{label}: no job object for the app-server ({self.job.error}) - nothing left running unprovable")
        self.left = (-1, -1)  # processes of the job (before, after) the kill at close
        self.messages: list[dict] = []
        self.cond = threading.Condition()
        self.next_id = 0
        threading.Thread(target=self.read, daemon=True).start()

    def read(self) -> None:
        for raw in self.proc.stdout:
            try:
                message = json.loads(raw.decode("utf-8", "replace"))
            except ValueError:
                continue
            if not isinstance(message, dict):
                continue
            if "method" in message and "id" in message:  # a request of the server to the client: not expected here
                self.send({"jsonrpc": "2.0", "id": message["id"], "error": {"code": -32601, "message": "not supported by the probe"}})
            with self.cond:
                self.messages.append(message)
                self.cond.notify_all()

    def send(self, message: dict) -> None:
        try:
            self.proc.stdin.write((json.dumps(message) + "\n").encode("utf-8"))
            self.proc.stdin.flush()
        except Exception as error:
            raise NotEvaluated(f"{self.label}: the app-server closed its input ({type(error).__name__}){self.stderr_tail()}")

    def mark(self) -> int:
        with self.cond:
            return len(self.messages)

    def since(self, start: int) -> list[dict]:
        with self.cond:
            return list(self.messages[start:])

    def wait(self, test, start: int, seconds: float) -> dict | None:
        end = time.monotonic() + seconds
        with self.cond:
            while True:
                for message in self.messages[start:]:
                    if test(message):
                        return message
                left = end - time.monotonic()
                if left <= 0 or self.proc.poll() is not None:
                    return None
                self.cond.wait(min(left, 0.5))

    def request(self, method: str, params: dict, seconds: float = RPC_SECONDS) -> dict:
        self.next_id += 1
        rid = self.next_id
        start = self.mark()
        self.send({"jsonrpc": "2.0", "id": rid, "method": method, "params": params})
        answer = self.wait(lambda m: m.get("id") == rid and "method" not in m and ("result" in m or "error" in m), start, seconds)
        if answer is None:
            raise NotEvaluated(f"{self.label}: no answer to {method} in {seconds} s{self.stderr_tail()}")
        if "error" in answer:
            raise NotEvaluated(f"{self.label}: {method} failed: {json.dumps(answer['error'], ensure_ascii=False)[:400]}")
        return answer["result"]

    def stderr_tail(self) -> str:
        try:
            self.stderr_file.flush()
            tail = self.stderr_path.read_bytes().decode("utf-8", "replace").strip()[-600:]
        except Exception:
            tail = ""
        state = f"; exit {self.proc.poll()}" if self.proc.poll() is not None else ""
        return f"{state}; stderr: {tail}" if tail else state

    def close(self) -> None:
        """End of input = the app-server shuts down; then the job kills whatever it left (self.left counts it)."""
        try:
            self.proc.stdin.close()
            self.proc.wait(timeout=10)
        except Exception:
            self.proc.kill()  # the job below ends its children
        self.left = self.job.close()
        if self.left[0] > 0:
            print(f"info {self.label}: {self.left[0]} process(es) outlived the app-server - killed by its job, {self.left[1]} left",
                  flush=True)
        self.stderr_file.close()


class Probe:
    """One probe run: the temp folder, the fake model, the app-servers it started and the base calls of the scenarios."""

    def __init__(self, exe: Path, temp: Path) -> None:
        self.exe, self.temp = exe, temp
        self.logs, self.stubs = temp / "logs", temp / "stubs"
        for folder in (self.logs, self.stubs, temp / "bodies", temp / "tmp", temp / "codex_home"):
            folder.mkdir()
        # hook_outputs go to TEMP; CODEX_HOME not under TEMP (Codex makes no helper aliases in a profile under the temp folder)
        self.env = dict(os.environ, TEMP=str(temp / "tmp"), TMP=str(temp / "tmp"), CODEX_HOME=str(temp / "codex_home"))
        self.model: FakeModel | None = FakeModel(temp / "bodies")
        if "'" in PROJECT_KEY:
            raise NotEvaluated(f"the project path has a quote the probe cannot pass to Codex: {PROJECT_KEY}")
        self.base = [
            "-c", f'model_providers.{PROVIDER}={{name="{PROVIDER}",base_url="http://127.0.0.1:{self.model.port}/v1",'
                  'wire_api="responses",request_max_retries=0,stream_max_retries=0}',
            "-c", f'model_provider="{PROVIDER}"',
            "-c", f"projects={{'{PROJECT_KEY}'={{trust_level=\"trusted\"}}}}",  # the project folder trusted for this process
            "-c", "features.plugins=false", "-c", "features.remote_plugin=false", "-c", "features.apps=false"]  # no sync
        self.servers: list[AppServer] = []

    def launch(self, label: str, extra: list[str]) -> AppServer:
        server = AppServer(self.exe, label, self.base + extra, self.env, self.logs)
        self.servers.append(server)
        server.request("initialize", {"clientInfo": {"name": "litany-codex-probe", "version": "1"},
                                      "capabilities": {"experimentalApi": True}})
        server.send({"jsonrpc": "2.0", "method": "initialized"})
        return server

    def close(self, server: AppServer) -> None:
        server.close()
        self.servers = [other for other in self.servers if other is not server]

    def shutdown(self) -> None:
        for server in list(self.servers):
            self.close(server)
        if self.model:
            self.model.stop()
            self.model = None

    @staticmethod
    def hooks(server: AppServer) -> tuple[list[dict], list]:
        result = server.request("hooks/list", {"cwds": [CWD]})
        hooks, errors = [], []
        for entry in result.get("data") or []:
            hooks += entry.get("hooks") or []
            errors += entry.get("errors") or []
        return hooks, errors

    @staticmethod
    def pick(hooks: list[dict], source: str, event: str) -> list[dict]:
        return [hook for hook in hooks if str(hook.get("source")).lower() == source.lower()
                and str(hook.get("eventName")).lower() == event.lower()]

    @staticmethod
    def trust_args(hooks: list[dict]) -> list[str]:
        """Trust for this process only, by the current hash from hooks/list (the table form; the dotted form is refused)."""
        parts = []
        for hook in hooks:
            if str(hook.get("source")).lower() not in ("project", "sessionflags"):
                continue
            key, digest = str(hook.get("key") or ""), str(hook.get("currentHash") or "")
            if not key or not digest or "'" in key or '"' in digest or "\\" in digest:
                raise NotEvaluated(f"hooks/list gave a hook key / hash the probe cannot pass back: {key!r} {digest!r}")
            parts.append(f"'{key}'={{trusted_hash=\"{digest}\"}}")
        return ["-c", "hooks.state={" + ",".join(parts) + "}"] if parts else []

    def turn(self, server: AppServer, tag: str, code: str | None) -> tuple[list[dict], dict | None, str]:
        """One turn in a new ephemeral thread of the project. Returns the hook runs (hook/completed), the turn/completed
        message (None = no end in time) and the text of the error notifications."""
        start = server.mark()
        self.model.scenario(tag, code)
        result = server.request("thread/start", {"cwd": CWD, "ephemeral": True, "approvalPolicy": "never",
                                                 "sandbox": "danger-full-access"})  # see the docstring: isolation
        thread = (result.get("thread") or {}).get("id")
        if not thread:
            raise NotEvaluated(f"{server.label}: thread/start gave no thread id: {json.dumps(result)[:300]}")
        server.request("turn/start", {"threadId": thread, "input": [{"type": "text", "text": f"codex probe {tag}"}]})
        done = server.wait(lambda m: m.get("method") == "turn/completed", start, TURN_SECONDS)
        time.sleep(0.5)  # late hook notifications of the same turn
        messages = server.since(start)
        runs = [m["params"]["run"] for m in messages
                if m.get("method") == "hook/completed" and isinstance((m.get("params") or {}).get("run"), dict)]
        errors = " | ".join(json.dumps(m.get("params"), ensure_ascii=False)[:300] for m in messages if m.get("method") == "error")
        return runs, done, errors

    @staticmethod
    def runs_of(runs: list[dict], source: str, event: str) -> list[dict]:
        return [run for run in runs if str(run.get("source")).lower() == source.lower()
                and str(run.get("eventName")).lower().replace("_", "") == event.lower()]

    @staticmethod
    def describe(runs: list[dict]) -> str:
        return ", ".join(f"{run.get('source')}/{run.get('eventName')}={run.get('status')}"
                         + "".join(f" [{entry.get('kind')}: {str(entry.get('text'))[:120]}]" for entry in run.get("entries") or [])
                         for run in runs) or "no hook runs"

    def tool_output(self, tag: str) -> str:
        """The output of the exec call of the scenario, as the model got it in the next request."""
        call_id = FakeModel.call_id(tag)
        for request in self.model.requests(tag):
            for item in request.get("input") or []:
                if isinstance(item, dict) and item.get("type") == "custom_tool_call_output" and item.get("call_id") == call_id:
                    output = item.get("output")
                    if isinstance(output, list):
                        return "\n".join(str(part.get("text", "")) for part in output if isinstance(part, dict))
                    return str(output)
        return ""

    @staticmethod
    def part(output: str, name: str) -> str:
        match = re.search(rf"(?:^|\n){name}=(.*?)(?=\n[A-Z]=|\Z)", output, re.S)
        return match.group(1) if match else ""

    @staticmethod
    def exec_code(steps: list[tuple[str, str]]) -> str:
        lines = ['// @exec: {"yield_time_ms": 90000}']
        for name, call in steps:
            lines.append(f"let {name.lower()};")
            lines.append(f'try {{ {name.lower()} = await {call}; }} catch (e) {{ {name.lower()} = "THROWN: " + String(e); }}')
            lines.append(f'text("{name}=" + JSON.stringify({name.lower()}).slice(0, 1500));')
        return "\n".join(lines) + "\n"


# ---------------------------------------------------------------------------------------------------------------- owner's trust
@dataclass
class Trust:
    """The owner's trust: state "trusted" | "untrusted" | "unknown" (not evaluated); reason - for the verdict line; owner -
    lines for the owner; info - evidence (keys, trust_level, hash match - never other content of config.toml)."""
    state: str
    reason: str = ""
    owner: list[str] = field(default_factory=list)
    info: list[str] = field(default_factory=list)


def read_config(path: Path) -> tuple[dict | None, str]:
    """(the parsed config.toml, '') or (None, why not). Only the type of an error: a parse message would quote the file."""
    try:
        import tomllib  # 3.11+: on 3.10 only the trust is not evaluated, the behaviour checks run
    except ImportError:
        return None, NO_TOMLLIB
    try:
        raw = path.read_bytes()
    except OSError as error:  # FileNotFoundError when there is no file
        return None, f"{path} not read: {type(error).__name__}"
    try:
        return tomllib.loads(raw.decode("utf-8-sig")), ""
    except ValueError as error:  # UnicodeDecodeError, tomllib.TOMLDecodeError
        return None, f"{path} not parsed: {type(error).__name__}"


def same_path(key: str, path: str) -> bool:
    """A [projects] key names the path: case and the kind of slashes do not matter, nor a trailing slash."""
    return key.replace("/", "\\").rstrip("\\").lower() == path.replace("/", "\\").rstrip("\\").lower()


def project_trust(data: dict, root: str) -> tuple[bool, list[str]]:
    """Every [projects] record of root must have trust_level "trusted", and there must be one. Prints key and level only."""
    projects = data.get("projects") if isinstance(data.get("projects"), dict) else {}
    found = [(key, value.get("trust_level") if isinstance(value, dict) else None)
             for key, value in projects.items() if same_path(str(key), root)]
    info = [f"owner trust of the project: [projects] {key!r} trust_level={level!r}" for key, level in found]
    return bool(found) and all(level == "trusted" for _, level in found), info or [
        f"owner trust of the project: no [projects] record for {root}"]


def hook_trust(state: dict, hook: dict) -> tuple[str, str]:
    """(kind, the other-case key): "exact" - the key as hooks/list gave it (the extension's form) has the current hash;
    "terminal" - only the key with the other case of the drive letter has it; "hash" - a record, another hash; "none"."""
    key, digest = str(hook.get("key") or ""), str(hook.get("currentHash") or "")
    other = key[0].swapcase() + key[1:] if key[1:2] == ":" and key[0].isalpha() else ""
    records = [state.get(name) if name else None for name in (key, other)]
    mine, theirs = (str(record.get("trusted_hash")) if isinstance(record, dict) else None for record in records)
    if digest and mine == digest:
        return "exact", other
    if digest and theirs == digest:
        return "terminal", other
    return ("hash" if mine is not None or theirs is not None else "none"), other


def owner_trust(path: Path, root: str, hooks: list[dict]) -> Trust:
    """The project record and every project hook (key and current hash from hooks/list) against the owner's config.toml."""
    data, why = read_config(path)
    if data is None:
        return Trust("unknown", why)
    trusted, info = project_trust(data, root)
    reasons, owner = ([] if trusted else ["project not trusted"]), ([] if trusted else [PROJECT_UNTRUSTED])
    hooks_table = data.get("hooks") if isinstance(data.get("hooks"), dict) else {}
    state = hooks_table.get("state") if isinstance(hooks_table.get("state"), dict) else {}
    words = {"exact": "the key has the current hash", "terminal": "the current hash only under the other-case key",
             "hash": "a record with another hash", "none": "no record in hooks.state"}
    for hook in hooks:
        event, key = hook.get("eventName"), str(hook.get("key") or "")
        kind, other = hook_trust(state, hook)
        info.append(f"owner trust of {event}: key {key} - {words[kind]}")
        if kind == "terminal":
            owner.append(f"{event}: trusted only for the terminal codex ({other}), not for the extension ({key})")
        if kind != "exact":
            reasons.append(f"{event}: " + {"terminal": "terminal only", "hash": "another hash", "none": "no record"}[kind])
    if any(not reason.startswith("project") for reason in reasons):
        owner.append(f"trust the project hooks in the hooks window of the Codex extension, then open a new chat ("
                     f"{', '.join(reasons)}; until then Codex runs neither the start text nor the guard)")
    if not hooks:
        reasons.append("no project hooks to check")
    return Trust("untrusted" if reasons else "trusted", ", ".join(reasons), owner, info)
