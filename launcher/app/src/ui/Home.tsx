import divider from "../assets/divider.svg";
import { isWordKey, useWords, type WordKey } from "../i18n";
import type { Check, Verdict } from "../project";
import { START_FILE, WIZARD_FILE } from "./files";
import { Icon, type IconName } from "./icons";

const REASON_ID = "play-reason";

type Tone = Verdict["tone"] | "quiet";

const TONE_ICONS: Record<Tone, IconName> = { ok: "ok", attention: "attention", error: "missing", quiet: "checking" };

function status({ data, checking }: Check): { word: WordKey; tone: Tone } {
	if (checking) {
		return { word: "world.checking", tone: "quiet" };
	}
	return data ? { word: `world.${data.verdict.world}`, tone: data.verdict.tone } : { word: "world.error", tone: "error" };
}

/** Why the game cannot be started from here, in the words for the verdict of the core. */
function VerdictReason({ verdict }: { verdict: Verdict }) {
	const { t } = useWords();
	const { world, ready, suggestStart, blocking, remarks, occupied } = verdict;
	const remarkWords = remarks.map((key) => {
		const word = `remark.${key}`;
		return isWordKey(word) ? t(word) : key;
	});
	return (
		<>
			{world === "noRoot" && <p>{t("home.noRoot")}</p>}
			{world === "running" && <p>{t("home.running")}</p>}
			{world === "running" && (!ready || remarks.length > 0) && <p>{t("home.seeDiagnostics")}</p>}
			{world === "starting" && (
				<>
					<p>{t("home.starting")}</p>
					<p>{t("home.startingLong")}</p>
				</>
			)}
			{occupied && world !== "running" && (
				<p>{t("home.occupied", { port: occupied.port, name: occupied.occupiedBy })}</p>
			)}
			{world === "unknown" && <p>{t("home.unknown")}</p>}
			{world === "blocked" && (
				<>
					<p>{t("home.blocked", { list: blocking.map((id) => t(`component.${id}`)) })}</p>
					<p>{t("home.openWizard", { file: WIZARD_FILE })}</p>
				</>
			)}
			{world === "databaseStopped" && <p>{t("home.databaseStopped")}</p>}
			{world === "databaseUnknown" && <p>{t("home.databaseUnknown")}</p>}
			{suggestStart && <p>{t("home.start", { file: START_FILE })}</p>}
			{world === "playable" && <p>{t("home.remarks", { list: remarkWords.join("; ") })}</p>}
		</>
	);
}

/** While a new check runs, the reason of the last answer stays. */
function Reason({ check: { data, failure } }: { check: Check }) {
	const { t } = useWords();
	if (data) {
		return <VerdictReason verdict={data.verdict} />;
	}
	if (!failure) {
		return <p>{t("home.checking")}</p>;
	}
	return <p>{t(failure.kind === "noCore" ? "diag.noCoreText" : "home.error")}</p>;
}

export function Home({ check }: { check: Check }) {
	const { t } = useWords();
	const { word, tone } = status(check);
	return (
		<section className="home">
			<div className="home-block">
				<h1>{t("home.title")}</h1>
				<p className="home-subtitle">{t("home.subtitle")}</p>
				<img className="divider" src={divider} alt="" width={400} height={20} draggable={false} />
				<div className="world" role="status">
					<Icon name="saves" size={24} />
					<span className="world-name">{t("home.world")}</span>
					<span className={`world-state tone-${tone}`}>
						<Icon name={TONE_ICONS[tone]} size={20} />
						<span>{t(word)}</span>
					</span>
				</div>
				<button type="button" className="play" disabled aria-describedby={REASON_ID}>
					<Icon name="lock" />
					<span>{t("home.play")}</span>
				</button>
				<div className="reason" id={REASON_ID}>
					<Reason check={check} />
				</div>
			</div>
		</section>
	);
}
