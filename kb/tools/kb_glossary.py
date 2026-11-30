"""
kb_glossary.py - slang dictionary for the bots: kb/tools/glossary_src.txt (hand-written) -> kb/glossary.json.

Every reference of the source is resolved against the generated KB (items.json, npcs.json, skills.json, skill_learn.json,
travel.json, quests.json, armor_sets.json, hunting_areas.json): the dictionary carries real ids only. A reference that
does not resolve is written to the log and left out; an item/gear/material/class/quest entry whose references all failed
is dropped (a slang word that points nowhere would only mislead the model).

Usage: python kb/tools/kb_glossary.py --src kb/tools/glossary_src.txt --kb <kb dir> --out <kb dir>
"""

import argparse
import datetime
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kb_common import PLAYER_CLASS, write_json  # noqa: E402

KINDS = {"chat", "item", "gear", "material", "npc", "place", "class", "skill", "mechanic", "quest", "number"}
NEED_REFS = {"item", "gear", "material", "class", "quest"}
# Craft parts and SA variants are separate items with the same prefix ("Draconic Bow Shaft", "Kris - Focus").
PART_WORDS = re.compile(r"\b(Part|Parts|Edge|Blade|Head|Shaft|Stave|Design|Pattern|Fabric|Texture|Lining|Material|Fragment|Temper|Gemstone|Beads|Chain|Wire|Mold|Piece)$")
STOP = {"the", "of", "town", "village", "castle", "a"}
TRANSLIT = str.maketrans({"ё": "е"})
MAX_ITEMS = 12


def norm(text):
	return re.sub(r"[^0-9a-zа-я]+", " ", (text or "").lower().translate(TRANSLIT)).strip()


def words(text):
	return [w for w in norm(text).split() if w not in STOP]


def load(kb, name, key):
	path = os.path.join(kb, name)
	if not os.path.exists(path):
		return []
	data = json.load(open(path, encoding="utf-8"))
	return data[key] if isinstance(data, dict) else data


class Resolver:
	def __init__(self, kb):
		self.all_items = [i for i in load(kb, "items.json", "items") if not i.get("custom")]
		self.by_name = {}
		for i in self.all_items:
			key = i["name"].lower()
			cur = self.by_name.get(key)
			# Same-name duplicates: prefer a non-quest item with a grade / shop price, then the lower id.
			rank = (i.get("quest", False), i.get("shop_price") is None, i["id"])
			if cur is None or rank < (cur.get("quest", False), cur.get("shop_price") is None, cur["id"]):
				self.by_name[key] = i
		self.npcs = load(kb, "npcs.json", "npcs")
		self.skills = {}
		for s in load(kb, "skills.json", "skills"):
			self.skills.setdefault(s["name"].lower(), s)
		self.classes = {c["class"]: c for c in load(kb, "skill_learn.json", "classes") if "class" in c}
		self.towns = {}
		for t in load(kb, "travel.json", "towns"):
			for e in t.get("edges", []):
				if isinstance(e.get("to"), int) and e["to"] >= 0:
					self.towns.setdefault(e["to"], e["name"])
		self.quests = load(kb, "quests.json", "quests")
		self.sets = load(kb, "armor_sets.json", "sets")
		self.areas = load(kb, "hunting_areas.json", "areas")

	def item(self, name):
		i = self.by_name.get(name.lower())
		return [{"type": "item", "id": i["id"], "name": i["name"], "grade": i.get("grade")}] if i else []

	def items(self, prefix):
		seen = {}
		for i in self.all_items:
			n = i["name"]
			if not n.lower().startswith(prefix.lower()) or i.get("quest"):
				continue
			if i.get("type") not in ("Weapon", "Armor") and PART_WORDS.search(n) and not PART_WORDS.search(prefix.strip()):
				continue
			if " - " in n and " - " not in prefix:
				continue  # weapon with SA: the plain weapon is enough
			if "(Event)" in n or "for Beginners" in n and "Beginners" not in prefix:
				continue
			best = self.by_name.get(n.lower(), i)
			seen.setdefault(n, best)
		out = sorted(seen.values(), key=lambda i: ({"NONE": 0, "D": 1, "C": 2, "B": 3, "A": 4, "S": 5}.get(i.get("grade"), 0), i["name"]))
		return [{"type": "item", "id": i["id"], "name": i["name"], "grade": i.get("grade")} for i in out[:MAX_ITEMS]]

	def set(self, text):
		t = text.lower()
		out = []
		for s in self.sets:
			if t in s["name"].lower() or any(t in p["name"].lower() for p in s["parts"]):
				out.append({"type": "set", "id": s["id"], "name": s["name"], "grade": s.get("grade"), "kind": s.get("kind"), "parts": [p["id"] for p in s["parts"]]})
		return out[:6]

	def skill(self, name):
		s = self.skills.get(name.lower())
		return [{"type": "skill", "id": s["id"], "name": s["name"]}] if s else []

	def cls(self, enum):
		v = PLAYER_CLASS.get(enum.upper())
		if not v:
			return []
		c = self.classes.get(v[0], {})
		return [{"type": "class", "id": v[0], "name": c.get("name", enum.title().replace("_", " ")), "race": v[2]}]

	def npc(self, name):
		cands = [n for n in self.npcs if n["name"].lower() == name.lower()]
		return [{"type": "npc", "id": n["id"], "name": n["name"]} for n in cands[:1]]

	def town(self, name):
		want = set(words(name))
		for idx, n in sorted(self.towns.items()):
			have = set(words(n))
			if want and want <= have:
				return [{"type": "town", "id": idx, "name": n}]
		return []

	def area(self, name):
		want = set(words(name))
		exact = [a for a in self.areas if norm(a["name"]) == norm(name)]
		cands = exact or [a for a in self.areas if want and want <= set(words(a["name"]))]
		return [{"type": "area", "id": a["id"], "name": a["name"], "level": a.get("level"), "xyz": a["xyz"]} for a in cands[:1]]

	def quest(self, name):
		for q in self.quests:
			if norm(q.get("name")) == norm(name):
				return [{"type": "quest", "id": q["id"], "name": q["name"], "min_level": q.get("min_level")}]
		return []

	def resolve(self, ref):
		kind, _, value = ref.partition(":")
		kind, value = kind.strip(), value.strip()
		fn = {"item": self.item, "items": self.items, "set": self.set, "skill": self.skill, "class": self.cls, "npc": self.npc, "town": self.town, "area": self.area, "quest": self.quest}.get(kind)
		if fn is None:
			raise ValueError("unknown reference type: " + ref)
		return fn(value)


def build(src, kb, out):
	r = Resolver(kb)
	log = []
	entries = []
	terms_total = 0
	for n, raw in enumerate(open(src, encoding="utf-8"), 1):
		line = raw.strip()
		if not line or line.startswith("#"):
			continue
		cols = [c.strip() for c in line.split("|")]
		while len(cols) < 5:
			cols.append("")
		terms_raw, kind, meaning, refs_raw, search = cols[:5]
		if kind not in KINDS:
			log.append("line %d: unknown kind %r" % (n, kind))
			continue
		terms = []
		for t in terms_raw.split(","):
			t = " ".join(t.strip().lower().translate(TRANSLIT).split())
			if t and t not in terms:
				terms.append(t)
		refs = []
		for ref in [x for x in refs_raw.split(";") if x.strip()]:
			found = r.resolve(ref)
			if not found:
				log.append("line %d: not found %s (%s)" % (n, ref.strip(), terms[0]))
			for f in found:
				if f not in refs:
					refs.append(f)
		if kind in NEED_REFS and refs_raw and not refs:
			log.append("line %d: DROPPED %s - no reference resolved" % (n, terms[0]))
			continue
		if not search and kind in ("item", "gear", "material"):
			if len(refs) == 1:
				search = refs[0]["name"]
			elif refs_raw.startswith("items:") and ";" not in refs_raw:
				search = refs_raw[6:].strip().rstrip(":")
		e = {"terms": terms, "kind": kind, "meaning": meaning}
		if refs:
			e["refs"] = refs
		if search:
			e["search"] = search
		entries.append(e)
		terms_total += len(terms)
	for k, e in enumerate(entries, 1):
		e["id"] = k
	meta = {
		"generator": "kb/tools/kb_glossary.py",
		"built": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
		"source": "kb/tools/glossary_src.txt",
		"count": len(entries),
		"terms": terms_total,
		"note": "slang -> meaning: terms (lower case, ё=е), kind, meaning (Russian), refs with real ids (item/set/skill/class/npc/town/area/quest), search = text the kb item search uses instead of the term. One term may have several entries (senses).",
	}
	write_json(out, "glossary.json", meta, "terms", entries)
	log.insert(0, "glossary: %d entries, %d terms, %d references" % (len(entries), terms_total, sum(len(e.get("refs", [])) for e in entries)))
	return log


def main():
	ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
	ap.add_argument("--src", required=True)
	ap.add_argument("--kb", required=True, help="folder with the generated KB (incl. armor_sets.json / hunting_areas.json of kb_client.py)")
	ap.add_argument("--out", required=True)
	a = ap.parse_args()
	for line in build(a.src, a.kb, a.out):
		print(line)


if __name__ == "__main__":
	main()
