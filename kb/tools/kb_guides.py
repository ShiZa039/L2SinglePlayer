"""
kb_guides.py - class guides for the bots: kb/tools/class_profiles.txt (role / armor / weapon / tip, hand-written) + the
generated KB -> kb/class_guides.json.

For every player class (base, 1st, 2nd, 3rd profession) and every level range of its tier:
  - skills that become available in the range (own tree + inherited trees, skill_learn.json), self-buffs and toggles;
  - gear of the range grade: weapons of the class weapon types (best P.Atk / M.Atk first, items.json), armor sets of the
    class armor kind (armor_sets.json), jewelry, shots;
  - hunting areas with a recommended level in the range (hunting_areas.json, official names);
  - quests on the server in the range that the class/race may take (quest_journal.json + quests.json rewards);
  - profession: next classes and the profession quests ("Path to ...", 2nd profession marks, "Saga of ..."), plus the ids of
    the client walkthrough chunks (lore.json) for the next profession;
  - "excerpt": the same as a short Russian text (<= ~900 chars ~ 300 tokens) - what the LLM gets for its current level.
Ids come only from the KB. Skill names mentioned in the hand-written tips are checked against the class trees (log).

Usage: python kb/tools/kb_guides.py --profiles kb/tools/class_profiles.txt --kb <kb dir> --out <kb dir>
"""

import argparse
import datetime
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kb_common import CLASS_BY_ID, write_json  # noqa: E402

GRADES = [("NONE", 1, 19), ("D", 20, 39), ("C", 40, 51), ("B", 52, 60), ("A", 61, 75), ("S", 76, 80)]
TIER_RANGES = {0: ["NONE"], 1: ["D"], 2: ["C", "B", "A"], 3: ["S"]}
GRADE_RU = {"NONE": "без грейда", "D": "D", "C": "C", "B": "B", "A": "A", "S": "S"}
ARMOR_RU = {"heavy": "тяжёлая", "light": "лёгкая", "robe": "роба"}
WEAPON_RU = {"SWORD": "меч", "BLUNT": "дубина", "BIGSWORD": "двуручный меч", "BIGBLUNT": "двуручный молот", "DUAL": "дуалы", "POLE": "копьё", "DAGGER": "кинжал", "BOW": "лук", "DUALFIST": "кастеты", "MAGIC": "маг. оружие", "SHIELD": "щит"}
RACE_RU = {"HUMAN": "Human", "ELF": "Elf", "DARK_ELF": "Dark Elf", "ORC": "Orc", "DWARF": "Dwarf"}
JUNK = re.compile(r"^(Shadow Item|Sealed|Infinity|Common Item|_)|Canine|Hatchling|Strider|Wolf's|Baby |Level \d+ Weapon|Fang of|\(|Hero|Clan Oath|Apella|Event|Blessed (Necklace|Earring|Ring)")
EXCERPT = 900


def load(kb, name, key):
	path = os.path.join(kb, name)
	return json.load(open(path, encoding="utf-8"))[key] if os.path.exists(path) else []


def read_profiles(path):
	out = {}
	for line in open(path, encoding="utf-8"):
		line = line.strip()
		if not line or line.startswith("#"):
			continue
		enum, role, armor, weapons, tip = [c.strip() for c in (line.split("|") + ["", "", "", ""])[:5]]
		out[enum] = {"role": role, "armor": [a for a in armor.split("/") if a], "weapons": weapons.split(), "tip": tip}
	return out


class Guides:
	def __init__(self, kb):
		self.classes = {c["class"]: c for c in load(kb, "skill_learn.json", "classes") if isinstance(c.get("class"), int)}
		self.skills = {s["id"]: s for s in load(kb, "skills.json", "skills")}
		self.items = [i for i in load(kb, "items.json", "items") if not i.get("custom") and not i.get("quest")]
		self.by_id = {i["id"]: i for i in self.items}
		self.sets = load(kb, "armor_sets.json", "sets")
		self.areas = load(kb, "hunting_areas.json", "areas")
		self.journal = {q["id"]: q for q in load(kb, "quest_journal.json", "quests")}
		self.quests = {q["id"]: q for q in load(kb, "quests.json", "quests")}
		self.recipes = {o["id"] for r in load(kb, "recipes.json", "recipes") for o in r.get("out", [])}
		# Items a player can actually get: NPC shop, craft or multisell (A/S armor comes from Mammon / multisell exchanges).
		self.gettable = set(self.recipes)
		for rec in load(kb, "item_sources.json", "items"):
			if any(x.get("how") in ("shop", "craft", "multisell") for x in rec.get("sources", [])):
				self.gettable.add(rec["id"])
		# Start villages by race (newbie zones are sorted by distance from them): travel.json edge points.
		self.start = {}
		names = {"HUMAN": "Talking Island Village", "ELF": "Elven Village", "DARK_ELF": "Dark Elf Village", "ORC": "Orc Village", "DWARF": "Dwarven Village"}
		for t in load(kb, "travel.json", "towns"):
			for e in t.get("edges", []):
				for race, n in names.items():
					if e.get("name") == n:
						self.start.setdefault(race, (e["x"], e["y"]))
		self.lore = load(kb, "lore.json", "lore")
		self.children = {}
		for cid, c in self.classes.items():
			if c.get("parent") is not None:
				self.children.setdefault(c["parent"], []).append(cid)

	# ------------------------------------------------------------------ skills
	def tree(self, cid):
		"""[(min_level, skill id, name)] of the class with inherited trees, first level of each skill only."""
		c = self.classes[cid]
		seen = {}
		for tid in [cid] + c.get("inherits", []):
			for s in self.classes.get(tid, {}).get("skills", []):
				if s.get("auto") and s["min_level"] <= 1:
					pass
				key = s["skill"]
				if key not in seen or s["min_level"] < seen[key][0]:
					seen[key] = (s["min_level"], s["skill"], s["name"])
		return sorted(seen.values())

	def skill_kind(self, sid):
		s = self.skills.get(sid, {})
		return s.get("cat", "?"), s.get("target", "?")

	# ------------------------------------------------------------------ gear
	def weapons(self, kinds, grade, limit=3):
		out = []
		for kind in kinds:
			if kind == "SHIELD":
				continue
			cands = []
			for i in self.items:
				if i.get("type") != "Weapon" or i.get("grade") != grade or " - " in i["name"] or JUNK.search(i["name"]) or not self.obtainable(i):
					continue
				sub, two, magic = i.get("sub"), i.get("bodypart") == "lrhand", bool(i.get("is_magic_weapon"))
				ok = {
					"SWORD": sub == "SWORD" and not two and not magic,
					"BLUNT": sub == "BLUNT" and not two and not magic,
					"BIGSWORD": sub == "SWORD" and two and not magic,
					"BIGBLUNT": sub == "BLUNT" and two and not magic,
					"DUAL": sub == "DUAL",
					"POLE": sub == "POLE",
					"DAGGER": sub == "DAGGER" and not magic,
					"BOW": sub == "BOW",
					"DUALFIST": sub == "DUALFIST",
					"MAGIC": magic,
				}.get(kind, False)
				if ok:
					st = i.get("stats", {})
					power = st.get("mAtk", 0) if kind == "MAGIC" else st.get("pAtk", 0)
					cands.append((-power, i.get("price", 0), i))
			cands.sort(key=lambda t: (t[0], t[1]))
			seen = set()
			for _, _, i in cands:
				if i["name"] in seen:
					continue
				seen.add(i["name"])
				out.append({"id": i["id"], "name": i["name"], "type": WEAPON_RU.get(kind, kind), "craft": i["id"] in self.recipes, "shop": bool(i.get("shop_price"))})
				if len([o for o in out if o["type"] == WEAPON_RU.get(kind, kind)]) >= limit:
					break
		return out

	def obtainable(self, item):
		"""Real progression gear: sold by NPCs or crafted (event, hero, clan and shadow items are not)."""
		return bool(item.get("shop_price")) or item["id"] in self.gettable

	def armor_sets(self, kinds, grade):
		out = []
		for s in self.sets:
			chest = self.by_id.get(s["parts"][0]["id"]) if s.get("parts") else None
			if s.get("grade") != grade or s.get("kind") not in kinds or chest is None or JUNK.search(s["name"]) or (grade != "NONE" and not self.obtainable(chest)):
				continue
			out.append({"id": s["id"], "name": s["name"], "kind": s["kind"], "parts": [p["id"] for p in s["parts"]], "bonus": s.get("bonus", "")})
		return out

	def jewelry(self, grade, limit=2):
		groups = {}
		for i in self.items:
			if i.get("grade") != grade or "jewelry" not in i.get("roles", []) or JUNK.search(i["name"]) or not self.obtainable(i):
				continue
			m = re.match(r"^(.*?)\s*(Necklace|Earring|Ring)$", i["name"])
			if not m or " of " in i["name"]:
				continue  # epic jewelry ("Ring of Baium") - not a plan item
			g = groups.setdefault(m.group(1), {"mdef": 0, "items": {}})
			g["items"].setdefault(m.group(2), i)
			g["mdef"] += i.get("stats", {}).get("mDef", 0)
		best = sorted((g for g in groups.values() if len(g["items"]) >= 2), key=lambda g: -g["mdef"])[:limit]
		return [{"id": it["id"], "name": it["name"]} for g in best for it in g["items"].values()]

	def shots(self, grade, mage):
		g = {"NONE": "No Grade", "D": "D-grade", "C": "C-grade", "B": "B-grade", "A": "A-grade", "S": "S-grade"}[grade]
		want = ["Blessed Spiritshot: " + g.replace("-grade", "-Grade").replace("S-Grade", "S Grade"), "Spiritshot: " + g] if mage else ["Soulshot: " + g]
		out = []
		for w in want:
			for i in self.items:
				if i["name"].lower() == w.lower():
					out.append({"id": i["id"], "name": i["name"]})
					break
		return out

	# ------------------------------------------------------------------ world
	def hunting(self, lo, hi, race=None, limit=6):
		cands = []
		for a in self.areas:
			mob = a.get("mob_levels")
			lvl = a.get("level") or 0
			if mob and (mob[1] < lo - 3 or mob[0] > hi + 2):
				continue  # the monsters there do not fit the range, whatever the client says
			if lvl > 1 and lo - 2 <= lvl <= hi:
				cands.append((lvl, a))
			elif lvl <= 1 and mob and lo - 2 <= (mob[0] + mob[1]) // 2 <= hi:
				cands.append(((mob[0] + mob[1]) // 2, a))
		home = self.start.get(race) if lo <= 1 else None
		if home:
			# Newbies hunt near their own village: the 3 closest first, then by level.
			cands.sort(key=lambda t: ((t[1]["xyz"][0] - home[0]) ** 2 + (t[1]["xyz"][1] - home[1]) ** 2) ** 0.5)
			cands = [t for t in cands if ((t[1]["xyz"][0] - home[0]) ** 2 + (t[1]["xyz"][1] - home[1]) ** 2) ** 0.5 < 40000] or cands
		else:
			cands.sort(key=lambda t: (t[0], t[1]["name"]))
		cands = [dict(a, level=l) for l, a in cands]
		return [{"id": a["id"], "name": a["name"], "level": a["level"], "kind": a["kind"]} for a in cands[:limit]]

	def ancestors(self, cid):
		return [cid] + self.classes.get(cid, {}).get("inherits", [])

	def allowed(self, q, cid, race):
		r = (q.get("restrict") or "").lower()
		cls = q.get("classes") or []
		if cls and not set(cls) & set(self.ancestors(cid)):
			return False
		if r in ("", "no requirements"):
			return True
		if "clan" in r or "completion" in r or "badge" in r or "quest" in r or "mark" in r or "academy" in r:
			return False
		rr = RACE_RU[race].lower()
		if r.startswith("exclude"):
			return rr not in r
		if cls:
			return True
		return rr in [x.strip() for x in r.split(",")] or (rr == "elf" and r == "elf")

	def quests_for(self, cid, race, lo, hi, limit=6):
		out = []
		for q in self.journal.values():
			if not q.get("on_server") or q["min_level"] < lo or q["min_level"] > hi or not self.allowed(q, cid, race):
				continue
			if re.match(r"^(Path|Saga|Trial|Testimony|Test of)\b", q["name"]):
				continue  # profession quests are listed separately
			srv = self.quests.get(q["id"], {})
			rw = srv.get("rewards", {}) or {}
			score = (rw.get("adena", 0) or 0) + 3 * (rw.get("exp", 0) or 0) + (200000 if q.get("classes") or (q.get("restrict") or "").lower() not in ("", "no requirements") else 0)
			out.append((-score, q["min_level"], q))
		out.sort(key=lambda t: (t[0], t[1]))
		res = []
		for _, _, q in out[:limit]:
			res.append({"id": q["id"], "name": q["name"], "min_level": q["min_level"], "start": q.get("start_npc_name"), "steps": len(q["steps"])})
		res.sort(key=lambda r: r["min_level"])
		return res

	def profession_quests(self, cid):
		"""Quests that change cid into one of its children: Path (1st), 2nd-profession marks (35-39), Saga (3rd)."""
		out = []
		for q in self.journal.values():
			cls = q.get("classes") or []
			if not q.get("on_server") or cid not in cls or len(cls) > 20:
				continue
			if re.match(r"^(Path|Saga)\b", q["name"]) or (35 <= q["min_level"] <= 39 and re.match(r"^(Trial|Testimony|Test of)\b", q["name"])):
				out.append({"id": q["id"], "name": q["name"], "min_level": q["min_level"], "start": q.get("start_npc_name")})
		out.sort(key=lambda q: (q["min_level"], q["name"]))
		return out

	def lore_ids(self, class_name):
		key = re.sub(r"[^a-z]", "", class_name.lower())
		aliases = {"plainswalker": "painswalker", "paladin": "palladin", "elder": "elvenelder", "bladedancer": "bladedancer", "warlock": "walrock", "swordsinger": "swordsinger", "shillienelder": "shillienelder", "orcshaman": "shaman", "orcmonk": "monk", "orcraider": "rider", "elvenscout": "scout", "elvenoracle": "oracle", "oracle": "oracle"}
		key = aliases.get(key, key)
		return [l["id"] for l in self.lore if l["topic"].startswith("профессия ") and re.sub(r"[^a-z]", "", l["topic"][10:].lower()) == key]


def excerpt(g, rng, cls, profile):
	"""Russian text for the LLM; list lengths shrink step by step until it fits EXCERPT chars."""
	limits = [(4, 3, 8, 5, 4, True, True), (3, 3, 6, 4, 3, True, True), (3, 2, 5, 3, 2, True, False), (2, 2, 4, 3, 2, False, False), (2, 1, 3, 2, 1, False, False), (1, 1, 2, 2, 0, False, False)]
	text = ""
	for nw, ns, nsk, nh, nq, jewel, shots in limits:
		parts = ["%s, %d-%d ур. (грейд %s). Роль: %s." % (cls["name"], rng["levels"][0], rng["levels"][1], GRADE_RU[rng["grade"]], profile["role"])]
		parts.append("Броня: %s; оружие: %s." % ("/".join(ARMOR_RU.get(a, a) for a in profile["armor"]), ", ".join(WEAPON_RU.get(w, w) for w in profile["weapons"])))
		if rng["weapons"]:
			parts.append("Оружие %s: %s." % (rng["grade"], ", ".join(w["name"] for w in rng["weapons"][:nw])))
		if rng["armor_sets"]:
			parts.append("Сеты: %s." % ", ".join("%s (%s)" % (s["name"], ARMOR_RU.get(s["kind"], s["kind"])) for s in rng["armor_sets"][:ns]))
		if jewel and rng["jewelry"]:
			parts.append("Бижа: %s." % ", ".join(sorted({re.sub(r"\s*(Necklace|Earring|Ring)$", "", j["name"]) for j in rng["jewelry"]})))
		if shots and rng["shots"]:
			parts.append("Заряды: %s." % ", ".join(s["name"] for s in rng["shots"]))
		if rng["new_skills"] and nsk:
			parts.append("Новые скиллы: %s." % ", ".join("%s (%d)" % (s["name"], s["level"]) for s in rng["new_skills"][:nsk]))
		if rng["hunting"] and nh:
			parts.append("Где качаться: %s." % ", ".join("%s (%d)" % (h["name"], h["level"]) for h in rng["hunting"][:nh]))
		if rng["quests"] and nq:
			parts.append("Квесты: %s." % ", ".join("%s (%d+)" % (q["name"], q["min_level"]) for q in rng["quests"][:nq]))
		if rng.get("profession"):
			parts.append(rng["profession"])
		if profile["tip"]:
			parts.append("Совет: " + profile["tip"] + ".")
		text = " ".join(parts)
		if len(text) <= EXCERPT:
			return text
	return text[: EXCERPT - 1] + "…"


def build(profiles_path, kb, out):
	g = Guides(kb)
	profiles = read_profiles(profiles_path)
	log = []
	guides = []
	all_names = {s["name"].lower() for s in g.skills.values()}
	for cid in sorted(g.classes):
		c = g.classes[cid]
		enum = c.get("enum") or CLASS_BY_ID.get(cid, ("?",))[0]
		tier = c.get("tier", 0)
		prof = profiles.get(enum) or profiles.get(g.classes.get(c.get("parent"), {}).get("enum", ""))
		if prof is None:
			log.append("no profile: %s (%d)" % (enum, cid))
			continue
		mage = bool(c.get("mage"))
		race = c.get("race") or CLASS_BY_ID.get(cid, (None, None, "HUMAN"))[2]
		tree = g.tree(cid)
		tree_names = {n.lower() for _, _, n in tree}
		for kid in g.children.get(cid, []):
			tree_names |= {n.lower() for _, _, n in g.tree(kid)}
		for m in re.findall(r"\(([A-Z][A-Za-z' ]+?)\)", prof["tip"]) + re.findall(r"\b([A-Z][a-z]+(?: [A-Z][a-z]+)+)\b", prof["tip"]):
			if m.lower() in all_names and m.lower() not in tree_names:
				log.append("%s: tip mentions skill %r that is not in its tree" % (enum, m))
		next_classes = [{"id": k, "name": g.classes[k]["name"]} for k in sorted(g.children.get(cid, []))]
		prof_quests = g.profession_quests(cid)
		lore = []
		for k in next_classes:
			lore += g.lore_ids(k["name"])
		ranges = []
		armor_kinds = prof["armor"]
		for grade in TIER_RANGES.get(tier, []):
			_, lo, hi = next(x for x in GRADES if x[0] == grade)
			new_skills = []
			for lvl, sid, name in tree:
				if lo <= lvl <= hi or (lo == 1 and lvl < 1):
					cat, target = g.skill_kind(sid)
					if cat == "passive" and not re.search(r"Mastery|Expertise", name):
						continue
					new_skills.append({"id": sid, "name": name, "level": lvl, "cat": cat})
			rng = {
				"grade": grade,
				"levels": [lo, hi],
				"new_skills": new_skills,
				"weapons": g.weapons(prof["weapons"], grade),
				"armor_sets": g.armor_sets(armor_kinds, grade) if grade != "NONE" else g.armor_sets(armor_kinds, "NONE"),
				"jewelry": g.jewelry(grade) if grade != "NONE" else [],
				"shots": g.shots(grade, mage),
				"hunting": g.hunting(lo, hi, race),
				"quests": g.quests_for(cid, race, lo, hi),
			}
			if next_classes and grade == TIER_RANGES[tier][-1]:
				at = {0: 20, 1: 40, 2: 76}.get(tier, 0)
				rng["profession"] = "На %d ур. профа: %s%s." % (at, " или ".join(k["name"] for k in next_classes), (" (квесты: " + ", ".join(q["name"] for q in prof_quests[:4]) + ")") if prof_quests else " (квест или менеджер проф)")
			rng["excerpt"] = excerpt(g, rng, c, prof)
			ranges.append(rng)
		self_buffs = [{"id": sid, "name": n, "level": lvl} for lvl, sid, n in tree if g.skill_kind(sid)[0] == "buff" and g.skill_kind(sid)[1] == "SELF"]
		toggles = [{"id": sid, "name": n, "level": lvl} for lvl, sid, n in tree if g.skill_kind(sid)[0] == "toggle"]
		attacks = [{"id": sid, "name": n, "level": lvl} for lvl, sid, n in tree if g.skill_kind(sid)[0] in ("phys_attack", "magic_attack")]
		guides.append({
			"class": cid,
			"name": c["name"],
			"enum": enum,
			"race": race,
			"mage": mage,
			"tier": tier,
			"parent": c.get("parent"),
			"role": prof["role"],
			"armor": prof["armor"],
			"weapons": prof["weapons"],
			"tip": prof["tip"],
			"next": next_classes,
			"profession_quests": prof_quests,
			"profession_lore": lore[:40],
			"attacks": attacks,
			"self_buffs": self_buffs,
			"toggles": toggles,
			"ranges": ranges,
		})
	meta = {
		"generator": "kb/tools/kb_guides.py",
		"built": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
		"source": "kb/tools/class_profiles.txt (role/armor/weapons/tip) + skill_learn, skills, items, armor_sets, hunting_areas, quest_journal, quests, lore",
		"count": len(guides),
		"note": "one guide per class; ranges = level ranges of the class tier with grade, new skills, weapons (best first), armor sets of the class armor kind, jewelry, shots, hunting areas, quests, profession; excerpt = Russian text <= %d chars for the LLM" % EXCERPT,
	}
	write_json(out, "class_guides.json", meta, "guides", guides)
	log.insert(0, "class_guides: %d classes, %d level ranges" % (len(guides), sum(len(x["ranges"]) for x in guides)))
	return log


def main():
	ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
	ap.add_argument("--profiles", required=True)
	ap.add_argument("--kb", required=True)
	ap.add_argument("--out", required=True)
	a = ap.parse_args()
	for line in build(a.profiles, a.kb, a.out):
		print(line)


if __name__ == "__main__":
	main()
