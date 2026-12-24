// What the launcher takes of the answers of AiConsole: only the part "settings" of the state, and {ok, error} of a write.

use serde_json::json;

use crate::local_http::Answer;
use crate::module_api::{
    read_state, state_of, write_setting, written_of, ServerSetting, State, Written, NOTE_MAX, READ_LIMIT, REFUSAL_MAX,
    ROWS_MAX, WRITE_LIMIT,
};

fn answer(body: serde_json::Value) -> Answer {
    Answer { status: 200, body: body.to_string().into_bytes() }
}

fn row(key: &str, value: &str) -> serde_json::Value {
    json!({ "key": key, "value": value, "note": "# a comment", "group": "Общие", "tab": "server", "kind": "bool", "choices": null })
}

#[test]
fn the_requests() {
    let state = read_state(8787);
    assert_eq!((state.port, state.post, state.path, state.limit), (8787, false, "/api/ai/state", READ_LIMIT));
    assert!(state.headers.is_empty() && state.body.is_none());
    let write = write_setting(8787, "PkPlayers", "any");
    assert_eq!((write.post, write.path, write.limit), (true, "/api/ai/settings", WRITE_LIMIT));
    assert!(write.headers.contains(&("X-AiMap", "1".to_string())));
    assert_eq!(write.body.as_deref(), Some(r#"{"key":"PkPlayers","value":"any"}"#));
}

#[test]
fn only_the_settings_are_taken() {
    let body = json!({
        "voice": { "text": "the secret words of the player", "queue": ["Claude: hi"] },
        "cloud": { "key": "sk-never" },
        "settings": [row("GmShop", "true"), row("ChatLaneJobs", "")],
        "traders": [1, 2, 3],
    });
    let state = state_of(&answer(body));
    let State::Settings(rows) = &state else { panic!("{state:?}") };
    assert_eq!(rows.len(), 2);
    assert_eq!(
        rows[0],
        ServerSetting {
            key: "GmShop".to_string(),
            value: "true".to_string(),
            note: "# a comment".to_string(),
            tab: Some("server".to_string()),
            kind: "bool".to_string(),
            choices: Vec::new(),
        }
    );
    assert_eq!(rows[1].value, "");
    let seen = format!("{state:?}");
    for secret in ["secret", "sk-never", "Claude", "traders"] {
        assert!(!seen.contains(secret), "{seen}");
    }
}

#[test]
fn the_part_null_absent_or_not_a_list() {
    assert_eq!(state_of(&answer(json!({ "settings": null, "voice": {} }))), State::NoSettings);
    assert_eq!(state_of(&answer(json!({ "voice": {} }))), State::NotServed);
    assert_eq!(state_of(&answer(json!({ "settings": {} }))), State::NotUnderstood);
    assert_eq!(state_of(&answer(json!([1, 2]))), State::NotUnderstood);
    // serde reads a struct from a list too: a list is no answer of the console.
    assert_eq!(state_of(&answer(json!([]))), State::NotUnderstood);
    assert_eq!(state_of(&answer(json!([null]))), State::NotUnderstood);
    assert_eq!(state_of(&Answer { status: 200, body: b"<html>".to_vec() }), State::NotUnderstood);
    assert_eq!(state_of(&answer(json!({ "settings": [] }))), State::Settings(Vec::new()));
}

#[test]
fn one_bad_row_and_nothing_is_taken() {
    let bad_rows = [
        json!({ "value": "1", "kind": "number" }),
        json!({ "key": "", "value": "1", "kind": "number" }),
        json!({ "key": "Two words", "value": "1", "kind": "number" }),
        json!({ "key": "A\nB", "value": "1", "kind": "number" }),
        json!({ "key": "A", "value": 1, "kind": "number" }),
        json!({ "key": "A", "value": null, "kind": "number" }),
        json!({ "key": "A", "value": "1" }),
        json!({ "key": "A", "value": "1", "kind": "choice", "choices": [1] }),
        json!({ "key": "A", "value": "1", "kind": "choice", "choices": "never" }),
        json!({ "key": "A", "value": "1", "kind": "number", "note": 5 }),
        json!({ "key": "A", "value": "1", "kind": "number", "tab": ["ai"] }),
        json!({ "key": "K".repeat(101), "value": "1", "kind": "number" }),
        json!("GmShop"),
    ];
    for bad in bad_rows {
        let body = json!({ "settings": [row("GmShop", "true"), bad.clone()] });
        assert_eq!(state_of(&answer(body)), State::NotUnderstood, "{bad}");
    }
}

#[test]
fn a_key_twice_or_too_many_rows() {
    let body = json!({ "settings": [row("GmShop", "true"), row("gmshop", "false")] });
    assert_eq!(state_of(&answer(body)), State::NotUnderstood);
    let many: Vec<_> = (0..=ROWS_MAX).map(|n| row(&format!("Key{n}"), "1")).collect();
    assert_eq!(state_of(&answer(json!({ "settings": many }))), State::NotUnderstood);
    let enough: Vec<_> = (0..ROWS_MAX).map(|n| row(&format!("Key{n}"), "1")).collect();
    assert!(matches!(state_of(&answer(json!({ "settings": enough }))), State::Settings(rows) if rows.len() == ROWS_MAX));
}

#[test]
fn the_note_is_cut_and_may_be_absent() {
    let body = json!({ "settings": [
        { "key": "Long", "value": "1", "kind": "number", "note": "ё".repeat(NOTE_MAX + 5) },
        { "key": "Bare", "value": "x", "kind": "text" },
    ] });
    let State::Settings(rows) = state_of(&answer(body)) else { panic!() };
    assert_eq!(rows[0].note.chars().count(), NOTE_MAX + 1);
    assert!(rows[0].note.ends_with('…'));
    assert_eq!((rows[1].note.as_str(), rows[1].tab.as_deref()), ("", None));
}

#[test]
fn the_choices_as_the_server_gives_them() {
    let body = json!({ "settings": [
        { "key": "PkPlayers", "value": "grudge", "kind": "choice", "tab": "bots", "choices": ["never", "grudge", "any"] },
    ] });
    let State::Settings(rows) = state_of(&answer(body)) else { panic!() };
    assert_eq!(rows[0].choices, ["never", "grudge", "any"]);
}

#[test]
fn the_answer_of_a_write() {
    assert_eq!(written_of(&answer(json!({ "ok": true, "error": null }))), Written::Saved);
    assert_eq!(written_of(&answer(json!({ "ok": true }))), Written::Saved);
    let refused = written_of(&answer(json!({ "ok": false, "error": "одна строка до 200 знаков" })));
    assert_eq!(refused, Written::Refused("одна строка до 200 знаков".to_string()));
    assert_eq!(written_of(&answer(json!({ "ok": false, "error": null }))), Written::Refused(String::new()));
    let Written::Refused(long) = written_of(&answer(json!({ "ok": false, "error": "x".repeat(REFUSAL_MAX * 3) }))) else {
        panic!()
    };
    assert_eq!(long.chars().count(), REFUSAL_MAX + 1);
    for body in [json!({ "ok": "yes" }), json!({ "error": "x" }), json!([true])] {
        assert_eq!(written_of(&answer(body)), Written::NotUnderstood);
    }
    assert_eq!(written_of(&Answer { status: 200, body: b"ok".to_vec() }), Written::NotUnderstood);
}
