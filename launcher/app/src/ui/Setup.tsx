// The page "Setup": the course of the installation or of the update with its end, what is missing on the server, the version.
import { useId, useState, type ReactNode } from "react";
import { buttonOf } from "../button";
import { useWords, type WordKey } from "../i18n";
import type { Check, Job, JobEnd, JobKind, ProjectState, Setup as SetupState, StageView } from "../project";
import {
	clock,
	consentOf,
	endOf,
	geodataHint,
	installClosed,
	isRebuild,
	jobTitle,
	loadedOf,
	mayInstall,
	mayRepeat,
	offersRepeat,
	orderOf,
	serverBeyondPlan,
	wholeMinutes,
	wholePercent,
	type Channel,
} from "../setup";
import { FilePath } from "./FilePath";
import { WIZARD_FILE } from "./files";
import { Icon, type IconName } from "./icons";
import { PageHead } from "./PageHead";
import { Question } from "./Question";
import { VersionCard, type Updates } from "./SetupUpdate";
import { Unready } from "./Unready";

const STAGE_LOOKS: Record<StageView["state"], { icon: IconName; tone: string }> = {
	waiting: { icon: "quiet", tone: "quiet" },
	running: { icon: "checking", tone: "attention" },
	done: { icon: "ok", tone: "ok" },
	skipped: { icon: "ok", tone: "quiet" },
	failed: { icon: "missing", tone: "error" },
};

function Stages({ stages }: { stages: StageView[] }) {
	const { t } = useWords();
	return (
		<ol className="setup-stages">
			{stages.map(({ id, state, seconds }) => {
				const { icon, tone } = STAGE_LOOKS[state];
				return (
					<li key={id} className={`setup-stage setup-stage-${state}`} aria-current={state === "running" ? "step" : undefined}>
						<span className={`tone-${tone}`}>
							<Icon name={icon} size={20} />
						</span>
						<span>{t(`setup.stage.${id}`)}</span>
						<span className={`tone-${tone}`}>{t(`setup.state.${state}`)}</span>
						<span className="setup-time">{seconds === null || state === "skipped" ? "" : clock(seconds)}</span>
					</li>
				);
			})}
		</ol>
	);
}

function LogButton({ check: { busy, perform } }: { check: Check }) {
	const { t } = useWords();
	return (
		<button type="button" className="secondary action" aria-disabled={busy !== null} onClick={() => busy === null && perform({ kind: "setupLog" })}>
			<Icon name="report" size={20} />
			<span>{t("setup.log")}</span>
		</button>
	);
}

function CourseCard({ check, job }: { check: Check; job: Job }) {
	const { t } = useWords();
	const id = useId();
	const { kind, percent, stages, now, seconds } = job;
	const whole = wholePercent(percent);
	const loaded = loadedOf(now);
	return (
		<section className="panel card">
			<div className="setup-course">
				<strong className="setup-percent">{whole}%</strong>
				<h2 id={`${id}-title`}>{t(jobTitle(kind, stages))}</h2>
				<span className="setup-passed">{t("setup.passed", { time: clock(seconds) })}</span>
			</div>
			<div className="setup-track" role="progressbar" aria-labelledby={`${id}-title`} aria-valuemin={0} aria-valuemax={100} aria-valuenow={whole}>
				<div className="setup-fill" style={{ width: `${whole}%` }} />
			</div>
			<p className="setup-now">
				{/* The megabytes change every second: only the phase is read aloud. */}
				<span role="status">{t("setup.now", { what: t(`setup.phase.${now.phase}`) })}</span>
				{loaded && <span className="tone-quiet">{t(loaded.word, loaded.args)}</span>}
			</p>
			{now.slow && (
				<p className="line tone-attention">
					<Icon name="attention" size={20} />
					<span>{t("setup.slow")}</span>
				</p>
			)}
			<Stages stages={stages} />
			<div className="actions">
				<LogButton check={check} />
				<p className="action-note setup-small">{t("setup.about")}</p>
			</div>
		</section>
	);
}

interface EndProps {
	check: Check;
	state: ProjectState;
	setup: SetupState;
	last: JobEnd;
	picked: Channel | null;
	onRepeat: () => void;
	onWake: () => void;
}

const END_ICONS: Record<"ok" | "attention" | "error", IconName> = { ok: "ok", attention: "attention", error: "missing" };

function EndCard({ check, state, setup, last, picked, onRepeat, onWake }: EndProps) {
	const { t } = useWords();
	const { title, tone, lines, stage, details, retry } = endOf(last, state);
	const wake = buttonOf(state.verdict, check.busy);
	const repeats = mayRepeat(last.kind, setup, check.busy, picked);
	const args = { file: WIZARD_FILE, version: state.projectVersion ?? t("diag.unknown"), stage: stage && t(`setup.stage.${stage}`) };
	return (
		<section className="panel card">
			<div className="setup-course">
				<span className={`tone-${tone}`}>
					<Icon name={END_ICONS[tone]} size={28} />
				</span>
				<h2 role="status">{t(title)}</h2>
				<span className="setup-passed">{t("setup.passed", { time: clock(last.seconds) })}</span>
			</div>
			<div className="setup-lines">
				{lines.map((line) => (
					<p key={line.word} className={`tone-${line.tone}`}>
						{t(line.word, args)}
					</p>
				))}
				{details && <p className="path setup-details">{details}</p>}
			</div>
			<Stages stages={last.stages} />
			<div className="actions">
				{retry && (
					<button type="button" className="primary action" aria-disabled={!repeats} onClick={() => repeats && onRepeat()}>
						{setup.closed && <Icon name="lock" size={20} />}
						<span>{t("setup.repeat")}</span>
					</button>
				)}
				{wake.action === "wake" && (
					<button type="button" className={`${retry ? "secondary" : "primary"} action`} onClick={onWake}>
						<span>{t(wake.word)}</span>
					</button>
				)}
				<LogButton check={check} />
				{retry && setup.closed && <p className="action-note">{t(`setup.closed.${setup.closed}`)}</p>}
			</div>
		</section>
	);
}

/** The geodata the launcher does not put in place by itself: what to do with it, and the folder for it. */
function Geodata({ check: { busy, perform }, word, root }: { check: Check; word: WordKey; root: string | null }) {
	const { t } = useWords();
	return (
		<div className="setup-geodata">
			<p>{t(word, { file: WIZARD_FILE })}</p>
			{root && (
				<p>
					<FilePath path={`${root}\\geodata_src`} />
				</p>
			)}
			<button
				type="button"
				className="secondary action"
				aria-disabled={busy !== null}
				onClick={() => busy === null && perform({ kind: "geodataFolder" })}
			>
				<Icon name="folder" size={20} />
				<span>{t("setup.geodata.open")}</span>
			</button>
		</div>
	);
}

interface ServerProps {
	check: Check;
	state: ProjectState;
	setup: SetupState;
	onInstall: () => void;
}

function ServerCard({ check, state, setup, onInstall }: ServerProps) {
	const { t } = useWords();
	const id = useId();
	const { install, last } = setup;
	const { stages, seconds } = install;
	const closed = installClosed(setup);
	// "Repeat" of the card above builds the same: one main button is enough.
	const repeats = last !== null && offersRepeat(last, setup);
	const rebuild = isRebuild(stages);
	const others = serverBeyondPlan(state).map((part) => t(`component.${part}`));
	const hint = geodataHint(install);
	const open = mayInstall(setup, check.busy);
	const begins = check.busy === "install";
	const word = begins ? "setup.begins" : rebuild ? "setup.server.rebuild" : "setup.server.install";
	return (
		<section className="panel card">
			<h2>
				<Icon name="install" size={28} />
				<span>{t("setup.server.title")}</span>
			</h2>
			{stages.length > 0 ? (
				<>
					{/* In a folder it cannot be done in the launcher does not promise to do it. */}
					<p>{t(rebuild ? "setup.server.rebuildAbout" : install.closed ? "setup.server.left" : "setup.server.about")}</p>
					{!rebuild && (
						<ul className="points">
							{stages.map((stage) => (
								<li key={stage}>{t(`setup.stage.${stage}`)}</li>
							))}
						</ul>
					)}
					<p className="tone-quiet">
						{t(stages.includes("core") ? "setup.server.time" : "setup.server.timeShort", { minutes: wholeMinutes(seconds) })}
					</p>
					<div className="actions">
						<button
							type="button"
							className={`${repeats ? "secondary" : "primary"} action`}
							aria-disabled={!open}
							aria-describedby={closed ? `${id}-note` : undefined}
							onClick={() => open && onInstall()}
						>
							{(begins || closed) && <Icon name={begins ? "checking" : "lock"} size={20} />}
							<span>{t(word)}</span>
						</button>
						{closed && (
							<p id={`${id}-note`} className="action-note">
								{t(closed, { file: WIZARD_FILE })}
							</p>
						)}
					</div>
				</>
			) : (
				others.length === 0 && (
					<p className="line">
						<span className="tone-ok">
							<Icon name="ok" size={20} />
						</span>
						<span>{t("setup.server.ready")}</span>
					</p>
				)
			)}
			{others.length > 0 && <p className="tone-attention">{t("home.wizardRest", { list: others, file: WIZARD_FILE })}</p>}
			{hint && <Geodata check={check} word={hint} root={state.root.state === "found" ? state.root.path : null} />}
		</section>
	);
}

/** Why the last press did nothing. How a work that was begun ended is said by its card. */
function Refusal({ check: { refused, setupFailure } }: { check: Check }) {
	const { t } = useWords();
	const kind = refused?.order.kind;
	const lines: ReactNode[] = [];
	if (refused && (kind === "install" || kind === "update" || kind === "setupLog" || kind === "geodataFolder")) {
		lines.push(
			<p key="refused" className="tone-error">
				{t("setup.refused", { details: refused.details })}
			</p>,
		);
	}
	if (setupFailure) {
		const word = setupFailure.kind === "closed" || setupFailure.kind === "busy" ? (`setup.refusal.${setupFailure.kind}` as const) : "setup.refusal.failed";
		lines.push(
			<p key="failure" className="tone-attention">
				{t(word)}
			</p>,
		);
		if (setupFailure.details) {
			lines.push(
				<p key="details" className="path setup-details">
					{setupFailure.details}
				</p>,
			);
		}
	}
	return (
		<div role="status" className="setup-lines head-failure">
			{lines}
		</div>
	);
}

interface Props {
	check: Check;
	updates: Updates;
	/** The way of the button on Home, and Home itself. */
	onWake: () => void;
}

export function Setup({ check, updates, onWake }: Props) {
	const { t } = useWords();
	/** Where the archive of the project came from. */
	const [picked, setPicked] = useState<Channel | null>(null);
	/** The question whether the world may fall asleep. */
	const [asked, setAsked] = useState<JobKind | null>(null);
	const { data, perform } = check;
	const setup = data?.setup ?? null;

	const begin = (kind: JobKind) => {
		if (setup?.needsSleep) {
			setAsked(kind);
		} else if (setup) {
			perform(orderOf(kind, setup, picked, false));
		}
	};

	const consent = asked && setup && consentOf(asked, setup);
	return (
		// As high as the window, and what does not fit scrolls inside: it asks for no height of the window (App.tsx).
		<section className="section section-fill setup-screen">
			<PageHead title={t("setup.title")} subtitle={t("setup.subtitle")} />
			<div className="setup-cards tab-panel-scroll">
				<Refusal check={check} />
				{!data || !setup ? (
					<Unready check={check} />
				) : setup.job ? (
					<CourseCard check={check} job={setup.job} />
				) : (
					<>
						{setup.last && (
							<EndCard
								check={check}
								state={data}
								setup={setup}
								last={setup.last}
								picked={picked}
								onRepeat={() => setup.last && begin(setup.last.kind)}
								onWake={onWake}
							/>
						)}
						<ServerCard check={check} state={data} setup={setup} onInstall={() => begin("install")} />
						<VersionCard
							check={check}
							state={data}
							setup={setup}
							updates={updates}
							picked={picked}
							onPick={setPicked}
							onUpdate={() => begin("update")}
						/>
					</>
				)}
			</div>
			{asked && setup && consent && (
				<Question
					icon="world"
					title={t(consent.title)}
					stay={t("setup.ask.stay")}
					go={t(consent.go)}
					onGo={(close) => {
						perform(orderOf(asked, setup, picked, true));
						close();
					}}
					onClosed={() => setAsked(null)}
				>
					{consent.lines.map((line) => (
						<p key={line}>{t(line)}</p>
					))}
				</Question>
			)}
		</section>
	);
}
