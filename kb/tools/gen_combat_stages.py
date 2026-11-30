"""Per-class combat skill stages from the datapack KB (skill_learn.json + skills.json).

For every 3rd-profession line (base -> 1st -> 2nd -> 3rd) prints, by level bracket, the combat skills that become
available and the ones that become obsolete (max magic level of the skill the line can learn < bracket start - GAP).
Usage: python stage_table.py <kb dir> <out.md> [out.json]
"""
import json
import sys

GAP = 10  # a debuff / nuke whose magic level is this far below the target's level stops landing / hitting
BRACKETS = [(1, 19), (20, 39), (40, 51), (52, 61), (62, 75), (76, 80)]
COMBAT_CATS = {"phys_attack", "magic_attack", "debuff", "heal", "utility", "toggle", "summon", "resurrect"}
SELF_BUFF_EFFECTS = {"Invincible", "ImmobileBuff", "Escape", "FakeDeath", "SilentMove"}
SELF_BUFF_NAMES = {
    "Dash", "Sprint", "Ultimate Defense", "Ultimate Evasion", "Rage", "Frenzy", "Guts", "Zealot", "Lionheart",
    "Vicious Stance", "Accuracy", "Riposte Stance", "Sonic Focus", "Focused Force", "War Cry", "Battle Roar",
    "Fortitude", "Vengeance", "Iron Will", "Snipe", "Rapid Shot", "Hawk Eye", "Final Fortress", "Final Frenzy",
    "Arcane Power", "Invocation", "Body to Mind", "Spirit Barrier", "Shield Fortress", "Holy Blessing",
    "Totem Spirit Puma", "Totem Spirit Ogre", "Totem Spirit Rabbit", "Totem Spirit Bison", "Totem Spirit Hawk",
    "Veil", "Switch", "Trick", "Mirage", "Shadow Step", "Fake Death", "Return", "Party Recall", "Blessed Body",
    "Transfer Pain", "Celestial Shield", "Thrill Fight", "Revival", "Braveheart", "Blazing Skin", "Freezing Skin",
    "Arcana Power", "Mana Gain", "Silent Move", "Stealth", "Evade Shot", "Counter Critical", "Spell Turning",
    "Mystic Immunity", "Touch of Life", "Lightning Barrier",
}
SKIP_NAMES = {"Common Craft", "Create Item", "Lucky", "Expertise D", "Expertise C", "Expertise B", "Expertise A",
              "Expertise S", "Spoil", "Sweeper", "Fishing", "Pumping", "Reeling", "Crystallize", "Create Common Item"}


def load(kb):
    learn = json.load(open(f"{kb}/skill_learn.json", encoding="utf-8"))["classes"]
    skills = {s["id"]: s for s in json.load(open(f"{kb}/skills.json", encoding="utf-8"))["skills"]}
    return {c["class"]: c for c in learn}, skills


def line(classes, cid):
    out = []
    c = classes.get(cid)
    while c is not None:
        out.append(c)
        c = classes.get(c["parent"]) if c.get("parent") is not None else None
    return list(reversed(out))


def combat(s):
    if s is None or s["name"] in SKIP_NAMES:
        return False
    if s["cat"] in COMBAT_CATS:
        return s["cat"] != "utility" or s["target"] in ("ONE", "ENEMY_SUMMON", "SELF", "AURA", "AREA", "PARTY")
    if s["cat"] == "buff" and s["target"] == "SELF":
        return s["name"] in SELF_BUFF_NAMES or bool(SELF_BUFF_EFFECTS & set(s["effects"]))
    return False


def mlvl_at(s, lvl):
    best = 0
    for L in s["levels"]:
        if L.get("lvl", 0) <= lvl and L.get("mlvl"):
            best = max(best, L["mlvl"])
    return best


def kind(s):
    e = set(s["effects"])
    if s["cat"] == "heal" or "Heal" in e or "HealPercent" in e or "HealOverTime" in e:
        return "лечение"
    if s["cat"] == "resurrect" or "Resurrection" in e:
        return "рес"
    if s["cat"] == "summon":
        return "призыв"
    if s["target"] == "SELF" and s["cat"] in ("buff", "debuff", "utility"):
        return "селф"
    if e & {"Sleep"}:
        return "сон"
    if e & {"Root"}:
        return "корни"
    if e & {"Stun"} and s["cat"] != "phys_attack":
        return "стан"
    if e & {"Paralyze", "Petrification"}:
        return "паралич"
    if e & {"Fear", "RunAway"}:
        return "страх"
    if e & {"Mute", "PhysicalMute"}:
        return "молчание"
    if e & {"DispelByCategory", "DispelBySlot", "DispelBySlotProbability"}:
        return "снятие бафов"
    if e & {"MagicalDamageMp", "ManaDamOverTime"} and not e & {"MagicalDamage"}:
        return "сжечь МП"
    if s["cat"] in ("phys_attack", "magic_attack"):
        tag = "АоЕ" if s["target"] in ("AURA", "AREA", "FRONT_AREA", "GROUND", "AREA_CORPSE_MOB") else "урон"
        if "Stun" in e:
            tag += "+стан"
        if "Debuff" in e:
            tag += "+замедл."
        if "HpDrain" in e:
            tag += "+дрейн"
        if "Lethal" in e or "FatalBlow" in e or "Backstab" in e:
            tag += " (крит/летал)"
        return tag
    if s["cat"] == "debuff":
        return "дебаф" if "DamOverTime" not in e else "ДоТ"
    if s["cat"] == "toggle":
        return "тоггл"
    if s["cat"] == "utility":
        return "утилита"
    return "селф"


def build(classes, skills, cid):
    chain = line(classes, cid)
    first = {}  # skill id -> first level it can be learned on this line
    maxlv = {}  # skill id -> max skill level on this line
    for c in chain:
        for r in c["skills"]:
            sid = r["skill"]
            if sid not in first or r["min_level"] < first[sid]:
                first[sid] = r["min_level"]
            maxlv[sid] = max(maxlv.get(sid, 0), r["lvl"])
    rows = []
    for lo, hi in BRACKETS:
        new, old = [], []
        for sid, lv in sorted(first.items(), key=lambda x: (x[1], x[0])):
            s = skills.get(sid)
            if not combat(s):
                continue
            if lo <= lv <= hi:
                new.append(f"{s['name']} ({kind(s)}, {lv})")
            # Obsolete at the bracket start: its best magic level on this line is GAP+ below the bracket start.
            # Physical damage does not depend on the magic level (the power rule judges it) - only its stun / slow does.
            phys_effect = s["cat"] == "phys_attack" and bool({"Stun", "Debuff"} & set(s["effects"]))
            if lv < lo and (s["cat"] in ("magic_attack", "debuff") or phys_effect):
                ml = mlvl_at(s, maxlv[sid])
                if ml and ml < lo - GAP:
                    prev_lo = max(b[0] for b in BRACKETS if b[0] < lo)
                    if ml >= prev_lo - GAP:  # only the first bracket where it becomes obsolete
                        tail = "эффект не пройдёт" if phys_effect else f"маг. ур. ≤{ml}"
                        old.append(f"{s['name']} ({tail}, маг. ур. ≤{ml})" if phys_effect else f"{s['name']} ({tail})")
        rows.append({"levels": f"{lo}–{hi}", "new": new, "obsolete": old})
    return [c["name"] for c in chain], rows


def main():
    kb, out_md = sys.argv[1], sys.argv[2]
    out_json = sys.argv[3] if len(sys.argv) > 3 else None
    classes, skills = load(kb)
    finals = [cid for cid, c in classes.items() if c.get("tier") in (3, 4) or cid == 104]
    data = {}
    md = ["# Скиллы боя по этапам (из датапака)", "",
          f"Устарело — урон/дебаф, чей лучший маг. уровень на линии ниже начала этапа на {GAP}+ (по цели своего уровня почти не проходит).", ""]
    for cid in sorted(finals):
        names, rows = build(classes, skills, cid)
        data[cid] = {"line": names, "stages": rows}
        md.append(f"## {' → '.join(names)}")
        md.append("")
        md.append("| Уровни | Новое в бою | Устарело |")
        md.append("|---|---|---|")
        for r in rows:
            md.append(f"| {r['levels']} | {'; '.join(r['new']) or '—'} | {'; '.join(r['obsolete']) or '—'} |")
        md.append("")
    open(out_md, "w", encoding="utf-8").write("\n".join(md))
    if out_json:
        json.dump(data, open(out_json, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print(len(finals), "lines")


if __name__ == "__main__":
    main()
