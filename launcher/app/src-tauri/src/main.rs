// L2 Single Player launcher, the first version: the window and one command that tells what is installed and what runs.
// It only reads: no file is written, no process is started, no connection is opened.

// No console window behind the release build.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod project;
mod root;
mod running;
mod state;
mod text;
mod verdict;
mod win;

#[cfg(test)]
mod tests;

use std::path::{Path, PathBuf};
use std::sync::Arc;

use tauri::{AppHandle, Manager, State, Wry};

use crate::project::{Inspector, ProjectState};

/// Label of the main window in tauri.conf.json.
const MAIN_WINDOW: &str = "main";

#[tauri::command]
async fn project_state(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    let inspector = inspector.inner().clone();
    // The first check may read many files: not in the thread of the window.
    tauri::async_runtime::spawn_blocking(move || inspector.inspect()).await.map_err(|e| e.to_string())
}

fn show_main_window(app: &AppHandle<Wry>) {
    if let Some(window) = app.get_webview_window(MAIN_WINDOW) {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
    }
}

fn exe_folder() -> PathBuf {
    std::env::current_exe().ok().and_then(|exe| exe.parent().map(Path::to_path_buf)).unwrap_or_default()
}

fn main() {
    let given_root = root::root_argument(std::env::args_os().skip(1));
    tauri::Builder::default()
        // Must be the first plugin (plugin README): a second start hands over to the first one and exits.
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| show_main_window(app)))
        .manage(Arc::new(Inspector::new(env!("CARGO_PKG_VERSION"), given_root, exe_folder())))
        .invoke_handler(tauri::generate_handler![project_state])
        .run(tauri::generate_context!())
        .expect("the launcher window did not start");
}
