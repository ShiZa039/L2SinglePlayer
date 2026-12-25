// The author's words in src\i18n\author.ru.json against his page settings.js, and against the launcher's own words.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";

registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
// @ts-ignore: a script without types
const { authorWords, PAGE, WORDS } = await import("../tools/author-words.mjs");
const { ru } = await import("../src/i18n/ru.ts");

const plain = (text: string) => text.replaceAll("\r\n", "\n");
const page = readFileSync(PAGE, "utf8");
const file = plain(readFileSync(WORDS, "utf8"));

test("author.ru.json is what the page of the author says now", () => {
	assert.equal(file, authorWords(page), "the author changed his words: npm run author-words, then look at the words of the launcher");
});

test("the ends of the lines of the page change nothing", () => {
	const lf = plain(page);
	assert.equal(authorWords(lf), authorWords(lf.replaceAll("\n", "\r\n")));
});

test("a page without the words is an error, not an empty file; a page reaches neither files nor the process", () => {
	const made = (words: string) => `'use strict'; module.exports = ${words};`;
	const good = `LABELS: { A: { title: "a", hint: "b" } }, MIX_GROUPS: { B: ["c", "d"] }`;
	assert.ok(authorWords(made(`{ ${good}, SIGNS_PERIODS: ["1", "2", "3", "4"] }`)));
	assert.throws(() => authorWords(made(`{ ${good}, SIGNS_PERIODS: ["1", "2", "3"] }`)), /SIGNS_PERIODS/);
	assert.throws(() => authorWords(made("{}")), /LABELS/);
	assert.throws(() => authorWords(made(`{ LABELS: { A: { title: "a" } } }`)), /LABELS/);
	assert.throws(() => authorWords(made(`{ LABELS: { A: { title: "a", hint: "b" } } }`)), /MIX_GROUPS/);
	for (const reach of ["require('fs')", "process.exit()", "fetch('/')", "document.body"]) {
		assert.throws(() => authorWords(`${reach};`), { name: "ReferenceError" }, reach);
	}
});

test("the launcher has no Russian words of its own for a key the author names", () => {
	const { LABELS, MIX_GROUPS } = JSON.parse(file) as { LABELS: Record<string, unknown>; MIX_GROUPS: Record<string, unknown> };
	assert.ok(Object.keys(LABELS).length >= 23);
	for (const group of Object.keys(MIX_GROUPS)) {
		assert.ok(`Mix${group}` in LABELS, group);
	}
	for (const key of Object.keys(LABELS)) {
		assert.ok(!(`setting.${key}.title` in ru) && !(`setting.${key}.hint` in ru), `${key}: take it out of settingsRu.ts and settingsEn.ts, its English goes to authorEn`);
	}
});
