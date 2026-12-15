// What the Home page says about the world: one state out of "what is installed" and "what runs". A second server on the same
// database spoils the world, so nothing here advises a start while the server runs, is starting, or may be running.

use serde::Serialize;

use crate::running::{Activity, PortService, Running};
use crate::state::Component;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum World {
    NoRoot,
    Running,
    /// The login server runs, the game server does not yet.
    Starting,
    /// Another program holds a port of the server.
    Occupied,
    /// Windows did not say whether the server runs.
    Unknown,
    /// A part without which the game does not start is not ready.
    Blocked,
    DatabaseStopped,
    DatabaseUnknown,
    /// The game can be started, but something is worth repairing.
    Playable,
    Ready,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Tone {
    Ok,
    Attention,
    Error,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Verdict {
    pub world: World,
    pub tone: Tone,
    /// Nothing that is installed (or not) closes the launch.
    pub ready: bool,
    /// The page may name the file that starts the server.
    pub suggest_start: bool,
    /// Ids of the components that close the launch.
    pub blocking: Vec<&'static str>,
    /// Keys of state::keys::REMARKS.
    pub remarks: Vec<&'static str>,
    /// The components that can close the launch: how many do not, and how many there are.
    pub parts_ready: usize,
    pub parts_total: usize,
    /// A port of the server held by another program.
    pub occupied: Option<PortService>,
}

fn world(root_found: bool, blocked: bool, remarks: bool, running: &Running) -> World {
    let game = running.game_server.activity;
    let login = running.login_server.activity;
    let either = |activity: Activity| game == activity || login == activity;
    if !root_found {
        World::NoRoot
    } else if game == Activity::Running {
        World::Running
    } else if login == Activity::Running {
        World::Starting
    } else if either(Activity::Occupied) {
        World::Occupied
    } else if either(Activity::Unknown) {
        World::Unknown
    } else if blocked {
        World::Blocked
    } else {
        match running.database.activity {
            Activity::Running if remarks => World::Playable,
            Activity::Running => World::Ready,
            Activity::Stopped => World::DatabaseStopped,
            Activity::Occupied | Activity::Unknown => World::DatabaseUnknown,
        }
    }
}

pub fn judge(root_found: bool, components: &[Component], running: &Running) -> Verdict {
    let blocking: Vec<&'static str> = components.iter().filter(|c| c.blocks_launch).map(|c| c.id).collect();
    let remarks: Vec<&'static str> = components.iter().filter(|c| !c.blocks_launch).filter_map(|c| c.remark).collect();
    let parts_total = components.iter().filter(|c| c.launch_part).count();
    let world = world(root_found, !blocking.is_empty(), !remarks.is_empty(), running);
    let clean = blocking.is_empty() && remarks.is_empty();
    let tone = match world {
        World::NoRoot => Tone::Error,
        World::Ready | World::Running if clean => Tone::Ok,
        _ => Tone::Attention,
    };
    let occupied =
        [&running.game_server, &running.login_server].into_iter().find(|service| service.activity == Activity::Occupied);
    Verdict {
        world,
        tone,
        ready: root_found && blocking.is_empty(),
        suggest_start: matches!(world, World::Playable | World::Ready),
        parts_ready: parts_total - blocking.len(),
        parts_total,
        blocking,
        remarks,
        occupied: occupied.cloned(),
    }
}
