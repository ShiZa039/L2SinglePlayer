#!/usr/bin/env python3
"""
build_kb.py - builds the AI bots knowledge base (KB) from the L2J Mobius datapack.

Source: kb/source/datapack.zip (made by setup/04_kb_export from dist/game/data).
Output: kb/*.json (see docs/ARCHITECTURE.md, section 10).

Only the datapack is used. No wiki, no external data. Every record carries "src" -
the datapack path the data came from.

Run:  python build_kb.py [--src ../source/datapack.zip] [--out ..]
Needs Python 3.8+ (standard library only).

Semantics of drops/prices were checked against Mobius sources (commit a4c31517):
- NpcTemplate#calculateGroupDrops: inside a group one roll, item chance = group% * item% / 100 (rates x1).
- NpcTemplate#calculateUngroupedDrops: spoil items roll independently.
- Product#getPrice: buylist price < 0 (attribute missing) -> item reference price.
- BuyListData: CorrectPrices=True and price < ref/2 -> price = ref/2 (only for lists bound to NPCs).
- RequestSellItem: NPC buys an item for referencePrice / 2.
- MapRegionData#getMapRegionX/Y: tile = (coord >> 15) + 20 / + 18.
"""

import argparse
import datetime
import math
import os
import sys
from collections import defaultdict, Counter

from kb_common import (ADENA_ID, HUNT_TYPES, CLUSTER_GAP, CLUSTER_MAX_DZ, CLUSTER_MAX_RADIUS, CLUSTER_MAX_LVL_SPAN, ZONE_MIN_MOBS,
	DataPack, to_int, to_bool, rnd, dist2d, write_json)
from kb_load import KbLoader


class KbBuilder(KbLoader):

	# =============================================================== OUTPUTS
	def spawn_summary(self, nid, limit=None):
		pts = self.spawns.get(nid, [])
		out = []
		for p in pts[:limit] if limit else pts:
			d = {"x": p["x"], "y": p["y"], "z": p["z"]}
			if "r" in p:
				d["r"] = p["r"]
			if p.get("count", 1) != 1:
				d["count"] = p["count"]
			out.append(d)
		return out

	def build_items(self, book_map):
		recs = []
		shop_min = {}
		for bl in self.buylists:
			if not bl["npcs"]:
				continue
			for it in bl["items"]:
				if it["id"] not in shop_min or it["price"] < shop_min[it["id"]]:
					shop_min[it["id"]] = it["price"]
		for iid in sorted(self.items):
			r = dict(self.items[iid])
			if iid in book_map:
				r["roles"] = r["roles"] + ["skill_book"]
				r["teaches"] = sorted(book_map[iid])
			if iid in shop_min:
				r["shop_price"] = shop_min[iid]
			recs.append(r)
		return recs

	def build_skills(self):
		learnable = defaultdict(int)
		for t in list(self.trees.values()) + list(self.special_trees.values()):
			for e in t["entries"]:
				learnable[e["skill"]] = max(learnable[e["skill"]], e["lvl"])
		recs = []
		missing = []
		for sid in sorted(learnable):
			d = self.skill_defs.get(sid)
			if d is None:
				missing.append(sid)
				continue
			maxl = learnable[sid]
			f = d["fields"]
			op = f.get("operateType", "")
			target = f.get("targetType")
			is_magic = to_int(self.skill_value(d, "isMagic", 1), 0)
			debuff = to_bool(f.get("isDebuff"))
			eff = d["effects"]
			if op == "P":
				cat = "passive"
			elif op == "T":
				cat = "toggle"
			elif "Spoil" in eff:
				cat = "spoil"
			elif "Sweeper" in eff:
				cat = "sweep"
			elif any("Damage" in e or e in ("Blow", "Lethal", "DeathLink", "FatalBlow", "EnergyAttack", "HpDrain", "CpDamPercent") for e in eff):
				cat = "magic_attack" if is_magic == 1 else "phys_attack"
			elif debuff:
				cat = "debuff"
			elif any(e in ("Heal", "HealPercent", "ManaHeal", "ManaHealByLevel", "Cp", "CpHeal", "HealOverTime", "HpByLevel") for e in eff):
				cat = "heal"
			elif any(e.startswith("Summon") for e in eff):
				cat = "summon"
			elif any(e in ("Resurrection",) for e in eff):
				cat = "resurrect"
			elif target in ("SELF", "PARTY", "CLAN", "ONE", "PARTY_MEMBER", "PARTY_CLAN", "CLAN_MEMBER", "OWNER_PET", "SERVITOR") and f.get("abnormalType"):
				cat = "buff"
			else:
				cat = "utility"
			levels = []
			for lvl in range(1, maxl + 1):
				lv = {"lvl": lvl}
				for key, field in (("mp", "mpConsume"), ("mp0", "mpInitialConsume"), ("hp", "hpConsume"), ("range", "castRange"),
						("reuse", "reuseDelay"), ("cast", "hitTime"), ("power", "power"), ("mlvl", "magicLevel"),
						("item", "itemConsumeId"), ("item_count", "itemConsumeCount"), ("abn_time", "abnormalTime")):
					v = self.skill_value(d, field, lvl)
					if v not in (None, "", 0):
						lv[key] = v
				levels.append(lv)
			rec = {"id": sid, "name": d["name"], "cat": cat, "op": op or None, "target": target, "magic": is_magic,
				"debuff": debuff, "abnormal": f.get("abnormalType"), "effects": eff, "max_lvl": maxl, "levels": levels, "src": d["src"]}
			if d["desc"]:
				rec["desc"] = d["desc"]
			recs.append(rec)
		if missing:
			self.log("WARNING learnable skills without definition: %s" % missing[:20])
		return recs

	def build_skill_learn(self):
		recs = []
		for cid in sorted(self.classes):
			c = self.classes[cid]
			chain = []
			p = c["parent"]
			while p is not None:
				chain.append(p)
				p = self.classes.get(p, {}).get("parent")
			t = self.trees.get(cid, {"entries": [], "src": None})
			entries = []
			for e in sorted(t["entries"], key=lambda x: (x["min_level"], x["skill"], x["lvl"])):
				e2 = dict(e)
				for it in e2.get("items", []):
					it["name"] = self.iname(it["id"])
				entries.append(e2)
			recs.append({"class": cid, "name": c["name"], "enum": c["enum"], "race": c["race"], "mage": c["mage"], "tier": c["tier"],
				"parent": c["parent"], "inherits": chain, "trainers": sorted(set(self.trainers.get(cid, []))), "skills": entries, "src": t["src"]})
		for ttype in sorted(self.special_trees):
			t = self.special_trees[ttype]
			recs.append({"class": None, "name": ttype, "skills": t["entries"], "src": t["src"]})
		return recs

	def build_npcs(self):
		recs = []
		for nid in sorted(self.npcs):
			r = dict(self.npcs[nid])
			if nid in self.spawns:
				r["spawns"] = self.spawn_summary(nid)
				reg = self.region_at(r["spawns"][0]["x"], r["spawns"][0]["y"])
				if reg:
					r["region"] = reg["town"]
			if nid in self.teleports:
				r["teleports"] = [{k: v for k, v in t.items() if k != "src"} for t in self.teleports[nid]]
			recs.append(r)
		return recs

	def build_shops(self):
		recs = []
		for bl in sorted(self.buylists, key=lambda b: b["list"]):
			r = dict(bl)
			for it in r["items"]:
				it["name"] = self.iname(it["id"])
			recs.append(r)
		for ms in sorted(self.multisells, key=lambda b: b["list"]):
			recs.append(ms)
		return recs

	def build_item_sources(self):
		src = defaultdict(list)
		for nid, n in self.npcs.items():
			spawned = nid in self.spawns
			for d in n.get("drop", []):
				src[d["id"]].append({"how": "drop", "npc": nid, "lvl": n.get("level"), "eff": d["eff"], "min": d["min"], "max": d["max"], "spawned": spawned})
			for d in n.get("spoil", []):
				src[d["id"]].append({"how": "spoil", "npc": nid, "lvl": n.get("level"), "eff": d["chance"], "min": d["min"], "max": d["max"], "spawned": spawned})
		for bl in self.buylists:
			if not bl["npcs"]:
				continue  # RequestBuyItem: a list without allowed NPCs is not usable at a merchant (GM shop / community board only)
			for it in bl["items"]:
				src[it["id"]].append({"how": "shop", "list": bl["list"], "npcs": bl["npcs"], "price": it["price"]})
		for ms in self.multisells:
			if not ms["npcs"]:
				continue
			for e in ms["entries"]:
				for p in e["out"]:
					src[p["id"]].append({"how": "multisell", "list": ms["list"], "npcs": ms["npcs"], "count": p["count"], "in": e["in"]})
		for r in self.recipes:
			for p in r["out"]:
				src[p["id"]].append({"how": "craft", "recipe": r["id"], "recipe_item": r["recipe_item"], "kind": r["kind"],
					"craft_level": r["craft_level"], "chance": r["chance"], "count": p["count"], "in": r["in"]})
		for m in self.manor:
			for rew in (m["reward1"], m["reward2"]):
				src[rew].append({"how": "manor_reward", "castle": m["castle"], "crop": m["crop"]})
			src[m["crop"]].append({"how": "harvest", "castle": m["castle"], "seed": m["seed"]})
		for q in self.quests:
			for r in q.get("rewards", {}).get("items", []):
				src[r["id"]].append({"how": "quest", "quest": q["id"], "count": r["count"]})
		recs = []
		for iid in sorted(src):
			if iid not in self.items:
				continue
			lst = src[iid]
			order = {"shop": 0, "multisell": 1, "craft": 2, "quest": 3, "manor_reward": 4, "harvest": 5, "spoil": 6, "drop": 7}
			lst.sort(key=lambda s: (order[s["how"]], -(s.get("eff") or 0)))
			recs.append({"id": iid, "name": self.iname(iid), "sources": lst})
		return recs

	def build_quests(self):
		recs = []
		for q in sorted(self.quests, key=lambda x: x["id"] or 0):
			r = dict(q)
			for key in ("start_npcs", "talk_npcs", "kill_npcs", "attack_npcs"):
				r[key] = [self.npc_ref(n, with_pos=(key != "kill_npcs")) for n in q.get(key, [])]
			r["quest_items"] = [{"id": i, "name": self.iname(i)} for i in q.get("quest_items", [])]
			for c in r.get("collect", []):
				c["name"] = self.iname(c["item"])
			rw = r.get("rewards", {})
			for it in rw.get("items", []):
				it["name"] = self.iname(it["id"])
			if r["kill_npcs"]:
				lvls = [k["level"] for k in r["kill_npcs"] if k.get("level")]
				if lvls:
					r["kill_levels"] = [min(lvls), max(lvls)]
			unresolved_ids = [i for i in q.get("_all_npc_ids", []) if i not in self.npcs]
			if unresolved_ids:
				r.setdefault("unresolved", []).append("unknown_npc_ids:%s" % unresolved_ids[:10])
			r.pop("_all_npc_ids", None)
			recs.append(r)
		return recs

	def npc_ref(self, nid, with_pos=True):
		n = self.npcs.get(nid)
		ref = {"id": nid, "name": n["name"] if n else None, "level": n.get("level") if n else None}
		if with_pos and nid in self.spawns:
			p = self.spawns[nid][0]
			ref["pos"] = [p["x"], p["y"], p["z"]]
			reg = self.region_at(p["x"], p["y"])
			if reg:
				ref["region"] = reg["town"]
		return ref

	def build_recipes(self):
		recs = []
		for r in self.recipes:
			r2 = dict(r)
			r2["in"] = [dict(i, name=self.iname(i["id"])) for i in r["in"]]
			r2["out"] = [dict(i, name=self.iname(i["id"])) for i in r["out"]]
			r2["recipe_name"] = self.iname(r["recipe_item"])
			recs.append(r2)
		return recs

	def build_manor(self):
		# Sowable monsters by castle: Seed handler requires seed.castle == MapRegionData#getAreaCastle(player).
		sowable_by_castle = defaultdict(list)
		for nid, n in self.npcs.items():
			if not n.get("sowable") or nid not in self.spawns:
				continue
			castles = set()
			for p in self.spawns[nid]:
				reg = self.region_at(p["x"], p["y"])
				if reg and reg["castle"]:
					castles.add(reg["castle"])
			for c in castles:
				sowable_by_castle[c].append((nid, n.get("level")))
		recs = []
		for m in self.manor:
			r = dict(m)
			for k in ("crop", "seed", "mature", "reward1", "reward2"):
				r[k + "_name"] = self.iname(m[k])
			seed = self.items.get(m["seed"])
			r["seed_price"] = seed["price"] if seed else None
			crop = self.items.get(m["crop"])
			r["crop_ref_price"] = crop["price"] if crop else None
			lo, hi = m["level"] - 5, m["level"] + 5
			r["mobs"] = sorted(nid for nid, lvl in sowable_by_castle.get(m["castle"], []) if lvl is not None and lo <= lvl <= hi)
			r["src"] = "Seeds.xml"
			recs.append(r)
		return recs

	def mob_values(self, n):
		"""Expected values per kill at x1 rates (upper bound: ignores DropMaxOccurrences and level gap)."""
		adena = 0.0
		drop_value = 0.0
		for d in n.get("drop", []):
			avg = (d["min"] + d["max"]) / 2.0
			it = self.items.get(d["id"])
			if d["id"] == ADENA_ID:
				adena += d["eff"] / 100.0 * avg
			elif it and not it["herb"] and it["sellable"]:
				drop_value += d["eff"] / 100.0 * avg * it["sell"]
		spoil_value = 0.0
		for d in n.get("spoil", []):
			avg = (d["min"] + d["max"]) / 2.0
			it = self.items.get(d["id"])
			if it and it["sellable"]:
				spoil_value += d["chance"] / 100.0 * avg * it["sell"]
		return adena, drop_value, spoil_value

	def huntable(self, nid):
		n = self.npcs.get(nid)
		return n is not None and n["type"] in HUNT_TYPES and n.get("exp", 0) > 0 and not n["custom"]

	def build_hunting_zones(self):
		units = []
		for t in self.territories:
			mobs = [(nid, cnt) for nid, cnt in t["npcs"] if self.huntable(nid)]
			if not mobs:
				continue
			z = int(((t["minz"] or 0) + (t["maxz"] or 0)) / 2)
			units.append({"cx": t["cx"], "cy": t["cy"], "z": z, "r": t["r"], "area": t["area"], "mobs": mobs, "src": t["src"]})
		for nid, pts in self.spawns.items():
			if not self.huntable(nid):
				continue
			for p in pts:
				if "r" in p:
					continue
				units.append({"cx": p["x"], "cy": p["y"], "z": p["z"], "r": 300, "area": math.pi * 300 * 300, "mobs": [(nid, p["count"])], "src": p["src"]})

		# Greedy agglomerative clustering: join the closest touching units first, but only while the merged
		# zone stays compact (CLUSTER_MAX_RADIUS), level-coherent (CLUSTER_MAX_LVL_SPAN) and on one floor.
		for u in units:
			lv = [self.npcs[n].get("level") or 0 for n, _c in u["mobs"]]
			u["lo"], u["hi"] = min(lv), max(lv)
		parent = list(range(len(units)))
		box = [[u["cx"] - u["r"], u["cy"] - u["r"], u["cx"] + u["r"], u["cy"] + u["r"], u["lo"], u["hi"], u["z"], u["z"]] for u in units]

		def find(a):
			while parent[a] != a:
				parent[a] = parent[parent[a]]
				a = parent[a]
			return a

		cell = 8000
		grid = defaultdict(list)
		for i, u in enumerate(units):
			grid[(u["cx"] // cell, u["cy"] // cell)].append(i)
		pairs = []
		for i, u in enumerate(units):
			gx, gy = u["cx"] // cell, u["cy"] // cell
			for dx in (-1, 0, 1):
				for dy in (-1, 0, 1):
					for j in grid.get((gx + dx, gy + dy), []):
						if j <= i:
							continue
						v = units[j]
						gap = dist2d(u["cx"], u["cy"], v["cx"], v["cy"]) - u["r"] - v["r"]
						if gap <= CLUSTER_GAP and abs(u["z"] - v["z"]) <= CLUSTER_MAX_DZ:
							pairs.append((gap, i, j))
		pairs.sort()
		for _gap, i, j in pairs:
			a, b = find(i), find(j)
			if a == b:
				continue
			ba, bb = box[a], box[b]
			m = [min(ba[0], bb[0]), min(ba[1], bb[1]), max(ba[2], bb[2]), max(ba[3], bb[3]), min(ba[4], bb[4]), max(ba[5], bb[5]), min(ba[6], bb[6]), max(ba[7], bb[7])]
			if math.hypot(m[2] - m[0], m[3] - m[1]) / 2 > CLUSTER_MAX_RADIUS:
				continue
			if m[5] - m[4] > CLUSTER_MAX_LVL_SPAN or m[7] - m[6] > CLUSTER_MAX_DZ:
				continue
			parent[a] = b
			box[b] = m
		groups = defaultdict(list)
		for i in range(len(units)):
			groups[find(i)].append(units[i])

		gatekeepers = []
		for nid, tps in self.teleports.items():
			if nid in self.spawns and self.npcs.get(nid, {}).get("type") == "Teleporter":
				p = self.spawns[nid][0]
				gatekeepers.append((nid, p["x"], p["y"], p["z"]))
		tp_points = []
		for nid, tps in self.teleports.items():
			if nid not in self.spawns:
				continue
			for t in tps:
				if t["type"] == "NORMAL" and t["fee_id"] == ADENA_ID:
					tp_points.append((nid, t))

		zones = []
		for members in groups.values():
			mob_count = Counter()
			for u in members:
				for nid, cnt in u["mobs"]:
					mob_count[nid] += cnt
			total = sum(mob_count.values())
			if total < ZONE_MIN_MOBS:
				continue
			wx = sum(u["cx"] * u["area"] for u in members) / max(1.0, sum(u["area"] for u in members))
			wy = sum(u["cy"] * u["area"] for u in members) / max(1.0, sum(u["area"] for u in members))
			wz = int(sum(u["z"] for u in members) / len(members))
			radius = max(dist2d(wx, wy, u["cx"], u["cy"]) + u["r"] for u in members)
			area = sum(u["area"] for u in members)
			lv = []
			exp = sp = adena = dval = sval = 0.0
			aggro = 0
			mobs = []
			for nid, cnt in mob_count.most_common():
				n = self.npcs[nid]
				lvl = n.get("level") or 0
				lv += [lvl] * cnt
				exp += n.get("exp", 0) * cnt
				sp += n.get("sp", 0) * cnt
				a, dv, sv = self.mob_values(n)
				adena += a * cnt
				dval += dv * cnt
				sval += sv * cnt
				if n.get("aggro"):
					aggro += cnt
				mobs.append({"id": nid, "name": n["name"], "level": lvl, "count": cnt, "aggro": bool(n.get("aggro")), "exp": n.get("exp", 0),
					"spoil": bool(n.get("spoil")), "sowable": bool(n.get("sowable"))})
			lv.sort()
			reg = self.region_at(wx, wy)
			top = [m["name"] for m in sorted(mobs, key=lambda m: -m["count"])[:2]]
			zone_name = " / ".join(top) + (" (%s)" % reg["town"] if reg else "")
			zone = {
				"id": None,
				"name": zone_name,
				"center": [int(wx), int(wy), wz],
				"radius": int(radius),
				"area_km2": rnd(area / 1e6, 3),
				"mob_total": total,
				"density": rnd(total / max(area / 1e6, 0.01), 1),
				"lvl_min": lv[0], "lvl_max": lv[-1], "lvl_median": lv[len(lv) // 2],
				"lvl_avg": rnd(sum(lv) / len(lv), 1),
				"exp_per_kill": int(exp / total), "sp_per_kill": int(sp / total),
				"adena_per_kill": rnd(adena / total, 1), "drop_value_per_kill": rnd(dval / total, 1), "spoil_value_per_kill": rnd(sval / total, 1),
				"aggro_share": rnd(aggro / total, 2),
				"region": reg["town"] if reg else None, "castle": reg["castle"] if reg else None,
				"mobs": mobs,
				"src": sorted({u["src"] for u in members}),
			}
			if gatekeepers:
				g = min(gatekeepers, key=lambda gk: dist2d(wx, wy, gk[1], gk[2]))
				zone["nearest_gk"] = {"npc": g[0], "name": self.npcs[g[0]]["name"], "pos": [g[1], g[2], g[3]], "dist": int(dist2d(wx, wy, g[1], g[2]))}
			if tp_points:
				# nearest destination; among gatekeepers offering it - the cheapest
				nid, t = min(tp_points, key=lambda e: (int(dist2d(wx, wy, e[1]["x"], e[1]["y"]) / 100), e[1]["fee"]))
				zone["nearest_teleport"] = {"name": t["name"], "pos": [t["x"], t["y"], t["z"]], "dist": int(dist2d(wx, wy, t["x"], t["y"])),
					"from_npc": nid, "from_name": self.npcs[nid]["name"], "fee": t["fee"]}
			zones.append(zone)
		zones.sort(key=lambda z: (z["lvl_median"], z["name"]))
		for i, z in enumerate(zones, 1):
			z["id"] = i
		return zones

	# ------------------------------------------------------------------ run
	def run(self, out_dir):
		self.load_items()
		self.load_skill_defs()
		self.load_classes_and_trees()
		self.load_npcs()
		self.load_spawns()
		self.load_regions()
		self.load_teleports()
		self.load_buylists()
		self.load_multisells()
		self.load_recipes()
		self.load_manor()
		self.load_quests()

		book_map = self.book_items()
		now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
		base_meta = {"generator": "kb/tools/build_kb.py", "built": now, "datapack_sha1": self.dp.sha1, "source": "kb/source/datapack.zip (dist/game/data)"}

		def meta(extra):
			m = dict(base_meta)
			m.update(extra)
			return m

		outputs = [
			("items.json", "items", self.build_items(book_map), {"note": "price = reference price (XML 'price'); sell = price/2 (RequestSellItem); shop_price = cheapest buylist price bound to an NPC, before castle tax"}),
			("skills.json", "skills", self.build_skills(), {"note": "only skills present in skill trees; per-level values from #tables; cat is a heuristic from operateType/effects"}),
			("skill_learn.json", "classes", self.build_skill_learn(), {"note": "skills = own tree only; full tree = own + all 'inherits' classes (SkillTreeData parent chain). items = required spellbooks"}),
			("npcs.json", "npcs", self.build_npcs(), {"note": "drop eff = group% * item% / 100 at x1 rates (one roll per group); spoil chance is per item; spawns r = territory radius"}),
			("shops.json", "lists", self.build_shops(), {"note": "buylist price is effective price (missing -> reference price; CorrectPrices). usable=false: no NPC bound (GM shop/community board), bots must ignore. multisell 'in' includes adena id 57"}),
			("item_sources.json", "items", self.build_item_sources(), {"note": "reverse index: item -> shop/multisell/craft/quest/manor/spoil/drop; drop/spoil eff in percent; spawned=false means NPC has no spawn in datapack"}),
			("quests.json", "quests", self.build_quests(), {"note": "extracted heuristically from quest scripts; see 'unresolved' per quest for what needs manual data (dist/game/data/aibots/quests.json)"}),
			("recipes.json", "recipes", self.build_recipes(), {"note": "craft_level = required Create Item (dwarven) or Common Craft level"}),
			("manor.json", "crops", self.build_manor(), {"note": "mobs = sowable spawned monsters in the castle's map regions with level within seed level +-5 (Sow.java penalty-free range). Seeded mobs drop only adena/seal stones"}),
			("hunting_zones.json", "zones", self.build_hunting_zones(), {"note": "clusters of monster spawn territories; *_per_kill are spawn-weighted expected values at x1 (upper bound). exp/hour is computed by AiBrain from bot kill speed",
				"cluster_gap": CLUSTER_GAP, "cluster_max_dz": CLUSTER_MAX_DZ,
				"cluster_max_radius": CLUSTER_MAX_RADIUS, "cluster_max_lvl_span": CLUSTER_MAX_LVL_SPAN, "zone_min_mobs": ZONE_MIN_MOBS}),
		]
		os.makedirs(out_dir, exist_ok=True)
		summary = {}
		for fname, key, recs, extra in outputs:
			write_json(out_dir, fname, meta(dict(extra, count=len(recs))), key, recs)
			summary[fname] = len(recs)
			self.log("wrote %s: %d records" % (fname, len(recs)))
			if fname == "quests.json":
				flags = Counter(u.split(":")[0] for q in recs for u in q.get("unresolved", []))
				self.log("  quests fully resolved: %d of %d; unresolved flags: %s" % (sum(1 for q in recs if not q.get("unresolved")), len(recs),
					", ".join("%s=%d" % kv for kv in flags.most_common())))
		return summary


# ---------------------------------------------------------------------------

def main():
	here = os.path.dirname(os.path.abspath(__file__))
	ap = argparse.ArgumentParser(description="Build AI bots knowledge base from datapack.zip")
	ap.add_argument("--src", default=os.path.join(here, "..", "source", "datapack.zip"))
	ap.add_argument("--out", default=os.path.join(here, ".."))
	args = ap.parse_args()
	if not os.path.isfile(args.src):
		print("datapack not found: %s (run setup\\04_kb_export.bat)" % args.src)
		return 1
	b = KbBuilder(DataPack(args.src))
	b.run(os.path.abspath(args.out))
	with open(os.path.join(os.path.abspath(args.out), "build_kb.log"), "w", encoding="utf-8", newline="\n") as f:
		f.write("\n".join(b.log_lines) + "\n")
	return 0


if __name__ == "__main__":
	sys.exit(main())
