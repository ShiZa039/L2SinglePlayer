"""
kb_client.py - knowledge from the game client (client\\l2text help pages and client\\system *.dat) for the bots.

The original Interlude client already carries a small encyclopedia: help pages (profession quest walkthroughs, newbie
quests per race, armor sets, spoil, SA, soul crystals, Seven Signs, clans, pets, manor...) and the official text tables
(quest journal with every step and its target NPC, skill descriptions, item / set-bonus descriptions, hunting zones with
recommended levels). This script decodes them (formats below), keeps a plain-text cache in kb/source/client_text and
writes searchable JSON next to the datapack KB:

  lore.json           chunks of the help pages (<= ~900 chars), topic, page title  -> AiLore "kb" search
  quest_journal.json  quest id -> steps (cond): what to do, target NPC + coords, items needed -> R3 quest engine, kb
  skill_desc.json     learnable skill id -> name, description (lvl 1 / max), enchant routes
  armor_sets.json     armor sets: parts (ids), grade, kind (heavy/light/robe), bonus, shield bonus, +6 bonus
  hunting_areas.json  official hunting zones: name, recommended level, point; + nearest datapack zones (hunting_zones.json)

Usage (Python 3.8+, standard library only):
  python kb/tools/kb_client.py --client <client dir> --kb <kb dir with items.json/npcs.json/...> --out <kb dir>

Formats (checked on the user's client, 2026-10-29):
  Lineage2Ver111: 28-byte UTF-16 header, then bytes XOR 0xAC, text is UTF-16LE (l2text\\*.htm).
  Lineage2Ver413: 28-byte header, RSA-1024 blocks of 128 bytes (modulus below = the public l2encdec "-s" key used by
                  modified clients; the original key is tried first), each block = 4-byte size + data at the block end;
                  the joined data = 4-byte uncompressed size + zlib stream. Strings: ASCF (compact int length, negative =
                  UTF-16 chars); item names: u32 byte length + UTF-16. A 13-byte "SafePackage" tail follows the records.
"""

import argparse
import datetime
import glob
import hashlib
import html
import json
import math
import os
import re
import struct
import sys
import zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kb_common import write_json  # noqa: E402

RSA_KEYS = [
	# Original NCsoft key (decrypt exponent 0x35) - plain retail clients.
	(int("97df398472ddf737ef0a0cd17e8d172f0fef1661a38a8ae1d6e829bc1c6e4c3cfc19292dda9ef90175e46e7394a18850b6417d03be6eea274d3ed1dde5b5d7bde72cc0a0b71d03608655633881793a02c9a67d9ef2b45eb7c08d4be329083ce450e68f7867b6749314d40511d09bc5744551baa86a89dc38123dc1668fd72d83", 16), 0x35),
	# l2encdec "-s" key (exponent 0x1d) - modified clients (this project's client\system uses it).
	(int("75b4d6de5c016544068a1acf125869f43d2e09fc55b8b1e289556daf9b8757635593446288b3653da1ce91c87bb1a5c18f16323495c55d7d72c0890a83f69bfd1fd9434eb1c02f3e4679edfa43309319070129c267c85604d87bb65bae205de3707af1d2108881abb567c3b3d069ae67c3a4c6a3aa93d26413d4c66094ae2039", 16), 0x1d),
]

# Help pages that are only tables already covered by the datapack (official x1 prices, crystal counts, weapon stats)
# or navigation stubs - not useful as text for the model.
SKIP_PAGES = re.compile(r"^(price_.*|crystal|weapon__.*|help|quest|spravka|credit_.*|pet_help_.*|server_help.*|help\.htm\.1)$")
QUEST_PAGES = {"qorc": "Орки", "qhuman": "Люди", "qelven": "Эльфы", "qdelven": "Тёмные эльфы", "qdwarf": "Гномы", "for_all_quest": "все расы"}
CHUNK = 900
HUNT_TYPES = {1: "поле", 2: "подземелье", 7: "особая зона"}


# ---------------------------------------------------------------------------------------------- decoding

def decode_ver111(data):
	head = data[:28].decode("utf-16-le", "replace")
	if head != "Lineage2Ver111":
		raise ValueError("not Lineage2Ver111: " + head)
	return bytes(b ^ 0xAC for b in data[28:]).decode("utf-16-le", "replace")


def decode_ver413(data):
	head = data[:28].decode("utf-16-le", "replace")
	if head != "Lineage2Ver413":
		raise ValueError("not Lineage2Ver413: " + head)
	body = data[28:]
	last = None
	for n, e in RSA_KEYS:
		try:
			out = bytearray()
			for i in range(0, len(body) - 127, 128):
				block = pow(int.from_bytes(body[i:i + 128], "big"), e, n).to_bytes(128, "big")
				size = int.from_bytes(block[:4], "big")
				if size > 124:
					raise ValueError("bad block size")
				pad = (-size) & 3
				out += block[128 - size - pad:128 - pad]
			return zlib.decompress(bytes(out[4:]))
		except (ValueError, zlib.error) as ex:
			last = ex
	raise ValueError("no RSA key fits: %s" % last)


class Reader:
	def __init__(self, data):
		self.b = data
		self.p = 0

	def u32(self):
		v = struct.unpack_from("<I", self.b, self.p)[0]
		self.p += 4
		return v

	def i32(self):
		v = struct.unpack_from("<i", self.b, self.p)[0]
		self.p += 4
		return v

	def f32(self):
		v = struct.unpack_from("<f", self.b, self.p)[0]
		self.p += 4
		return v

	def u8(self):
		v = self.b[self.p]
		self.p += 1
		return v

	def cint(self):
		b0 = self.u8()
		v = b0 & 0x3F
		if b0 & 0x40:
			shift = 6
			while True:
				b = self.u8()
				v |= (b & 0x7F) << shift
				shift += 7
				if not b & 0x80:
					break
		return -v if b0 & 0x80 else v

	def ascf(self):
		n = self.cint()
		if n == 0:
			return ""
		if n < 0:
			raw = self.b[self.p:self.p - 2 * n]
			self.p += -2 * n
			return raw.decode("utf-16-le", "replace").rstrip("\x00")
		raw = self.b[self.p:self.p + n]
		self.p += n
		return raw.decode("latin-1").rstrip("\x00")

	def unicode(self):
		n = self.u32()
		if n > 4096:
			raise ValueError("unicode length %d at %d" % (n, self.p))
		raw = self.b[self.p:self.p + n]
		self.p += n
		return raw.decode("utf-16-le", "replace").rstrip("\x00")

	def done(self):
		return len(self.b) - self.p <= 16  # SafePackage tail


def clean(text):
	"""Client text: literal \\n -> newline, Windows quotes, double spaces."""
	text = (text or "").replace("\\n", "\n").replace("\u2019", "'").replace("\u2018", "'")
	text = re.sub(r"[ \t]+", " ", text)
	return re.sub(r"\s*\n\s*", "\n", text).strip()


def html_text(htm):
	t = re.sub(r"(?i)<br\s*/?>|</p>|</tr>|<li>|</h\d>", "\n", htm)
	t = re.sub(r"(?i)</td>", " | ", t)
	t = re.sub(r"<[^>]+>", " ", t)
	t = html.unescape(t).replace("\ufeff", "")
	# The page footers carry bytes that decode to Hangul / CJK noise: keep Latin, Cyrillic and punctuation only.
	t = "".join(ch for ch in t if ord(ch) < 0x0530 or 0x2000 <= ord(ch) <= 0x206F or ch in "\u2116\u20ac")
	t = re.sub(r"[ \t\r\u00a0]+", " ", t)
	lines = []
	for line in t.split("\n"):
		line = line.strip().strip("|").strip()
		line = re.sub(r"(\s*\|\s*)+", " | ", line)
		if line:
			lines.append(line)
	return "\n".join(lines)


def read_dat(system_dir, name):
	path = os.path.join(system_dir, name)
	return Reader(decode_ver413(open(path, "rb").read()))


# ---------------------------------------------------------------------------------------------- dat tables

def load_skills(system_dir):
	r = read_dat(system_dir, "skillname-e.dat")
	out = []
	for _ in range(r.u32()):
		out.append((r.u32(), r.u32(), r.ascf(), r.ascf(), r.ascf(), r.ascf()))
	assert r.done(), "skillname-e: %d bytes left" % (len(r.b) - r.p)
	return out


def load_quests(system_dir):
	r = read_dat(system_dir, "questname-e.dat")
	out = []
	for _ in range(r.u32()):
		d = {"tag": r.u32(), "id": r.u32(), "cond": r.u32(), "title": r.ascf(), "progress": r.ascf(), "desc": r.ascf()}
		d["items"] = [r.u32() for _ in range(r.cint())]
		d["nums"] = [r.u32() for _ in range(r.cint())]
		d["xyz"] = (r.f32(), r.f32(), r.f32())
		d["lvl_min"] = r.i32()
		d["lvl_max"] = r.i32()
		d["type"] = r.u32()
		d["entity"] = r.ascf()
		d["get_item"] = r.u32()
		r.u32()
		r.u32()
		d["contact_npc"] = r.u32()
		d["contact_xyz"] = (r.f32(), r.f32(), r.f32())
		d["restrict"] = r.ascf()
		d["short"] = r.ascf()
		d["req_class"] = [r.u32() for _ in range(r.cint())]
		d["req_item"] = [r.u32() for _ in range(r.cint())]
		d["clan_pet"] = r.u32()
		d["req_quest"] = r.u32()
		r.u32()
		d["area"] = r.u32()
		out.append(d)
	assert r.done(), "questname-e: %d bytes left" % (len(r.b) - r.p)
	return out


def load_items(system_dir):
	r = read_dat(system_dir, "itemname-e.dat")
	out = {}
	for _ in range(r.u32()):
		d = {"id": r.u32(), "name": r.unicode(), "add": r.unicode(), "desc": r.ascf()}
		r.i32()  # popup
		d["set_ids"] = r.ascf()
		d["set_bonus"] = r.ascf()
		d["set_extra_id"] = r.ascf()
		d["set_extra_desc"] = r.ascf()
		r.u8()
		r.u8()
		d["enchant6_amount"] = r.u32()
		d["enchant6_desc"] = r.ascf()
		out[d["id"]] = d
	assert r.done(), "itemname-e: %d bytes left" % (len(r.b) - r.p)
	return out


def load_hunting(system_dir):
	r = read_dat(system_dir, "huntingzone-e.dat")
	out = []
	for _ in range(r.u32()):
		d = {"id": r.u32(), "type": r.u32(), "level": r.u32()}
		r.u32()
		d["xyz"] = (r.f32(), r.f32(), r.f32())
		d["desc"] = r.ascf()
		r.u32()
		d["name"] = r.ascf().strip()
		out.append(d)
	assert r.done(), "huntingzone-e: %d bytes left" % (len(r.b) - r.p)
	return out


def load_tips(system_dir):
	r = read_dat(system_dir, "gametip-e.dat")
	out = []
	for _ in range(r.u32()):
		r.u32()
		r.u32()
		r.u32()
		r.u32()
		out.append(clean(r.ascf()))
	assert r.done(), "gametip-e: %d bytes left" % (len(r.b) - r.p)
	return out


# ---------------------------------------------------------------------------------------------- lore chunks

def split_long(text, limit=CHUNK):
	"""Paragraph-preserving chunks of at most ~limit characters (a long paragraph is cut on sentence ends)."""
	parts = []
	for para in text.split("\n"):
		while len(para) > limit:
			cut = max(para.rfind(". ", 0, limit), para.rfind("; ", 0, limit))
			cut = cut + 1 if cut > limit // 3 else limit
			parts.append(para[:cut].strip())
			para = para[cut:].strip()
		if para:
			parts.append(para)
	chunks = []
	cur = ""
	for p in parts:
		if cur and len(cur) + 1 + len(p) > limit:
			chunks.append(cur)
			cur = p
		else:
			cur = (cur + "\n" + p) if cur else p
	if cur:
		chunks.append(cur)
	return chunks


def page_title(lines):
	for line in lines[:3]:
		if ">" in line:
			return line.split(">")[-1].strip(" |")
	return lines[0].strip(" |") if lines else "?"


def lore_from_page(key, text):
	"""(title, topic, text) chunks of one help page."""
	lines = [l for l in text.split("\n") if l.strip() and l.strip() not in ("Назад", "|")]
	if not lines:
		return []
	title = page_title(lines)
	body = [l for l in lines if ">" not in l or len(l) > 120]
	out = []
	if key in QUEST_PAGES:
		# Blocks start at a quest name followed by "Уровень: N".
		starts = [i - 1 for i, l in enumerate(body) if l.startswith("Уровень:") and i > 0]
		for n, s in enumerate(starts):
			e = starts[n + 1] if n + 1 < len(starts) else len(body)
			block = "\n".join(body[s:e])
			for k, part in enumerate(split_long(block)):
				out.append((body[s] + (" (продолжение)" if k else ""), "квест (" + QUEST_PAGES[key] + ")", part))
		return out
	if key.startswith("Proff__"):
		prof = body[0] if body else key[7:]
		sections = []
		cur_title, cur = prof + ": общее", []
		for l in body[1:]:
			m = re.match(r"^=+\s*(.+?)\s*=+$", l)
			if m:
				if cur:
					sections.append((cur_title, cur))
				cur_title, cur = prof + ": " + m.group(1).rstrip(":"), []
			else:
				cur.append(l)
		if cur:
			sections.append((cur_title, cur))
		for st, sl in sections:
			for k, part in enumerate(split_long("\n".join(sl))):
				out.append((st + (" (продолжение)" if k else ""), "профессия " + prof, part))
		return out
	if key.startswith("help_set_"):
		grade = title
		blocks = []
		cur_title, cur = None, []
		for l in body:
			if l.startswith("Комплект "):
				if cur_title:
					blocks.append((cur_title, cur))
				cur_title, cur = l, []
			elif cur_title:
				cur.append(l)
		if cur_title:
			blocks.append((cur_title, cur))
		for bt, bl in blocks:
			out.append((bt + " (" + grade + ")", "комплект брони", "\n".join([bt] + bl)[:CHUNK]))
		return out
	for k, part in enumerate(split_long("\n".join(body))):
		out.append((title + (" (часть %d)" % (k + 1) if k else ""), title, part))
	return out


# ---------------------------------------------------------------------------------------------- builders

def load_kb(kb_dir, name, key):
	path = os.path.join(kb_dir, name)
	if not os.path.exists(path):
		return []
	return json.load(open(path, encoding="utf-8"))[key]


def build(client_dir, kb_dir, out_dir, cache_dir):
	started = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
	l2text = os.path.join(client_dir, "l2text")
	system = os.path.join(client_dir, "system")
	log = []
	kb_items = {i["id"]: i for i in load_kb(kb_dir, "items.json", "items")}
	kb_npcs = {n["id"]: n for n in load_kb(kb_dir, "npcs.json", "npcs")}
	kb_quests = {q["id"]: q for q in load_kb(kb_dir, "quests.json", "quests")}
	kb_zones = load_kb(kb_dir, "hunting_zones.json", "zones")
	learnable = set()
	for c in load_kb(kb_dir, "skill_learn.json", "classes"):
		for s in c.get("skills", []):
			learnable.add(s["skill"])
	meta_base = {"generator": "kb/tools/kb_client.py", "built": started, "source": "client (original Interlude): l2text help pages + system *.dat"}

	# ---- help pages -> cache + lore
	os.makedirs(cache_dir, exist_ok=True)
	lore = []
	pages = sorted(glob.glob(os.path.join(l2text, "**", "*.htm"), recursive=True))
	sha = hashlib.sha1()
	for path in pages:
		rel = os.path.relpath(path, l2text).replace("\\", "/").replace("/", "__")[:-4]
		raw = open(path, "rb").read()
		sha.update(raw)
		try:
			text = html_text(decode_ver111(raw))
		except ValueError as ex:
			log.append("skip %s: %s" % (rel, ex))
			continue
		with open(os.path.join(cache_dir, rel + ".txt"), "w", encoding="utf-8", newline="\n") as f:
			f.write(text + "\n")
		if SKIP_PAGES.match(rel):
			continue
		for title, topic, part in lore_from_page(rel, text):
			lore.append({"id": len(lore) + 1, "page": rel, "title": title, "topic": topic, "text": part})
	for tip in load_tips(system):
		if tip and "real world currency" not in tip and "CST" not in tip:
			lore.append({"id": len(lore) + 1, "page": "gametip-e", "title": "Совет игры", "topic": "совет", "text": tip})
	write_json(out_dir, "lore.json", dict(meta_base, pages=len(pages), l2text_sha1=sha.hexdigest(), count=len(lore), note="help pages of the client cut into chunks <= %d chars: title, topic (page or quest race / profession), text (Russian; game names in English)" % CHUNK), "lore", lore)
	log.append("lore: %d chunks from %d pages (+tips)" % (len(lore), len(pages)))

	# ---- client item names (quest items too)
	items = load_items(system)

	def item_name(iid):
		if iid in kb_items:
			return kb_items[iid]["name"]
		return items[iid]["name"] if iid in items else "item %d" % iid

	# ---- quest journal
	raw_quests = load_quests(system)
	by_id = {}
	for d in raw_quests:
		by_id.setdefault(d["id"], []).append(d)
	journal = []
	for qid in sorted(by_id):
		steps = sorted(by_id[qid], key=lambda d: d["cond"])
		first = steps[0]
		start = first["contact_npc"]
		rec = {
			"id": qid,
			"name": clean(first["title"]),
			"min_level": first["lvl_min"],
			"max_level": first["lvl_max"] if first["lvl_max"] > 0 else None,
			"restrict": clean(first["restrict"]),
			"classes": first["req_class"],
			"start_npc": start,
			"start_npc_name": kb_npcs[start]["name"] if start in kb_npcs else None,
			"start_xyz": [round(v) for v in first["contact_xyz"]],
			"summary": clean(first["short"]),
			"on_server": qid in kb_quests,
			"steps": [],
		}
		for d in steps:
			step = {"cond": d["cond"], "title": clean(d["progress"]), "text": clean(d["desc"])}
			if d["entity"]:
				step["target"] = clean(d["entity"])
			x, y, z = d["xyz"]
			if all(abs(v) < 400000 for v in (x, y, z)) and (abs(x) > 1 or abs(y) > 1):
				step["xyz"] = [round(x), round(y), round(z)]
			if d["items"]:
				step["items"] = [{"id": iid, "name": item_name(iid), "count": (d["nums"][k] if k < len(d["nums"]) else 1)} for k, iid in enumerate(d["items"])]
			rec["steps"].append(step)
		journal.append(rec)
	write_json(out_dir, "quest_journal.json", dict(meta_base, count=len(journal), steps=len(raw_quests), note="official quest journal (questname-e): steps by cond with what to do (English), target name and point (xyz), items to collect with counts; on_server = the datapack has a script for this quest id"), "quests", journal)
	log.append("quest_journal: %d quests, %d steps, %d with a server script" % (len(journal), len(raw_quests), sum(1 for q in journal if q["on_server"])))

	# ---- skill descriptions (learnable skills only)
	per = {}
	for sid, lvl, name, desc, add1, add2 in load_skills(system):
		if sid not in learnable:
			continue
		e = per.setdefault(sid, {"id": sid, "name": clean(name), "max_level": 0, "routes": []})
		if lvl < 100:
			if lvl == 1 or "desc" not in e:
				e["desc"] = clean(desc)
			if lvl >= e["max_level"]:
				e["max_level"] = lvl
				e["desc_max"] = clean(desc)
		elif (lvl - 101) % 40 == 0:  # enchant routes: 101-130, 141-170 (first level of each route)
			route = re.sub(r"\+\d+\s*", "", clean(add1)).strip()
			if route and route not in e["routes"]:
				e["routes"].append(route)
	skills = []
	for sid in sorted(per):
		e = per[sid]
		if e.get("desc_max") == e.get("desc"):
			e.pop("desc_max", None)
		skills.append(e)
	write_json(out_dir, "skill_desc.json", dict(meta_base, count=len(skills), note="official descriptions of the skills players learn: desc (level 1), desc_max (highest normal level, if different), routes = enchant routes"), "skills", skills)
	log.append("skill_desc: %d skills" % len(skills))

	# ---- armor sets
	sets = []
	seen = set()
	for it in items.values():
		ids = it["set_ids"].strip()
		if not ids or ids in seen:
			continue
		seen.add(ids)
		parts = []
		for tok in re.split(r"[,;]", ids):
			tok = tok.strip()
			if tok.isdigit():
				parts.append(int(tok))
		if not parts:
			continue
		chest = kb_items.get(parts[0], {})
		rec = {
			"name": item_name(parts[0]),
			"parts": [{"id": p, "name": item_name(p)} for p in parts],
			"grade": chest.get("grade"),
			"kind": {"HEAVY": "heavy", "LIGHT": "light", "MAGIC": "robe"}.get(chest.get("sub"), None),
			"bonus": clean(it["set_bonus"]),
		}
		extra = [int(t) for t in re.split(r"[,;]", it["set_extra_id"]) if t.strip().isdigit()]
		if extra:
			rec["shield"] = [{"id": p, "name": item_name(p)} for p in extra]
			rec["shield_bonus"] = clean(it["set_extra_desc"])
		if it["enchant6_desc"]:
			rec["enchant6_bonus"] = clean(it["enchant6_desc"])
		sets.append(rec)
	grade_order = {"NONE": 0, "D": 1, "C": 2, "B": 3, "A": 4, "S": 5}
	sets.sort(key=lambda s: (grade_order.get(s["grade"], 9), s["kind"] or "", s["name"]))
	for n, s in enumerate(sets, 1):
		s["id"] = n
	write_json(out_dir, "armor_sets.json", dict(meta_base, count=len(sets), note="armor sets of itemname-e: parts (chest first), grade, kind heavy/light/robe (from the chest in items.json), bonus of the full set, shield and its bonus, +6 bonus"), "sets", sets)
	log.append("armor_sets: %d sets" % len(sets))

	# ---- official hunting zones
	areas = []
	for h in load_hunting(system):
		x, y, z = (round(v) for v in h["xyz"])
		if h["type"] not in HUNT_TYPES or (x == 0 and y == 0):
			continue
		near = []
		for kz in kb_zones:
			cx, cy = kz["center"][0], kz["center"][1]
			d = math.hypot(cx - x, cy - y)
			if d <= max(4000, kz["radius"] + 1500):
				near.append((round(d), kz["id"]))
		near.sort()
		linked = [i for _, i in near[:4]]
		lv = [z for kz in kb_zones if kz["id"] in linked for z in (kz["lvl_min"], kz["lvl_max"])]
		rec = {"id": h["id"], "name": h["name"], "level": h["level"] or None, "kind": HUNT_TYPES[h["type"]], "xyz": [x, y, z], "kb_zones": linked}
		if lv:
			rec["mob_levels"] = [min(lv), max(lv)]
		areas.append(rec)
	write_json(out_dir, "hunting_areas.json", dict(meta_base, count=len(areas), note="official hunting zones (huntingzone-e): name, recommended level, kind (field / dungeon / special), point; kb_zones = datapack zones (hunting_zones.json) within ~4000 of the point, nearest first; mob_levels = min/max monster level of those zones (the client level is sometimes 1 = not set)"), "areas", areas)
	log.append("hunting_areas: %d areas, %d linked to datapack zones" % (len(areas), sum(1 for a in areas if a["kb_zones"])))
	return log


def main():
	ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
	ap.add_argument("--client", required=True, help="client folder (with l2text and system)")
	ap.add_argument("--kb", required=True, help="folder with the datapack KB (items.json, npcs.json, quests.json, skill_learn.json, hunting_zones.json)")
	ap.add_argument("--out", required=True, help="output folder for the JSON")
	ap.add_argument("--cache", default=None, help="plain-text cache of the help pages (default <out>/source/client_text)")
	a = ap.parse_args()
	cache = a.cache or os.path.join(a.out, "source", "client_text")
	for line in build(a.client, a.kb, a.out, cache):
		print(line)


if __name__ == "__main__":
	main()
