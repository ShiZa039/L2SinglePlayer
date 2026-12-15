// L2 Single Player launcher: the window, what is installed and what runs, the start of the world and of the game.
// It writes no file. The only connections are to the language models of this computer (health.rs), the only programs it starts are
// the start file of the server and the game (launch.rs).

// No console window behind the release build.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod closing;
mod fit;
mod health;
mod launch;
mod project;
mod root;
mod running;
mod state;
mod step_lock;
mod text;
mod verdict;
mod wake;
mod win;

#[cfg(test)]
mod tests;

use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Instant;

use tauri::{AppHandle, Emitter, Manager, State, WindowEvent, Wry};

use crate::closing::{Question, QUESTION_EVENT};
use crate::project::{Inspector, ProjectState, Windows};

/// Label of the main window in tauri.conf.json.
const MAIN_WINDOW: &str = "main";

#[tauri::command]
async fn project_state(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    let inspector = inspector.inner().clone();
    // The first check may read many files: not in the thread of the window.
    tauri::async_runtime::spawn_blocking(move || inspector.inspect()).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn wake_world(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    let inspector = inspector.inner().clone();
    tauri::async_runtime::spawn_blocking(move || inspector.wake_world()).await.map_err(|e| e.to_string())?
}

#[tauri::command]
async fn play(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    let inspector = inspector.inner().clone();
    tauri::async_runtime::spawn_blocking(move || inspector.play()).await.map_err(|e| e.to_string())?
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
        .manage(Arc::new(Inspector::new(env!("CARGO_PKG_VERSION"), given_root, exe_folder(), Windows)))
        .manage(fit::Asked::default())
        .manage(Question::default())
        .on_window_event(|window, event| match event {
            WindowEvent::Resized(_) | WindowEvent::Moved(_) => {
                let _ = fit::refit(window);
            }
            // The cross, Alt + F4 and the taskbar alike.
            WindowEvent::CloseRequested { api, .. } => {
                let app = window.app_handle();
                let world_lives = || app.state::<Arc<Inspector>>().world_lives();
                if !app.state::<Question>().may_close(Instant::now(), world_lives) {
                    api.prevent_close();
                    show_main_window(app);
                    let _ = app.emit(QUESTION_EVENT, ());
                }
            }
            _ => {}
        })
        .invoke_handler(tauri::generate_handler![
            project_state,
            wake_world,
            play,
            closing::stay,
            closing::close_launcher,
            fit::fit_window
        ])
        .run(tauri::generate_context!())
        .expect("the launcher window did not start");
}
