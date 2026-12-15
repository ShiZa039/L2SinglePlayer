// The one button of the Home page. What it may do is decided by the core (src-tauri\src\verdict.rs), here is only how it looks.
// No DOM and no React here: tests\button.test.ts runs it.
import type { Action, Verdict } from "./project";

export interface Button {
	word: "home.wake" | "home.waking" | "home.asleep" | "home.play" | "home.opening";
	/** wait - something is on its way; lock - the reason stands under the button; none - it can be pressed. */
	mark: "wait" | "lock" | "none";
	/** What a press does; null - nothing. */
	action: Action | null;
}

export function buttonOf(verdict: Pick<Verdict, "world" | "action"> | undefined, busy: Action | null): Button {
	if (busy === "wake" || verdict?.world === "starting") {
		return { word: "home.waking", mark: "wait", action: null };
	}
	if (verdict?.world === "stopping") {
		return { word: "home.asleep", mark: "wait", action: null };
	}
	if (busy === "play") {
		return { word: "home.opening", mark: "wait", action: null };
	}
	if (verdict?.action) {
		return { word: `home.${verdict.action}`, mark: "none", action: verdict.action };
	}
	return { word: verdict?.world === "running" ? "home.play" : "home.wake", mark: "lock", action: null };
}
