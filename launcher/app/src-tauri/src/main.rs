// L2 Single Player launcher: the window, what is installed and what runs, the start of the world and of the game.
// It writes no file. Its only connections are to 127.0.0.1: to the language models (health.rs) and to the web server of the game
// server of this folder for the settings of the bots, the state of the world and the actions on it (local_http.rs, module_api.rs,
// world_action.rs). It starts the start file of the server and the game, opens folders and addresses (launch.rs), and runs five steps
// of the setup without a window (hidden_step.rs): the memory of the game server, the rates, the slots of the bot AI model, the stop
// of the database of the game folder and the report on the bots.

// No console window behind the release build.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod author_settings;
mod closing;
mod fit;
mod health;
mod hidden_step;
mod launch;
mod llm_slots;
mod local_db;
mod local_http;
mod memory;
mod module_api;
mod outside;
mod pages;
mod project;
mod report;
mod root;
mod running;
mod server_memory;
mod server_rates;
mod state;
mod step_lock;
mod text;
mod verdict;
mod wake;
mod win;
mod win_memory;
mod world_action;

#[cfg(test)]
mod tests;

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Instant;

use tauri::{AppHandle, Emitter, Manager, State, WindowEvent, Wry};

use crate::author_settings::{AuthorSettings, SettingAnswer};
use crate::closing::{Question, QUESTION_EVENT};
use crate::hidden_step::StepFailure;
use crate::outside::Windows;
use crate::pages::Page;
use crate::project::{Inspector, ProjectState};
use crate::world_action::ActionAnswer;

/// Label of the main window in tauri.conf.json.
const MAIN_WINDOW: &str = "main";

/// Away from the thread of the window: a check may read many files, a step may take minutes.
async fn aside<T: Send + 'static>(
    inspector: State<'_, Arc<Inspector>>,
    work: impl FnOnce(&Inspector) -> T + Send + 'static,
) -> Result<T, String> {
    let inspector = inspector.inner().clone();
    tauri::async_runtime::spawn_blocking(move || work(&inspector)).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn project_state(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::inspect).await
}

#[tauri::command]
async fn wake_world(inspector: State<'_, Arc<Inspector>>, anyway: bool) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.wake_world(anyway)).await?
}

#[tauri::command]
async fn play(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::play).await?
}

#[tauri::command]
async fn set_server_memory(inspector: State<'_, Arc<Inspector>>, variant: usize) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.set_server_memory(variant)).await?
}

#[tauri::command]
async fn undo_server_memory(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::undo_server_memory).await?
}

/// The numbers for the file of rates by their keys. Err - one of them is not a key of the list or not a plain number.
#[tauri::command]
async fn set_server_rates(
    inspector: State<'_, Arc<Inspector>>,
    values: BTreeMap<String, String>,
) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.set_server_rates(&values)).await?
}

#[tauri::command]
async fn undo_server_rates(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::undo_server_rates).await?
}

#[tauri::command]
async fn set_llm_slots(inspector: State<'_, Arc<Inspector>>, slots: u32) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.set_llm_slots(slots)).await?
}

#[tauri::command]
async fn stop_database(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::stop_database).await?
}

#[tauri::command]
async fn open_page(inspector: State<'_, Arc<Inspector>>, page: Page) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.open_page(page)).await?
}

#[tauri::command]
async fn open_logs(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::open_logs).await?
}

#[tauri::command]
async fn make_report(inspector: State<'_, Arc<Inspector>>) -> Result<Option<StepFailure>, String> {
    aside(inspector, Inspector::make_report).await
}

/// The settings of the bots: from the server of the world, or read from life.ini when the world sleeps.
#[tauri::command]
async fn author_settings(inspector: State<'_, Arc<Inspector>>) -> Result<AuthorSettings, String> {
    aside(inspector, Inspector::author_settings).await
}

/// One key on a live world. Err - the key is not one of the list or the value is not one line (the code of the reason, the page
/// has the words): nothing was sent.
#[tauri::command]
async fn set_author_setting(
    inspector: State<'_, Arc<Inspector>>,
    key: String,
    value: String,
) -> Result<SettingAnswer, String> {
    aside(inspector, move |inspector| inspector.set_author_setting(&key, &value)).await?
}

/// One action of the closed list on a live world (world_action.rs). It comes as plain JSON: what is not understood must not be told
/// in an error, it may hold the key of the cloud. Err - the code of the reason, nothing was sent.
#[tauri::command]
async fn world_action(inspector: State<'_, Arc<Inspector>>, action: serde_json::Value) -> Result<ActionAnswer, String> {
    aside(inspector, move |inspector| inspector.world_action(action)).await?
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
            set_server_memory,
            undo_server_memory,
            set_server_rates,
            undo_server_rates,
            set_llm_slots,
            stop_database,
            open_page,
            open_logs,
            make_report,
            author_settings,
            set_author_setting,
            world_action,
            closing::stay,
            closing::close_launcher,
            fit::fit_window
        ])
        .run(tauri::generate_context!())
        .expect("the launcher window did not start");
}
