// The news from GitHub: the hook that asks for them, the card "Version" of the page "Setup" and the card "Updates" of the settings.
import { useCallback, useEffect, useId, useRef, useState } from "react";
import { useWords } from "../i18n";
import type { Check, Core, ProjectState, Setup } from "../project";
import {
	channelWord,
	checksUpdates,
	dueCheck,
	lastTried,
	mayUpdate,
	newsOf,
	saveAnswer,
	saveChecksUpdates,
	saveTried,
	storedAnswer,
	toStore,
	updatedBy,
	wasTried,
	ZIP_CHANNELS,
	type Channel,
	type News,
} from "../setup";
import { WIZARD_FILE } from "./files";
import { Icon } from "./icons";

export interface Updates {
	/** Whether the launcher asks GitHub at its start. */
	enabled: boolean;
	setEnabled: (enabled: boolean) => void;
	checking: boolean;
	news: News;
	/** The last check said nothing; what was known before it stays. */
	failure: { kind: "noAnswer" | "noGit" | "closed" | "error"; details: string | null } | null;
	check: () => void;
}

/** Past `perform`: GitHub may be slow, and the buttons of the world work meanwhile. */
export function useUpdates({ checkUpdate }: Core, data: ProjectState | null): Updates {
	const [enabled, setEnabled] = useState(checksUpdates);
	const [stored, setStored] = useState(storedAnswer);
	const [checking, setChecking] = useState(false);
	const [failure, setFailure] = useState<Updates["failure"]>(null);
	/** Two quick clicks come before the page is drawn again. */
	const pressed = useRef(false);
	/** Once, by the first answer of the core. */
	const looked = useRef(false);
	const folder = data?.setup?.folder ?? null;

	const check = useCallback(async () => {
		if (pressed.current) {
			return;
		}
		pressed.current = true;
		setChecking(true);
		setFailure(null);
		try {
			const answer = await checkUpdate();
			const now = Date.now();
			if (wasTried(answer.kind)) {
				saveTried(now);
			}
			const next = toStore(answer, now);
			if (next) {
				saveAnswer(next);
				setStored(next);
			} else {
				const { kind, details } = answer;
				setFailure({ kind: kind === "noAnswer" || kind === "noGit" || kind === "closed" ? kind : "error", details });
			}
		} catch (error) {
			setFailure({ kind: "error", details: String(error) });
		}
		setChecking(false);
		pressed.current = false;
	}, [checkUpdate]);

	useEffect(() => {
		if (data === null || looked.current) {
			return;
		}
		looked.current = true;
		if (dueCheck(enabled, folder, lastTried(), Date.now())) {
			void check();
		}
	}, [data, enabled, folder, check]);

	const choose = useCallback((next: boolean) => {
		saveChecksUpdates(next);
		setEnabled(next);
	}, []);

	return { enabled, setEnabled: choose, checking, news: newsOf(folder, stored), failure, check };
}

function NewsLines({ updates: { checking, news, failure }, unfinished }: { updates: Updates; unfinished: boolean }) {
	const { lang, t } = useWords();
	const time = "at" in news ? new Intl.DateTimeFormat(lang, { dateStyle: "medium", timeStyle: "short" }).format(news.at) : null;
	// "This is the latest version" next to "the last update broke off" would contradict it.
	const half = unfinished && news.kind === "latest";
	const word = half
		? "setup.news.latestBroken"
		: news.kind === "newer" && news.count !== null
			? "setup.news.newerCount"
			: (`setup.news.${news.kind}` as const);
	return (
		<div role="status" className="setup-lines">
			{checking ? (
				<p className="line">
					<Icon name="checking" size={20} />
					<span>{t("setup.news.checking")}</span>
				</p>
			) : (
				<p className="setup-news">
					<span className={news.kind === "newer" ? "tone-attention" : news.kind === "latest" && !half ? "tone-ok" : undefined}>
						{t(word, { count: "count" in news ? news.count : null, file: WIZARD_FILE })}
					</span>
					{time && <span className="tone-quiet">{t("setup.news.at", { time })}</span>}
				</p>
			)}
			{failure && !checking && (
				<div className="step-failure">
					<p className="tone-attention">{t(`setup.checkFailed.${failure.kind}`)}</p>
					{failure.details && (
						<details>
							<summary>{t("diag.errorDetails")}</summary>
							<p className="path">{failure.details}</p>
						</details>
					)}
				</div>
			)}
		</div>
	);
}

function ChannelChoice({ picked, onPick, closed }: { picked: Channel | null; onPick: (channel: Channel) => void; closed: boolean }) {
	const { t } = useWords();
	const id = useId();
	return (
		<>
			<p id={`${id}-question`}>{t("setup.zip.question")}</p>
			<div className="choices choices-two" role="radiogroup" aria-labelledby={`${id}-question`}>
				{ZIP_CHANNELS.map((channel) => (
					<label key={channel} className={`choice ${closed ? "choice-closed" : ""}`}>
						{/* Not `disabled`: it would lose the focus of the keyboard. */}
						<input type="radio" name={id} checked={channel === picked} aria-disabled={closed} onChange={() => closed || onPick(channel)} />
						<span className="choice-size">{t(channelWord(channel))}</span>
					</label>
				))}
			</div>
			<p className="tone-quiet">{t("setup.zip.about")}</p>
		</>
	);
}

interface VersionProps {
	check: Check;
	state: ProjectState;
	setup: Setup;
	updates: Updates;
	picked: Channel | null;
	onPick: (channel: Channel) => void;
	onUpdate: () => void;
}

export function VersionCard({ check: { busy }, state, setup, updates, picked, onPick, onUpdate }: VersionProps) {
	const { t } = useWords();
	const id = useId();
	const { folder, unfinished, closed } = setup;
	const by = updatedBy(folder);
	const open = mayUpdate(setup, busy, updates.news, picked);
	const begins = busy === "update";
	// The main button of the page is one: "Install", "Repeat", or this one.
	const { last } = setup;
	const repeats = last !== null && last.result.kind !== "done";
	const wanted = !repeats && setup.install.stages.length === 0 && (by === "pick" || unfinished || updates.news.kind === "newer");
	const version = t("setup.version.now", { version: state.projectVersion ?? t("diag.unknown") });
	return (
		<section className="panel card">
			<h2>
				<Icon name="again" size={28} />
				<span>{t("setup.version.title")}</span>
			</h2>
			<p className="memory-now">
				{folder.kind === "git" && <strong>{t(channelWord(folder.branch), { name: folder.branch })}</strong>}
				<span>{version}</span>
			</p>
			{by === "wizard" && <p>{t("setup.wizardOnly", { file: WIZARD_FILE })}</p>}
			{by === "channel" && <NewsLines updates={updates} unfinished={unfinished} />}
			{by === "pick" && <ChannelChoice picked={picked} onPick={onPick} closed={setup.closed !== null || busy !== null} />}
			{by !== "wizard" && (
				<>
					{unfinished && (
						<p className="line tone-attention">
							<Icon name="attention" size={20} />
							<span>{t("setup.broken")}</span>
						</p>
					)}
					<div className="actions">
						<button
							type="button"
							className={`${wanted ? "primary" : "secondary"} action`}
							aria-disabled={!open}
							aria-describedby={closed ? `${id}-note` : undefined}
							onClick={() => open && onUpdate()}
						>
							{(begins || closed) && <Icon name={begins ? "checking" : "lock"} size={20} />}
							<span>{t(begins ? "setup.begins" : "setup.update")}</span>
						</button>
						{by === "channel" && (
							<button type="button" className="secondary action" aria-disabled={updates.checking} onClick={updates.check}>
								<span>{t("setup.check")}</span>
							</button>
						)}
						{closed && (
							<p id={`${id}-note`} className="action-note">
								{t(`setup.closed.${closed}`)}
							</p>
						)}
					</div>
				</>
			)}
		</section>
	);
}

/** "Settings", the tab "Launcher". */
export function UpdatesCard({ updates: { enabled, setEnabled } }: { updates: Updates }) {
	const { t } = useWords();
	const id = useId();
	return (
		<section className="panel card">
			<h2>
				<Icon name="again" size={28} />
				<span>{t("updates.title")}</span>
			</h2>
			<div className="actions">
				<button
					type="button"
					role="switch"
					className="setting-switch updates-switch"
					aria-checked={enabled}
					aria-describedby={`${id}-note`}
					onClick={() => setEnabled(!enabled)}
				>
					<span className="setting-knob" aria-hidden="true" />
					<span>{t("updates.switch")}</span>
				</button>
				<p id={`${id}-note`} className="action-note">
					{t(enabled ? "updates.on" : "updates.off")}
				</p>
			</div>
		</section>
	);
}
