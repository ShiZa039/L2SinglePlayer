// What runs right now, without a single connection: who listens on which TCP port, and the names of the processes.

use std::collections::{BTreeSet, HashMap};

use serde::Serialize;

use crate::win;

const GAME_PORT: u16 = 7777;
const LOGIN_PORT: u16 = 2106;
const CHAT_MODEL_PORT: u16 = 8080;
const JAVA: &[&str] = &["java.exe"];
const CHAT_MODEL: &[&str] = &["llama-server.exe"];
const DATABASES: &[&str] = &["mariadbd.exe", "mysqld.exe"];

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Activity {
    Running,
    Stopped,
    /// Another program listens on the port.
    Occupied,
    /// Windows gave no answer: this is not "stopped".
    Unknown,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PortService {
    pub activity: Activity,
    pub port: u16,
    pub occupied_by: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct DatabaseService {
    pub activity: Activity,
    /// The names of the running database servers: there may be more than one.
    pub processes: Vec<String>,
    /// None - the ports are not known.
    pub ports: Option<Vec<u16>>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Running {
    pub game_server: PortService,
    pub login_server: PortService,
    pub chat_model: PortService,
    pub database: DatabaseService,
}

/// The answers of Windows; None - that call failed.
#[derive(Debug, Default)]
pub struct Observed {
    pub listeners_v4: Option<Vec<(u16, u32)>>,
    pub listeners_v6: Option<Vec<(u16, u32)>>,
    pub processes: Option<HashMap<u32, String>>,
}

impl Observed {
    fn listeners(&self) -> impl Iterator<Item = (u16, u32)> + '_ {
        self.listeners_v4.iter().chain(&self.listeners_v6).flatten().copied()
    }

    fn all_ports_seen(&self) -> bool {
        self.listeners_v4.is_some() && self.listeners_v6.is_some()
    }
}

fn is_one_of(name: &str, wanted: &[&str]) -> bool {
    wanted.iter().any(|one| one.eq_ignore_ascii_case(name))
}

fn port_service(seen: &Observed, port: u16, wanted: &[&str]) -> PortService {
    let owners: BTreeSet<u32> = seen.listeners().filter(|(listened, _)| *listened == port).map(|(_, pid)| pid).collect();
    let name_of = |pid: &u32| seen.processes.as_ref().and_then(|names| names.get(pid));
    let names: Vec<&String> = owners.iter().filter_map(name_of).collect();
    let (activity, occupied_by) = if names.iter().any(|name| is_one_of(name, wanted)) {
        (Activity::Running, None)
    } else if names.len() < owners.len() {
        // Somebody listens, but the owner has no name: it may be ours as well.
        (Activity::Unknown, None)
    } else if let Some(name) = names.first() {
        (Activity::Occupied, Some(name.to_string()))
    } else if seen.all_ports_seen() {
        (Activity::Stopped, None)
    } else {
        (Activity::Unknown, None)
    };
    PortService { activity, port, occupied_by }
}

fn database_service(seen: &Observed) -> DatabaseService {
    let Some(processes) = &seen.processes else {
        return DatabaseService { activity: Activity::Unknown, processes: Vec::new(), ports: None };
    };
    let servers: HashMap<u32, &String> =
        processes.iter().filter(|(_, name)| is_one_of(name, DATABASES)).map(|(pid, name)| (*pid, name)).collect();
    if servers.is_empty() {
        return DatabaseService { activity: Activity::Stopped, processes: Vec::new(), ports: None };
    }
    let ports: BTreeSet<u16> =
        seen.listeners().filter(|(_, owner)| servers.contains_key(owner)).map(|(port, _)| port).collect();
    let names: BTreeSet<&String> = servers.into_values().collect();
    DatabaseService {
        activity: Activity::Running,
        processes: names.into_iter().cloned().collect(),
        ports: (seen.all_ports_seen() || !ports.is_empty()).then(|| ports.into_iter().collect()),
    }
}

/// The table of ports plus the names of processes -> what runs.
pub fn decide(seen: &Observed) -> Running {
    Running {
        game_server: port_service(seen, GAME_PORT, JAVA),
        login_server: port_service(seen, LOGIN_PORT, JAVA),
        chat_model: port_service(seen, CHAT_MODEL_PORT, CHAT_MODEL),
        database: database_service(seen),
    }
}

pub fn look() -> Running {
    // Ports first: a process that starts in between is then at least in the list of names.
    let listeners_v4 = win::listeners_v4().ok();
    let listeners_v6 = win::listeners_v6().ok();
    decide(&Observed { listeners_v4, listeners_v6, processes: win::process_names().ok() })
}
