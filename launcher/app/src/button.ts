// The one button of the Home page. What it may do is decided by the core (src-tauri\src\verdict.rs), here is only how it looks.
// No DOM and no React here: tests\button.test.ts runs it.
import type { Action, Busy, Job, Verdict } from "./project";

export interface Button {
	word:
		| "home.wake"
		| "home.waking"
		| "home.asleep"
		| "home.restarts"
		| "home.play"
		| "home.opening"
		| "home.install"
		| "home.installCourse"
		| "home.updateCourse";
	/** wait - something is on its way; lock - the reason stands under the button; none - it can be pressed. */
	mark: "wait" | "lock" | "none";
	/** What a press does; null - nothing. "install" only opens the page "Setup". */
	action: Action | null;
}

/** The server reads its settings at the start: the world waits for the change of them. */
export function changesMemory(busy: Busy | null): boolean {
	return busy === "setMemory" || busy === "undoMemory";
}

/** The same for its rates. */
export function changesRates(busy: Busy | null): boolean {
	return busy === "setRates" || busy === "undoRates";
}

/** An installation or an update is being begun. */
export function startsJob(busy: Busy | null): boolean {
	return busy === "install" || busy === "update";
}

/** `job` - the installation or the update that goes on. */
export function buttonOf(verdict: Pick<Verdict, "world" | "action"> | undefined, busy: Busy | null, job: Pick<Job, "kind"> | null = null): Button {
	if (job) {
		return { word: job.kind === "install" ? "home.installCourse" : "home.updateCourse", mark: "wait", action: "install" };
	}
	if (busy === "wake" || verdict?.world === "starting") {
		return { word: "home.waking", mark: "wait", action: null };
	}
	if (verdict?.world === "stopping") {
		return { word: "home.asleep", mark: "wait", action: null };
	}
	if (verdict?.world === "restarting") {
		return { word: "home.restarts", mark: "wait", action: null };
	}
	if (busy === "play") {
		return { word: "home.opening", mark: "wait", action: null };
	}
	// The world would come up on a database that goes down. The way to the page "Setup" is open whatever goes on.
	if (verdict?.action && (verdict.action === "install" || (!changesMemory(busy) && !changesRates(busy) && !startsJob(busy) && busy !== "stopDatabase"))) {
		return { word: `home.${verdict.action}`, mark: "none", action: verdict.action };
	}
	return { word: verdict?.world === "running" ? "home.play" : "home.wake", mark: "lock", action: null };
}
