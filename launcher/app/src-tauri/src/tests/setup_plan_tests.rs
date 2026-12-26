use std::fs;

use super::local_db_tests::{make_database, MARK};
use super::project_tests::source;
use super::start_tests::{project, steps, FakeWindows, Scene};
use super::state_tests::{all, installed};
use super::TempDir;
use crate::hidden_step::FailureKind;
use crate::outside::Outside;
use crate::project_git::Folder;
use crate::running::Java;
use crate::setup_plan::StageId::{Asleep, Bots, Core, Database, Download, Replace, Schema};
use crate::setup_plan::{
    a_step_runs, closed, install_plan, order, path_fits, phases, rest_after_core, servers, usual_seconds, Channel, Closed, Geodata,
    Growing, InstallClosed, InstallPlan, JobKind, Order, Servers, StageId, Wish, GIT_BYTES, MARIADB_BYTES,
};
use crate::state::Log;
use crate::update_check::REPOSITORY;

const LOG_02: &str = r"setup\logs\02_database.log";

fn plan(temp: &TempDir) -> InstallPlan {
    install_plan(temp.path(), &all(temp), Log::AtRest)
}

fn stages(temp: &TempDir) -> Vec<StageId> {
    plan(temp).stages
}

#[test]
fn what_a_folder_lacks() {
    // Just unpacked.
    let temp = TempDir::new();
    let new = InstallPlan {
        stages: vec![Core, Database, Schema, Bots],
        seconds: 514,
        geodata: Some(Geodata::None),
        closed: Some(InstallClosed::Path),
    };
    assert_eq!(plan(&temp), new);
    // After step 01, then after 32.
    temp.folder(r"tools\jdk-27+35");
    temp.folder(r"tools\apache-ant-1.10.15");
    temp.file(r"L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip", "zip");
    assert_eq!(stages(&temp), [Database, Schema, Bots]);
    make_database(&temp);
    // The program of the server is not where the start files look for it: they are made by step 02.
    assert!(stages(&temp).contains(&Schema) && stages(&temp).contains(&Bots));

    // Everything is in place, on the database of the system.
    let temp = project();
    assert_eq!(plan(&temp), InstallPlan { stages: vec![], seconds: 0, geodata: None, closed: None });
    // The core is not fit for the bots: the build comes after it anew.
    let unfit = temp.file(r"setup\logs\09_core_unfit.txt", "");
    assert_eq!(stages(&temp), [Core, Bots]);
    fs::remove_file(unfit).unwrap();
    // Only an old build.
    let new = temp.file(r"src\new.java", "");
    assert_eq!(plan(&temp), InstallPlan { stages: vec![Bots], seconds: 122, geodata: None, closed: None });
    fs::remove_file(new).unwrap();
}

/// Only the installation is hindered, and only by what it has to make.
#[test]
fn what_cannot_be_made_here() {
    let closed = |temp: &TempDir| plan(temp).closed;
    let temp = TempDir::plain();
    steps(&temp);
    assert_eq!((stages(&temp), closed(&temp)), (vec![Core, Database, Schema, Bots], None));
    // A project of before step 32: known at once, not after the core was built.
    fs::remove_file(temp.path().join(r"setup\32_local_db.ps1")).unwrap();
    assert_eq!(closed(&temp), Some(InstallClosed::NoStep));
    // The path is named first: another folder needs other files anyway.
    assert_eq!(closed(&TempDir::new()), Some(InstallClosed::Path));

    // The bots alone are built in any path, and nobody needs step 32 for them.
    let temp = project();
    temp.file(r"src\new.java", "");
    fs::remove_file(temp.path().join(r"setup\32_local_db.ps1")).unwrap();
    assert_eq!((stages(&temp), closed(&temp)), (vec![Bots], None));
    // Nothing is needed - nothing is missed.
    fs::remove_file(temp.path().join(r"src\new.java")).unwrap();
    assert_eq!((stages(&temp), closed(&temp)), (vec![], None));
    fs::remove_file(temp.path().join(r"setup\09_build_bots.ps1")).unwrap();
    assert_eq!((stages(&temp), closed(&temp)), (vec![Bots], Some(InstallClosed::NoStep)));
    let word = |closed| serde_json::to_value(closed).unwrap();
    assert_eq!([InstallClosed::Path, InstallClosed::NoStep].map(word), ["path", "noStep"]);
}

/// (the mark, the server is unpacked, the log of step 02) -> what the plan has of the database, the bots and the geodata, and whether
/// the rest after the core is for the wizard.
#[test]
fn whose_database_it_is() {
    const READY: &str = r#"{"format":1,"state":"ready"}"#;
    const CREATING: &str = r#"{"format":1,"state":"creating"}"#;
    const DONE: Option<&str> = Some("SETUP 02 FINISHED");
    const FAILED: Option<&str> = Some("SETUP 02 FAILED: no password");
    let (whole, nothing) = (vec![Database, Schema, Bots, StageId::Geodata], vec![]);
    let (rest, of_step_02) = (vec![Bots, StageId::Geodata], vec![Schema, Bots, StageId::Geodata]);
    type Case<'a> = (Option<&'a str>, bool, Option<&'a str>, &'a Vec<StageId>, bool);
    let cases: [Case; 13] = [
        // A new folder.
        (None, false, None, &whole, false),
        (None, false, Some(""), &whole, false),
        (None, false, FAILED, &whole, false),
        // The database of the system: step 02 has worked without a mark.
        (None, true, DONE, &rest, false),
        (None, true, FAILED, &rest, false),
        (None, true, None, &rest, false),
        // The same, and step 01 has set the server aside.
        (None, false, DONE, &nothing, true),
        // The database of the folder.
        (Some(READY), true, DONE, &rest, false),
        (Some(READY), true, FAILED, &of_step_02, false),
        (Some(READY), false, DONE, &of_step_02, false),
        (Some(READY), false, None, &of_step_02, false),
        // Broken off: the port may be another one after step 32.
        (Some(CREATING), true, DONE, &whole, false),
        (Some(CREATING), false, None, &whole, false),
    ];
    for (mark, server, log, expected, for_the_wizard) in cases {
        let temp = TempDir::plain();
        temp.folder(r"tools\jdk-27+35");
        temp.folder(r"tools\apache-ant-1.10.15");
        temp.file(r"L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip", "zip");
        temp.file(r"geodata_src\geo.zip", "");
        if let Some(mark) = mark {
            make_database(&temp);
            temp.file(MARK, mark);
        }
        if server {
            temp.folder(r"server\game\config");
        }
        if let Some(log) = log {
            temp.file(LOG_02, log);
        }
        let case = format!("{mark:?} {server} {log:?}");
        assert_eq!(&stages(&temp), expected, "{case}");
        // The same folder with a core to build, and what is left of the work when it is built.
        let unfit = temp.file(r"setup\logs\09_core_unfit.txt", "");
        let with_core: Vec<StageId> = [Core].into_iter().chain(expected.iter().copied()).collect();
        assert_eq!(stages(&temp), with_core, "{case}");
        fs::remove_file(unfit).unwrap();
        let after = rest_after_core(temp.path(), &all(&temp), Log::AtRest, &[Bots]);
        let expected = if for_the_wizard { Err(FailureKind::WizardDatabase) } else { Ok(expected.clone()) };
        assert_eq!(after, expected, "{case}");
    }
}

/// What was planned is not lost: the bots are built on a new core even when their last build was good.
#[test]
fn the_plan_after_the_core() {
    let temp = project();
    let after = |planned: &[StageId]| rest_after_core(temp.path(), &all(&temp), Log::AtRest, planned).unwrap();
    assert_eq!(after(&[Bots]), [Bots]);
    // Step 01 has set the server aside, and the folder has a database of its own.
    make_database(&temp);
    fs::rename(temp.path().join("server"), temp.folder("backup").join("server_other_core")).unwrap();
    assert_eq!(after(&[Bots]), [Schema, Bots]);
    temp.file(r"geodata_src\geo.zip", "");
    assert_eq!(after(&[Bots]), [Schema, Bots, StageId::Geodata]);
}

#[test]
fn a_database_of_the_folder() {
    let temp = project();
    make_database(&temp);
    assert_eq!(stages(&temp), []);
    // The schema was not finished.
    temp.file(LOG_02, "SETUP 02 FAILED: no tables");
    assert_eq!(stages(&temp), [Schema]);
    // Step 32 broke off: step 02 comes after it even with the tables in place, the port may be another one.
    temp.file(MARK, r#"{"format":1,"state":"creating"}"#);
    assert_eq!(stages(&temp), [Database, Schema]);
    temp.file(LOG_02, "SETUP 02 FINISHED");
    assert_eq!(stages(&temp), [Database, Schema]);
    // Its program is gone.
    make_database(&temp);
    assert_eq!(stages(&temp), []);
    fs::remove_file(temp.path().join(r"tools\mariadb\bin\mariadbd.exe")).unwrap();
    assert_eq!(stages(&temp), [Database, Schema]);
}

/// The log is closed to us: nothing is done to a database one knows nothing of.
#[test]
fn a_log_that_is_not_read() {
    let temp = project();
    make_database(&temp);
    fs::remove_file(temp.path().join(LOG_02)).unwrap();
    assert_eq!(stages(&temp), [Schema]);
    assert_eq!(install_plan(temp.path(), &all(&temp), Log::BeingWritten).stages, []);
}

#[test]
fn geodata() {
    let of = |files: &[&str]| {
        let temp = installed();
        fs::remove_dir_all(temp.path().join(r"server\game\data\geodata")).unwrap();
        for file in files {
            temp.file(&format!(r"geodata_src\{file}"), "");
        }
        let InstallPlan { stages, geodata, .. } = plan(&temp);
        assert_eq!(stages.contains(&StageId::Geodata), geodata == Some(Geodata::Zip), "{files:?}");
        geodata.unwrap()
    };
    assert_eq!(of(&[]), Geodata::None);
    assert_eq!(of(&["readme.txt", "1.l2j"]), Geodata::None);
    assert_eq!(of(&["GeoData.ZIP"]), Geodata::Zip);
    assert_eq!(of(&[r"pack\deep\22_18.L2J"]), Geodata::Zip);
    assert_eq!(of(&[r"pack\22_18.l2d", "a.rar"]), Geodata::L2d);
    assert_eq!(of(&["22_18.l2d", "22_18.l2j"]), Geodata::Zip);
    assert_eq!(of(&["geo.7z"]), Geodata::Packed);
    // Step 06 has unpacked the archive already, and there was nothing for it.
    assert_eq!(of(&["geo.zip", r"geo\22_18.l2d"]), Geodata::L2d);
    // It looks for archives in the folder itself only.
    assert_eq!(of(&[r"deep\geo.zip"]), Geodata::None);
}

#[test]
fn paths() {
    for (path, fits) in [
        (r"D:\L2Offline", true),
        (r"C:\Games\L2_(beta)&more", true),
        (r"D:\My games\L2", false),
        (r"D:\Игры\L2", false),
        (r"C:\program files\L2", false),
        (r"C:\Program_Files\L2", true),
    ] {
        assert_eq!(path_fits(path.as_ref()), fits, "{path}");
    }
}

#[test]
fn what_the_servers_do() {
    for (scene, expected) in [
        (Scene::Nothing, Servers::Down),
        (Scene::ModelsAlone, Servers::Down),
        (Scene::GamePortTaken, Servers::Down),
        (Scene::LoginAlone, Servers::Up),
        (Scene::GameLoads, Servers::Up),
        (Scene::Works, Servers::Up),
        (Scene::Dark, Servers::Unknown),
    ] {
        let windows = FakeWindows::new(scene);
        assert_eq!(servers(&windows.observe()), expected);
    }
    // A java closed to us beside a taken port: it may be the server.
    let windows = FakeWindows::new(Scene::GamePortTaken);
    windows.also_tells(|seen| drop(seen.java.insert(77, Java::Hidden)));
    assert_eq!(servers(&windows.observe()), Servers::Unknown);
}

#[test]
fn when_it_is_closed() {
    assert_eq!(closed(Servers::Down, false, false), None);
    assert_eq!(closed(Servers::Up, true, false), None);
    assert_eq!(closed(Servers::Up, false, false), Some(Closed::World));
    assert_eq!(closed(Servers::Unknown, true, false), Some(Closed::Unknown));
    assert_eq!(closed(Servers::Up, false, true), Some(Closed::Busy));
}

/// (the numbers of the steps, the arguments, the stages) of a press.
fn pressed(order: Order) -> (Vec<&'static str>, Vec<String>, Vec<StageId>) {
    let stages = order.stages();
    (order.runs.iter().map(|run| run.step.number).collect(), order.runs.into_iter().flat_map(|run| run.args).collect(), stages)
}

#[test]
fn what_a_press_comes_to() {
    let (zip, nothing) = (Folder::Zip, lacks(&[]));
    let full = lacks(&[Core, Database, Schema, Bots, StageId::Geodata]);
    let done = order(Wish::Install, false, None, false, true, &full, &zip).unwrap();
    assert_eq!(done.kind, JobKind::Install);
    let (steps, args, stages) = pressed(done);
    assert_eq!((steps, args.len(), stages), (vec!["01", "32", "02", "09", "06"], 0, full.stages.clone()));
    let shut = Err(FailureKind::Closed);
    assert_eq!(order(Wish::Install, true, None, false, false, &nothing, &zip), shut);

    let git = |branch: &str, channel| Folder::Git { branch: branch.into(), sha: "a".repeat(40), channel };
    let update = |picked: Option<&str>, folder: &Folder| {
        order(Wish::Update(picked.and_then(Channel::of)), true, None, true, false, &nothing, folder).map(pressed)
    };
    // With a database of the folder the same branch is looked at before the world falls asleep.
    for (picked, folder, branch) in [(None, &git("dev", true), "dev"), (Channel::of("stage"), &zip, "stage")] {
        let done = order(Wish::Update(picked), true, None, true, true, &nothing, folder).unwrap();
        assert_eq!((done.look.as_deref(), &done.runs[0].args[1][..]), (Some(branch), branch));
        assert_eq!(done.stages(), [StageId::Look, Asleep, Download, Replace, Bots]);
    }
    let to = |branch: &str| {
        let stages = vec![Asleep, Download, Replace, Bots];
        Ok((vec!["23"], vec!["-Branch".to_string(), branch.to_string()], stages))
    };
    assert_eq!(update(None, &git("dev", true)), to("dev"));
    // Its own channel, whatever is picked.
    assert_eq!(update(Some("main"), &git("stage", true)), to("stage"));
    assert_eq!(update(Some("stage"), &zip), to("stage"));
    assert_eq!(update(None, &zip), shut.clone().map(pressed));
    assert_eq!(update(Some("main"), &git("feature/x", false)), shut.clone().map(pressed));
    assert_eq!(update(Some("main"), &Folder::Own), shut.clone().map(pressed));
    assert_eq!((Channel::of("dev"), Channel::of("main; calc")), (None, None));

    // The world works, and the player was not asked.
    assert_eq!(order(Wish::Install, false, None, true, false, &full, &zip), shut);
    let dev = git("dev", true);
    for (reason, kind) in [
        (Closed::World, FailureKind::Closed),
        (Closed::Unknown, FailureKind::Closed),
        (Closed::Busy, FailureKind::Busy),
    ] {
        for wish in [Wish::Install, Wish::Update(None)] {
            assert_eq!(order(wish, true, Some(reason), false, false, &full, &dev).unwrap_err(), kind);
        }
    }
    // What closes the installation does not hinder an update.
    for reason in [InstallClosed::Path, InstallClosed::NoStep] {
        let plan = InstallPlan { closed: Some(reason), ..full.clone() };
        assert_eq!(order(Wish::Install, true, None, false, false, &plan, &dev), shut);
        assert!(order(Wish::Update(None), true, None, false, false, &plan, &dev).is_ok());
    }
}

fn lacks(stages: &[StageId]) -> InstallPlan {
    InstallPlan { stages: stages.to_vec(), seconds: 1, geodata: None, closed: None }
}

#[test]
fn a_step_of_the_wizard() {
    let root = r"D:\Игры (новые)\L2";
    let runs = |line: &str| a_step_runs(&[r"powershell.exe".to_string(), line.to_string()], root.as_ref());
    assert!(runs(r#"powershell -NoProfile -ExecutionPolicy Bypass -File "D:\Игры (новые)\L2\setup\01_setup.ps1""#));
    assert!(runs(r"powershell -File d:\игры (новые)\l2\SETUP\28_git.ps1 -Undo"));
    // The wizard itself, the keeper of the database, a step of another folder.
    assert!(!runs(r#"powershell -File "D:\Игры (новые)\L2\setup\00_wizard.ps1""#));
    assert!(!runs(r#"powershell -File "D:\Игры (новые)\L2\setup\32_local_db_run.ps1" -Keep"#));
    assert!(!runs(r"powershell -File D:\L2Test\setup\01_setup.ps1"));
}

/// A step of this copy of the project.
fn setup(file: &str) -> String {
    source(&format!(r"..\..\..\setup\{file}"))
}

/// The bar lives by the words of the steps: whoever changes a word there has to change it here.
#[test]
fn the_words_of_the_steps() {
    let files = [
        (Core, vec!["01_setup.ps1"]),
        (Database, vec!["32_local_db.ps1"]),
        (Schema, vec!["02_database.ps1"]),
        (Bots, vec!["09_build_bots.ps1", "23_update.ps1", "23_update_tree.ps1"]),
        (Download, vec!["23_update.ps1", "23_update_tree.ps1"]),
        (Replace, vec!["23_update.ps1", "23_update_tree.ps1"]),
    ];
    let mut seen = 0;
    for (stage, files) in files {
        let text: String = files.into_iter().map(setup).collect();
        for mark in phases(stage).iter().flat_map(|phase| phase.marks) {
            // Step 01 puts its headings together: Step "JDK 27" -> "===== JDK 27 ===== 12:00:00".
            let made = match mark.strip_prefix("===== ") {
                Some(title) => text.contains(r#"function Step($t) { "`n===== $t ====="#) && text.contains(&format!("Step \"{title}")),
                // At the beginning of a line of the screen.
                None => ["\"", "'", "`n"].iter().any(|before| text.contains(&format!("{before}{mark}"))),
            };
            assert!(made, "{stage:?}: {mark}");
            seen += 1;
        }
    }
    assert_eq!(seen, 5 + 2 + 2 + 5 + 2 + 3);
}

#[test]
fn the_steps_are_the_ones_we_know() {
    let full = lacks(&[Core, Database, Schema, Bots, StageId::Geodata]);
    let install = order(Wish::Install, false, None, false, false, &full, &Folder::Zip).unwrap();
    let update = order(Wish::Update(Some(Channel::Main)), false, None, false, false, &full, &Folder::Zip).unwrap();
    for run in install.runs.iter().chain(&update.runs) {
        let step = run.step;
        let text = setup(step.file.strip_prefix(r"setup\").unwrap());
        assert!(text.contains(&format!("SETUP {} FINISHED", step.number)) || step.number == "23", "{}", step.file);
        assert!(text.contains(&format!("SETUP {} FAILED: ", step.number)), "{}", step.file);
        if step.number == "01" {
            // Its .bat writes the screen under this name.
            assert_eq!(step.log, step.screen);
            assert!(setup("01_setup.bat").contains(r"logs\01_setup.log"));
        } else {
            let name = step.log.rsplit('\\').next().unwrap();
            assert!(text.contains(name) && step.log != step.screen, "{name}");
        }
    }
    assert_eq!(update.runs[0].args, ["-Branch", "main"]);
    assert!(setup("23_update.ps1").contains("param([string]$Branch"));
    assert!(setup("23_update.ps1").contains(&format!("[string]$RepoUrl = '{REPOSITORY}'")));
    assert!(setup("23_update.ps1").contains("23_update_pending.txt"));

    let bytes = |file: &str| {
        let text = setup(file);
        let (_, rest) = text.split_once("[long]$ArchiveBytes = ").unwrap();
        rest.split(',').next().unwrap().trim().parse::<u64>().unwrap()
    };
    assert_eq!((bytes("28_git.ps1"), bytes("32_local_db.ps1")), (GIT_BYTES, MARIADB_BYTES));
    for (stage, file) in [(Core, "01_setup.ps1"), (Database, "32_local_db.ps1"), (Download, "28_git.ps1")] {
        for load in phases(stage).iter().filter_map(|phase| phase.load) {
            let text = setup(file) + &setup("28_git.ps1");
            match load.file {
                Growing::File(name) => assert!(text.contains(&format!("'{}'", name.strip_prefix(r"tools\").unwrap())), "{name}"),
                Growing::Parts(folder) => assert!(text.contains(&format!("'{folder}'")) && text.contains("+ '.part'"), "{folder}"),
            }
        }
    }
}

/// The table of the design (26.12): the usual seconds of the stages.
#[test]
fn usual_times() {
    let of = |stage| usual_seconds(&[stage]);
    assert_eq!([Core, Database, Schema, Bots].map(of), [167, 70, 155, 122]);
    assert_eq!([StageId::Geodata, StageId::Look, Asleep, Download, Replace].map(of), [15, 3, 45, 25, 15]);
}

/// What an update looks for in a new version is what this one has.
#[test]
fn the_files_of_the_local_database() {
    for file in ["32_local_db.ps1", "32_local_db_run.ps1"] {
        assert!(!setup(file).is_empty());
    }
    // The start file of the server is made by step 02.
    assert!(setup("02_database.ps1").contains("32_local_db_run.ps1"));
}
