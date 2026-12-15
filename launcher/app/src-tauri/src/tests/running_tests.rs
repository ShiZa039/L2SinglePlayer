use std::collections::HashMap;
use std::net::{Ipv4Addr, Ipv6Addr, TcpListener};

use windows::Win32::Foundation::{ERROR_ACCESS_DENIED, ERROR_NO_MORE_FILES, WIN32_ERROR};

use crate::running::{decide, Activity, Observed};
use crate::win;

#[test]
fn only_no_more_files_ends_the_list_of_processes() {
    let error = |code: WIN32_ERROR| windows::core::Error::from_hresult(code.to_hresult());
    assert!(win::is_end_of_list(&error(ERROR_NO_MORE_FILES)));
    assert!(!win::is_end_of_list(&error(ERROR_ACCESS_DENIED)));
}

fn names(list: &[(u32, &str)]) -> Option<HashMap<u32, String>> {
    Some(list.iter().map(|(pid, name)| (*pid, name.to_string())).collect())
}

fn seen(v4: &[(u16, u32)], v6: &[(u16, u32)], processes: &[(u32, &str)]) -> Observed {
    Observed { listeners_v4: Some(v4.to_vec()), listeners_v6: Some(v6.to_vec()), processes: names(processes) }
}

#[test]
fn everything_runs() {
    let run = decide(&seen(
        &[(8080, 3), (3306, 4)],
        &[(7777, 1), (2106, 2), (3306, 4), (33060, 4)],
        &[(1, "java.exe"), (2, "JAVA.EXE"), (3, "llama-server.exe"), (4, "mariadbd.exe")],
    ));
    assert_eq!(run.game_server.activity, Activity::Running);
    assert_eq!(run.login_server.activity, Activity::Running);
    assert_eq!(run.chat_model.activity, Activity::Running);
    assert_eq!(run.database.activity, Activity::Running);
    assert_eq!(run.database.processes, ["mariadbd.exe"]);
    assert_eq!(run.database.ports, Some(vec![3306, 33060]));
}

#[test]
fn two_database_servers() {
    let listeners = [(3306, 4), (3307, 5), (135, 6)];
    let run = decide(&seen(&listeners, &[], &[(4, "mysqld.exe"), (5, "mariadbd.exe"), (6, "svchost.exe")]));
    assert_eq!(run.database.processes, ["mariadbd.exe", "mysqld.exe"]);
    assert_eq!(run.database.ports, Some(vec![3306, 3307]));
}

#[test]
fn nothing_runs() {
    let run = decide(&seen(&[(135, 9)], &[], &[(9, "svchost.exe"), (10, "java.exe")]));
    for service in [&run.game_server, &run.login_server, &run.chat_model] {
        assert_eq!((service.activity, &service.occupied_by), (Activity::Stopped, &None));
    }
    assert_eq!(run.database.activity, Activity::Stopped);
}

#[test]
fn port_of_another_program() {
    let run = decide(&seen(&[(7777, 5), (8080, 1)], &[], &[(5, "nginx.exe"), (1, "java.exe")]));
    assert_eq!((run.game_server.activity, run.game_server.occupied_by.as_deref()), (Activity::Occupied, Some("nginx.exe")));
    assert_eq!((run.chat_model.activity, run.chat_model.occupied_by.as_deref()), (Activity::Occupied, Some("java.exe")));
}

#[test]
fn failed_calls_are_unknown_not_stopped() {
    let run = decide(&Observed::default());
    assert_eq!(run.game_server.activity, Activity::Unknown);
    assert_eq!(run.database.activity, Activity::Unknown);

    // Names without ports.
    let run = decide(&Observed { processes: names(&[(4, "mysqld.exe")]), ..Observed::default() });
    assert_eq!(run.game_server.activity, Activity::Unknown);
    assert_eq!((run.database.activity, run.database.ports), (Activity::Running, None));

    // Half of the table: what is seen counts, what is not seen is unknown.
    let half = Observed { listeners_v4: None, listeners_v6: Some(vec![(7777, 1)]), processes: names(&[(1, "java.exe")]) };
    let run = decide(&half);
    assert_eq!(run.game_server.activity, Activity::Running);
    assert_eq!(run.login_server.activity, Activity::Unknown);

    // A listener whose process has no name.
    assert_eq!(decide(&seen(&[(7777, 77)], &[], &[])).game_server.activity, Activity::Unknown);
    let nameless = Observed { processes: None, ..seen(&[(7777, 1)], &[], &[]) };
    assert_eq!(decide(&nameless).game_server.activity, Activity::Unknown);
}

#[test]
fn windows_shows_our_own_listeners() {
    let v4 = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let pid = std::process::id();
    let port = v4.local_addr().unwrap().port();
    assert!(win::listeners_v4().unwrap().contains(&(port, pid)));
    if let Ok(v6) = TcpListener::bind((Ipv6Addr::LOCALHOST, 0)) {
        let port = v6.local_addr().unwrap().port();
        assert!(win::listeners_v6().unwrap().contains(&(port, pid)));
    }
    let own = std::env::current_exe().unwrap().file_name().unwrap().to_string_lossy().into_owned();
    assert_eq!(win::process_names().unwrap().get(&pid), Some(&own));
}
