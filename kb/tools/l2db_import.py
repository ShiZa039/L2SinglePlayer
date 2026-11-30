#!/usr/bin/env python3
"""Import of quest walkthroughs from l2db.ru into the bots' knowledge base (ARCHITECTURE 10b).

Runs on the user's PC (the cloud cannot reach the site): setup\\12_l2db_import.bat.
Only the stdlib; polite: one page every --delay seconds (default 2), a browser-like User-Agent, every page is cached in
kb\\source\\l2db\\quests\\<id>.html, so a second run (or a resumed one after Ctrl+C) downloads only what is missing.

What is taken: for every quest of kb\\quests.json (the quests of this Interlude server; l2db.ru uses the same quest ids)
the page https://l2db.ru/quests/<id> - level, race, start, start NPC, the Russian walkthrough (numbered steps) and the reward.
Output: kb\\l2db_quests.json  {"source": "l2db.ru", "quests": {"<id>": {"name", "url", "level", "race", "start", "npc",
"steps": ["1. ...", ...], "reward": "..."}}}
The site's text stays on the user's PC; the bots read it as one more help source (AiLore: «прохождение (l2db.ru)»).

Usage: python l2db_import.py --kb kb [--delay 2] [--limit 0] [--offline]
  --offline  only rebuild l2db_quests.json from the cached pages (no network)
"""
import argparse
import html
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
from html.parser import HTMLParser

BASE = "https://l2db.ru/quests/%d"
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
BLOCK = {"p", "div", "br", "li", "tr", "h1", "h2", "h3", "h4", "table", "ul", "ol"}
SKIP = {"script", "style", "noscript", "iframe", "svg"}


class Text(HTMLParser):
    """HTML -> text lines (block tags end a line, cells are separated by ' | ')."""

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.out = []
        self.skip = 0

    def handle_starttag(self, tag, attrs):
        if tag in SKIP:
            self.skip += 1
        elif tag in ("td", "th"):
            self.out.append(" | ")
        elif tag in BLOCK:
            self.out.append("\n")

    def handle_endtag(self, tag):
        if tag in SKIP and self.skip:
            self.skip -= 1
        elif tag in BLOCK:
            self.out.append("\n")

    def handle_data(self, data):
        if not self.skip:
            self.out.append(data)

    def lines(self):
        text = "".join(self.out).replace("\xa0", " ")
        result = []
        for line in text.split("\n"):
            line = re.sub(r"\s+", " ", line).strip(" |")
            if line:
                result.append(line)
        return result


def fetch(url, delay):
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept-Language": "ru,en;q=0.8"})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                raw = r.read()
                charset = r.headers.get_content_charset() or "utf-8"
                time.sleep(delay)
                return raw.decode(charset, errors="replace")
        except urllib.error.HTTPError as e:
            if e.code == 404:
                time.sleep(delay)
                return ""
            time.sleep(delay * (attempt + 2))
        except Exception:
            time.sleep(delay * (attempt + 2))
    return None


STEP = re.compile(r"^(\d{1,2})[.)]\s+\S")
END = re.compile(r"^(Комментари|Добавить комментарий|Оставить комментарий|Ваш комментарий|Последние новости|Copyright|©)", re.I)


def parse(page, qid, name):
    """The walkthrough, reward and header fields of a quest page (robust to small layout changes: works on the text)."""
    p = Text()
    p.feed(page)
    lines = p.lines()
    info = {"name": name, "url": BASE % qid}
    # Header row: "lvl | Название | Повтор | Раса | Класс | Начало | Npc" then the values row.
    for i, line in enumerate(lines):
        if line.startswith("lvl") and "Название" in line and (i + 1) < len(lines):
            heads = [h.strip() for h in line.split("|")]
            vals = [v.strip() for v in lines[i + 1].split("|")]
            row = dict(zip(heads, vals + [""] * (len(heads) - len(vals))))
            info.update({"level": row.get("lvl", ""), "race": row.get("Раса", ""), "start": row.get("Начало", ""), "npc": row.get("Npc", "")})
            break
    steps = []
    reward = []
    in_steps = False
    in_reward = False
    for line in lines:
        if END.match(line):
            break
        if line.startswith("Награда"):
            in_reward = True
            in_steps = False
            rest = line.split(":", 1)[1].strip() if ":" in line else ""
            if rest:
                reward.append(rest)
            continue
        if in_reward:
            if len(" ".join(reward)) < 600:
                reward.append(line)
            continue
        if STEP.match(line):
            in_steps = True
            steps.append(line)
        elif in_steps and steps and (len(steps[-1]) < 700):
            steps[-1] += " " + line  # Sub-items of a step (options, mobs, drops).
    info["steps"] = [html.unescape(s)[:700] for s in steps[:30]]
    info["reward"] = html.unescape(" ".join(reward))[:600]
    return info


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--kb", required=True)
    ap.add_argument("--delay", type=float, default=2.0)
    ap.add_argument("--limit", type=int, default=0, help="at most N new pages this run (0 = all)")
    ap.add_argument("--offline", action="store_true")
    a = ap.parse_args()

    with open(os.path.join(a.kb, "quests.json"), encoding="utf-8") as f:
        raw = json.load(f)
    quests = raw if isinstance(raw, list) else raw.get("quests", [])
    cache = os.path.join(a.kb, "source", "l2db", "quests")
    os.makedirs(cache, exist_ok=True)
    out = {}
    fetched = failed = missing = 0
    for q in sorted(quests, key=lambda x: x["id"]):
        qid = int(q["id"])
        path = os.path.join(cache, "%d.html" % qid)
        if not os.path.exists(path):
            if a.offline or (a.limit and fetched >= a.limit):
                continue
            page = fetch(BASE % qid, a.delay)
            if page is None:
                failed += 1
                print("  #%d %s - FAILED (network)" % (qid, q.get("name", "")))
                continue
            with open(path, "w", encoding="utf-8") as f:
                f.write(page)
            fetched += 1
            print("  #%d %s - %d bytes" % (qid, q.get("name", ""), len(page)), flush=True)
        with open(path, encoding="utf-8") as f:
            page = f.read()
        if not page:
            missing += 1
            continue
        info = parse(page, qid, q.get("name", ""))
        if info["steps"]:
            out[str(qid)] = info
        else:
            missing += 1
    with open(os.path.join(a.kb, "l2db_quests.json"), "w", encoding="utf-8") as f:
        json.dump({"source": "l2db.ru", "quests": out}, f, ensure_ascii=False, indent=0)
    print("l2db_quests.json: %d quests with a walkthrough; downloaded now %d, failed %d, no walkthrough / not on the site %d" % (len(out), fetched, failed, missing))
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
