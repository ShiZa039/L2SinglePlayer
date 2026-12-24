// The settings of the bots (life.ini) on a screen of the launcher (ADR-0100, package 2): the table of the keys the launcher knows,
// and how it is put together with what the server says. The server is the truth of the kind, the tab, the choices, the value and
// the comment: a key whose kind or tab is not as here is shown as a strange one, by its name and comment, and a key the server does
// not have is not shown on a live world (the exe and the module may be of different versions after an update). The bounds and the
// unit of every key come from AiLife.readConfig (src\aibots\AiLife.java), the words - from ru.ts / en.ts ("setting.<Key>.*");
// tests\author_settings_tests.rs checks both against the module.
// The world lives - the values come from the server and a change goes to it; otherwise they are read from life.ini of this folder,
// and nothing can be changed here (a step of the setup will write it: package 3).

use std::collections::HashMap;
use std::path::Path;

use serde::Serialize;

use crate::local_http::{Answer, HttpError, Request};
use crate::module_api::{self, ServerSetting, State, Written, NOTE_MAX, NOT_SERVED, OK};
use crate::pages::{Pages, PagesState, LIFE_INI};
use crate::text::{is_absent, read_bytes, FileText};

/// AiConsole.Kind in lower case.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Kind {
    Number,
    Bool,
    Choice,
    Text,
}

impl Kind {
    pub fn name(self) -> &'static str {
        match self {
            Kind::Number => "number",
            Kind::Bool => "bool",
            Kind::Choice => "choice",
            Kind::Text => "text",
        }
    }

    /// A kind the launcher does not know is shown as text: the server checks what is written.
    fn of(name: &str) -> Kind {
        [Kind::Number, Kind::Bool, Kind::Choice].into_iter().find(|kind| kind.name() == name).unwrap_or(Kind::Text)
    }
}

/// AiConsole.TABS: the tab of the author's page.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AuthorTab {
    Server,
    Bots,
    Ai,
}

impl AuthorTab {
    pub fn name(self) -> &'static str {
        match self {
            AuthorTab::Server => "server",
            AuthorTab::Bots => "bots",
            AuthorTab::Ai => "ai",
        }
    }
}

/// The tab of the launcher; Other - the keys it does not know.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Group {
    Server,
    BotsLife,
    BotsEconomy,
    Ai,
    Other,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Unit {
    Seconds,
    Minutes,
    Hours,
    /// An hour of the server's clock, 0..23.
    HourOfDay,
    PerHour,
    PerMinute,
    Adena,
    Percent,
    Pixels,
    /// Times the core's own.
    Times,
}

/// What the server will use: a value out of them is put into them, a fraction of an integer key is cut.
#[derive(Debug, Clone, Copy, PartialEq, Serialize)]
pub struct Bounds {
    pub min: f64,
    pub max: Option<f64>,
    /// Java's (int): the fraction is cut, and nothing goes over 2 147 483 647.
    pub integer: bool,
}

/// The source of the module a bound is taken from.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Source {
    Life,
    Console,
    Panel,
    Karma,
}

/// A piece of a line of the module: the guard finds it there, else the bounds may be out of date. Only the guard reads it.
#[derive(Debug, Clone, Copy)]
#[cfg_attr(not(test), allow(dead_code))]
pub struct Piece {
    pub file: Source,
    pub text: &'static str,
}

#[derive(Debug, Clone, Copy)]
pub struct Known {
    pub key: &'static str,
    pub kind: Kind,
    pub tab: AuthorTab,
    pub group: Group,
    pub bounds: Option<Bounds>,
    pub unit: Option<Unit>,
    /// Only for Choice: what the server takes when the world sleeps (on a live world - its own list).
    pub choices: &'static [&'static str],
    /// Where the bounds, the unit and the choices come from (tests\author_settings_tests.rs).
    #[cfg_attr(not(test), allow(dead_code))]
    pub from: &'static [Piece],
}

const INT_MAX: f64 = 2_147_483_647.0;
const PK_PLAYERS: &[&str] = &["never", "grudge", "any"];

const fn life(text: &'static str) -> Piece {
    Piece { file: Source::Life, text }
}

const fn number(min: f64, max: Option<f64>, integer: bool) -> Option<Bounds> {
    Some(Bounds { min, max, integer })
}

const fn known(
    key: &'static str,
    kind: Kind,
    tab: AuthorTab,
    group: Group,
    bounds: Option<Bounds>,
    unit: Option<Unit>,
    from: &'static [Piece],
) -> Known {
    Known { key, kind, tab, group, bounds, unit, choices: &[], from }
}

const fn switch(key: &'static str, tab: AuthorTab, group: Group, from: &'static [Piece]) -> Known {
    known(key, Kind::Bool, tab, group, None, None, from)
}

/// fee() of AiLife: (int) Math.max(0, Math.min(Integer.MAX_VALUE, num(value, def))).
const FEE: Piece = life("return (int) Math.max(0, Math.min(Integer.MAX_VALUE, num(value, def)));");
const FEE_BOUNDS: Option<Bounds> = number(0.0, Some(INT_MAX), true);

use AuthorTab::{Ai as TabAi, Bots as TabBots, Server as TabServer};
use Group::{Ai, BotsEconomy, BotsLife, Server};

/// In the order of the screen.
pub const TABLE: &[Known] = &[
    // Server: the rules for everybody.
    switch("GmShop", TabServer, Server, &[life(r#"case "gmshop" -> gmShop = !value.equalsIgnoreCase("false");"#)]),
    known("KarmaWashRate", Kind::Number, TabServer, Server, number(1.0, Some(1000.0), true), Some(Unit::Times), &[life(
        r#"case "karmawashrate" -> _karmaWashRate = Math.max(1, Math.min(1000, (int) num(value, AiKarma.WASH_RATE_DEFAULT)));"#,
    )]),
    known("KarmaDeathLossPercent", Kind::Number, TabServer, Server, number(25.0, Some(100.0), true), Some(Unit::Percent), &[
        life(r#"case "karmadeathlosspercent" -> _karmaDeathLoss = Math.max(AiKarma.CORE_DEATH_LOSS, Math.min(100, (int) num(value, AiKarma.DEATH_LOSS_DEFAULT)));"#),
        Piece { file: Source::Karma, text: "static final int CORE_DEATH_LOSS = 25;" },
    ]),
    known("ProfessionFee1", Kind::Number, TabServer, Server, FEE_BOUNDS, Some(Unit::Adena), &[
        life(r#"case "professionfee1" -> PROFESSION_FEES[0][0] = fee(value, AiBrain.PROFESSION_FEE_1);"#),
        FEE,
    ]),
    known("ProfessionFee2", Kind::Number, TabServer, Server, FEE_BOUNDS, Some(Unit::Adena), &[
        life(r#"case "professionfee2" -> PROFESSION_FEES[0][1] = fee(value, AiBrain.PROFESSION_FEE_2);"#),
        FEE,
    ]),
    known("ProfessionFee3", Kind::Number, TabServer, Server, FEE_BOUNDS, Some(Unit::Adena), &[
        life(r#"case "professionfee3" -> PROFESSION_FEES[0][2] = fee(value, AiBrain.PROFESSION_FEE_3);"#),
        FEE,
    ]),
    known("PanelWidth", Kind::Number, TabServer, Server, number(620.0, Some(1880.0), true), Some(Unit::Pixels), &[
        life(r#"case "panelwidth" -> _panelWidth = Math.max(AiPanel.NARROW, Math.min(1880, (int) num(value, AiPanel.WIDE)));"#),
        Piece { file: Source::Panel, text: "static final int NARROW = 620;" },
    ]),
    switch("ClanCrests", TabServer, Server, &[life(r#"case "clancrests" -> _clanCrests = !value.equalsIgnoreCase("false");"#)]),
    switch("CursedAura", TabServer, Server, &[life(r#"case "cursedaura" -> _cursedAura = value.equalsIgnoreCase("true");"#)]),
    known("SiegeHour", Kind::Number, TabServer, Server, number(0.0, Some(23.0), true), Some(Unit::HourOfDay), &[life(
        r#"case "siegehour" -> _siegeHour = Math.max(0, Math.min(23, (int) num(value, 20)));"#,
    )]),
    switch("ClanAnnounce", TabServer, Server, &[life(r#"case "clanannounce" -> _clanAnnounce = !value.equalsIgnoreCase("false");"#)]),
    // Bots: their life.
    known("PkPerHour", Kind::Number, TabBots, BotsLife, number(0.0, Some(10.0), false), Some(Unit::PerHour), &[life(
        r#"case "pkperhour" -> _pkPerHour = Math.max(0, Math.min(10, num(value, 0.4)));"#,
    )]),
    Known {
        key: "PkPlayers",
        kind: Kind::Choice,
        tab: TabBots,
        group: BotsLife,
        bounds: None,
        unit: None,
        choices: PK_PLAYERS,
        from: &[
            life(r#"case "pkplayers" -> _pkPlayers = value.toLowerCase(Locale.ROOT);"#),
            Piece { file: Source::Console, text: r#"static final List<String> PK_PLAYERS = List.of("never", "grudge", "any");"# },
        ],
    },
    known("DuelPerHour", Kind::Number, TabBots, BotsLife, number(0.0, Some(20.0), false), Some(Unit::PerHour), &[life(
        r#"case "duelperhour" -> _duelPerHour = Math.max(0, Math.min(20, num(value, 0.5)));"#,
    )]),
    known("PvpPerHour", Kind::Number, TabBots, BotsLife, number(0.0, Some(20.0), false), Some(Unit::PerHour), &[life(
        r#"case "pvpperhour" -> _pvpPerHour = Math.max(0, Math.min(20, num(value, 0.25)));"#,
    )]),
    switch("GoalRoads", TabBots, BotsLife, &[life(r#"case "goalroads" -> goalRoads = !value.equalsIgnoreCase("false");"#)]),
    known("StrategyMinutes", Kind::Number, TabBots, BotsLife, number(2.0, None, false), Some(Unit::Minutes), &[life(
        r#"case "strategyminutes" -> _strategyMs = (long) (Math.max(2, num(value, 120)) * 60_000);"#,
    )]),
    known("AmbientTalkMinutes", Kind::Number, TabBots, BotsLife, number(0.0, None, false), Some(Unit::Minutes), &[life(
        r#"case "ambienttalkminutes" -> _ambientMs = (long) (Math.max(0, num(value, 6)) * 60_000);"#,
    )]),
    known("ClanChatMinutes", Kind::Number, TabBots, BotsLife, number(0.0, None, false), Some(Unit::Minutes), &[life(
        r#"case "clanchatminutes" -> _clanChatMs = (long) (Math.max(0, num(value, 18)) * 60_000);"#,
    )]),
    known("ChronicleWeight", Kind::Number, TabBots, BotsLife, number(1.0, None, true), None, &[life(
        r#"case "chronicleweight" -> _chronicleWeight = Math.max(1, (int) num(value, 8));"#,
    )]),
    known("ChronicleMinutes", Kind::Number, TabBots, BotsLife, number(5.0, None, false), Some(Unit::Minutes), &[life(
        r#"case "chronicleminutes" -> _chronicleMs = (long) (Math.max(5, num(value, 30)) * 60_000);"#,
    )]),
    // Bots: their money.
    known("BotProfessionFee1", Kind::Number, TabBots, BotsEconomy, FEE_BOUNDS, Some(Unit::Adena), &[
        life(r#"case "botprofessionfee1" -> PROFESSION_FEES[1][0] = fee(value, AiBrain.BOT_PROFESSION_FEE_1);"#),
        FEE,
    ]),
    known("BotProfessionFee2", Kind::Number, TabBots, BotsEconomy, FEE_BOUNDS, Some(Unit::Adena), &[
        life(r#"case "botprofessionfee2" -> PROFESSION_FEES[1][1] = fee(value, AiBrain.BOT_PROFESSION_FEE_2);"#),
        FEE,
    ]),
    known("BotProfessionFee3", Kind::Number, TabBots, BotsEconomy, FEE_BOUNDS, Some(Unit::Adena), &[
        life(r#"case "botprofessionfee3" -> PROFESSION_FEES[1][2] = fee(value, AiBrain.BOT_PROFESSION_FEE_3);"#),
        FEE,
    ]),
    known("BotCraftFeePercent", Kind::Number, TabBots, BotsEconomy, number(0.0, Some(100.0), true), Some(Unit::Percent), &[life(
        r#"case "botcraftfeepercent" -> _botCraftFeePercent = Math.max(0, Math.min(100, (int) num(value, 100)));"#,
    )]),
    known("SupplyHoursMin", Kind::Number, TabBots, BotsEconomy, number(0.5, Some(48.0), false), Some(Unit::Hours), &[life(
        r#"case "supplyhoursmin" -> _supplyHoursMin = Math.max(0.5, Math.min(48, num(value, 2)));"#,
    )]),
    known("SupplyHoursBase", Kind::Number, TabBots, BotsEconomy, number(0.5, Some(48.0), false), Some(Unit::Hours), &[life(
        r#"case "supplyhoursbase" -> _supplyHoursBase = Math.max(0.5, Math.min(48, num(value, 4)));"#,
    )]),
    known("SupplyHoursMax", Kind::Number, TabBots, BotsEconomy, number(0.5, Some(72.0), false), Some(Unit::Hours), &[life(
        r#"case "supplyhoursmax" -> _supplyHoursMax = Math.max(0.5, Math.min(72, num(value, 12)));"#,
    )]),
    known("SupplySharePercent", Kind::Number, TabBots, BotsEconomy, number(0.0, Some(100.0), true), Some(Unit::Percent), &[life(
        r#"case "supplysharepercent" -> _supplySharePercent = Math.max(0, Math.min(100, (int) num(value, 50)));"#,
    )]),
    // The models, the translit, the companions.
    known("LlmTimeoutSeconds", Kind::Number, TabAi, Ai, number(10.0, Some(600.0), true), Some(Unit::Seconds), &[life(
        r#"case "llmtimeoutseconds" -> _timeout = Math.max(10, Math.min(600, (int) num(value, 60)));"#,
    )]),
    known("LifeTimeoutSeconds", Kind::Number, TabAi, Ai, number(30.0, Some(1800.0), true), Some(Unit::Seconds), &[life(
        r#"case "lifetimeoutseconds" -> _lifeTimeout = Math.max(30, Math.min(1800, (int) num(value, 1200)));"#,
    )]),
    switch("OnlyWhenIdle", TabAi, Ai, &[life(r#"case "onlywhenidle" -> _onlyWhenIdle = !value.equalsIgnoreCase("false");"#)]),
    known("ChatLaneJobs", Kind::Text, TabAi, Ai, None, None, &[life(r#"case "chatlanejobs" -> _chatLaneJobs = jobSet(value);"#)]),
    known("ChatJobsPerMinute", Kind::Number, TabAi, Ai, number(1.0, Some(20.0), true), Some(Unit::PerMinute), &[life(
        r#"case "chatjobsperminute" -> _chatJobsPerMinute = Math.max(1, Math.min(20, (int) num(value, 3)));"#,
    )]),
    known("ChatJobQuietSeconds", Kind::Number, TabAi, Ai, number(0.0, Some(600.0), false), Some(Unit::Seconds), &[life(
        r#"case "chatjobquietseconds" -> _chatJobQuietMs = (long) (Math.max(0, Math.min(600, num(value, 60))) * 1000);"#,
    )]),
    switch("ParallelJobs", TabAi, Ai, &[life(r#"case "paralleljobs" -> parallelJobs = !value.equalsIgnoreCase("false");"#)]),
    switch("TranslitToCyrillic", TabAi, Ai, &[life(r#"case "translittocyrillic" -> _translit = !value.equalsIgnoreCase("false");"#)]),
    switch("ChatTranslitToLatin", TabAi, Ai, &[life(
        r#"case "chattranslittolatin" -> _chatTranslit = !value.equalsIgnoreCase("false");"#,
    )]),
    switch("CompanionSwearing", TabAi, Ai, &[life(r#"case "companionswearing" -> _swearing = !value.equalsIgnoreCase("false");"#)]),
    known("BanterMinMinutes", Kind::Number, TabAi, Ai, number(0.0, Some(240.0), true), Some(Unit::Minutes), &[life(
        r#"case "banterminminutes" -> _banterMin = Math.max(0, Math.min(240, (int) num(value, BANTER_MIN_DEFAULT)));"#,
    )]),
    known("BanterMaxMinutes", Kind::Number, TabAi, Ai, number(0.0, Some(240.0), true), Some(Unit::Minutes), &[life(
        r#"case "bantermaxminutes" -> _banterMax = Math.max(0, Math.min(240, (int) num(value, BANTER_MAX_DEFAULT)));"#,
    )]),
];

pub fn known_key(key: &str) -> Option<&'static Known> {
    TABLE.iter().find(|known| known.key.eq_ignore_ascii_case(key))
}

/// One row of the screen, ready to show.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Row {
    /// As the server (or the table, on a sleeping world) spells it.
    pub key: String,
    /// The launcher has its words, its unit and its bounds for it.
    pub known: bool,
    pub kind: Kind,
    /// As in the file; None - the key is not in the file (only when the world sleeps: the server writes it at its start).
    pub value: Option<String>,
    /// For Bool: true / false in any case; None - a value of its own, shown as it is.
    pub switch: Option<bool>,
    /// The comment of the server, for a key the launcher does not know.
    pub note: Option<String>,
    pub group: Group,
    pub choices: Vec<String>,
    pub bounds: Option<Bounds>,
    pub unit: Option<Unit>,
}

fn switch_of(kind: Kind, value: Option<&str>) -> Option<bool> {
    let value = value.filter(|_| kind == Kind::Bool)?;
    if value.eq_ignore_ascii_case("true") {
        Some(true)
    } else if value.eq_ignore_ascii_case("false") {
        Some(false)
    } else {
        None
    }
}

/// The rows of a live world: the known keys in the order of the table, the strange ones after them in the order of the server.
pub fn merge(server: &[ServerSetting]) -> Vec<Row> {
    let mut ours: Vec<(usize, Row)> = Vec::new();
    let mut strange = Vec::new();
    for setting in server {
        let kind = Kind::of(&setting.kind);
        // A choice without choices cannot be chosen: it is typed.
        let kind = if kind == Kind::Choice && setting.choices.is_empty() { Kind::Text } else { kind };
        let value = Some(setting.value.clone());
        let switch = switch_of(kind, value.as_deref());
        let fits = |known: &&Known| known.kind.name() == setting.kind && setting.tab.as_deref() == Some(known.tab.name());
        match TABLE.iter().position(|known| known.key == setting.key).filter(|at| fits(&&TABLE[*at])) {
            Some(at) => {
                let known = &TABLE[at];
                let row = Row {
                    key: setting.key.clone(),
                    known: true,
                    kind,
                    value,
                    switch,
                    note: None,
                    group: known.group,
                    choices: setting.choices.clone(),
                    bounds: known.bounds,
                    unit: known.unit,
                };
                ours.push((at, row));
            }
            None => strange.push(Row {
                key: setting.key.clone(),
                known: false,
                kind,
                value,
                switch,
                note: Some(setting.note.clone()).filter(|note| !note.is_empty()),
                group: Group::Other,
                choices: setting.choices.clone(),
                bounds: None,
                unit: None,
            }),
        }
    }
    ours.sort_by_key(|(at, _)| *at);
    ours.into_iter().map(|(_, row)| row).chain(strange).collect()
}

/// Java's String.trim: only the characters up to the space.
fn java_trim(text: &str) -> &str {
    text.trim_matches(|c: char| c <= ' ')
}

/// life.ini as the server reads it (AiConsole.parseIni, AiLife.readConfig): "key = value", "#" - a comment, the last line of a key
/// counts, the key in any case. Key in lower case -> value.
pub fn parse_ini(text: &str) -> HashMap<String, String> {
    let mut values = HashMap::new();
    for raw in text.split('\n') {
        let line = java_trim(raw.strip_suffix('\r').unwrap_or(raw));
        if line.starts_with('#') {
            continue;
        }
        match line.find('=') {
            Some(at) if at > 0 => {
                values.insert(java_trim(&line[..at]).to_lowercase(), java_trim(&line[at + 1..]).to_string());
            }
            _ => {}
        }
    }
    values
}

/// The rows of a sleeping world: only the keys of the table, as the file has them.
pub fn from_file(values: &HashMap<String, String>) -> Vec<Row> {
    TABLE
        .iter()
        .map(|known| {
            let value = values.get(&known.key.to_lowercase()).cloned();
            Row {
                key: known.key.to_string(),
                known: true,
                kind: known.kind,
                switch: switch_of(known.kind, value.as_deref()),
                value: value.map(|value| module_api::cut(&value, NOTE_MAX)),
                note: None,
                group: known.group,
                choices: known.choices.iter().map(|choice| choice.to_string()).collect(),
                bounds: known.bounds,
                unit: known.unit,
            }
        })
        .collect()
}

/// Every value of the server is the one of life.ini of this folder: the server is ours. A key the file has not - "" on both sides.
pub fn ours(server: &[ServerSetting], file: &FileText) -> bool {
    let FileText::Text(text) = file else {
        return false;
    };
    let values = parse_ini(text);
    server.iter().all(|setting| values.get(&setting.key.to_lowercase()).map_or("", String::as_str) == setting.value)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ScreenState {
    /// The server of this folder answered: a change goes to it.
    Live,
    /// On the port answers a server of another folder: its values, nothing changes.
    Foreign,
    /// 404, or the state has no settings: a version of the project without them.
    NotServed,
    /// The part of the settings failed on the server.
    NoSettings,
    /// No answer in time, or the connection was refused.
    NoAnswer,
    /// An answer, but not one the launcher understands.
    NotUnderstood,
    Asleep,
    Waking,
    /// No life.ini: the world has never been woken.
    NoFile,
    Unreadable,
    /// MapPort = 0.
    Off,
    /// Another program on the port of the pages.
    Occupied,
    /// The game server works, nobody is on the port.
    Silent,
    Unknown,
    NoRoot,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthorSettings {
    pub state: ScreenState,
    /// Only Live: a change goes to the server.
    pub editable: bool,
    pub port: Option<u16>,
    pub occupied_by: Option<String>,
    /// The kind of the trouble and the HTTP code, never a body.
    pub failure: Option<String>,
    pub rows: Vec<Row>,
}

impl AuthorSettings {
    pub fn plain(state: ScreenState) -> Self {
        Self { state, editable: false, port: None, occupied_by: None, failure: None, rows: Vec::new() }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Outcome {
    Saved,
    /// The words of the server as they are.
    Refused {
        text: String,
    },
    /// Sent, and no answer understood: whether it was written is not known.
    Unknown,
    /// The world is not live, or its port is not of the game server.
    Closed,
    /// The server did not take the connection in time: nothing was sent, a second try may go.
    NotSent,
    Foreign,
    Failed,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SettingAnswer {
    pub outcome: Outcome,
    pub settings: AuthorSettings,
}

/// The keys of the last answer of the server of this folder, while it is the same process on the same port.
#[derive(Debug, Default)]
pub struct ApiMemo {
    server: Option<(u32, u16, Vec<String>)>,
}

impl ApiMemo {
    fn keys(&self, pid: Option<u32>, port: u16) -> Option<&[String]> {
        match &self.server {
            Some((known_pid, known_port, keys)) if Some(*known_pid) == pid && *known_port == port => Some(keys),
            _ => None,
        }
    }

    fn any_key(&self, key: &str) -> bool {
        self.server.as_ref().is_some_and(|(_, _, keys)| keys.iter().any(|one| one.eq_ignore_ascii_case(key)))
    }
}

/// What the screen needs to know of the world: the pages of the game server, its process and this folder.
pub struct World<'a> {
    pub root: &'a Path,
    pub pages: &'a Pages,
    /// The game server that listens.
    pub pid: Option<u32>,
}

const READ_TRIES: usize = 3;
const READ_PAUSE: std::time::Duration = std::time::Duration::from_millis(50);

/// life.ini as the server reads it (AiConsole.parseIni of Files.readString, AiLife of Files.readAllLines - UTF-8): a BOM stays a
/// part of the first line, so the first key after it is not seen by the server and not by the launcher either; a file that is not
/// UTF-8 is not read at all. Not text::read_text: it drops a BOM and reads UTF-16, as the wizard does.
fn read_file(root: &Path) -> FileText {
    let path = root.join(LIFE_INI);
    for attempt in 0..READ_TRIES {
        match read_bytes(&path) {
            Ok(bytes) => return String::from_utf8(bytes).map_or(FileText::Unreadable, FileText::Text),
            Err(error) if is_absent(&error) => return FileText::Absent,
            Err(_) if attempt + 1 < READ_TRIES => std::thread::sleep(READ_PAUSE),
            Err(_) => {}
        }
    }
    FileText::Unreadable
}

/// The values of life.ini, nothing to change.
fn of_file(state: ScreenState, pages: &Pages, file: FileText, failure: Option<String>) -> AuthorSettings {
    let (state, rows) = match file {
        FileText::Absent => (ScreenState::NoFile, Vec::new()),
        FileText::Unreadable => (ScreenState::Unreadable, Vec::new()),
        FileText::Text(text) => (state, from_file(&parse_ini(&text))),
    };
    AuthorSettings { state, editable: false, port: pages.port, occupied_by: pages.occupied_by.clone(), failure, rows }
}

fn http_failure(status: u16) -> Option<String> {
    Some(format!("http {status}"))
}

/// The screen now. The world lives - GET STATE (and once more at once, if the values are not of this folder's file: it may be
/// being written); otherwise life.ini of this folder.
pub fn look(world: &World, ask: &dyn Fn(&Request) -> Result<Answer, HttpError>, memo: &mut ApiMemo) -> AuthorSettings {
    let pages = world.pages;
    let state = match pages.state {
        PagesState::Open => None,
        PagesState::Asleep => Some(ScreenState::Asleep),
        PagesState::Waking => Some(ScreenState::Waking),
        PagesState::Off => Some(ScreenState::Off),
        PagesState::NeverStarted => Some(ScreenState::NoFile),
        PagesState::Occupied => Some(ScreenState::Occupied),
        PagesState::Silent => Some(ScreenState::Silent),
        PagesState::Unknown => Some(ScreenState::Unknown),
    };
    let (Some(port), None) = (pages.port, state) else {
        memo.server = None;
        return of_file(state.unwrap_or(ScreenState::Unknown), pages, read_file(world.root), None);
    };
    for attempt in 0..2 {
        let (state, failure) = match ask(&module_api::read_state(port)) {
            Err(error) => {
                let state = if matches!(error, HttpError::Refused | HttpError::NotConnected | HttpError::TimedOut) {
                    ScreenState::NoAnswer
                } else {
                    ScreenState::NotUnderstood
                };
                (state, Some(error.word().to_string()))
            }
            Ok(answer) if answer.status == NOT_SERVED => (ScreenState::NotServed, http_failure(answer.status)),
            Ok(answer) if answer.status != OK => (ScreenState::NotUnderstood, http_failure(answer.status)),
            Ok(answer) => match module_api::state_of(&answer) {
                State::NotServed => (ScreenState::NotServed, None),
                State::NoSettings => (ScreenState::NoSettings, None),
                State::NotUnderstood => (ScreenState::NotUnderstood, None),
                State::Settings(list) => {
                    let mine = ours(&list, &read_file(world.root));
                    if !mine && attempt == 0 {
                        continue;
                    }
                    memo.server = match (mine, world.pid) {
                        (true, Some(pid)) => Some((pid, port, list.iter().map(|setting| setting.key.clone()).collect())),
                        _ => None,
                    };
                    let state = if mine { ScreenState::Live } else { ScreenState::Foreign };
                    return AuthorSettings {
                        state,
                        editable: mine,
                        port: Some(port),
                        occupied_by: None,
                        failure: None,
                        rows: merge(&list),
                    };
                }
            },
        };
        memo.server = None;
        return of_file(state, pages, read_file(world.root), failure);
    }
    unreachable!("the second attempt always returns")
}

/// One line of the value, as AiConsole.problem wants it, and no character one does not see. The rest is checked by the server.
pub fn value_fits(value: &str) -> bool {
    value.encode_utf16().count() <= module_api::VALUE_MAX && !value.chars().any(char::is_control)
}

/// Why a write was not sent at all. The page has the words: "author.reason.<code>".
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Rejected {
    /// The value is not one line of up to VALUE_MAX characters.
    NotOneLine,
    /// Neither a key of the table nor one the server named.
    NotAKey,
    /// A key of the table this server does not have.
    NoSuchKey,
}

impl Rejected {
    pub fn code(self) -> &'static str {
        match self {
            Rejected::NotOneLine => "notOneLine",
            Rejected::NotAKey => "notAKey",
            Rejected::NoSuchKey => "noSuchKey",
        }
    }
}

/// Writes one key on a live world of this folder and looks again. Err - the key is not one of the list, or the value is not one
/// line: nothing is sent then.
pub fn write(
    world: &World,
    key: &str,
    value: &str,
    ask: &dyn Fn(&Request) -> Result<Answer, HttpError>,
    memo: &mut ApiMemo,
) -> Result<SettingAnswer, Rejected> {
    if !value_fits(value) {
        return Err(Rejected::NotOneLine);
    }
    if known_key(key).is_none() && !memo.any_key(key) {
        return Err(Rejected::NotAKey);
    }
    let answer = |outcome, settings| Ok(SettingAnswer { outcome, settings });
    let (PagesState::Open, Some(port)) = (world.pages.state, world.pages.port) else {
        return answer(Outcome::Closed, look(world, ask, memo));
    };
    if memo.keys(world.pid, port).is_none() {
        let before = look(world, ask, memo);
        match before.state {
            ScreenState::Live => {}
            ScreenState::Foreign => return answer(Outcome::Foreign, before),
            _ => return answer(Outcome::Failed, before),
        }
    }
    let Some(spelled) = memo.keys(world.pid, port).and_then(|keys| keys.iter().find(|one| one.eq_ignore_ascii_case(key))).cloned()
    else {
        // A key of the table this server does not have: it is not on the screen of a live world.
        return Err(Rejected::NoSuchKey);
    };
    let outcome = match ask(&module_api::write_setting(port, &spelled, value)) {
        Err(HttpError::Refused) => Outcome::Closed,
        Err(HttpError::NotConnected) => Outcome::NotSent,
        Err(HttpError::Unfit) => Outcome::Failed,
        Err(_) => Outcome::Unknown,
        Ok(written) if written.status == OK => match module_api::written_of(&written) {
            Written::Saved => Outcome::Saved,
            Written::Refused(text) => Outcome::Refused { text },
            Written::NotUnderstood => Outcome::Unknown,
        },
        Ok(written) if written.status >= 500 => Outcome::Unknown,
        Ok(_) => Outcome::Failed,
    };
    answer(outcome, look(world, ask, memo))
}
