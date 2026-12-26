// The one button of the Home page. What it may do is decided by the core (src-tauri\src\verdict.rs), here is only how it looks.
// No DOM and no React here: tests\button.test.ts runs it.
import type { Action, Busy, Verdict } from "./project";

export interface Button {
	word: "home.wake" | "home.waking" | "home.asleep" | "home.restarts" | "home.play" | "home.opening";
	/** wait - something is on its way; lock - the reason stands under the button; none - it can be pressed. */
	mark: "wait" | "lock" | "none";
	/** What a press does; null - nothing. */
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

export function buttonOf(verdict: Pick<Verdict, "world" | "action"> | undefined, busy: Busy | null): Button {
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
	// The world would come up on a database that goes down.
	if (verdict?.action && !changesMemory(busy) && !changesRates(busy) && busy !== "stopDatabase") {
		return { word: `home.${verdict.action}`, mark: "none", action: verdict.action };
	}
	return { word: verdict?.world === "running" ? "home.play" : "home.wake", mark: "lock", action: null };
}
