// L2 Single Player launcher: the window, what is installed and what runs, the start of the world and of the game.
// The only files it writes itself are the screens of the steps of the installation and of the update, in setup\logs: 01_setup.log and
// launcher_step.log (setup_job.rs). Its connections are to 127.0.0.1: to the language models (health.rs) and to the web server of the
// game server of this folder for the settings of the bots, the state of the world and the actions on it (local_http.rs, module_api.rs,
// world_action.rs). Two questions leave this computer, both by git to the main repository on GitHub (update_check.rs): the last commit of
// the branch of this folder, when the page asks for it, and the names of the files of that branch, before an update of a folder with a
// database of its own. The second one keeps a repository in setup\tmp\launcher_look for its few seconds.
// It starts the start file of the server and the game, opens folders and addresses (launch.rs), and runs steps of the setup without a
// window (hidden_step.rs): the memory of the game server, the rates, the slots of the bot AI model, the stop of the database of the
// game folder, the report on the bots; for the installation - 01, 32, 02, 09 and 06, for the update - 23 (setup_plan.rs). These steps
// download what they need themselves.
// It ends processes, and only of this folder of the game (folder_processes.rs, sleep.rs): when the player puts the world to sleep and
// the game server has ended by itself - the login server, the language models and the windows of their start files; the game server
// itself - only when it did not end and the player answered so. The database and its watchman are never among them.

// No console window behind the release build.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod author_settings;
mod closing;
mod fit;
mod folder_processes;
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
mod project_git;
mod report;
mod root;
mod running;
mod server_memory;
mod server_rates;
mod setup_job;
mod setup_plan;
mod setup_progress;
mod sleep;
mod sleep_view;
mod sleeper;
mod state;
mod step_lock;
mod text;
mod update_check;
mod verdict;
mod wake;
mod win;
mod win_memory;
mod world_action;
mod world_part;

#[cfg(test)]
mod tests;

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{Duration, Instant};

use tauri::{AppHandle, Emitter, Manager, State, WindowEvent, Wry};

use crate::author_settings::{AuthorSettings, SettingAnswer};
use crate::closing::{Question, QUESTION_EVENT};
use crate::hidden_step::StepFailure;
use crate::outside::Windows;
use crate::pages::Page;
use crate::project::{Inspector, ProjectState};
use crate::update_check::UpdateAnswer;
use crate::world_action::ActionAnswer;

/// Label of the main window in tauri.conf.json.
const MAIN_WINDOW: &str = "main";
/// How often a world that falls asleep is looked after without the page.
const LOOK_AFTER: Duration = Duration::from_secs(1);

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

/// "Put the world to sleep"; `close` - and close the launcher when it sleeps. What stood in the way is in the answer (`sleep.refusal`),
/// as with the four below.
#[tauri::command]
async fn sleep_world(inspector: State<'_, Arc<Inspector>>, close: bool) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.sleep_world(close)).await
}

#[tauri::command]
async fn restart_world(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::restart_world).await
}

#[tauri::command]
async fn cancel_world_stop(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::cancel_world_stop).await
}

#[tauri::command]
async fn answer_stuck(inspector: State<'_, Arc<Inspector>>, force: bool) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.answer_stuck(force)).await
}

#[tauri::command]
async fn keep_launcher_open(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::keep_launcher_open).await
}

/// Sets up what is missing. The answer comes at once: the work goes on by itself and is seen in `setup.job` of every check. `sleep` -
/// the player agrees to put the world to sleep first. Not begun - `stepFailure` says why.
#[tauri::command]
async fn install_server(inspector: State<'_, Arc<Inspector>>, sleep: bool) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.install_server(sleep)).await
}

/// The same for the update. `channel` - "main" or "stage", only for a folder from a ZIP. Err "notAChannel" - any other word.
#[tauri::command]
async fn update_project(
    inspector: State<'_, Arc<Inspector>>,
    sleep: bool,
    channel: Option<String>,
) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.update_project(sleep, channel.as_deref())).await?
}

#[tauri::command]
async fn check_update(inspector: State<'_, Arc<Inspector>>) -> Result<UpdateAnswer, String> {
    aside(inspector, Inspector::check_update).await
}

#[tauri::command]
async fn open_setup_log(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::open_setup_log).await?
}

#[tauri::command]
async fn open_geodata_folder(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::open_geodata_folder).await?
}

/// Lives as long as the launcher. A world that falls asleep must reach its end also when the page of a hidden window rests.
fn look_after_the_sleep(app: AppHandle<Wry>) {
    std::thread::spawn(move || loop {
        std::thread::sleep(LOOK_AFTER);
        if app.state::<Arc<Inspector>>().look_after_the_sleep() {
            if let Some(window) = app.get_webview_window(MAIN_WINDOW) {
                let _ = window.destroy();
            }
        }
    });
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
        .setup(|app| {
            look_after_the_sleep(app.handle().clone());
            Ok(())
        })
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
            sleep_world,
            restart_world,
            cancel_world_stop,
            answer_stuck,
            keep_launcher_open,
            install_server,
            update_project,
            check_update,
            open_setup_log,
            open_geodata_folder,
            closing::stay,
            closing::close_launcher,
            fit::fit_window
        ])
        .run(tauri::generate_context!())
        .expect("the launcher window did not start");
}
