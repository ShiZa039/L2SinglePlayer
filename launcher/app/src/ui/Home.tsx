import divider from "../assets/divider.svg";
import { buttonOf, changesMemory } from "../button";
import { isWordKey, useWords, type WordKey } from "../i18n";
import { shortageArgs } from "../memory";
import type { Action, Activity, Check, LocalDatabase, ModelService, Verdict } from "../project";
import { WIZARD_FILE } from "./files";
import { Icon, type IconName } from "./icons";
import { SleepButtons, SleepReason } from "./SleepWorld";
import { StopDatabase } from "./StopDatabase";

const REASON_ID = "start-reason";

interface Props {
	check: Check;
	onStart: (action: Action) => void;
}

type Tone = Verdict["tone"];

interface Status {
	word: WordKey;
	tone: Tone;
	icon: IconName;
}

const CHECKING: Status = { word: "world.checking", tone: "quiet", icon: "checking" };
const TONE_ICONS: Record<Tone, IconName> = { ok: "ok", quiet: "quiet", attention: "attention", error: "missing" };

function worldStatus({ data, checking }: Check): Status {
	if (checking) {
		return CHECKING;
	}
	if (!data) {
		return { word: "world.error", tone: "error", icon: "missing" };
	}
	const { world, tone } = data.verdict;
	const waits = world === "starting" || world === "stopping" || world === "restarting" || world === "databaseBusy";
	return { word: `world.${world}`, tone, icon: waits ? "checking" : TONE_ICONS[tone] };
}

const MODEL_LOOKS: Record<Activity, Pick<Status, "tone" | "icon">> = {
	running: { tone: "ok", icon: "ok" },
	starting: { tone: "quiet", icon: "checking" },
	// Only the game server does it.
	stopping: { tone: "quiet", icon: "checking" },
	stopped: { tone: "quiet", icon: "quiet" },
	occupied: { tone: "attention", icon: "attention" },
	silent: { tone: "attention", icon: "attention" },
	unknown: { tone: "quiet", icon: "unknown" },
};

function modelStatus(model: ModelService | undefined): Status {
	if (!model) {
		return CHECKING;
	}
	const { activity, installed } = model;
	const absent = activity === "stopped" && !installed;
	return { word: absent ? "model.notInstalled" : activity === "stopping" ? "activity.stopping" : `model.${activity}`, ...MODEL_LOOKS[activity] };
}

function StatusRow({ icon, name, status }: { icon: IconName; name: string; status: Status }) {
	const { t } = useWords();
	return (
		<>
			<Icon name={icon} size={24} />
			<span className="status-name">{name}</span>
			<span className={`status-state tone-${status.tone}`}>
				<Icon name={status.icon} size={20} />
				<span>{t(status.word)}</span>
			</span>
		</>
	);
}

/**
 * Before the first answer the world and the chat model are already here. The memory model comes with the answer, and only when
 * the core does not call it switched off: it is so by default, so for most players nothing jumps.
 */
function StatusRows({ check }: { check: Check }) {
	const { t } = useWords();
	const { data, failure } = check;
	const models = data ? data.verdict.world !== "noRoot" : !failure;
	const memoryModel = data?.running.memoryModel;
	return (
		<div className="statuses" role="status">
			<StatusRow icon="world" name={t("home.world")} status={worldStatus(check)} />
			{models && (
				<>
					<StatusRow icon="mind" name={t("service.chatModel")} status={modelStatus(data?.running.chatModel)} />
					{memoryModel && !memoryModel.switchedOff && (
						<StatusRow icon="saves" name={t("service.memoryModel")} status={modelStatus(memoryModel)} />
					)}
				</>
			)}
		</div>
	);
}

interface VerdictProps {
	verdict: Verdict;
	database: LocalDatabase | null;
	/** The lines about the sleep of the world say what goes on with it (SleepReason). */
	falls: boolean;
}

/** What the button will do or why it is locked, in the words for the verdict of the core. */
function VerdictReason({ verdict, database, falls }: VerdictProps) {
	const { t } = useWords();
	const { world, action, blocking, remarks, occupied, missingFiles } = verdict;
	const remarkWords = remarks.map((key) => {
		const word = `remark.${key}`;
		return isWordKey(word) ? t(word) : key;
	});
	const otherRepairs = remarks.length > 0 || blocking.some((id) => id !== "client");
	return (
		<>
			{world === "noRoot" && <p>{t("home.noRoot")}</p>}
			{action === "wake" && <p>{t("home.ready")}</p>}
			{world === "playable" && <p>{t("home.remarks", { list: remarkWords.join("; ") })}</p>}
			{world === "starting" && <p>{t("home.starting")}</p>}
			{world === "stopping" && !falls && <p>{t("home.stopping")}</p>}
			{world === "updating" && <p>{t("home.updating")}</p>}
			{world === "databaseBusy" && <p>{t("home.databaseBusy")}</p>}
			{world === "databaseLost" && <p className="tone-error">{t("home.databaseLost")}</p>}
			{world === "running" && (
				<p>{action === "play" ? t("home.running") : t("home.runningNoClient", { file: WIZARD_FILE })}</p>
			)}
			{world === "running" && otherRepairs && <p>{t("home.seeDiagnostics")}</p>}
			{world === "gameStopped" && <p>{t("home.gameStopped")}</p>}
			{world === "loginStopped" && <p>{t("home.loginStopped")}</p>}
			{occupied && (world === "occupied" || world === "loginStopped") && (
				<p>{t("home.occupied", { port: occupied.port, name: occupied.occupiedBy })}</p>
			)}
			{world === "unknown" && <p>{t("home.unknown")}</p>}
			{world === "blocked" && (
				<>
					<p>{t("home.blocked", { list: blocking.map((id) => t(`component.${id}`)) })}</p>
					<p>{t("home.openWizard", { file: WIZARD_FILE })}</p>
				</>
			)}
			{world === "noStartFile" && (
				<>
					<p>{t("home.noStartFile", { list: missingFiles })}</p>
					<p>{t("diag.fixWizard", { file: WIZARD_FILE, step: t("step.db") })}</p>
				</>
			)}
			{world === "databaseOccupied" && database && (
				<p>{t("home.databaseOccupied", { port: database.port, name: database.occupiedBy })}</p>
			)}
			{world === "databaseStopped" && <p>{t("home.databaseStopped")}</p>}
			{world === "databaseUnknown" && <p>{t("home.databaseUnknown")}</p>}
		</>
	);
}

/** While a new check runs, the reason of the last answer stays. */
function Reason({ check }: { check: Check }) {
	const { t } = useWords();
	const { data, failure, refused, busy } = check;
	if (data) {
		const starts = refused?.order.kind === "wake" || refused?.order.kind === "play";
		return (
			<>
				{starts && <p className="tone-error">{t("home.startError", { details: refused.details })}</p>}
				{data.verdict.wakeFailed && <p className="tone-attention">{t("home.wakeFailed")}</p>}
				{changesMemory(busy) && <p className="tone-attention">{t("home.memoryChanges")}</p>}
				{busy === "stopDatabase" && <p className="tone-attention">{t("home.databaseStops")}</p>}
				<SleepReason check={check} />
				<VerdictReason verdict={data.verdict} database={data.running.database.local} falls={(data.sleep?.stage ?? "idle") !== "idle"} />
				{data.memory?.short && <p className="tone-attention">{t("home.shortage", shortageArgs(data.memory))}</p>}
			</>
		);
	}
	if (!failure) {
		return <p>{t("home.checking")}</p>;
	}
	return <p>{t(failure.kind === "noCore" ? "diag.noCoreText" : "home.error")}</p>;
}

function StartButton({ check: { data, busy }, onStart }: Props) {
	const { t } = useWords();
	const { word, mark, action } = buttonOf(data?.verdict, busy);
	// Not `disabled`: the button would lose the focus of the keyboard at the very press.
	return (
		<button
			type="button"
			className="primary start"
			aria-disabled={action === null}
			aria-describedby={REASON_ID}
			onClick={() => action && onStart(action)}
		>
			{mark !== "none" && <Icon name={mark === "wait" ? "checking" : "lock"} />}
			<span>{t(word)}</span>
		</button>
	);
}

export function Home({ check, onStart }: Props) {
	const { t } = useWords();
	return (
		<section className="home">
			<div className="home-block">
				<h1>{t("home.title")}</h1>
				<p className="home-subtitle">{t("home.subtitle")}</p>
				<img className="divider" src={divider} alt="" width={400} height={20} draggable={false} />
				<StatusRows check={check} />
				<StartButton check={check} onStart={onStart} />
				<SleepButtons check={check} />
				<div className="reason" id={REASON_ID}>
					<Reason check={check} />
				</div>
				<StopDatabase check={check} word="home.databaseStuck" />
			</div>
		</section>
	);
}
