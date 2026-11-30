"""
kb_common.py - shared constants and helpers for the KB generator (see build_kb.py).
"""

import hashlib
import json
import math
import os
import re
import zipfile
import xml.etree.ElementTree as ET

# ---------------------------------------------------------------------------
# Constants checked in Mobius sources (commit a4c31517)
# ---------------------------------------------------------------------------

ADENA_ID = 57
SAGA_BASE = "scripts/quests/AbstractSagaQuest.java"
MAP_REGION_X_OFFSET = 20  # MapRegionData.MAP_REGION_X_OFFSET
MAP_REGION_Y_OFFSET = 18  # MapRegionData.MAP_REGION_Y_OFFSET
COORDINATE_SHIFT = 15  # MapRegionData.COORDINATE_SHIFT

# PlayerClass enum: name -> (classId, isMage, race). Source: entity/actor/enums/player/PlayerClass.java
PLAYER_CLASS = {
	"FIGHTER": (0, False, "HUMAN"),
	"WARRIOR": (1, False, "HUMAN"),
	"GLADIATOR": (2, False, "HUMAN"),
	"WARLORD": (3, False, "HUMAN"),
	"KNIGHT": (4, False, "HUMAN"),
	"PALADIN": (5, False, "HUMAN"),
	"DARK_AVENGER": (6, False, "HUMAN"),
	"ROGUE": (7, False, "HUMAN"),
	"TREASURE_HUNTER": (8, False, "HUMAN"),
	"HAWKEYE": (9, False, "HUMAN"),
	"MAGE": (10, True, "HUMAN"),
	"WIZARD": (11, True, "HUMAN"),
	"SORCERER": (12, True, "HUMAN"),
	"NECROMANCER": (13, True, "HUMAN"),
	"WARLOCK": (14, True, "HUMAN"),
	"CLERIC": (15, True, "HUMAN"),
	"BISHOP": (16, True, "HUMAN"),
	"PROPHET": (17, True, "HUMAN"),
	"ELVEN_FIGHTER": (18, False, "ELF"),
	"ELVEN_KNIGHT": (19, False, "ELF"),
	"TEMPLE_KNIGHT": (20, False, "ELF"),
	"SWORD_SINGER": (21, False, "ELF"),
	"ELVEN_SCOUT": (22, False, "ELF"),
	"PLAINS_WALKER": (23, False, "ELF"),
	"SILVER_RANGER": (24, False, "ELF"),
	"ELVEN_MAGE": (25, True, "ELF"),
	"ELVEN_WIZARD": (26, True, "ELF"),
	"SPELLSINGER": (27, True, "ELF"),
	"ELEMENTAL_SUMMONER": (28, True, "ELF"),
	"ORACLE": (29, True, "ELF"),
	"ELDER": (30, True, "ELF"),
	"DARK_FIGHTER": (31, False, "DARK_ELF"),
	"PALUS_KNIGHT": (32, False, "DARK_ELF"),
	"SHILLIEN_KNIGHT": (33, False, "DARK_ELF"),
	"BLADEDANCER": (34, False, "DARK_ELF"),
	"ASSASSIN": (35, False, "DARK_ELF"),
	"ABYSS_WALKER": (36, False, "DARK_ELF"),
	"PHANTOM_RANGER": (37, False, "DARK_ELF"),
	"DARK_MAGE": (38, True, "DARK_ELF"),
	"DARK_WIZARD": (39, True, "DARK_ELF"),
	"SPELLHOWLER": (40, True, "DARK_ELF"),
	"PHANTOM_SUMMONER": (41, True, "DARK_ELF"),
	"SHILLIEN_ORACLE": (42, True, "DARK_ELF"),
	"SHILLIEN_ELDER": (43, True, "DARK_ELF"),
	"ORC_FIGHTER": (44, False, "ORC"),
	"ORC_RAIDER": (45, False, "ORC"),
	"DESTROYER": (46, False, "ORC"),
	"ORC_MONK": (47, False, "ORC"),
	"TYRANT": (48, False, "ORC"),
	"ORC_MAGE": (49, True, "ORC"),
	"ORC_SHAMAN": (50, True, "ORC"),
	"OVERLORD": (51, True, "ORC"),
	"WARCRYER": (52, True, "ORC"),
	"DWARVEN_FIGHTER": (53, False, "DWARF"),
	"SCAVENGER": (54, False, "DWARF"),
	"BOUNTY_HUNTER": (55, False, "DWARF"),
	"ARTISAN": (56, False, "DWARF"),
	"WARSMITH": (57, False, "DWARF"),
	"DUELIST": (88, False, "HUMAN"),
	"DREADNOUGHT": (89, False, "HUMAN"),
	"PHOENIX_KNIGHT": (90, False, "HUMAN"),
	"HELL_KNIGHT": (91, False, "HUMAN"),
	"SAGITTARIUS": (92, False, "HUMAN"),
	"ADVENTURER": (93, False, "HUMAN"),
	"ARCHMAGE": (94, True, "HUMAN"),
	"SOULTAKER": (95, True, "HUMAN"),
	"ARCANA_LORD": (96, True, "HUMAN"),
	"CARDINAL": (97, True, "HUMAN"),
	"HIEROPHANT": (98, True, "HUMAN"),
	"EVA_TEMPLAR": (99, False, "ELF"),
	"SWORD_MUSE": (100, False, "ELF"),
	"WIND_RIDER": (101, False, "ELF"),
	"MOONLIGHT_SENTINEL": (102, False, "ELF"),
	"MYSTIC_MUSE": (103, True, "ELF"),
	"ELEMENTAL_MASTER": (104, True, "ELF"),
	"EVA_SAINT": (105, True, "ELF"),
	"SHILLIEN_TEMPLAR": (106, False, "DARK_ELF"),
	"SPECTRAL_DANCER": (107, False, "DARK_ELF"),
	"GHOST_HUNTER": (108, False, "DARK_ELF"),
	"GHOST_SENTINEL": (109, False, "DARK_ELF"),
	"STORM_SCREAMER": (110, True, "DARK_ELF"),
	"SPECTRAL_MASTER": (111, True, "DARK_ELF"),
	"SHILLIEN_SAINT": (112, True, "DARK_ELF"),
	"TITAN": (113, False, "ORC"),
	"GRAND_KHAVATARI": (114, False, "ORC"),
	"DOMINATOR": (115, True, "ORC"),
	"DOOMCRYER": (116, True, "ORC"),
	"FORTUNE_SEEKER": (117, False, "DWARF"),
	"MAESTRO": (118, False, "DWARF"),
}
CLASS_BY_ID = {v[0]: (k, v[1], v[2]) for k, v in PLAYER_CLASS.items()}

# NPC types treated as huntable monsters for hunting zones.
HUNT_TYPES = {"Monster", "FeedableBeast"}

# Hunting zone clustering parameters.
CLUSTER_GAP = 2500  # max distance between territory edges that still joins them into one zone
CLUSTER_MAX_DZ = 1200  # vertical separation (stacked dungeon floors stay separate)
CLUSTER_MAX_RADIUS = 8000  # a zone is at most ~16k wide
CLUSTER_MAX_LVL_SPAN = 8  # monsters of one zone differ by at most 8 levels
ZONE_MIN_MOBS = 5  # smaller clusters are not worth a trip


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------

def to_int(v, default=None):
	if v is None:
		return default
	try:
		return int(v)
	except ValueError:
		try:
			return int(float(v))
		except ValueError:
			return default


def to_float(v, default=None):
	if v is None:
		return default
	try:
		return float(v)
	except ValueError:
		return default


def to_bool(v, default=False):
	if v is None:
		return default
	return str(v).strip().lower() == "true"


def rnd(v, n=4):
	return None if v is None else round(v, n)


def region_tile(x, y):
	return ((x >> COORDINATE_SHIFT) + MAP_REGION_X_OFFSET, (y >> COORDINATE_SHIFT) + MAP_REGION_Y_OFFSET)


def dist2d(ax, ay, bx, by):
	return math.hypot(ax - bx, ay - by)


def polygon_area(nodes):
	s = 0.0
	for i in range(len(nodes)):
		x1, y1 = nodes[i]
		x2, y2 = nodes[(i + 1) % len(nodes)]
		s += x1 * y2 - x2 * y1
	return abs(s) / 2.0


def html_to_text(html):
	html = re.sub(r"(?is)<(script|style).*?</\1>", " ", html)
	html = re.sub(r"(?i)<br\s*/?>", "\n", html)
	html = re.sub(r"(?s)<[^>]+>", " ", html)
	html = html.replace("&nbsp;", " ").replace("&quot;", '"').replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
	lines = [re.sub(r"[ \t]+", " ", ln).strip() for ln in html.split("\n")]
	return "\n".join(ln for ln in lines if ln)


class DataPack:
	"""Read-only access to datapack.zip (paths are relative to dist/game/data)."""

	def __init__(self, path):
		self.zip = zipfile.ZipFile(path)
		self.names = sorted(n for n in self.zip.namelist() if not n.endswith("/"))
		with open(path, "rb") as f:
			self.sha1 = hashlib.sha1(f.read()).hexdigest()

	def glob(self, prefix, suffix=".xml"):
		return [n for n in self.names if n.startswith(prefix) and n.endswith(suffix)]

	def text(self, name):
		raw = self.zip.read(name)
		for enc in ("utf-8-sig", "cp1252", "latin-1"):
			try:
				return raw.decode(enc)
			except UnicodeDecodeError:
				continue
		return raw.decode("utf-8", "replace")

	def xml(self, name):
		parser = ET.XMLParser(target=ET.TreeBuilder(insert_comments=True))
		return ET.fromstring(self.zip.read(name), parser=parser)


def first_comment(elem):
	for c in elem:
		if c.tag is ET.Comment:
			t = (c.text or "").strip()
			if t:
				return t
	return None


def children(elem, tag):
	return [c for c in elem if c.tag == tag]


def write_json(out_dir, name, meta, key, records):
	"""One record per line: readable, grep-able, small git diffs."""
	path = os.path.join(out_dir, name)
	with open(path, "w", encoding="utf-8", newline="\n") as f:
		f.write("{\n\"_meta\": ")
		f.write(json.dumps(meta, ensure_ascii=False, separators=(",", ":")))
		f.write(",\n\"%s\": [\n" % key)
		for i, r in enumerate(records):
			f.write(json.dumps(r, ensure_ascii=False, separators=(",", ":")))
			f.write(",\n" if i < len(records) - 1 else "\n")
		f.write("]\n}\n")
	return path


# ---------------------------------------------------------------------------
# Quest script parser (heuristic static analysis of Mobius quest Java)
# ---------------------------------------------------------------------------

def strip_java_comments(src):
	out = []
	i = 0
	n = len(src)
	while i < n:
		c = src[i]
		if c == '"' or c == "'":
			q = c
			j = i + 1
			while j < n and src[j] != q:
				j += 2 if src[j] == "\\" else 1
			out.append(src[i:j + 1])
			i = j + 1
		elif src.startswith("//", i):
			j = src.find("\n", i)
			i = n if j < 0 else j
		elif src.startswith("/*", i):
			j = src.find("*/", i + 2)
			i = n if j < 0 else j + 2
		else:
			out.append(c)
			i += 1
	return "".join(out)


def split_args(s):
	args, depth, cur, inq = [], 0, [], None
	for ch in s:
		if inq:
			cur.append(ch)
			if ch == inq:
				inq = None
			continue
		if ch in "\"'":
			inq = ch
			cur.append(ch)
		elif ch in "([{":
			depth += 1
			cur.append(ch)
		elif ch in ")]}":
			depth -= 1
			cur.append(ch)
		elif ch == "," and depth == 0:
			args.append("".join(cur).strip())
			cur = []
		else:
			cur.append(ch)
	if "".join(cur).strip():
		args.append("".join(cur).strip())
	return args


def balanced(src, open_idx):
	"""Returns the text inside the parentheses that open at src[open_idx]."""
	depth = 0
	j = open_idx
	while j < len(src):
		ch = src[j]
		if ch == '"':
			j += 1
			while j < len(src) and src[j] != '"':
				j += 2 if src[j] == "\\" else 1
		elif ch == "(":
			depth += 1
		elif ch == ")":
			depth -= 1
			if depth == 0:
				return src[open_idx + 1:j]
		j += 1
	return src[open_idx + 1:]


def find_calls(src, name):
	"""Yields (start_index, args_string) for every call 'name(...)' (balanced parentheses)."""
	for m in re.finditer(r"(?<![\w.])(?:\w+\.)?%s\s*\(" % re.escape(name), src):
		if re.search(r"(void|boolean|int|String|public|private|protected)\s+$", src[max(0, m.start() - 30):m.start()]):
			continue  # method declaration, not a call
		yield m.start(), balanced(src, m.end() - 1)
