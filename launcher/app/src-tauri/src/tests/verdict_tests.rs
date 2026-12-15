use std::fs;

use super::state_tests::{all, installed};
use super::TempDir;
use crate::running::Activity::{self, Occupied, Running as Up, Stopped, Unknown};
use crate::running::{DatabaseService, PortService, Running};
use crate::verdict::{judge, Tone, Verdict, World};

fn port(activity: Activity, port: u16) -> PortService {
    PortService { activity, port, occupied_by: (activity == Occupied).then(|| "other.exe".to_string()) }
}

fn runs(game: Activity, login: Activity, database: Activity) -> Running {
    Running {
        game_server: port(game, 7777),
        login_server: port(login, 2106),
        chat_model: port(Stopped, 8080),
        database: DatabaseService { activity: database, processes: Vec::new(), ports: None },
    }
}

fn verdict(temp: &TempDir, game: Activity, login: Activity, database: Activity) -> Verdict {
    judge(true, &all(temp), &runs(game, login, database))
}

/// Nothing runs but the database: what the installation alone says.
fn idle(temp: &TempDir) -> Verdict {
    verdict(temp, Stopped, Stopped, Up)
}

#[test]
fn ready_to_start() {
    let temp = installed();
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.tone, seen.ready, seen.suggest_start), (World::Ready, Tone::Ok, true, true));
    assert_eq!((seen.parts_ready, seen.parts_total), (4, 4));
    // The voice is missing here, and it is no remark.
    assert!(seen.remarks.is_empty() && seen.blocking.is_empty());
}

/// Every pair of the two servers, on a complete and on an empty project: a start is advised only when both are surely down.
#[test]
fn no_advice_to_start_unless_both_servers_are_down() {
    let complete = installed();
    let empty = TempDir::new();
    let kinds = [Up, Stopped, Occupied, Unknown];
    for (game, login) in kinds.into_iter().flat_map(|game| kinds.map(|login| (game, login))) {
        let busy = match (game, login) {
            (Up, _) => Some(World::Running),
            (_, Up) => Some(World::Starting),
            (Occupied, _) | (_, Occupied) => Some(World::Occupied),
            (Unknown, _) | (_, Unknown) => Some(World::Unknown),
            (Stopped, Stopped) => None,
        };
        for database in kinds {
            let on_complete = verdict(&complete, game, login, database);
            let on_empty = verdict(&empty, game, login, database);
            assert_eq!(on_empty.world, busy.unwrap_or(World::Blocked), "{game:?} {login:?} {database:?}");
            assert!(!on_empty.suggest_start);
            assert_eq!(on_empty.tone, Tone::Attention);
            if let Some(world) = busy {
                assert_eq!(on_complete.world, world, "{game:?} {login:?} {database:?}");
                assert!(!on_complete.suggest_start);
            } else {
                assert_eq!(on_complete.suggest_start, database == Up, "{database:?}");
            }
            let green = game == Up || (busy.is_none() && database == Up);
            assert_eq!(on_complete.tone == Tone::Ok, green, "{game:?} {login:?} {database:?}");
        }
    }
}

#[test]
fn login_runs_and_the_game_does_not() {
    let temp = installed();
    let seen = verdict(&temp, Stopped, Up, Up);
    assert_eq!((seen.world, seen.tone, seen.suggest_start), (World::Starting, Tone::Attention, false));
}

#[test]
fn unknown_servers() {
    let temp = installed();
    for (game, login) in [(Unknown, Stopped), (Stopped, Unknown)] {
        let seen = verdict(&temp, game, login, Up);
        assert_eq!((seen.world, seen.tone, seen.suggest_start), (World::Unknown, Tone::Attention, false));
    }
}

#[test]
fn occupied_port_is_named() {
    let temp = installed();
    assert_eq!(verdict(&temp, Occupied, Stopped, Up).occupied, Some(port(Occupied, 7777)));
    let seen = verdict(&temp, Stopped, Occupied, Up);
    assert_eq!((seen.world, seen.occupied), (World::Occupied, Some(port(Occupied, 2106))));
}

#[test]
fn database_does_not_run() {
    let temp = installed();
    let seen = verdict(&temp, Stopped, Stopped, Stopped);
    assert_eq!((seen.world, seen.tone, seen.suggest_start), (World::DatabaseStopped, Tone::Attention, false));
    let seen = verdict(&temp, Stopped, Stopped, Unknown);
    assert_eq!((seen.world, seen.tone, seen.suggest_start), (World::DatabaseUnknown, Tone::Attention, false));
    // Not installed yet: first the installation.
    fs::remove_file(temp.path().join(r"client\system\l2.exe")).unwrap();
    assert_eq!(verdict(&temp, Stopped, Stopped, Stopped).world, World::Blocked);
}

#[test]
fn stale_build_and_no_model_are_remarks() {
    let temp = installed();
    temp.file(r"src\new.java", "");
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.tone, seen.ready, seen.suggest_start), (World::Playable, Tone::Attention, true, true));
    assert_eq!(seen.remarks, ["botsStale"]);
    assert_eq!((seen.parts_ready, seen.parts_total), (4, 4));
    fs::remove_file(temp.path().join(r"llm\bin\llama-server.exe")).unwrap();
    fs::remove_dir_all(temp.path().join(r"server\game\data\geodata")).unwrap();
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.remarks), (World::Playable, vec!["geodataNone", "botsStale", "llm"]));
    // The server runs: the remarks stay, the green goes.
    let seen = verdict(&temp, Up, Up, Up);
    assert_eq!((seen.world, seen.tone), (World::Running, Tone::Attention));
}

#[test]
fn no_client() {
    let temp = installed();
    fs::remove_file(temp.path().join(r"client\system\l2.exe")).unwrap();
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.ready, seen.suggest_start), (World::Blocked, false, false));
    assert_eq!(seen.blocking, ["client"]);
    assert_eq!((seen.parts_ready, seen.parts_total), (3, 4));
}

#[test]
fn failed_build_of_the_bots() {
    let temp = installed();
    temp.file(r"setup\logs\09_build_bots.log", "SETUP 09 FINISHED\r\nSETUP 09 FAILED");
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.suggest_start), (World::Blocked, false));
    assert_eq!(seen.blocking, ["bots"]);
    assert!(seen.remarks.is_empty());
}

#[test]
fn runs_though_not_installed() {
    let temp = TempDir::new();
    let seen = verdict(&temp, Up, Up, Up);
    assert_eq!((seen.world, seen.tone, seen.ready, seen.suggest_start), (World::Running, Tone::Attention, false, false));
    assert_eq!(seen.blocking, ["core", "database", "bots", "client"]);
    assert_eq!((seen.parts_ready, seen.parts_total), (0, 4));
}

#[test]
fn no_project_folder() {
    let seen = judge(false, &[], &runs(Stopped, Stopped, Up));
    assert_eq!((seen.world, seen.tone, seen.ready, seen.suggest_start), (World::NoRoot, Tone::Error, false, false));
}
