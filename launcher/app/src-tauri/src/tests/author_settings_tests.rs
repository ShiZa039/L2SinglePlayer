// The settings of the bots on the screen of the launcher (ADR-0100, package 2).
// The guard: the table of author_settings.rs against the module (AiConsole.SETTINGS / TABS, the lines of AiLife.readConfig) and the
// words of the page, and what the launcher counts on in AiConsole and AiMap. A key of the author without a row of the table is only a
// warning (printed): the screen shows it as a strange one. Run it alone with
//     cargo test --offline author_settings -- --show-output
// Then: the table merged with the answer of the server, life.ini read as the server reads it, and the protocol of a write on the
// stand-in Windows of start_tests.rs.

use std::collections::{BTreeMap, BTreeSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

use serde_json::{json, Value};

use super::start_tests::{inspector, project, FakeWindows, Scene, MAP_PORT};
use super::TempDir;
use crate::author_settings::{
    from_file, merge, ours, parse_ini, value_fits, Bounds, Group, Kind, Known, Outcome, Rejected, Row, ScreenState, Source, Unit,
    TABLE,
};
use crate::local_http::{Answer, HttpError, Request};
use crate::module_api::{self, ServerSetting};
use crate::pages::LIFE_INI;
use crate::project::Inspector;
use crate::text::FileText;

// ------------------------------------------------------------------------------------------------------------------ the guard

const CONSOLE: &str = include_str!("../../../../../src/aibots/AiConsole.java");
const LIFE: &str = include_str!("../../../../../src/aibots/AiLife.java");
const MAP: &str = include_str!("../../../../../src/aibots/AiMap.java");
const PANEL: &str = include_str!("../../../../../src/aibots/AiPanel.java");
const KARMA: &str = include_str!("../../../../../src/aibots/AiKarma.java");
const RU: &str = include_str!("../../../src/i18n/ru.ts");
const EN: &str = include_str!("../../../src/i18n/en.ts");

/// The texts the guard reads; a corruption test changes one of them.
#[derive(Clone)]
struct Sources {
    console: String,
    life: String,
    map: String,
    panel: String,
    karma: String,
    ru: String,
    en: String,
}

impl Sources {
    fn real() -> Self {
        Self {
            console: CONSOLE.to_string(),
            life: LIFE.to_string(),
            map: MAP.to_string(),
            panel: PANEL.to_string(),
            karma: KARMA.to_string(),
            ru: RU.to_string(),
            en: EN.to_string(),
        }
    }

    fn of(&self, file: Source) -> &str {
        match file {
            Source::Life => &self.life,
            Source::Console => &self.console,
            Source::Panel => &self.panel,
            Source::Karma => &self.karma,
        }
    }

    /// One change that must be there, so that a corruption test does not pass by changing nothing.
    fn with(mut self, pick: impl Fn(&mut Self) -> &mut String, from: &str, to: &str) -> Self {
        let text = pick(&mut self);
        assert!(text.contains(from), "the corruption finds nothing to change: {from}");
        *text = text.replacen(from, to, 1);
        self
    }
}

/// The text between two lines of a file; empty if they are not there.
fn block<'a>(text: &'a str, begin: &str, end: &str) -> &'a str {
    let Some(start) = text.find(begin) else {
        return "";
    };
    let rest = &text[start + begin.len()..];
    rest.find(end).map_or("", |stop| &rest[..stop])
}

/// The strings of a Java `List.of("a", "b")`, given the text between its brackets.
fn java_strings(list: &str) -> Vec<String> {
    list.split(',').map(|piece| piece.trim().trim_matches('"').to_string()).filter(|piece| !piece.is_empty()).collect()
}

/// One line of a table of AiConsole that puts keys into the map `map`: the keys and the value given to all of them. The forms the
/// author writes: `m.put("Key", V);`, `List.of("A", "B").forEach(key -> m.put(key, V));` and
/// `AiLife.MIX_GROUPS.forEach(group -> m.put(AiLife.MIX_KEY + group, V));`. None - another form.
fn put_line(line: &str, map: &str, life: &str) -> Option<(Vec<String>, String)> {
    let value = |rest: &str, end: &str| rest.split_once(end).map(|(value, _)| value.trim().to_string());
    if let Some(rest) = line.strip_prefix(&format!("{map}.put(\"")) {
        let (key, rest) = rest.split_once("\", ")?;
        return Some((vec![key.to_string()], value(rest, ");")?));
    }
    if let Some(rest) = line.strip_prefix("List.of(") {
        let (keys, rest) = rest.split_once(").forEach(key -> ")?;
        return Some((java_strings(keys), value(rest.strip_prefix(&format!("{map}.put(key, "))?, "));")?));
    }
    let rest = line.strip_prefix(&format!("AiLife.MIX_GROUPS.forEach(group -> {map}.put(AiLife.MIX_KEY + group, "))?;
    let prefix = block(life, "static final String MIX_KEY = \"", "\";");
    let groups = java_strings(block(life, "static final List<String> MIX_GROUPS = List.of(", ");"));
    let keys = groups.iter().map(|group| format!("{prefix}{group}")).collect();
    (!prefix.is_empty() && !groups.is_empty()).then_some((keys, value(rest, "));")?))
}

/// The table of AiConsole between two lines: (key, value) in its order; a line that puts in a form nobody here reads is a pair with an
/// empty key and the line itself, so that the guard names it.
fn author_table(sources: &Sources, begin: &str, end: &str, map: &str) -> Vec<(String, String)> {
    let mut out = Vec::new();
    for line in block(&sources.console, begin, end).lines().map(str::trim).filter(|line| !line.starts_with("//")) {
        match put_line(line, map, &sources.life) {
            Some((keys, value)) => out.extend(keys.into_iter().map(|key| (key, value.clone()))),
            None if line.contains(&format!("{map}.put")) => out.push((String::new(), line.to_string())),
            None => {}
        }
    }
    out
}

/// AiConsole.SETTINGS: key -> kind in lower case, in the order of the file.
fn author_settings(sources: &Sources) -> Vec<(String, String)> {
    let table = author_table(sources, "static final Map<String, Kind> SETTINGS;", "SETTINGS = Collections.unmodifiableMap(m);", "m");
    let kind = |value: String| value.strip_prefix("Kind.").map(str::to_lowercase).unwrap_or(value);
    table.into_iter().map(|(key, value)| (key, kind(value))).collect()
}

/// AiConsole.TABS: key -> the value of its TAB_* constant.
fn author_tabs(sources: &Sources) -> BTreeMap<String, String> {
    let table = author_table(sources, "static final Map<String, String> TABS;", "TABS = Collections.unmodifiableMap(t);", "t");
    let value_of = |name: &str| block(&sources.console, &format!("static final String {name} = \""), "\";").to_string();
    table.into_iter().map(|(key, name)| if key.is_empty() { (key, name) } else { (key, value_of(&name)) }).collect()
}

/// The keys "setting.*" of a word file.
fn setting_words(words: &str) -> BTreeSet<String> {
    let keys = words.lines().filter_map(|line| line.trim().strip_prefix('"')).filter_map(|line| line.split_once("\":"));
    keys.map(|(key, _)| key).filter(|key| key.starts_with("setting.")).map(str::to_string).collect()
}

/// "1880", "0.5".
fn number(value: f64) -> String {
    if value.fract() == 0.0 {
        format!("{}", value as i64)
    } else {
        format!("{value}")
    }
}

/// The bounds, the integer cut and the unit of a row agree with the lines of the module it names.
fn bounds_fit(known: &Known) -> Result<(), String> {
    let life: String = known.from.iter().filter(|piece| piece.file == Source::Life).map(|piece| piece.text).collect();
    let others: Vec<&str> = known.from.iter().filter(|piece| piece.file != Source::Life).map(|piece| piece.text).collect();
    let case = format!("case \"{}\" ->", known.key.to_lowercase());
    if !life.contains(&case) {
        return Err(format!("{}: no line {case} among its pieces", known.key));
    }
    if let Some(bounds) = known.bounds {
        let min = number(bounds.min);
        let named_min = others.iter().any(|text| {
            let name = text.strip_prefix("static final int ").and_then(|rest| rest.strip_suffix(&format!(" = {min};")));
            name.is_some_and(|name| life.contains("Math.max(Ai") &&life.contains(&format!(".{name}, ")))
        });
        if !life.contains(&format!("Math.max({min}, ")) && !named_min {
            return Err(format!("{}: the lower bound {min} is not the one of its line", known.key));
        }
        let max_fits = match bounds.max {
            Some(max) if max >= f64::from(i32::MAX) => life.contains("Math.min(Integer.MAX_VALUE, "),
            Some(max) => life.contains(&format!("Math.min({}, ", number(max))),
            None => !life.contains("Math.min("),
        };
        if !max_fits {
            return Err(format!("{}: the upper bound {:?} is not the one of its line", known.key, bounds.max));
        }
        if life.contains("(int)") != bounds.integer {
            return Err(format!("{}: the integer cut is not the one of its line", known.key));
        }
    } else if known.kind == Kind::Number {
        return Err(format!("{}: a number without bounds", known.key));
    }
    let unit_of_line = if life.contains("* 60_000") {
        Some(Unit::Minutes)
    } else if life.contains("* 1000)") {
        Some(Unit::Seconds)
    } else {
        None
    };
    if unit_of_line.is_some_and(|unit| known.unit != Some(unit)) {
        return Err(format!("{}: the unit is not the one of its line", known.key));
    }
    if known.kind == Kind::Bool && !life.contains("equalsIgnoreCase(") {
        return Err(format!("{}: a switch whose line reads no true / false", known.key));
    }
    if known.kind == Kind::Choice {
        let list = known.choices.iter().map(|choice| format!("\"{choice}\"")).collect::<Vec<_>>().join(", ");
        let line = format!("static final List<String> PK_PLAYERS = List.of({list});");
        if !others.contains(&line.as_str()) {
            return Err(format!("{}: the choices are not the ones of AiConsole.PK_PLAYERS", known.key));
        }
    }
    Ok(())
}

/// What the launcher counts on in the module, letter by letter.
fn contract() -> Vec<(&'static str, String)> {
    let console = [
        format!("static final String STATE = \"{}\";", module_api::STATE),
        format!("static final String SETTINGS_PATH = \"{}\";", module_api::SETTINGS),
        format!("static final int VALUE_MAX = {};", module_api::VALUE_MAX),
        "m.put(\"settings\", section(\"settings\", AiConsole::settings));".to_string(),
        "m.put(\"key\", e.getKey());".to_string(),
        "m.put(\"value\", k == null ? \"\" : k.value());".to_string(),
        "m.put(\"note\", k == null ? \"\" : k.note());".to_string(),
        "m.put(\"group\", GROUP);".to_string(),
        "m.put(\"tab\", TABS.get(e.getKey()));".to_string(),
        "m.put(\"kind\", e.getValue().name().toLowerCase(Locale.ROOT));".to_string(),
        "m.put(\"choices\", e.getValue() == Kind.CHOICE ? new ArrayList<Object>(PK_PLAYERS) : null);".to_string(),
        "private static String result(boolean ok, String error)".to_string(),
        "m.put(\"ok\", ok);".to_string(),
        "m.put(\"error\", error);".to_string(),
    ];
    let map = [
        "final String bare = host.endsWith(\":\" + _port) ? host.substring(0, host.length() - (\":\" + _port).length()) : (_port == 80 ? host : \"\");",
        "if (!bare.equals(\"127.0.0.1\") && !bare.equals(\"localhost\"))",
        "if (\"POST\".equalsIgnoreCase(ex.getRequestMethod()) && !\"1\".equals(ex.getRequestHeaders().getFirst(\"X-AiMap\")))",
        "ex.sendResponseHeaders(code, data.length == 0 ? -1 : data.length);",
    ];
    let console = console.into_iter().map(|line| ("AiConsole.java", line));
    console.chain(map.into_iter().map(|line| ("AiMap.java", line.to_string()))).collect()
}

/// (failures, warnings)
fn guard(sources: &Sources) -> (Vec<String>, Vec<String>) {
    let mut failures = Vec::new();
    let mut warnings = Vec::new();
    let settings = author_settings(sources);
    let tabs = author_tabs(sources);
    if settings.is_empty() || tabs.is_empty() {
        failures.push("AiConsole.SETTINGS or TABS is not found".to_string());
    }
    for (key, line) in settings.iter().map(|(key, value)| (key, value)).chain(&tabs) {
        if key.is_empty() {
            failures.push(format!("AiConsole: a line of SETTINGS or TABS in a form the guard does not read: {line}"));
        } else if !settings.iter().any(|(known, _)| known == key) || !tabs.contains_key(key) {
            failures.push(format!("AiConsole: {key} is not in both SETTINGS and TABS"));
        }
    }
    let mut seen = BTreeSet::new();
    for known in TABLE {
        if !seen.insert(known.key.to_lowercase()) {
            failures.push(format!("{}: twice in the table", known.key));
        }
        match settings.iter().find(|(key, _)| key == known.key) {
            None => failures.push(format!("{}: not in AiConsole.SETTINGS", known.key)),
            Some((_, kind)) if kind != known.kind.name() => {
                failures.push(format!("{}: the kind is {kind} in AiConsole, {} here", known.key, known.kind.name()))
            }
            Some(_) => {}
        }
        match tabs.get(known.key) {
            Some(tab) if tab == known.tab.name() => {}
            tab => failures.push(format!("{}: the tab is {tab:?} in AiConsole, {} here", known.key, known.tab.name())),
        }
        if known.from.is_empty() {
            failures.push(format!("{}: no line of the module is named", known.key));
        }
        for piece in known.from {
            if !sources.of(piece.file).contains(piece.text) {
                failures.push(format!("{}: the line is not in the module: {}", known.key, piece.text));
            }
        }
        if let Err(problem) = bounds_fit(known) {
            failures.push(problem);
        }
    }
    for (key, _) in settings.iter().filter(|(key, _)| !key.is_empty()) {
        if !TABLE.iter().any(|known| known.key == key) {
            warnings.push(format!("{key}: a key of AiConsole.SETTINGS without a row of the table - shown as a strange one"));
        }
    }
    let wanted: BTreeSet<String> =
        TABLE.iter().flat_map(|known| ["title", "hint"].map(|part| format!("setting.{}.{part}", known.key))).collect();
    for (name, words) in [("ru.ts", &sources.ru), ("en.ts", &sources.en)] {
        let have = setting_words(words);
        for missing in wanted.difference(&have) {
            failures.push(format!("{name}: no words {missing}"));
        }
        for extra in have.difference(&wanted) {
            failures.push(format!("{name}: words {extra} for a key outside the table"));
        }
    }
    for (file, line) in contract() {
        let text = if file == "AiMap.java" { &sources.map } else { &sources.console };
        if !text.contains(&line) {
            failures.push(format!("{file}: changed: {line}"));
        }
    }
    (failures, warnings)
}

#[test]
fn author_settings_guard() {
    let (failures, warnings) = guard(&Sources::real());
    for warning in &warnings {
        println!("WARNING {warning}");
    }
    println!("author_settings guard: {} keys of the table, {} warnings", TABLE.len(), warnings.len());
    assert!(failures.is_empty(), "{failures:#?}");
    assert_eq!(author_settings(&Sources::real()).len(), 61);
    assert_eq!(TABLE.len(), 41);
}

/// Each corruption: the guard fails and names it.
fn fails(sources: Sources, words: &str) {
    let (failures, _) = guard(&sources);
    assert!(failures.iter().any(|failure| failure.contains(words)), "no failure with {words:?}: {failures:#?}");
}

#[test]
fn author_settings_guard_corruptions() {
    let real = Sources::real;
    // A key of the table is gone from SETTINGS.
    fails(real().with(|s| &mut s.console, "m.put(\"GmShop\", Kind.BOOL);", ""), "GmShop: not in AiConsole.SETTINGS");
    // Another kind.
    fails(real().with(|s| &mut s.console, "m.put(\"CursedAura\", Kind.BOOL);", "m.put(\"CursedAura\", Kind.TEXT);"), "CursedAura: the kind");
    // Another tab.
    fails(real().with(|s| &mut s.console, "t.put(key, TAB_SERVER)", "t.put(key, TAB_AI)"), "SiegeHour: the tab");
    fails(real().with(|s| &mut s.console, "static final String TAB_BOTS = \"bots\";", "static final String TAB_BOTS = \"life\";"), "PkPlayers: the tab");
    // A line in a form the guard does not read, a key on no tab.
    fails(real().with(|s| &mut s.console, "m.put(\"GmShop\", Kind.BOOL);", "m.putIfAbsent(\"GmShop\", Kind.BOOL);"), "a form the guard does not read");
    fails(real().with(|s| &mut s.console, "\"GoalRoads\", \"HumanTargets\"", "\"HumanTargets\""), "GoalRoads is not in both");
    fails(real().with(|s| &mut s.life, "static final String MIX_KEY =", "static final String MIX_PREFIX ="), "a form the guard does not read");
    // Words missing in one language, words for a key outside the table.
    fails(real().with(|s| &mut s.en, "\"setting.GmShop.hint\":", "\"settings.GmShop.hint\":"), "en.ts: no words setting.GmShop.hint");
    fails(real().with(|s| &mut s.ru, "\"setting.PanelWidth.title\":", "\"setting.PanelWidth.name\":"), "ru.ts: no words setting.PanelWidth.title");
    fails(real().with(|s| &mut s.ru, "export const ru = {", "export const ru = {\n\t\"setting.Nope.title\": \"x\","), "ru.ts: words setting.Nope.title");
    // The bounds changed in AiLife.
    fails(real().with(|s| &mut s.life, "Math.max(10, Math.min(600, (int) num(value, 60)))", "Math.max(10, Math.min(900, (int) num(value, 60)))"), "LlmTimeoutSeconds: the line is not in the module");
    fails(real().with(|s| &mut s.panel, "static final int NARROW = 620;", "static final int NARROW = 600;"), "PanelWidth: the line is not in the module");
    fails(real().with(|s| &mut s.karma, "static final int CORE_DEATH_LOSS = 25;", "static final int CORE_DEATH_LOSS = 30;"), "KarmaDeathLossPercent: the line");
    fails(real().with(|s| &mut s.console, "List.of(\"never\", \"grudge\", \"any\")", "List.of(\"never\", \"grudge\", \"any\", \"all\")"), "PkPlayers: the line");
    // The fields of settings() and result(), the paths, the limit of a value.
    fails(real().with(|s| &mut s.console, "m.put(\"note\", k == null", "m.put(\"comment\", k == null"), "changed: m.put(\"note\"");
    fails(real().with(|s| &mut s.console, "m.put(\"kind\", e.getValue()", "m.put(\"type\", e.getValue()"), "changed: m.put(\"kind\"");
    fails(real().with(|s| &mut s.console, "m.put(\"key\", e.getKey());", "m.put(\"name\", e.getKey());"), "changed: m.put(\"key\"");
    fails(real().with(|s| &mut s.console, "m.put(\"value\", k == null", "m.put(\"current\", k == null"), "changed: m.put(\"value\"");
    fails(real().with(|s| &mut s.console, "m.put(\"tab\", TABS.get(", "m.put(\"page\", TABS.get("), "changed: m.put(\"tab\"");
    fails(real().with(|s| &mut s.console, "m.put(\"choices\", e.getValue()", "m.put(\"options\", e.getValue()"), "changed: m.put(\"choices\"");
    fails(real().with(|s| &mut s.console, "new ArrayList<Object>(PK_PLAYERS) : null", "List.of() : null"), "changed: m.put(\"choices\"");
    fails(real().with(|s| &mut s.console, "m.put(\"error\", error);", "m.put(\"message\", error);"), "changed: m.put(\"error\", error);");
    fails(real().with(|s| &mut s.console, "m.put(\"ok\", ok);", "m.put(\"saved\", ok);"), "changed: m.put(\"ok\", ok);");
    fails(real().with(|s| &mut s.console, "m.put(\"settings\", section(", "m.put(\"lifeIni\", section("), "changed: m.put(\"settings\"");
    fails(real().with(|s| &mut s.console, "\"/api/ai/state\";", "\"/api/ai/status\";"), "changed: static final String STATE");
    fails(real().with(|s| &mut s.console, "\"/api/ai/settings\";", "\"/api/ai/setting\";"), "changed: static final String SETTINGS_PATH");
    fails(real().with(|s| &mut s.console, "static final int VALUE_MAX = 200;", "static final int VALUE_MAX = 300;"), "changed: static final int VALUE_MAX");
    // What AiMap asks of a request and how it answers.
    fails(real().with(|s| &mut s.map, "!bare.equals(\"localhost\")", "!bare.equals(\"localhost\") && !bare.isEmpty()"), "AiMap.java: changed: if (!bare");
    fails(real().with(|s| &mut s.map, "getFirst(\"X-AiMap\")", "getFirst(\"X-AiMap-Token\")"), "AiMap.java: changed: if (\"POST\"");
    fails(real().with(|s| &mut s.map, "host.endsWith(\":\" + _port)", "host.equals(\"127.0.0.1:\" + _port)"), "AiMap.java: changed: final String bare");
    fails(real().with(|s| &mut s.map, "ex.sendResponseHeaders(code, data.length == 0 ? -1 : data.length);", "ex.sendResponseHeaders(code, 0);"), "AiMap.java: changed: ex.sendResponseHeaders");
}

/// A row of the table with a change: `bounds_fit` must find it against its own line of AiLife.
fn wrong(key: &str, change: impl FnOnce(&mut Known)) -> Result<(), String> {
    let mut known = *TABLE.iter().find(|known| known.key == key).unwrap();
    assert!(bounds_fit(&known).is_ok(), "{key} is right before the change");
    change(&mut known);
    bounds_fit(&known)
}

fn bounds_of(known: &Known) -> Bounds {
    known.bounds.unwrap()
}

#[test]
fn bounds_fit_catches_a_wrong_row_of_the_table() {
    let caught = |result: Result<(), String>, words: &str| {
        let problem = result.expect_err(words);
        assert!(problem.contains(words), "{problem:?} has no {words:?}");
    };
    // The lower bound: a number of the line and a named one (AiKarma.CORE_DEATH_LOSS, AiPanel.NARROW).
    caught(wrong("LlmTimeoutSeconds", |k| k.bounds = Some(Bounds { min: 5.0, ..bounds_of(k) })), "LlmTimeoutSeconds: the lower bound 5");
    caught(wrong("KarmaDeathLossPercent", |k| k.bounds = Some(Bounds { min: 30.0, ..bounds_of(k) })), "the lower bound 30");
    caught(wrong("PanelWidth", |k| k.bounds = Some(Bounds { min: 600.0, ..bounds_of(k) })), "PanelWidth: the lower bound 600");
    caught(wrong("SupplyHoursMin", |k| k.bounds = Some(Bounds { min: 1.0, ..bounds_of(k) })), "the lower bound 1");
    // The upper bound: another number, none where the line has one, one where it has none, Integer.MAX_VALUE.
    caught(wrong("LlmTimeoutSeconds", |k| k.bounds = Some(Bounds { max: Some(900.0), ..bounds_of(k) })), "LlmTimeoutSeconds: the upper bound");
    caught(wrong("SiegeHour", |k| k.bounds = Some(Bounds { max: None, ..bounds_of(k) })), "SiegeHour: the upper bound");
    caught(wrong("StrategyMinutes", |k| k.bounds = Some(Bounds { max: Some(600.0), ..bounds_of(k) })), "StrategyMinutes: the upper bound");
    caught(wrong("ProfessionFee1", |k| k.bounds = Some(Bounds { max: Some(1_000_000.0), ..bounds_of(k) })), "ProfessionFee1: the upper bound");
    caught(wrong("SupplyHoursMax", |k| k.bounds = Some(Bounds { max: Some(48.0), ..bounds_of(k) })), "SupplyHoursMax: the upper bound");
    // The integer cut, both ways.
    caught(wrong("LlmTimeoutSeconds", |k| k.bounds = Some(Bounds { integer: false, ..bounds_of(k) })), "LlmTimeoutSeconds: the integer cut");
    caught(wrong("PkPerHour", |k| k.bounds = Some(Bounds { integer: true, ..bounds_of(k) })), "PkPerHour: the integer cut");
    // The unit of a line that multiplies: minutes and seconds.
    caught(wrong("StrategyMinutes", |k| k.unit = Some(Unit::Seconds)), "StrategyMinutes: the unit");
    caught(wrong("ChronicleMinutes", |k| k.unit = Some(Unit::Hours)), "ChronicleMinutes: the unit");
    caught(wrong("ChatJobQuietSeconds", |k| k.unit = Some(Unit::Minutes)), "ChatJobQuietSeconds: the unit");
    caught(wrong("AmbientTalkMinutes", |k| k.unit = None), "AmbientTalkMinutes: the unit");
    // A number without bounds, a switch of a number line, other choices, another key.
    caught(wrong("SiegeHour", |k| k.bounds = None), "SiegeHour: a number without bounds");
    caught(wrong("SiegeHour", |k| {
        k.kind = Kind::Bool;
        k.bounds = None;
    }), "SiegeHour: a switch whose line");
    caught(wrong("PkPlayers", |k| k.choices = &["never", "any"]), "PkPlayers: the choices");
    caught(wrong("GmShop", |k| k.key = "GmShops"), "GmShops: no line");
}

#[test]
fn a_new_author_key_is_only_a_warning() {
    let sources = Sources::real().with(|s| &mut s.console, "m.put(\"GmShop\", Kind.BOOL);", "m.put(\"GmShop\", Kind.BOOL);\n\t\tm.put(\"NewKey\", Kind.NUMBER);");
    let sources = sources.with(|s| &mut s.console, "List.of(\"GmShop\", ", "List.of(\"GmShop\", \"NewKey\", ");
    let (failures, warnings) = guard(&sources);
    assert!(failures.is_empty(), "{failures:#?}");
    assert!(warnings.iter().any(|warning| warning.starts_with("NewKey:")), "{warnings:?}");
}

#[test]
fn the_guard_reads_the_whole_table_of_the_author() {
    let settings = author_settings(&Sources::real());
    let tabs = author_tabs(&Sources::real());
    assert_eq!(settings.iter().find(|(key, _)| key == "PkPlayers").map(|(_, kind)| kind.as_str()), Some("choice"));
    assert_eq!(tabs.get("GmShop").map(String::as_str), Some("server"));
    assert_eq!(tabs.get("GoalRoads").map(String::as_str), Some("bots"));
    assert_eq!(tabs.get("BanterMaxMinutes").map(String::as_str), Some("ai"));
    assert_eq!(tabs.get("MixSpoilers").map(String::as_str), Some("bots"));
    assert_eq!(settings.iter().find(|(key, _)| key == "MobDropInfo").map(|(_, kind)| kind.as_str()), Some("bool"));
    assert_eq!(tabs.len(), settings.len());
    // The groups of the launcher: 11 + 10 + 8 + 12.
    let count = |group: Group| TABLE.iter().filter(|known| known.group == group).count();
    assert_eq!(
        [count(Group::Server), count(Group::BotsLife), count(Group::BotsEconomy), count(Group::Ai), count(Group::Other)],
        [11, 10, 8, 12, 0]
    );
}

// ------------------------------------------------------------------------------------------------------------------ the merge

fn server_row(key: &str, value: &str, kind: &str, tab: &str) -> ServerSetting {
    let choices = if kind == "choice" { vec!["never".to_string(), "grudge".to_string(), "any".to_string()] } else { Vec::new() };
    ServerSetting {
        key: key.to_string(),
        value: value.to_string(),
        note: format!("# the comment of {key}"),
        tab: Some(tab.to_string()),
        kind: kind.to_string(),
        choices,
    }
}

fn row<'a>(rows: &'a [Row], key: &str) -> &'a Row {
    rows.iter().find(|row| row.key == key).unwrap_or_else(|| panic!("no row {key}"))
}

#[test]
fn a_key_of_both_sides_gets_the_words_of_the_launcher() {
    let rows = merge(&[server_row("LlmTimeoutSeconds", "60", "number", "ai")]);
    let llm = row(&rows, "LlmTimeoutSeconds");
    assert!(llm.known);
    assert_eq!((llm.kind, llm.group, llm.unit, llm.note.as_deref()), (Kind::Number, Group::Ai, Some(Unit::Seconds), None));
    let bounds = llm.bounds.unwrap();
    assert_eq!((bounds.min, bounds.max, bounds.integer), (10.0, Some(600.0), true));
    assert_eq!(llm.value.as_deref(), Some("60"));
}

#[test]
fn another_kind_or_tab_makes_a_strange_row() {
    let rows = merge(&[server_row("GmShop", "maybe", "text", "server"), server_row("SiegeHour", "20", "number", "bots")]);
    for key in ["GmShop", "SiegeHour"] {
        let strange = row(&rows, key);
        assert!(!strange.known);
        assert_eq!((strange.group, strange.bounds, strange.unit), (Group::Other, None, None));
        assert_eq!(strange.note.as_deref(), Some(format!("# the comment of {key}").as_str()));
    }
    assert_eq!(row(&rows, "GmShop").kind, Kind::Text);
    assert_eq!(row(&rows, "SiegeHour").kind, Kind::Number);
}

#[test]
fn a_key_only_of_the_server_is_shown_by_its_name_and_comment() {
    let rows = merge(&[
        server_row("NewKey", "3", "number", "bots"),
        server_row("NewChoice", "any", "choice", "bots"),
        server_row("NewSlider", "5", "slider", "bots"),
        server_row("NewSwitch", "TRUE", "bool", "ai"),
    ]);
    assert!(rows.iter().all(|row| !row.known && row.group == Group::Other && row.bounds.is_none()));
    assert_eq!(row(&rows, "NewKey").kind, Kind::Number);
    assert_eq!(row(&rows, "NewChoice").choices, ["never", "grudge", "any"]);
    assert_eq!(row(&rows, "NewSlider").kind, Kind::Text);
    assert_eq!(row(&rows, "NewSwitch").switch, Some(true));
    // A choice without choices is typed.
    let mut bare = server_row("Bare", "x", "choice", "bots");
    bare.choices.clear();
    assert_eq!(merge(&[bare])[0].kind, Kind::Text);
}

#[test]
fn a_key_only_of_the_launcher_is_not_shown_on_a_live_world() {
    let rows = merge(&[server_row("GmShop", "true", "bool", "server")]);
    assert_eq!(rows.len(), 1);
    assert!(merge(&[]).is_empty());
}

#[test]
fn the_known_rows_go_in_the_order_of_the_table_the_strange_after_them() {
    let rows = merge(&[
        server_row("Zeta", "1", "text", "ai"),
        server_row("BanterMaxMinutes", "30", "number", "ai"),
        server_row("GmShop", "true", "bool", "server"),
    ]);
    let keys: Vec<_> = rows.iter().map(|row| row.key.as_str()).collect();
    assert_eq!(keys, ["GmShop", "BanterMaxMinutes", "Zeta"]);
}

#[test]
fn an_empty_value_is_a_value() {
    let rows = merge(&[server_row("ChatLaneJobs", "", "text", "ai")]);
    assert_eq!(row(&rows, "ChatLaneJobs").value.as_deref(), Some(""));
    assert!(row(&rows, "ChatLaneJobs").known);
    let file = from_file(&parse_ini("ChatLaneJobs =\r\n"));
    assert_eq!(row(&file, "ChatLaneJobs").value.as_deref(), Some(""));
}

#[test]
fn a_switch_with_a_value_of_its_own() {
    let rows = merge(&[
        server_row("GmShop", "False", "bool", "server"),
        server_row("ClanCrests", "yes", "bool", "server"),
        server_row("CursedAura", "", "bool", "server"),
    ]);
    assert_eq!(row(&rows, "GmShop").switch, Some(false));
    assert_eq!(row(&rows, "ClanCrests").switch, None);
    assert_eq!(row(&rows, "ClanCrests").value.as_deref(), Some("yes"));
    assert_eq!(row(&rows, "CursedAura").switch, None);
    // A number has no switch at all.
    assert_eq!(merge(&[server_row("SiegeHour", "true", "number", "server")])[0].switch, None);
}

// ------------------------------------------------------------------------------------------------------------------ life.ini

#[test]
fn life_ini_as_the_server_reads_it() {
    let text = "\u{FEFF}# PkPlayers = never\r\n  pkplayers =  grudge \r\nGmShop=true\nGMSHOP = false\n\tSiegeHour\t=\t21\t\r\n=7\nnoise\nChatLaneJobs = a=b\r\n#GoalRoads=false\n";
    let values = parse_ini(text);
    assert_eq!(values.get("pkplayers").map(String::as_str), Some("grudge"));
    assert_eq!(values.get("gmshop").map(String::as_str), Some("false"));
    assert_eq!(values.get("siegehour").map(String::as_str), Some("21"));
    assert_eq!(values.get("chatlanejobs").map(String::as_str), Some("a=b"));
    assert_eq!(values.get("goalroads"), None);
    assert_eq!(values.get(""), None);
}

#[test]
fn the_rows_of_a_sleeping_world() {
    let rows = from_file(&parse_ini("GmShop = false\r\nPkPlayers = any\r\nNotOurs = 1\r\nMapPort = 8787\r\n"));
    assert_eq!(rows.len(), TABLE.len());
    assert!(rows.iter().all(|row| row.known));
    assert!(!rows.iter().any(|row| row.key == "NotOurs" || row.key == "MapPort"));
    assert_eq!(row(&rows, "GmShop").switch, Some(false));
    assert_eq!(row(&rows, "PkPlayers").choices, ["never", "grudge", "any"]);
    // Not in the file: no value is made up.
    assert_eq!(row(&rows, "SiegeHour").value, None);
    assert_eq!(row(&rows, "ClanCrests").switch, None);
}

#[test]
fn life_ini_is_read_as_the_server_reads_it_with_its_bom() {
    // AiConsole.parseIni(Files.readString(...)) keeps a BOM: the first key is "\u{FEFF}gmshop", not "gmshop".
    let ini = "\u{FEFF}GmShop = false\r\nMapPort = 8787\r\nPkPlayers = grudge\r\n";
    let (world, _) = make_world(Scene::Nothing, ini);
    let screen = world.inspector.author_settings();
    assert_eq!(screen.state, ScreenState::Asleep);
    assert_eq!(row(&screen.rows, "GmShop").value, None, "the server does not see it, nor does the launcher");
    assert_eq!(row(&screen.rows, "PkPlayers").value.as_deref(), Some("grudge"));
    // A live world: the server sends "" for GmShop - the same as the file, so the server is ours.
    let (world, _) = make_world(Scene::WorksWithPages, ini);
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.editable), (ScreenState::Live, true));
    assert_eq!(row(&screen.rows, "GmShop").value.as_deref(), Some(""));
    // Not UTF-8 (UTF-16 with its BOM): the server reads nothing of it, the launcher - nothing either.
    let (world, _) = make_world(Scene::Nothing, INI);
    let utf16: Vec<u8> = [0xFF, 0xFE].into_iter().chain("GmShop = true\r\n".encode_utf16().flat_map(u16::to_le_bytes)).collect();
    fs::write(world.temp.path().join(LIFE_INI), utf16).unwrap();
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.rows.len()), (ScreenState::Unreadable, 0));
}

#[test]
fn the_server_of_this_folder() {
    let file = FileText::Text("GmShop = true\r\nPkPlayers = grudge\r\n".to_string());
    let server = [server_row("GmShop", "true", "bool", "server"), server_row("SiegeHour", "", "number", "server")];
    assert!(ours(&server, &file));
    let other = [server_row("GmShop", "false", "bool", "server")];
    assert!(!ours(&other, &file));
    assert!(!ours(&server, &FileText::Absent));
    assert!(!ours(&server, &FileText::Unreadable));
}

#[test]
fn a_value_is_one_line() {
    assert!(value_fits(""));
    assert!(value_fits(&"я".repeat(200)));
    assert!(!value_fits(&"я".repeat(201)));
    // Java counts UTF-16: a letter outside the first plane is two.
    assert!(!value_fits(&"𝄞".repeat(101)));
    for bad in ["a\nb", "a\rb", "a\tb", "a\u{0}b", "a\u{85}b"] {
        assert!(!value_fits(bad), "{bad:?}");
    }
}

// ------------------------------------------------------------------------------------------------------------------ the protocol

/// The keys of the stand-in server: (key, kind, tab).
const SERVED: &[(&str, &str, &str)] =
    &[("GmShop", "bool", "server"), ("PkPlayers", "choice", "bots"), ("ChatLaneJobs", "text", "ai"), ("NewKey", "number", "bots")];

const OK_BODY: &str = r#"{"ok":true,"error":null}"#;

fn answer(status: u16, body: &str) -> Result<Answer, HttpError> {
    Ok(Answer { status, body: body.as_bytes().to_vec() })
}

/// The state as AiConsole makes it of a life.ini, with parts the launcher must not take.
fn state_of(text: &str) -> String {
    let values = parse_ini(text);
    let rows: Vec<Value> = SERVED
        .iter()
        .map(|(key, kind, tab)| {
            let choices = if *kind == "choice" { json!(["never", "grudge", "any"]) } else { Value::Null };
            let value = values.get(&key.to_lowercase()).cloned().unwrap_or_default();
            json!({ "key": key, "value": value, "note": "", "group": "Общие", "tab": tab, "kind": kind, "choices": choices })
        })
        .collect();
    json!({ "voice": { "text": "the words of the player" }, "settings": rows }).to_string()
}

/// A game server of this folder: it reads life.ini on every GET and appends the key on a POST, as AiLife.setValue would.
struct Module {
    ini: PathBuf,
    refusal: Mutex<Option<String>>,
}

impl Module {
    fn new(root: &Path) -> Arc<Self> {
        Arc::new(Self { ini: root.join(LIFE_INI), refusal: Mutex::default() })
    }

    fn answer(&self, request: &Request) -> Result<Answer, HttpError> {
        let text = fs::read_to_string(&self.ini).unwrap_or_default();
        if !request.post {
            return answer(200, &state_of(&text));
        }
        let body: Value = serde_json::from_str(request.body.as_deref().unwrap()).unwrap();
        if let Some(refusal) = self.refusal.lock().unwrap().clone() {
            return answer(200, &json!({ "ok": false, "error": refusal }).to_string());
        }
        let line = format!("{} = {}\r\n", body["key"].as_str().unwrap(), body["value"].as_str().unwrap());
        fs::write(&self.ini, text + &line).unwrap();
        answer(200, OK_BODY)
    }
}

struct World {
    temp: TempDir,
    windows: Arc<FakeWindows>,
    inspector: Arc<Inspector>,
}

impl World {
    fn requests(&self) -> Vec<Request> {
        self.windows.requests.lock().unwrap().clone()
    }

    fn posts(&self) -> usize {
        self.requests().iter().filter(|request| request.post).count()
    }

    fn file(&self) -> String {
        fs::read_to_string(self.temp.path().join(LIFE_INI)).unwrap()
    }
}

/// A project whose world lives with its pages on MAP_PORT, and its server answering as `module` says.
fn make_world(scene: Scene, ini: &str) -> (World, Arc<Module>) {
    let temp = project();
    temp.file(LIFE_INI, ini);
    let windows = FakeWindows::new(scene);
    let module = Module::new(temp.path());
    let serving = module.clone();
    windows.api_does(move |request| serving.answer(request));
    let inspector = inspector(&temp, &windows);
    (World { temp, windows, inspector }, module)
}

const INI: &str = "MapPort = 8787\r\nGmShop = true\r\nPkPlayers = grudge\r\nChatLaneJobs =\r\n";

#[test]
fn the_screen_of_a_live_world() {
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.editable, screen.port), (ScreenState::Live, true, Some(MAP_PORT)));
    let keys: Vec<_> = screen.rows.iter().map(|row| row.key.as_str()).collect();
    assert_eq!(keys, ["GmShop", "PkPlayers", "ChatLaneJobs", "NewKey"]);
    assert_eq!(row(&screen.rows, "NewKey").value.as_deref(), Some(""));
    assert!(!row(&screen.rows, "NewKey").known);
    let requests = world.requests();
    assert_eq!(requests, [module_api::read_state(MAP_PORT)]);
    // Nothing of the other parts goes to the page.
    assert!(!serde_json::to_string(&screen).unwrap().contains("player"));
}

#[test]
fn saved() {
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    let answer = world.inspector.set_author_setting("gmshop", "false").unwrap();
    assert_eq!(answer.outcome, Outcome::Saved);
    assert_eq!(answer.settings.state, ScreenState::Live);
    assert_eq!(row(&answer.settings.rows, "GmShop").switch, Some(false));
    // A look first (nothing remembered yet), the write by the server's spelling of the key, the look after it.
    let requests = world.requests();
    assert_eq!(requests.len(), 3);
    assert_eq!(requests[1], module_api::write_setting(MAP_PORT, "GmShop", "false"));
    assert!(world.file().ends_with("GmShop = false\r\n"));
    // Remembered now: the write and the look after it.
    let answer = world.inspector.set_author_setting("PkPlayers", "any").unwrap();
    assert_eq!(answer.outcome, Outcome::Saved);
    assert_eq!(world.requests().len(), 5);
    // An empty value goes as it is.
    let answer = world.inspector.set_author_setting("ChatLaneJobs", "").unwrap();
    assert_eq!(answer.outcome, Outcome::Saved);
    assert_eq!(row(&answer.settings.rows, "ChatLaneJobs").value.as_deref(), Some(""));
}

#[test]
fn a_strange_key_of_the_server_is_written_too() {
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    assert!(world.inspector.set_author_setting("NewKey", "5").is_err(), "unknown before the server named it");
    assert!(world.requests().is_empty());
    world.inspector.author_settings();
    let answer = world.inspector.set_author_setting("newkey", "5").unwrap();
    assert_eq!(answer.outcome, Outcome::Saved);
    assert_eq!(row(&answer.settings.rows, "NewKey").value.as_deref(), Some("5"));
}

#[test]
fn refused() {
    let (world, module) = make_world(Scene::WorksWithPages, INI);
    *module.refusal.lock().unwrap() = Some("нужно число не меньше 0".to_string());
    let before = world.file();
    let answer = world.inspector.set_author_setting("PkPlayers", "all").unwrap();
    assert_eq!(answer.outcome, Outcome::Refused { text: "нужно число не меньше 0".to_string() });
    assert_eq!(answer.settings.state, ScreenState::Live);
    assert_eq!(world.file(), before);
}

#[test]
fn unknown() {
    let posts: [fn() -> Result<Answer, HttpError>; 4] = [
        || Err(HttpError::TimedOut),
        || Err(HttpError::NotHttp),
        || answer(200, "<html>"),
        || answer(500, ""),
    ];
    for post in posts {
        let (world, module) = make_world(Scene::WorksWithPages, INI);
        world.windows.api_does(move |request| if request.post { post() } else { module.answer(request) });
        let answer = world.inspector.set_author_setting("GmShop", "false").unwrap();
        assert_eq!(answer.outcome, Outcome::Unknown);
        // The fresh list is there all the same.
        assert_eq!(answer.settings.state, ScreenState::Live);
        assert_eq!(world.posts(), 1);
    }
}

#[test]
fn closed() {
    // The server is gone between the look and the write.
    let (world, module) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(move |request| if request.post { Err(HttpError::Refused) } else { module.answer(request) });
    assert_eq!(world.inspector.set_author_setting("GmShop", "false").unwrap().outcome, Outcome::Closed);
    // The world sleeps, its pages are silent or taken: nothing goes to the network.
    for (scene, state) in
        [(Scene::Nothing, ScreenState::Asleep), (Scene::Works, ScreenState::Silent), (Scene::PagesTaken, ScreenState::Occupied)]
    {
        let (world, _) = make_world(scene, INI);
        let answer = world.inspector.set_author_setting("GmShop", "false").unwrap();
        assert_eq!((answer.outcome, answer.settings.state, answer.settings.editable), (Outcome::Closed, state, false));
        assert!(world.requests().is_empty());
        assert_eq!(world.file(), INI);
    }
}

#[test]
fn foreign() {
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(|request| if request.post { answer(200, OK_BODY) } else { answer(200, &state_of("GmShop = false\r\n")) });
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.editable), (ScreenState::Foreign, false));
    assert_eq!(row(&screen.rows, "GmShop").switch, Some(false));
    // Looked twice: the file may have been being written.
    assert_eq!(world.requests().len(), 2);
    let answer = world.inspector.set_author_setting("GmShop", "true").unwrap();
    assert_eq!(answer.outcome, Outcome::Foreign);
    assert_eq!(world.posts(), 0);
}

#[test]
fn ours_at_the_second_look() {
    let (world, module) = make_world(Scene::WorksWithPages, INI);
    let looks = Arc::new(Mutex::new(0));
    world.windows.api_does(move |request| {
        let mut count = looks.lock().unwrap();
        *count += 1;
        if *count == 1 { answer(200, &state_of("GmShop = false\r\n")) } else { module.answer(request) }
    });
    assert_eq!(world.inspector.author_settings().state, ScreenState::Live);
    assert_eq!(world.requests().len(), 2);
}

#[test]
fn nothing_unfit_reaches_the_network() {
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    let long = "1".repeat(201);
    for (key, value) in [("Nope", "1"), ("GmShop", "false\r\nGmShop = true"), ("GmShop", "a\tb"), ("GmShop", long.as_str())] {
        assert!(world.inspector.set_author_setting(key, value).is_err(), "{key} {value:?}");
    }
    assert!(world.requests().is_empty());
    // A key of the table the server does not have: looked, not written.
    world.inspector.author_settings();
    assert_eq!(world.inspector.set_author_setting("SiegeHour", "21"), Err(Rejected::NoSuchKey.code().to_string()));
    assert_eq!(world.posts(), 0);
    // The page gets a code, not English words: "author.reason.<code>" in ru.ts / en.ts.
    assert_eq!(world.inspector.set_author_setting("Nope", "1"), Err("notAKey".to_string()));
    assert_eq!(world.inspector.set_author_setting("GmShop", "a\nb"), Err("notOneLine".to_string()));
    for rejected in [Rejected::NotOneLine, Rejected::NotAKey, Rejected::NoSuchKey] {
        let key = format!("\"author.reason.{}\":", rejected.code());
        assert!(RU.contains(&key) && EN.contains(&key), "{key}");
    }
}

#[test]
fn a_connection_not_taken_in_time_sends_nothing_and_is_not_a_closed_world() {
    let (world, module) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(move |request| if request.post { Err(HttpError::NotConnected) } else { module.answer(request) });
    let answer = world.inspector.set_author_setting("GmShop", "false").unwrap();
    assert_eq!((answer.outcome, answer.settings.state), (Outcome::NotSent, ScreenState::Live));
    assert_eq!(world.file(), INI);
    // A look that is not taken in time: no answer, the values of the file.
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(|_| Err(HttpError::NotConnected));
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.failure.as_deref()), (ScreenState::NoAnswer, Some("not connected")));
}

/// What the invented web server answers to every request.
type Reply = fn(&Request) -> Result<Answer, HttpError>;

#[test]
fn the_states_of_a_world_that_does_not_answer() {
    let cases: [(Reply, ScreenState, Option<&str>); 6] = [
        (|_| answer(404, r#"{"error":"not found"}"#), ScreenState::NotServed, Some("http 404")),
        (|_| answer(200, r#"{"voice":{}}"#), ScreenState::NotServed, None),
        (|_| answer(200, r#"{"settings":null}"#), ScreenState::NoSettings, None),
        (|_| Err(HttpError::TimedOut), ScreenState::NoAnswer, Some("timed out")),
        (|_| answer(403, "forbidden: the secret"), ScreenState::NotUnderstood, Some("http 403")),
        (|_| Err(HttpError::TooLarge), ScreenState::NotUnderstood, Some("too large")),
    ];
    for (stub, state, failure) in cases {
        let (world, _) = make_world(Scene::WorksWithPages, INI);
        world.windows.api_does(stub);
        let screen = world.inspector.author_settings();
        assert_eq!((screen.state, screen.editable, screen.failure.as_deref()), (state, false, failure));
        // The values of the file of this folder, to read.
        assert_eq!(screen.rows.len(), TABLE.len());
        assert_eq!(row(&screen.rows, "GmShop").switch, Some(true));
        assert!(!serde_json::to_string(&screen).unwrap().contains("secret"));
        assert_eq!(world.inspector.set_author_setting("GmShop", "false").unwrap().outcome, Outcome::Failed);
        assert_eq!(world.posts(), 0);
    }
}

#[test]
fn the_states_of_a_world_that_sleeps() {
    let (world, _) = make_world(Scene::Nothing, INI);
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.editable, screen.rows.len()), (ScreenState::Asleep, false, TABLE.len()));
    assert_eq!(row(&screen.rows, "SiegeHour").value, None);
    let (world, _) = make_world(Scene::WorksWithPages, "MapPort = 0\r\nGmShop = true\r\n");
    assert_eq!(world.inspector.author_settings().state, ScreenState::Off);
    assert!(world.requests().is_empty());
    let (world, _) = make_world(Scene::GameLoads, INI);
    assert_eq!(world.inspector.author_settings().state, ScreenState::Waking);
    let (world, _) = make_world(Scene::Nothing, INI);
    fs::remove_file(world.temp.path().join(LIFE_INI)).unwrap();
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.rows.len()), (ScreenState::NoFile, 0));
    let (world, _) = make_world(Scene::PagesOfTheNeighbour, INI);
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.port), (ScreenState::Occupied, Some(MAP_PORT)));
    assert!(world.requests().is_empty());
}

#[test]
fn no_project_folder() {
    let empty = TempDir::new();
    let windows = FakeWindows::new(Scene::WorksWithPages);
    let inspector = Arc::new(Inspector::new("0", Some(empty.path().to_path_buf()), PathBuf::new(), windows.clone()));
    assert_eq!(inspector.author_settings().state, ScreenState::NoRoot);
    assert_eq!(inspector.set_author_setting("GmShop", "false").unwrap().outcome, Outcome::Closed);
    assert!(windows.requests.lock().unwrap().is_empty());
}
