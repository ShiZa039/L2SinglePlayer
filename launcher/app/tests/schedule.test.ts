// `npm test`: node runs TypeScript itself and has the test runner built in, no package is needed.
import assert from "node:assert/strict";
import { afterEach, beforeEach, mock, test } from "node:test";
import { FOCUS_PAUSE_MS, POLL_MS, Rechecker } from "../src/schedule.ts";

/** How long a check takes here. */
const CHECK_MS = 100;

let seen = true;
/** "loud@0", "quiet@10100": what started and when. */
let started: string[] = [];
let atOnce = 0;
let worst = 0;
let rechecker: Rechecker;

/** Moves the clock in small steps and lets the promises run in between. */
async function wait(ms: number): Promise<void> {
	for (let passed = 0; passed < ms; passed += 50) {
		mock.timers.tick(50);
		await Promise.resolve();
		await Promise.resolve();
		await Promise.resolve();
	}
}

beforeEach(() => {
	mock.timers.enable({ apis: ["setTimeout", "Date"], now: 0 });
	seen = true;
	started = [];
	atOnce = 0;
	worst = 0;
	rechecker = new Rechecker({
		check: (quiet) => {
			started.push(`${quiet ? "quiet" : "loud"}@${Date.now()}`);
			worst = Math.max(worst, ++atOnce);
			return new Promise((done) =>
				setTimeout(() => {
					atOnce--;
					done();
				}, CHECK_MS),
			);
		},
		visible: () => seen,
		now: () => Date.now(),
	});
});

afterEach(() => {
	assert.ok(worst <= 1, "two checks at once");
	rechecker.stop();
	mock.timers.reset();
});

test("a loud start, then quiet checks every 10 seconds", async () => {
	rechecker.press();
	await wait(2 * POLL_MS + 1000);
	assert.deepEqual(started, ["loud@0", "quiet@10100", "quiet@20200"]);
});

test("no checks while the window is not seen, and they go on when it is", async () => {
	rechecker.press();
	await wait(1000);
	seen = false;
	await wait(5 * POLL_MS);
	assert.deepEqual(started, ["loud@0"]);
	seen = true;
	rechecker.shown();
	await wait(1000);
	assert.deepEqual(started, ["loud@0", "quiet@51000"]);
});

test("the focus after the pause checks at once", async () => {
	rechecker.press();
	await wait(FOCUS_PAUSE_MS);
	rechecker.focus();
	await wait(1000);
	assert.deepEqual(started, ["loud@0", "quiet@5000"]);
});

test("the focus before the pause is put off, not lost", async () => {
	rechecker.press();
	await wait(1000);
	rechecker.focus();
	rechecker.focus();
	await wait(FOCUS_PAUSE_MS);
	assert.deepEqual(started, ["loud@0", "quiet@5000"]);
});

test("the focus during a check is not lost either", async () => {
	rechecker.press();
	await wait(50);
	rechecker.focus();
	await wait(FOCUS_PAUSE_MS + 1000);
	assert.deepEqual(started, ["loud@0", "quiet@5000"]);
});

test("the button works at any time; during a quiet check a loud one follows", async () => {
	rechecker.press();
	await wait(POLL_MS + CHECK_MS);
	assert.deepEqual(started, ["loud@0", "quiet@10100"]);
	rechecker.press();
	rechecker.press();
	await wait(1000);
	assert.deepEqual(started, ["loud@0", "quiet@10100", "loud@10200"]);
	rechecker.press();
	await wait(50);
	assert.equal(started.length, 4);
});

test("nothing is asked after stop", async () => {
	rechecker.press();
	await wait(50);
	rechecker.stop();
	await wait(3 * POLL_MS);
	assert.deepEqual(started, ["loud@0"]);
});
