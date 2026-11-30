"""
kb_load.py - reads the datapack into memory (items, skills, trees, npcs, spawns, regions, shops, recipes, manor, quests).
"""

import os
import re
from collections import defaultdict

import xml.etree.ElementTree as ET

from kb_common import (ADENA_ID, SAGA_BASE, CLASS_BY_ID, to_int, to_float, to_bool, rnd, dist2d, polygon_area, region_tile, first_comment)
from kb_quests import QuestParser

# NPC types that attack players on sight when aggressive (guards attack only PKs, folk never).
AGGRO_TYPES = {"Monster", "RaidBoss", "GrandBoss", "FeedableBeast", "FestivalMonster", "Chest"}


# ---------------------------------------------------------------------------

class KbLoader:

	def __init__(self, dp):
		self.dp = dp
		self.log_lines = []
		self.items = {}
		self.skill_defs = {}  # id -> raw element info (all skills)
		self.npcs = {}
		self.spawns = defaultdict(list)  # npc id -> list of spawn dicts
		self.territories = []  # territory spawn units
		self.classes = {}
		self.trees = {}  # class id -> list of entries
		self.special_trees = {}
		self.trainers = defaultdict(list)  # class id -> [npc ids]
		self.buylists = []
		self.multisells = []
		self.recipes = []
		self.manor = []
		self.teleports = {}  # npc id -> list
		self.regions = []
		self.tile_region = {}
		self.quests = []
		self.sources = defaultdict(list)  # item id -> list of sources

	def log(self, msg):
		self.log_lines.append(msg)
		print(msg)

	# ----------------------------------------------------------------- items
	def load_items(self):
		for name in self.dp.glob("stats/items/"):
			root = self.dp.xml(name)
			for it in root.iter("item"):
				iid = to_int(it.get("id"))
				sets = {s.get("name"): s.get("val") for s in it.findall("set")}
				stats = {}
				st = it.find("stats")
				if st is not None:
					for s in st.findall("stat"):
						stats[s.get("type")] = to_float(s.text)
				skills = []
				sk = it.find("skills")
				if sk is not None:
					for s in sk.findall("skill"):
						skills.append({"id": to_int(s.get("id")), "lvl": to_int(s.get("level"))})
				rec = {
					"id": iid,
					"name": it.get("name"),
					"type": it.get("type"),
					"sub": sets.get("weapon_type") or sets.get("armor_type") or sets.get("etcitem_type"),
					"grade": sets.get("crystal_type", "NONE"),
					"price": to_int(sets.get("price"), 0),
					"sell": to_int(sets.get("price"), 0) // 2,
					"weight": to_int(sets.get("weight"), 0),
					"stack": to_bool(sets.get("is_stackable")),
					"quest": to_bool(sets.get("is_questitem")),
					"trade": to_bool(sets.get("is_tradable"), True),
					"sellable": to_bool(sets.get("is_sellable"), True),
					"drop": to_bool(sets.get("is_dropable"), True),
					"herb": to_bool(sets.get("ex_immediate_effect")),
					"custom": "/custom/" in name,
					"src": name,
				}
				for k in ("bodypart", "handler", "recipe_id", "crystal_count", "soulshots", "spiritshots", "is_magic_weapon"):
					if k in sets:
						rec[k] = to_int(sets[k], sets[k]) if k != "is_magic_weapon" else to_bool(sets[k])
				if stats:
					rec["stats"] = stats
				if skills:
					rec["skills"] = skills
				desc = first_comment(it)
				if desc:
					rec["desc"] = desc
				rec["roles"] = self.item_roles(rec, sets)
				self.items[iid] = rec
		self.log("items: %d" % len(self.items))

	@staticmethod
	def item_roles(rec, sets):
		roles = []
		h = sets.get("handler")
		et = sets.get("etcitem_type")
		name = rec["name"] or ""
		if h == "SoulShots":
			roles.append("soulshot")
		elif h == "SpiritShot":
			roles.append("spiritshot")
		elif h == "BlessedSpiritShot":
			roles.append("blessed_spiritshot")
		elif h in ("BeastSoulShot", "BeastSpiritShot"):
			roles.append("pet_shot")
		elif h == "FishShots":
			roles.append("fishing_shot")
		if et in ("POTION", "ELIXIR"):
			roles.append("potion")
		if et == "ARROW":
			roles.append("arrow")
		if et == "RECIPE":
			roles.append("recipe")
		if et == "MATERIAL":
			roles.append("material")
		if et == "SCROLL":
			roles.append("scroll")
		if et and et.startswith(("SCRL_ENCHANT", "BLESS_SCRL_ENCHANT")):
			roles.append("enchant_scroll")
		if et in ("SEED", "SEED2"):
			roles.append("seed")
		if et in ("CROP", "MATURECROP"):
			roles.append("crop")
		if et == "DYE":
			roles.append("dye")
		if et == "LURE":
			roles.append("lure")
		if re.match(r"^Crystal: [DCBAS][ -]Grade$", name):
			roles.append("crystal")
		if re.match(r"^Gemstone [DCBAS]$", name):
			roles.append("gemstone")
		if rec["herb"]:
			roles.append("herb")
		if rec["quest"]:
			roles.append("quest_item")
		if rec["id"] == ADENA_ID:
			roles.append("adena")
		if rec["type"] == "Weapon":
			roles.append("weapon")
		elif rec["type"] == "Armor":
			bp = sets.get("bodypart", "")
			roles.append("jewelry" if bp in ("neck", "rear;lear", "rfinger;lfinger") else "armor")
		return roles

	def iname(self, iid):
		it = self.items.get(iid)
		return it["name"] if it else None

	# ---------------------------------------------------------------- skills
	def load_skill_defs(self):
		for name in self.dp.glob("stats/skills/"):
			root = self.dp.xml(name)
			for sk in root.iter("skill"):
				sid = to_int(sk.get("id"))
				tables = {}
				fields = {}
				effects = []
				for c in sk:
					if c.tag is ET.Comment:
						continue
					if c.tag == "table":
						tables[c.get("name")] = (c.text or "").split()
					elif c.tag == "effects":
						for e in c.findall("effect"):
							effects.append(e.get("name"))
					elif len(c) == 0:
						fields[c.tag] = (c.text or "").strip()
				self.skill_defs[sid] = {
					"id": sid,
					"name": sk.get("name"),
					"levels": to_int(sk.get("levels"), 1),
					"tables": tables,
					"fields": fields,
					"effects": effects,
					"desc": first_comment(sk),
					"src": name,
				}
		self.log("skill definitions: %d" % len(self.skill_defs))

	@staticmethod
	def skill_value(sdef, field, level):
		v = sdef["fields"].get(field)
		if v is None:
			return None
		if v.startswith("#"):
			t = sdef["tables"].get(v)
			if not t:
				return None
			idx = min(max(level, 1), len(t)) - 1
			v = t[idx]
		f = to_float(v)
		if f is None:
			return v
		return int(f) if f == int(f) else f

	# ----------------------------------------------------------- classes/trees
	def load_classes_and_trees(self):
		root = self.dp.xml("stats/players/classList.xml")
		for c in root.iter("class"):
			cid = to_int(c.get("classId"))
			enum = CLASS_BY_ID.get(cid)
			self.classes[cid] = {
				"id": cid,
				"name": c.get("name"),
				"parent": to_int(c.get("parentClassId")),
				"enum": enum[0] if enum else None,
				"mage": enum[1] if enum else None,
				"race": enum[2] if enum else None,
			}
		for cid, c in self.classes.items():
			depth = 0
			p = c["parent"]
			while p is not None:
				depth += 1
				p = self.classes.get(p, {}).get("parent")
			c["tier"] = depth  # 0 start, 1 first profession, 2 second, 3 third

		for name in self.dp.glob("stats/players/skillTrees/"):
			root = self.dp.xml(name)
			for tree in root.iter("skillTree"):
				ttype = tree.get("type")
				entries = []
				for s in tree.findall("skill"):
					e = {
						"skill": to_int(s.get("skillId")),
						"name": s.get("skillName"),
						"lvl": to_int(s.get("skillLevel")),
						"min_level": to_int(s.get("getLevel")),
						"sp": to_int(s.get("levelUpSp"), 0),
						"auto": to_bool(s.get("autoGet")),
						"npc": to_bool(s.get("learnedByNpc")),
					}
					books = [{"id": to_int(i.get("id")), "count": to_int(i.get("count"), 1)} for i in s.findall("item")]
					if books:
						e["items"] = books
					races = [r.text.strip() for r in s.findall("race") if r.text]
					if races:
						e["races"] = races
					sc = [r.text.strip() for r in s.findall("socialClass") if r.text]
					if sc:
						e["social_class"] = sc
					entries.append(e)
				if ttype == "classSkillTree":
					cid = to_int(tree.get("classId"))
					self.trees.setdefault(cid, {"entries": [], "src": name})
					self.trees[cid]["entries"].extend(entries)
				else:
					self.special_trees[ttype] = {"entries": entries, "src": name}

		root = self.dp.xml("SkillLearn.xml")
		for npc in root.iter("npc"):
			nid = to_int(npc.get("id"))
			for c in npc.findall("classId"):
				self.trainers[to_int(c.text)].append(nid)
		self.log("classes: %d, class skill trees: %d, special trees: %s" % (len(self.classes), len(self.trees), sorted(self.special_trees)))

	def book_items(self):
		books = {}
		for cid, t in self.trees.items():
			for e in t["entries"]:
				for it in e.get("items", []):
					books.setdefault(it["id"], set()).add(e["skill"])
		for t in self.special_trees.values():
			for e in t["entries"]:
				for it in e.get("items", []):
					books.setdefault(it["id"], set()).add(e["skill"])
		books.pop(ADENA_ID, None)  # fishing tree uses adena as the learning fee, not a book
		return books

	# ------------------------------------------------------------------ npcs
	def load_npcs(self):
		for name in self.dp.glob("stats/npcs/"):
			root = self.dp.xml(name)
			for n in root.iter("npc"):
				nid = to_int(n.get("id"))
				if nid is None or n.get("level") is None and n.get("name") is None:
					continue  # spawn-style child nodes inside other files
				rec = {
					"id": nid,
					"name": n.get("name"),
					"title": n.get("title"),
					"type": n.get("type") or "Folk",
					"level": to_int(n.get("level")),
					"custom": "/custom/" in name,
					"src": name,
				}
				race = n.find("race")
				if race is not None and race.text:
					rec["race"] = race.text.strip()
				acq = n.find("acquire")
				if acq is not None:
					rec["exp"] = to_int(acq.get("exp"), 0)
					rec["sp"] = to_int(acq.get("sp"), 0)
				stats = n.find("stats")
				if stats is not None:
					vit = stats.find("vitals")
					if vit is not None:
						rec["hp"] = rnd(to_float(vit.get("hp")), 1)
						rec["mp"] = rnd(to_float(vit.get("mp")), 1)
					att = stats.find("attack")
					if att is not None:
						rec["patk"] = rnd(to_float(att.get("physical")), 1)
						rec["matk"] = rnd(to_float(att.get("magical")), 1)
						rec["atk_range"] = to_int(att.get("range"))
					de = stats.find("defence")
					if de is not None:
						rec["pdef"] = rnd(to_float(de.get("physical")), 1)
						rec["mdef"] = rnd(to_float(de.get("magical")), 1)
					sp = stats.find("speed")
					if sp is not None and sp.find("run") is not None:
						rec["run_speed"] = to_int(sp.find("run").get("ground"))
				ai = n.find("ai")
				if ai is not None:
					# Core 07.11b: Mobius NpcTemplate - isAggressive is TRUE when the attribute is missing (NpcData + StatSet default),
					# and a monster attacks on sight only within its aggroRange (AttackableAI). Before: missing = passive (3 zones of 802).
					rec["aggro"] = rec["type"] in AGGRO_TYPES and to_bool(ai.get("isAggressive"), True) and (to_int(ai.get("aggroRange"), 0) or 0) > 0
					rec["aggro_range"] = to_int(ai.get("aggroRange"), 0)
					clans = [c.text.strip() for c in ai.iter("clan") if c.text]
					if clans:
						rec["clans"] = clans
				status = n.find("status")
				if status is not None and to_bool(status.get("canBeSown")):
					rec["sowable"] = True
				skl = n.find("skillList")
				if skl is not None:
					rec["skills"] = [[to_int(s.get("id")), to_int(s.get("level"))] for s in skl.findall("skill")]
				dl = n.find("dropLists")
				if dl is not None:
					drops = []
					spoil = []
					for lst in dl:
						if lst.tag == "drop":
							for g in lst:
								if g.tag == "group":
									gch = to_float(g.get("chance"), 100.0)
									for it in g.findall("item"):
										ich = to_float(it.get("chance"), 100.0)
										drops.append({"id": to_int(it.get("id")), "min": to_int(it.get("min"), 1), "max": to_int(it.get("max"), 1),
											"group_chance": gch, "chance": ich, "eff": rnd(gch * ich / 100.0)})
								elif g.tag == "item":
									ich = to_float(g.get("chance"), 100.0)
									drops.append({"id": to_int(g.get("id")), "min": to_int(g.get("min"), 1), "max": to_int(g.get("max"), 1),
										"group_chance": None, "chance": ich, "eff": rnd(ich)})
						elif lst.tag == "spoil":
							for it in lst.findall("item"):
								ich = to_float(it.get("chance"), 100.0)
								spoil.append({"id": to_int(it.get("id")), "min": to_int(it.get("min"), 1), "max": to_int(it.get("max"), 1), "chance": ich})
					if drops:
						rec["drop"] = drops
					if spoil:
						rec["spoil"] = spoil
				self.npcs[nid] = rec
		self.log("npcs: %d" % len(self.npcs))

	# ---------------------------------------------------------------- spawns
	def load_spawns(self):
		point_count = 0
		for name in self.dp.glob("spawns/"):
			root = self.dp.xml(name)
			if root.get("enabled") is not None and not to_bool(root.get("enabled"), True):
				continue
			for sp in root.iter("spawn"):
				terr = sp.find("territory")
				poly = None
				if terr is not None:
					nodes = [(to_int(nd.get("x")), to_int(nd.get("y"))) for nd in terr.findall("node")]
					if nodes:
						cx = sum(p[0] for p in nodes) / len(nodes)
						cy = sum(p[1] for p in nodes) / len(nodes)
						rad = max(dist2d(cx, cy, p[0], p[1]) for p in nodes)
						minz = to_int(terr.get("minZ"))
						maxz = to_int(terr.get("maxZ"))
						poly = {"zone": sp.get("zone"), "cx": int(cx), "cy": int(cy), "r": int(rad), "minz": minz, "maxz": maxz,
							"area": polygon_area(nodes), "nodes": nodes, "src": name, "npcs": []}
						self.territories.append(poly)
				for n in sp.findall("npc"):
					nid = to_int(n.get("id"))
					cnt = to_int(n.get("count"), 1)
					if n.get("x") is not None:
						x, y, z = to_int(n.get("x")), to_int(n.get("y")), to_int(n.get("z"))
						self.spawns[nid].append({"x": x, "y": y, "z": z, "count": cnt, "src": name})
						point_count += 1
					elif poly is not None:
						z = int(((poly["minz"] or 0) + (poly["maxz"] or 0)) / 2)
						self.spawns[nid].append({"x": poly["cx"], "y": poly["cy"], "z": z, "r": poly["r"], "count": cnt, "zone": poly["zone"], "src": name})
						poly["npcs"].append((nid, cnt))
		self.log("spawn points: %d, territories: %d, npc ids with spawns: %d" % (point_count, len(self.territories), len(self.spawns)))

	# ------------------------------------------------------- regions / teleports
	def load_regions(self):
		for name in self.dp.glob("mapregion/"):
			root = self.dp.xml(name)
			if root.get("enabled") is not None and not to_bool(root.get("enabled"), True):
				continue
			for r in root.iter("region"):
				reg = {"name": r.get("name"), "town": r.get("town"), "castle": to_int(r.get("castle"), 0), "src": name}
				respawns = [(to_int(p.get("X")), to_int(p.get("Y")), to_int(p.get("Z"))) for p in r.findall("respawnPoint")]
				if respawns:
					reg["respawn"] = respawns[0]
				self.regions.append(reg)
				for m in r.findall("map"):
					self.tile_region[(to_int(m.get("X")), to_int(m.get("Y")))] = reg
		self.log("map regions: %d, tiles: %d" % (len(self.regions), len(self.tile_region)))

	def region_at(self, x, y):
		return self.tile_region.get(region_tile(int(x), int(y)))

	def load_teleports(self):
		for name in self.dp.glob("teleporters/"):
			root = self.dp.xml(name)
			for npc in root.iter("npc"):
				nid = to_int(npc.get("id"))
				lst = self.teleports.setdefault(nid, [])
				for tp in npc.findall("teleport"):
					ttype = tp.get("type")
					for loc in tp.findall("location"):
						lst.append({
							"type": ttype,
							"name": loc.get("name"),
							"x": to_int(loc.get("x")), "y": to_int(loc.get("y")), "z": to_int(loc.get("z")),
							"fee_id": to_int(loc.get("feeId"), ADENA_ID),
							"fee": to_int(loc.get("feeCount"), 0),
							"src": name,
						})
		self.log("teleporter npcs: %d" % len(self.teleports))

	# ----------------------------------------------------------- shops/crafts
	def load_buylists(self):
		for name in self.dp.glob("buylists/"):
			root = self.dp.xml(name)
			list_id = to_int(os.path.splitext(os.path.basename(name))[0])
			npcs = [to_int(n.text) for n in root.iter("npc") if n.text and n.text.strip()]
			items = []
			for it in root.findall("item"):
				iid = to_int(it.get("id"))
				tpl = self.items.get(iid)
				if tpl is None:
					continue
				price = to_int(it.get("price"), -1)
				ref = tpl["price"]
				eff = ref if price < 0 else price
				if npcs and price > -1 and (ref // 2) > price:
					eff = ref // 2  # GeneralConfig.CORRECT_PRICES (default True)
				rec = {"id": iid, "price": eff}
				if to_int(it.get("count"), -1) > 0:
					rec["limit"] = to_int(it.get("count"))
					rec["restock_s"] = to_int(it.get("restock_delay"), -1)
				items.append(rec)
			self.buylists.append({"list": list_id, "kind": "buylist", "npcs": npcs, "usable": bool(npcs), "custom": "/custom/" in name, "items": items, "src": name})
		self.log("buylists: %d" % len(self.buylists))

	def load_multisells(self):
		for name in self.dp.glob("multisell/"):
			root = self.dp.xml(name)
			list_id = to_int(os.path.splitext(os.path.basename(name))[0])
			npcs = [to_int(n.text) for n in root.iter("npc") if n.text and n.text.strip()]
			entries = []
			for it in root.findall("item"):
				ing = [{"id": to_int(i.get("id")), "count": to_int(i.get("count"), 1)} for i in it.findall("ingredient")]
				prod = [{"id": to_int(i.get("id")), "count": to_int(i.get("count"), 1)} for i in it.findall("production")]
				if prod:
					entries.append({"in": ing, "out": prod})
			self.multisells.append({"list": list_id, "kind": "multisell", "npcs": npcs, "usable": bool(npcs), "custom": "/custom/" in name, "entries": entries, "src": name})
		self.log("multisells: %d" % len(self.multisells))

	def load_recipes(self):
		root = self.dp.xml("Recipes.xml")
		for r in root.findall("item"):
			rec = {
				"id": to_int(r.get("id")),
				"recipe_item": to_int(r.get("recipeId")),
				"name": r.get("name"),
				"craft_level": to_int(r.get("craftLevel")),
				"kind": r.get("type"),
				"chance": to_int(r.get("successRate")),
				"in": [{"id": to_int(i.get("id")), "count": to_int(i.get("count"), 1)} for i in r.findall("ingredient")],
				"out": [{"id": to_int(i.get("id")), "count": to_int(i.get("count"), 1)} for i in r.findall("production")],
				"mp": sum(to_int(s.get("value"), 0) for s in r.findall("statUse") if s.get("name") == "MP"),
				"src": "Recipes.xml",
			}
			self.recipes.append(rec)
		self.log("recipes: %d" % len(self.recipes))

	def load_manor(self):
		root = self.dp.xml("Seeds.xml")
		for castle in root.findall("castle"):
			cid = to_int(castle.get("id"))
			for c in castle.findall("crop"):
				self.manor.append({
					"castle": cid,
					"crop": to_int(c.get("id")),
					"seed": to_int(c.get("seedId")),
					"mature": to_int(c.get("mature_Id")),
					"reward1": to_int(c.get("reward1")),
					"reward2": to_int(c.get("reward2")),
					"alternative": to_bool(c.get("alternative")),
					"level": to_int(c.get("level")),
					"limit_seed": to_int(c.get("limit_seed")),
					"limit_crops": to_int(c.get("limit_crops")),
				})
		self.log("manor crops: %d" % len(self.manor))

	# ---------------------------------------------------------------- quests
	def load_quests(self):
		qdirs = sorted({n.split("/")[2] for n in self.dp.names if n.startswith("scripts/quests/") and n.count("/") >= 3})
		for qd in qdirs:
			java = [n for n in self.dp.names if n.startswith("scripts/quests/%s/" % qd) and n.endswith(".java")]
			if not java:
				continue
			htmls = {os.path.basename(n): n for n in self.dp.names if n.startswith("scripts/quests/%s/" % qd) and n.endswith((".htm", ".html"))}
			files = [(n, self.dp.text(n)) for n in java]
			if any("extends AbstractSagaQuest" in t for _n, t in files):
				files.append((SAGA_BASE, self.dp.text(SAGA_BASE)))
			q = QuestParser(qd, files, {k: self.dp.text(v) for k, v in htmls.items()}).parse()
			if q is not None:
				self.quests.append(q)
		self.log("quests parsed: %d" % len(self.quests))
