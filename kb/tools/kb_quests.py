"""
kb_quests.py - heuristic static analysis of Mobius quest scripts (Java) for quests.json.
What cannot be extracted reliably is listed in each quest's "unresolved".
"""

import re
from collections import defaultdict

from kb_common import ADENA_ID, PLAYER_CLASS, CLASS_BY_ID, strip_java_comments, split_args, balanced, find_calls, html_to_text


class QuestParser:

	NUM_TYPES = r"(?:int|long|double|float|short|byte)"

	def __init__(self, qdir, java_files, htmls):
		self.qdir = qdir
		self.files = java_files
		self.htmls = htmls
		self.src = "\n".join(strip_java_comments(t) for _, t in java_files)
		self.consts = {}
		self.arrays = {}
		self.maps = defaultdict(dict)
		self.holders = {}
		self.arrays2d = {}
		self.unresolved = []

	def item_refs(self, expr):
		"""Item ids an argument may stand for: number/constant, ARR[i] (all), ARR2D[i][k] (column k)."""
		v = self.eval_num(expr)
		if isinstance(v, (int, float)):
			return [int(v)]
		m = re.fullmatch(r"(\w+)\s*\[[^\]]*\]\s*\[\s*(\d+)\s*\]", expr.strip())
		if m and m.group(1) in self.arrays2d:
			col = int(m.group(2))
			return sorted({r[col] for r in self.arrays2d[m.group(1)] if col < len(r) and r[col] is not None})
		m = re.fullmatch(r"(\w+)\s*\[\s*(\d+)\s*\]", expr.strip())
		if m and m.group(1) in self.arrays:
			idx = int(m.group(2))
			arr = self.arrays[m.group(1)]
			return [arr[idx]] if idx < len(arr) else []
		return []

	def method_body(self, name):
		m = re.search(r"\b%s\s*\([^)]*\)\s*\{" % name, self.src)
		if not m:
			return ""
		return balanced(self.src.replace("{", "(").replace("}", ")"), m.end() - 1)

	def kill_item_map(self, body, qitems):
		"""Maps 'case NPC:' labels in onKill to quest items given in that branch. Returns {item: set(npcs)}."""
		result = defaultdict(set)
		parts = re.split(r"((?:\bcase\s+[\w.]+\s*:\s*)+)", body)
		for i in range(1, len(parts) - 1, 2):
			labels = re.findall(r"case\s+([\w.]+)\s*:", parts[i])
			npcs = []
			for lb in labels:
				v = self.eval_num(lb)
				if isinstance(v, (int, float)):
					npcs.append(int(v))
			code = parts[i + 1]
			for call in ("giveItems", "giveItemRandomly", "rewardItems"):
				for _s, args in find_calls(code, call):
					a = split_args(args)
					idx = 2 if call == "giveItemRandomly" and len(a) >= 7 else 1
					if len(a) > idx:
						for iid in self.item_refs(a[idx]):
							if iid in qitems:
								result[iid].update(npcs)
		return result

	# --- constants
	def eval_num(self, expr):
		e = expr.strip()
		e = re.sub(r"\((?:int|long|double|float)\)", "", e)
		e = re.sub(r"(?<=\d)[LlDdFf]\b", "", e)
		if re.fullmatch(r"-?\d+(\.\d+)?", e):
			return float(e) if "." in e else int(e)
		if re.fullmatch(r"-?0[xX][0-9a-fA-F]+", e):
			return int(e, 16)

		def sub(m):
			k = m.group(0)
			if k in self.consts:
				return str(self.consts[k])
			raise KeyError(k)
		try:
			e2 = re.sub(r"\b[A-Za-z_]\w*\b", sub, e)
		except KeyError:
			return None
		if not re.fullmatch(r"[\d\s+\-*/().]+", e2):
			return None
		try:
			v = eval(e2, {"__builtins__": {}}, {})  # only digits and operators remain
		except Exception:
			return None
		return int(v) if isinstance(v, (int,)) or (isinstance(v, float) and v.is_integer() and "." not in e2) else v

	def collect_constants(self):
		src = self.src
		for _ in range(3):  # constants may reference each other
			for m in re.finditer(r"static\s+final\s+%s\s+(\w+)\s*=\s*([^;]+);" % self.NUM_TYPES, src):
				if m.group(1) not in self.consts:
					v = self.eval_num(m.group(2))
					if v is not None:
						self.consts[m.group(1)] = v
		for m in re.finditer(r"static\s+final\s+int\s*(?:\[\]\s*(\w+)|(\w+)\s*\[\])\s*=\s*(?:new\s+int\s*\[\]\s*)?\{(.*?)\};", src, re.S):
			nm = m.group(1) or m.group(2)
			vals = [self.eval_num(a) for a in split_args(m.group(3))]
			if all(v is not None for v in vals):
				self.arrays[nm] = [int(v) for v in vals]
		for m in re.finditer(r"static\s+final\s+int\s*(?:\[\]\[\]\s*(\w+)|(\w+)\s*\[\]\[\])\s*=\s*(?:new\s+int\s*\[\]\[\]\s*)?\{", src):
			nm = m.group(1) or m.group(2)
			body = balanced(src.replace("{", "(").replace("}", ")"), m.end() - 1)
			rows = []
			for row in split_args(body):
				row = row.strip()
				if row.startswith("(") and row.endswith(")"):
					vals = [self.eval_num(a) for a in split_args(row[1:-1])]
					rows.append([int(v) if isinstance(v, (int, float)) else None for v in vals])
			if rows:
				self.arrays2d[nm] = rows
		# instance arrays assigned in constructors (AbstractSagaQuest style: _npc = new int[] {...};)
		for m in re.finditer(r"\b(_\w+)\s*=\s*new\s+int\s*\[\]\s*\{(.*?)\};", src, re.S):
			vals = [self.eval_num(a) for a in split_args(m.group(2))]
			if all(v is not None for v in vals):
				self.arrays[m.group(1)] = [int(v) for v in vals]
		for m in re.finditer(r"static\s+final\s+ItemHolder\s+(\w+)\s*=\s*new\s+ItemHolder\s*\(([^)]*)\)", src):
			a = split_args(m.group(2))
			if len(a) == 2:
				iid, cnt = self.eval_num(a[0]), self.eval_num(a[1])
				if iid is not None:
					self.holders[m.group(1)] = (int(iid), cnt)
		for m in re.finditer(r"(\w+)\.put\(\s*([^,()]+?)\s*,", src):
			k = self.eval_num(m.group(2))
			if k is not None:
				args = split_args(balanced(src, m.start() + len(m.group(1)) + 4))
				self.maps[m.group(1)][int(k)] = args[1] if len(args) > 1 else True
		for m in re.finditer(r"(\w+)\s*=\s*Map\.of\s*\(", src):
			a = split_args(balanced(src, m.end() - 1))
			for i in range(0, len(a) - 1, 2):
				k = self.eval_num(a[i])
				if k is not None:
					self.maps[m.group(1)][int(k)] = True
		for m in re.finditer(r"(\w+)\s*=\s*Map\.ofEntries\s*\(", src):
			for e in re.finditer(r"(?:Map\.)?entry\(\s*([^,()]+?)\s*,", balanced(src, m.end() - 1)):
				k = self.eval_num(e.group(1))
				if k is not None:
					self.maps[m.group(1)][int(k)] = True
		for m in re.finditer(r"(\w+)\s*=\s*(?:Set\.of|List\.of|Arrays\.asList)\s*\(([^;]*?)\)\s*;", src):
			vals = [self.eval_num(a) for a in split_args(m.group(2))]
			if vals and all(v is not None for v in vals):
				self.arrays[m.group(1)] = [int(v) for v in vals]

	def resolve_ints(self, argstr, ctx):
		out = []
		for a in split_args(argstr):
			a = a.strip()
			v = self.eval_num(a)
			if v is not None:
				out.append(int(v))
				continue
			m = re.fullmatch(r"(\w+)\.(keySet|values)\(\)", a)
			if m and m.group(1) in self.maps:
				out.extend(self.maps[m.group(1)].keys())
				continue
			if a in self.arrays:
				out.extend(self.arrays[a])
				continue
			m = re.fullmatch(r"new\s+int\s*\[\]\s*\{(.*)\}", a, re.S)
			if m:
				vals = [self.eval_num(x) for x in split_args(m.group(1))]
				if all(x is not None for x in vals):
					out.extend(int(x) for x in vals)
					continue
			self.unresolved.append("%s(%s)" % (ctx, a[:40]))
		return out

	# --- main
	def parse(self):
		src = self.src
		self.collect_constants()
		sm = re.search(r"super\(\s*(-?\d+|\w+)\s*,\s*\"([^\"]*)\"", src)
		qid = self.eval_num(sm.group(1)) if sm else None
		if qid is None:
			m = re.match(r"Q(\d+)_", self.qdir)
			qid = int(m.group(1)) if m else None
		name = sm.group(2) if sm else None
		if not name:
			m = re.match(r"Q\d+_(\w+)", self.qdir)
			name = re.sub(r"(?<!^)([A-Z])", r" \1", m.group(1)) if m else self.qdir

		def gather(call):
			ids = []
			for _s, args in find_calls(src, call):
				ids.extend(self.resolve_ints(args, call))
			return sorted(set(ids))

		saga = "extends AbstractSagaQuest" in src
		if saga:
			# AbstractSagaQuest: addStartNpc(_npc[0]), addTalkId(_npc), addKillId(_mob), registerQuestItems(_items) - checked in AbstractSagaQuest.java
			npcs = self.arrays.get("_npc", [])
			start = npcs[:1]
			talk = sorted(set(npcs))
			kill = sorted(set(self.arrays.get("_mob", [])))
			attack = []
			qitems = sorted(set(i for i in self.arrays.get("_items", []) if i))
		else:
			start = gather("addStartNpc")
			talk = gather("addTalkId")
			kill = gather("addKillId")
			attack = gather("addAttackId")
			qitems = gather("registerQuestItems")

		q = {"id": qid, "name": name, "script": "scripts/quests/%s" % self.qdir, "start_npcs": start, "talk_npcs": [t for t in talk if t not in start],
			"kill_npcs": kill, "attack_npcs": attack, "quest_items": qitems}
		if saga:
			q["saga"] = True
			prev = self.arrays.get("_prevClass", [])
			new = self.arrays.get("_classId", [])
			q["classes"] = [{"enum": CLASS_BY_ID.get(c, (None,))[0], "id": c} for c in prev]
			q["class_change"] = {"from": prev, "to": new}

		# level
		lvl_min = self.consts.get("MIN_LEVEL", self.consts.get("MIN_LVL"))
		lvl_max = self.consts.get("MAX_LEVEL", self.consts.get("MAX_LVL"))
		if lvl_min is None:
			m = re.search(r"getLevel\(\)\s*(<|>=)\s*(\w+)", src)
			if m:
				lvl_min = self.eval_num(m.group(2))
		if lvl_max is None:
			m = re.search(r"getLevel\(\)\s*(>|<=)\s*(\w+)", src)
			if m and m.group(1) == ">":
				v = self.eval_num(m.group(2))
				lvl_max = v if v is not None and (lvl_min is None or v >= lvl_min) else None
			elif m:
				lvl_max = self.eval_num(m.group(2))
		q["min_level"] = lvl_min
		q["max_level"] = lvl_max

		# race / class
		race_ne = sorted(set(re.findall(r"getRace\(\)\s*!=\s*Race\.(\w+)", src)))
		race_eq = sorted(set(re.findall(r"getRace\(\)\s*==\s*Race\.(\w+)", src)))
		cls_ne = sorted(set(re.findall(r"getPlayerClass\(\)\s*!=\s*PlayerClass\.(\w+)", src)))
		cls_eq = sorted(set(re.findall(r"getPlayerClass\(\)\s*==\s*PlayerClass\.(\w+)", src)))
		if race_ne:
			q["races"] = race_ne
		if cls_ne:
			q["classes"] = [{"enum": c, "id": PLAYER_CLASS.get(c, (None,))[0]} for c in cls_ne]
		if re.search(r"isMageClass\(\)|getPlayerClass\(\)\.isMage\(\)", src):
			q.setdefault("unresolved", []).append("mage_or_fighter_check")
		if race_eq:
			q.setdefault("unresolved", []).append("race_eq_check:%s" % ",".join(race_eq))
		if cls_eq:
			q.setdefault("unresolved", []).append("class_eq_check:%s" % ",".join(cls_eq))
		if re.search(r"getPlayerClass\(\)\.level\(\)", src):
			q["class_tier_check"] = True

		# repeatable
		one_time = re.search(r"exitQuest\(\s*(false|QuestType\.ONE_TIME)", src)
		repeat = re.search(r"exitQuest\(\s*(true|QuestType\.REPEATABLE|QuestType\.DAILY)", src)
		q["repeatable"] = False if one_time else (True if repeat else None)
		if re.search(r"QuestType\.DAILY", src):
			q["daily"] = True

		# rewards
		rewards = {"adena": 0, "exp": 0, "sp": 0, "items": []}
		reward_items = {}

		def add_item(iid, cnt):
			if iid == ADENA_ID:
				rewards["adena"] = max(rewards["adena"], cnt or 0)
				return
			if iid in qitems:
				return
			prev = reward_items.get(iid)
			if prev is None or (cnt or 0) > prev:
				reward_items[iid] = cnt or 1

		for call in ("giveItems", "rewardItems"):
			for _s, args in find_calls(src, call):
				a = split_args(args)
				if len(a) >= 3:
					cnts = self.item_refs(a[2])
					cnt = max(cnts) if cnts else None
					for iid in self.item_refs(a[1]):
						add_item(iid, cnt)
				elif len(a) == 2 and a[1] in self.holders:
					iid, cnt = self.holders[a[1]]
					add_item(iid, int(cnt) if cnt is not None else None)
		for _s, args in find_calls(src, "giveAdena"):
			a = split_args(args)
			if len(a) >= 2:
				vals = self.item_refs(a[1])
				if vals:
					rewards["adena"] = max(rewards["adena"], max(vals))
		for _s, args in find_calls(src, "addExpAndSp"):
			a = split_args(args)
			if len(a) >= 3:
				xp, sp = self.eval_num(a[1]), self.eval_num(a[2])
				if xp is not None:
					rewards["exp"] = max(rewards["exp"], int(xp))
				if sp is not None:
					rewards["sp"] = max(rewards["sp"], int(sp))
		rewards["items"] = [{"id": k, "count": v} for k, v in sorted(reward_items.items())]
		q["rewards"] = rewards

		# objectives: quest item counts and random drops from kills
		collect = {}
		for m in re.finditer(r"getQuestItemsCount\(\s*[\w.()]+\s*,\s*(\w+)\s*\)\s*(>=|>|==|<|<=)\s*(\w+)", src):
			iid, op, n = self.eval_num(m.group(1)), m.group(2), self.eval_num(m.group(3))
			if iid is None or n is None:
				continue
			need = int(n) + 1 if op == ">" else int(n)
			if need <= 0:
				continue
			iid = int(iid)
			collect[iid] = max(collect.get(iid, 0), need)
		random_drops = {}
		for _s, args in find_calls(src, "giveItemRandomly"):
			a = split_args(args)
			if len(a) == 6:
				iid, limit, ch = a[1], a[3], a[4]
			elif len(a) == 7:
				iid, limit, ch = a[2], a[4], a[5]
			elif len(a) == 8:
				iid, limit, ch = a[2], a[5], a[6]
			else:
				continue
			iv, lv, cv = self.eval_num(iid), self.eval_num(limit), self.eval_num(ch)
			if iv is None:
				continue
			random_drops[int(iv)] = {"limit": int(lv) if isinstance(lv, (int, float)) else None, "chance": cv if isinstance(cv, (int, float)) else None}
			if isinstance(lv, (int, float)) and lv > 0:
				collect[int(iv)] = max(collect.get(int(iv), 0), int(lv))
		# items handed out in onKill: these are what killing the kill_npcs produces
		kill_body = self.method_body("onKill") if kill else ""
		kill_items = set()
		for call in ("giveItems", "giveItemRandomly", "rewardItems"):
			for _s, args in find_calls(kill_body, call):
				a = split_args(args)
				idx = 2 if call == "giveItemRandomly" and len(a) >= 7 else 1
				if len(a) > idx:
					kill_items.update(i for i in self.item_refs(a[idx]) if i in qitems)
		case_map = self.kill_item_map(kill_body, qitems) if kill_body else {}
		for mname in set(re.findall(r"(\w+)\.get\(\s*npc\.getId\(\)\s*\)", kill_body)):
			for npc_id, val in self.maps.get(mname, {}).items():
				if not isinstance(val, str):
					continue
				for tok in re.findall(r"[A-Za-z_]\w*|\d+", val):
					v = self.eval_num(tok)
					if isinstance(v, int) and v in qitems:
						kill_items.add(v)
						case_map.setdefault(v, set()).add(npc_id)
		mapping_unresolved = False
		col = []
		for iid in sorted(set(collect) | set(random_drops) | kill_items):
			if qitems and iid not in qitems:
				continue
			c = {"item": iid, "count": collect.get(iid)}
			if iid in random_drops and random_drops[iid]["chance"] is not None:
				c["drop_chance"] = random_drops[iid]["chance"]
			if iid in kill_items:
				if case_map.get(iid):
					c["from_npcs"] = sorted(n for n in case_map[iid] if n in kill)
				elif not case_map:
					c["from_npcs"] = kill  # no per-npc branching: every kill target can give it
				else:
					mapping_unresolved = True
			col.append(c)
		q["collect"] = col
		conds = [int(v) for v in re.findall(r"setCond\(\s*(\d+)", src)] + [int(v) for v in re.findall(r"isCond\(\s*(\d+)", src)]
		q["cond_max"] = max(conds) if conds else None

		# description: html page that offers the quest (links to the event that calls startQuest)
		events = set()
		for m in re.finditer(r"startQuest\(\)", src):
			window = src[max(0, m.start() - 500):m.start()]
			events.update(re.findall(r"\"([\w\-.]+)\"", window))
		desc_file = None
		for fname in sorted(self.htmls):
			h = self.htmls[fname]
			if any(("Quest %s %s" % (self.qdir, ev)) in h or ('"%s"' % ev) in h and "bypass" in h for ev in events):
				desc_file = fname
				break
		if desc_file is None and start:
			cands = sorted(f for f in self.htmls if f.startswith(str(start[0])))
			if cands:
				desc_file = max(cands[:3], key=lambda f: len(self.htmls[f]))
		if desc_file:
			txt = html_to_text(self.htmls[desc_file])
			q["description"] = txt[:800]
			q["description_src"] = "%s/%s" % (q["script"], desc_file)

		# flags for manual completion
		un = q.setdefault("unresolved", [])
		if not start:
			un.append("no_start_npc")
		if lvl_min is None:
			un.append("no_min_level")
		if kill and not kill_items and not q.get("saga"):
			un.append("kill_without_item")  # kills advance cond / memo directly: count must be set manually
		if mapping_unresolved:
			un.append("kill_to_item_mapping")
		if not (rewards["adena"] or rewards["exp"] or rewards["sp"] or rewards["items"]):
			un.append("no_rewards_found")
		if q["repeatable"] is None:
			un.append("repeatability_unknown")
		if q["cond_max"] and q["cond_max"] > 2:
			un.append("multi_step_order")
		if re.search(r"\baddSpawn\(", src):
			un.append("spawns_npcs")
		if self.unresolved:
			un.append("unresolved_args:%s" % ";".join(sorted(set(self.unresolved))[:5]))
		if not un:
			q.pop("unresolved")
		q["_all_npc_ids"] = sorted(set(start + talk + kill + attack))
		return q
