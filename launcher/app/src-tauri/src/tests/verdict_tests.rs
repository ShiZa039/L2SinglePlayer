use std::fs;
use std::time::Instant;

use super::state_tests::{all, installed};
use super::TempDir;
use crate::running::Activity::{self, Occupied, Running as Up, Starting, Stopped, Stopping, Unknown};
use crate::running::{DatabaseService, ModelService, PortService, Running};
use crate::state::Component;
use crate::verdict::{judge, Action, Facts, Tone, Verdict, World};
use crate::wake::Wake;

const WAKE: Option<Action> = Some(Action::Wake);
const PLAY: Option<Action> = Some(Action::Play);

fn port(activity: Activity, port: u16) -> PortService {
    PortService { activity, port, occupied_by: (activity == Occupied).then(|| "other.exe".to_string()) }
}

pub fn runs(game: Activity, login: Activity, database: Activity) -> Running {
    let model = |number: u16| ModelService { service: port(Stopped, number), installed: true, switched_off: false };
    Running {
        game_server: port(game, 7777),
        login_server: port(login, 2106),
        chat_model: model(8080),
        memory_model: model(8081),
        database: DatabaseService { activity: database, processes: Vec::new(), ports: None },
    }
}

fn with_wake(components: &[Component], running: &Running, wake: Wake) -> Verdict {
    judge(Facts { root_found: true, components, running, wake, updating: false, missing_files: Vec::new() })
}

fn verdict(temp: &TempDir, game: Activity, login: Activity, database: Activity) -> Verdict {
    with_wake(&all(temp), &runs(game, login, database), Wake::Idle)
}

/// Nothing runs but the database: what the installation alone says.
fn idle(temp: &TempDir) -> Verdict {
    verdict(temp, Stopped, Stopped, Up)
}

#[test]
fn ready_to_start() {
    let temp = installed();
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.tone, seen.ready, seen.action), (World::Ready, Tone::Quiet, true, WAKE));
    assert_eq!((seen.parts_ready, seen.parts_total), (4, 4));
    // The voice is missing here, and it is no remark.
    assert!(seen.remarks.is_empty() && seen.blocking.is_empty());
}

/// Every pair of the two servers with every memory of the start, with a step of the setup and without, on a complete and on an
/// empty project.
#[test]
fn the_whole_table() {
    use World::{
        GameStopped as Alone, LoginStopped as NoLogin, Occupied as Busy, Running as Works, Starting as Wakes, Stopping as Sleeps,
        Unknown as Dark,
    };
    let games = [Up, Starting, Stopping, Stopped, Occupied, Unknown];
    let logins = [Up, Starting, Stopped, Occupied, Unknown];
    // A row - the game server, a column - the login server, in the order of `games` and `logins`. None - the project decides.
    let table = [
        [Some(Works), Some(Wakes), Some(NoLogin), Some(NoLogin), Some(Works)],
        [Some(Wakes), Some(Wakes), Some(Wakes), Some(Wakes), Some(Wakes)],
        [Some(Sleeps), Some(Sleeps), Some(Sleeps), Some(Sleeps), Some(Sleeps)],
        [Some(Alone), Some(Alone), None, Some(Busy), Some(Dark)],
        [Some(Busy), Some(Busy), Some(Busy), Some(Busy), Some(Busy)],
        [Some(Dark), Some(Dark), Some(Dark), Some(Busy), Some(Dark)],
    ];
    let wakes = [Wake::Idle, Wake::Asked(Instant::now()), Wake::Loading, Wake::Failed, Wake::Works(1), Wake::Stopping(1)];
    let (complete, empty) = (all(&installed()), all(&TempDir::new()));
    let judged = |components: &[Component], running: &Running, wake: Wake, updating: bool| {
        judge(Facts { root_found: true, components, running, wake, updating, missing_files: Vec::new() })
    };
    let mut seen = 0;
    for (game, row) in games.into_iter().zip(table) {
        for (login, of_servers) in logins.into_iter().zip(row) {
            for (wake, updating) in wakes.into_iter().flat_map(|wake| [(wake, false), (wake, true)]) {
                for database in [Up, Stopped, Unknown] {
                    let case = format!("{game:?} {login:?} {wake:?} {updating} {database:?}");
                    let servers = if wake.under_way() && game != Up && game != Stopping { Some(Wakes) } else { of_servers };
                    let world = servers.or(updating.then_some(World::Updating));
                    let running = runs(game, login, database);

                    let on_empty = judged(&empty, &running, wake, updating);
                    assert_eq!(on_empty.world, world.unwrap_or(World::Blocked), "{case}");
                    assert_eq!(on_empty.action, None, "{case}");

                    let on_complete = judged(&complete, &running, wake, updating);
                    let idle = match database {
                        Up => World::Ready,
                        Stopped => World::DatabaseStopped,
                        _ => World::DatabaseUnknown,
                    };
                    assert_eq!(on_complete.world, world.unwrap_or(idle), "{case}");
                    assert_eq!(on_complete.wake_failed, wake == Wake::Failed, "{case}");
                    // A second server spoils the world: only when both are surely down, none is on its way and the files stand still.
                    let free = game == Stopped && login == Stopped && !wake.under_way() && !updating;
                    assert_eq!(on_complete.action == WAKE, free && database == Up, "{case}");
                    assert_eq!(on_complete.action == PLAY, game == Up && (login == Up || login == Unknown), "{case}");
                    seen += 1;
                }
            }
        }
    }
    assert_eq!(seen, 6 * 5 * 6 * 2 * 3);
}

#[test]
fn tones() {
    let temp = installed();
    for (game, login, tone) in [
        (Up, Up, Tone::Ok),
        (Stopped, Stopped, Tone::Quiet),
        (Starting, Up, Tone::Quiet),
        (Stopping, Up, Tone::Quiet),
        (Up, Stopped, Tone::Attention),
        (Stopped, Up, Tone::Attention),
        (Occupied, Stopped, Tone::Attention),
        (Unknown, Stopped, Tone::Attention),
    ] {
        assert_eq!(verdict(&temp, game, login, Up).tone, tone, "{game:?} {login:?}");
    }
}

#[test]
fn no_start_files() {
    let temp = installed();
    let missing_files = vec!["run/game"];
    let judged = |temp: &TempDir, game: Activity, database: Activity| {
        let (components, running) = (all(temp), runs(game, Stopped, database));
        let missing_files = missing_files.clone();
        judge(Facts { root_found: true, components: &components, running: &running, wake: Wake::Idle, updating: false, missing_files })
    };
    let seen = judged(&temp, Stopped, Up);
    assert_eq!((seen.world, seen.action, &seen.missing_files), (World::NoStartFile, None, &missing_files));
    // The wizard makes them after the database: that is not the first thing to do here.
    assert_eq!(judged(&temp, Stopped, Stopped).world, World::NoStartFile);
    assert_eq!(judged(&TempDir::new(), Stopped, Up).world, World::Blocked);
    assert_eq!(judged(&temp, Up, Up).world, World::LoginStopped);
}

#[test]
fn unknown_servers() {
    let temp = installed();
    for (game, login) in [(Unknown, Stopped), (Stopped, Unknown)] {
        let seen = verdict(&temp, game, login, Up);
        assert_eq!((seen.world, seen.tone, seen.action), (World::Unknown, Tone::Attention, None));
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
    assert_eq!((seen.world, seen.tone, seen.action), (World::DatabaseStopped, Tone::Attention, None));
    let seen = verdict(&temp, Stopped, Stopped, Unknown);
    assert_eq!((seen.world, seen.tone, seen.action), (World::DatabaseUnknown, Tone::Attention, None));
    // Not installed yet: first the installation.
    fs::remove_file(temp.path().join(r"client\system\l2.exe")).unwrap();
    assert_eq!(verdict(&temp, Stopped, Stopped, Stopped).world, World::Blocked);
}

#[test]
fn stale_build_and_no_model_are_remarks() {
    let temp = installed();
    temp.file(r"src\new.java", "");
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.tone, seen.ready, seen.action), (World::Playable, Tone::Quiet, true, WAKE));
    assert_eq!(seen.remarks, ["botsStale"]);
    assert_eq!((seen.parts_ready, seen.parts_total), (4, 4));
    fs::remove_file(temp.path().join(r"llm\bin\llama-server.exe")).unwrap();
    fs::remove_dir_all(temp.path().join(r"server\game\data\geodata")).unwrap();
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.remarks), (World::Playable, vec!["geodataNone", "botsStale", "llm"]));
    // The remarks stay while the world works.
    let seen = verdict(&temp, Up, Up, Up);
    assert_eq!((seen.world, seen.tone, seen.action, seen.remarks.len()), (World::Running, Tone::Ok, PLAY, 3));
}

#[test]
fn no_client() {
    let temp = installed();
    fs::remove_file(temp.path().join(r"client\system\l2.exe")).unwrap();
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.ready, seen.action), (World::Blocked, false, None));
    assert_eq!(seen.blocking, ["client"]);
    assert_eq!((seen.parts_ready, seen.parts_total), (3, 4));
    // The world works, and there is nothing to enter it with.
    let seen = verdict(&temp, Up, Up, Up);
    assert_eq!((seen.world, seen.action), (World::Running, None));
}

#[test]
fn failed_build_of_the_bots() {
    let temp = installed();
    temp.file(r"setup\logs\09_build_bots.log", "SETUP 09 FINISHED\r\nSETUP 09 FAILED");
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.action), (World::Blocked, None));
    assert_eq!(seen.blocking, ["bots"]);
    // The server works with the bots of an older build: the game is open.
    assert_eq!(verdict(&temp, Up, Up, Up).action, PLAY);
    assert!(seen.remarks.is_empty());
}

#[test]
fn runs_though_not_installed() {
    let temp = TempDir::new();
    let seen = verdict(&temp, Up, Up, Up);
    assert_eq!((seen.world, seen.tone, seen.ready, seen.action), (World::Running, Tone::Ok, false, None));
    assert_eq!(seen.blocking, ["core", "database", "bots", "client"]);
    assert_eq!((seen.parts_ready, seen.parts_total), (0, 4));
}

#[test]
fn no_project_folder() {
    let running = runs(Stopped, Stopped, Up);
    let wake = Wake::Asked(Instant::now());
    let seen = judge(Facts { root_found: false, components: &[], running: &running, wake, updating: true, missing_files: Vec::new() });
    assert_eq!((seen.world, seen.tone, seen.ready, seen.action), (World::NoRoot, Tone::Error, false, None));
}
