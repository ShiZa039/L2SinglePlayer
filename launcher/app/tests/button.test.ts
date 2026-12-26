import assert from "node:assert/strict";
import { test } from "node:test";
import { buttonOf } from "../src/button.ts";

test("the button does what the core allows", () => {
	assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, null), { word: "home.wake", mark: "none", action: "wake" });
	assert.deepEqual(buttonOf({ world: "running", action: "play" }, null), { word: "home.play", mark: "none", action: "play" });
});

test("locked: the name of what it will do one day", () => {
	for (const world of ["noRoot", "occupied", "unknown", "gameStopped", "loginStopped", "updating", "blocked", "noStartFile", "databaseStopped", "databaseBusy", "databaseLost"] as const) {
		assert.deepEqual(buttonOf({ world, action: null }, null), { word: "home.wake", mark: "lock", action: null });
	}
	assert.deepEqual(buttonOf({ world: "running", action: null }, null), { word: "home.play", mark: "lock", action: null });
	assert.deepEqual(buttonOf(undefined, null), { word: "home.wake", mark: "lock", action: null });
});

test("waiting: from the press to the end of the loading, and while the game opens", () => {
	const waking = { word: "home.waking", mark: "wait", action: null };
	assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, "wake"), waking);
	assert.deepEqual(buttonOf({ world: "starting", action: null }, null), waking);
	assert.deepEqual(buttonOf({ world: "stopping", action: null }, null), { word: "home.asleep", mark: "wait", action: null });
	assert.deepEqual(buttonOf({ world: "restarting", action: null }, null), { word: "home.restarts", mark: "wait", action: null });
	assert.deepEqual(buttonOf({ world: "running", action: "play" }, "play"), { word: "home.opening", mark: "wait", action: null });
});

test("the world waits for the change of the server memory", () => {
	for (const busy of ["setMemory", "undoMemory", "setRates", "undoRates"] as const) {
		assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, busy), { word: "home.wake", mark: "lock", action: null });
	}
	// The database of the folder goes down: the world would come up on it.
	assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, "stopDatabase"), { word: "home.wake", mark: "lock", action: null });
	// The browser or a folder opens: nothing to wait for.
	assert.equal(buttonOf({ world: "ready", action: "wake" }, "page").action, "wake");
});
