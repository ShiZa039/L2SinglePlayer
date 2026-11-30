# -*- coding: utf-8 -*-
"""
Core 18.11 «живые разговоры»: собирает kb/bio_library.json из bio_lib_races.py и bio_lib_common.py и проверяет разметку.
Запуск: python kb\\tools\\gen_bio_library.py   (сборка 09 копирует kb\\*.json на сервер; //aibot reload перечитывает).
Разметка: [м|ж] — пол бота, (м|ж) — пол брата / сестры (только в SIBLING_FATE), {...} — подстановки кода.
"""
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bio_lib_common as C  # noqa: E402
import bio_lib_races as R  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, 'bio_library.json')
RACES = ["HUMAN", "ELF", "DARK_ELF", "ORC", "DWARF"]
PLACEHOLDERS = {"home_in", "town_in", "god", "god_dat", "father", "mother", "grand", "teacher", "friend", "lost", "name"}
# Sections whose (m|f) markup is the gender of another person: sibling fates, losses / goals with {lost}.
ROUND_OK = ("sibling_fate", "losses", "goals")

errors = []


def check(text, where, allow_round=False):
    depth = 0
    for i, ch in enumerate(text):
        if ch == '[':
            if depth:
                errors.append(f"{where}: nested [ at {i}: {text[:80]}")
            depth = 1
            j = text.find(']', i)
            if (j < 0) or ('|' not in text[i:j]):
                errors.append(f"{where}: [ without | or ] : {text[i:i + 40]}")
        elif ch == ']':
            if not depth:
                errors.append(f"{where}: stray ] : {text[max(0, i - 30):i + 5]}")
            depth = 0
    if depth:
        errors.append(f"{where}: unclosed [ : {text[:80]}")
    if not allow_round and re.search(r'\([^()]*\|[^()]*\)', text):
        errors.append(f"{where}: (m|f) markup outside sibling fates: {text[:80]}")
    for ph in re.findall(r'\{([a-z_]+)\}', text):
        if ph not in PLACEHOLDERS:
            errors.append(f"{where}: unknown placeholder {{{ph}}}")


def walk(obj, where, allow_round=False):
    if isinstance(obj, str):
        check(obj, where, allow_round)
    elif isinstance(obj, list):
        for i, x in enumerate(obj):
            walk(x, f"{where}[{i}]", allow_round)
    elif isinstance(obj, dict):
        for k, v in obj.items():
            if k in ("id", "place", "in", "town", "lean", "shift", "tf", "ff"):
                continue
            walk(v, f"{where}.{k}", allow_round)


lib = {
    "_meta": {
        "generator": "kb/tools/gen_bio_library.py (Core 18.11, written by Claude 2026-11-18)",
        "note": "Building blocks of the bots' dossiers (AiDossier): every bot gets a unique 2-3 page biography assembled from the rarest pieces among the living bots. Markup: [male|female] of the bot, (male|female) of a sibling, {placeholders} filled by code.",
    },
    "gods": R.GODS,
    "gods_dat": R.GODS_DAT,
    "towns_in": R.TOWNS_IN,
    "names": R.NAMES,
    "origins": R.ORIGINS,
    "childhood": R.CHILDHOOD,
    "father": R.FATHER,
    "mother": R.MOTHER,
    "father_fate": R.FATHER_FATE,
    "mother_fate": R.MOTHER_FATE,
    "grand": R.GRAND,
    "sibling_fate": R.SIBLING_FATE,
    "faith": R.FAITH,
    "teachers": C.TEACHERS,
    "friendship": C.FRIENDSHIP,
    "losses": C.LOSSES,
    "goals": C.GOALS,
    "dreams": C.DREAMS,
    "fears": C.FEARS,
    "secrets": C.SECRETS,
    "habits": C.HABITS,
    "likes": C.LIKES,
    "dislikes": C.DISLIKES,
    "views": C.VIEWS,
}

for key, val in lib.items():
    if key in ("_meta", "names", "gods", "gods_dat", "towns_in"):
        continue
    walk(val, key, allow_round=(key in ROUND_OK))
for race in RACES:
    for key in ("origins", "childhood", "father", "mother", "grand", "faith", "views", "names"):
        if race not in lib[key]:
            errors.append(f"{key}: no {race}")
for g in C.GOALS:
    for k, v in g["shift"].items():
        if k not in ("aggression", "greed", "sociability", "bravery", "honor", "curiosity") or abs(v) > 0.1:
            errors.append(f"goal {g['id']}: bad shift {k}={v}")

if errors:
    print("\n".join(errors))
    sys.exit(1)
with open(OUT, 'w', encoding='utf-8') as f:
    json.dump(lib, f, ensure_ascii=False, indent=1)
count = sum(len(v) if isinstance(v, list) else sum(len(x) if isinstance(x, list) else 1 for x in v.values()) for k, v in lib.items() if k not in ("_meta", "gods", "gods_dat", "towns_in"))
print(f"bio_library.json: {count} pieces, {os.path.getsize(OUT)} bytes")
