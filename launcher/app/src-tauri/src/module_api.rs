// What the launcher asks of the web server of the game server (src\aibots\AiMap.java, the paths /api/ai/* of AiConsole.java,
// ADR-0100): the part "settings" of GET /api/ai/state, and POST /api/ai/settings {key, value} with the header X-AiMap. The server
// wants the Host 127.0.0.1:<port> (else 403) and the header on every POST (else 403); every answer of the console is HTTP 200 with
// JSON, a refusal is {"ok": false, "error": "..."}. The body of the state is parsed whole into a serde_json::Value (it must be a JSON
// object); only its part "settings" is taken out of it, and the other parts (the voice of the player, the cloud, the companions) go
// nowhere: they are dropped with the Value. If any of this changes in the module, tests\author_settings_tests.rs fails.

use std::time::Duration;

use serde::de::DeserializeOwned;
use serde::{Deserialize, Deserializer};
use serde_json::Value;

use crate::local_http::{Answer, Request};

/// AiConsole.STATE: the only path the console answers without POST.
pub const STATE: &str = "/api/ai/state";
/// AiConsole.SETTINGS_PATH: one key of life.ini.
pub const SETTINGS: &str = "/api/ai/settings";
/// AiMap: a POST without this header is refused.
const GUARD: (&str, &str) = ("X-AiMap", "1");
const JSON: (&str, &str) = ("Content-Type", "application/json");
pub const READ_LIMIT: Duration = Duration::from_secs(3);
/// A write rereads life.ini on the server: more time.
pub const WRITE_LIMIT: Duration = Duration::from_secs(10);
/// Rows of the part "settings" (AiConsole has 41); more - the answer is not understood.
pub const ROWS_MAX: usize = 500;
/// Characters of a comment of a key and of a refusal shown on the page.
pub const NOTE_MAX: usize = 2000;
pub const REFUSAL_MAX: usize = 500;
/// AiConsole.VALUE_MAX: a longer value is refused by the server, in UTF-16 units as Java counts.
pub const VALUE_MAX: usize = 200;
/// Characters of a key: a key of life.ini is one short word.
pub const KEY_MAX: usize = 100;
pub const OK: u16 = 200;
/// The project is older than the console of the settings.
pub const NOT_SERVED: u16 = 404;

pub fn read_state(port: u16) -> Request {
    Request { port, post: false, path: STATE, headers: Vec::new(), body: None, limit: READ_LIMIT }
}

/// The body is made by serde_json: the key and the value cannot break out of their strings.
pub fn write_setting(port: u16, key: &str, value: &str) -> Request {
    let body = serde_json::json!({ "key": key, "value": value }).to_string();
    let headers = [GUARD, JSON].iter().map(|(name, value)| (*name, value.to_string())).collect();
    Request { port, post: true, path: SETTINGS, headers, body: Some(body), limit: WRITE_LIMIT }
}

/// One row of "settings": {key, value, note, group, tab, kind, choices}. The group of the server is not used.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ServerSetting {
    pub key: String,
    /// As in life.ini; empty - the key is not in the file (or empty there).
    pub value: String,
    /// The comment above the key in life.ini, cut to NOTE_MAX.
    pub note: String,
    pub tab: Option<String>,
    pub kind: String,
    pub choices: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum State {
    Settings(Vec<ServerSetting>),
    /// The part is null: it failed on the server.
    NoSettings,
    /// No such part: a version of the project before the settings console.
    NotServed,
    NotUnderstood,
}

#[derive(Deserialize)]
struct StateBody {
    /// None - no such field; Some(None) - null.
    #[serde(default, deserialize_with = "present")]
    settings: Option<Option<Vec<Value>>>,
}

fn present<'de, D: Deserializer<'de>>(field: D) -> Result<Option<Option<Vec<Value>>>, D::Error> {
    Option::<Vec<Value>>::deserialize(field).map(Some)
}

/// Only a JSON object: serde reads a struct from a list too ([true] would be {"ok": true}).
fn object<T: DeserializeOwned>(body: &[u8]) -> Option<T> {
    let value = serde_json::from_slice::<Value>(body).ok()?;
    if !value.is_object() {
        return None;
    }
    serde_json::from_value(value).ok()
}

pub fn cut(text: &str, most: usize) -> String {
    match text.char_indices().nth(most) {
        Some((at, _)) => format!("{}…", &text[..at]),
        None => text.to_string(),
    }
}

fn string_or_null(row: &serde_json::Map<String, Value>, name: &str) -> Option<Option<String>> {
    match row.get(name) {
        None | Some(Value::Null) => Some(None),
        Some(Value::String(text)) => Some(Some(text.clone())),
        Some(_) => None,
    }
}

fn row_of(value: &Value) -> Option<ServerSetting> {
    let row = value.as_object()?;
    let key = row.get("key")?.as_str()?;
    if key.is_empty() || key.chars().count() > KEY_MAX || key.chars().any(|c| c.is_control() || c.is_whitespace()) {
        return None;
    }
    let choices = match row.get("choices") {
        None | Some(Value::Null) => Vec::new(),
        Some(Value::Array(list)) => list.iter().map(|one| one.as_str().map(str::to_string)).collect::<Option<_>>()?,
        Some(_) => return None,
    };
    Some(ServerSetting {
        key: key.to_string(),
        value: row.get("value")?.as_str()?.to_string(),
        note: cut(&string_or_null(row, "note")?.unwrap_or_default(), NOTE_MAX),
        tab: string_or_null(row, "tab")?,
        kind: row.get("kind")?.as_str()?.to_string(),
        choices,
    })
}

/// The answer of GET STATE with HTTP 200. One row not understood, two rows of one key or too many - nothing is taken.
pub fn state_of(answer: &Answer) -> State {
    let Some(body) = object::<StateBody>(&answer.body) else {
        return State::NotUnderstood;
    };
    match body.settings {
        None => State::NotServed,
        Some(None) => State::NoSettings,
        Some(Some(list)) if list.len() > ROWS_MAX => State::NotUnderstood,
        Some(Some(list)) => {
            let Some(rows) = list.iter().map(row_of).collect::<Option<Vec<_>>>() else {
                return State::NotUnderstood;
            };
            let mut seen: Vec<String> = Vec::new();
            for row in &rows {
                let lower = row.key.to_ascii_lowercase();
                if seen.contains(&lower) {
                    return State::NotUnderstood;
                }
                seen.push(lower);
            }
            State::Settings(rows)
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Written {
    Saved,
    /// The words of the server, cut to REFUSAL_MAX.
    Refused(String),
    NotUnderstood,
}

#[derive(Deserialize)]
struct ResultBody {
    ok: bool,
    #[serde(default)]
    error: Option<String>,
}

/// The answer of POST SETTINGS with HTTP 200: AiConsole.result.
pub fn written_of(answer: &Answer) -> Written {
    match object::<ResultBody>(&answer.body) {
        Some(ResultBody { ok: true, .. }) => Written::Saved,
        Some(ResultBody { ok: false, error }) => Written::Refused(cut(error.as_deref().unwrap_or_default(), REFUSAL_MAX)),
        None => Written::NotUnderstood,
    }
}
