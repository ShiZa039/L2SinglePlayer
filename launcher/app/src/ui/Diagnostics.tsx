import type { ReactNode } from "react";
import { isWordKey, useWords } from "../i18n";
import type { Activity, Check, Component, DatabaseService, Fix, Message, PortService, ProjectState } from "../project";
import { FilePath } from "./FilePath";
import { LAUNCHER_COMMAND, WIZARD_FILE } from "./files";
import { Icon, type IconName } from "./icons";

const ACTIVITY_LOOKS: Record<Activity, { icon: IconName; tone: string }> = {
	running: { icon: "ok", tone: "ok" },
	starting: { icon: "checking", tone: "quiet" },
	stopping: { icon: "checking", tone: "quiet" },
	stopped: { icon: "quiet", tone: "quiet" },
	occupied: { icon: "attention", tone: "attention" },
	silent: { icon: "attention", tone: "attention" },
	unknown: { icon: "unknown", tone: "quiet" },
};

function StateMark({ icon, tone, children }: { icon: IconName; tone: string; children: ReactNode }) {
	return (
		<span className={`state tone-${tone}`}>
			<Icon name={icon} size={20} />
			<span>{children}</span>
		</span>
	);
}

function MessageLine({ message }: { message: Message }) {
	const { t } = useWords();
	const key = `msg.${message.key}`;
	// A core newer than the page: the bare key is better than nothing.
	return <p>{isWordKey(key) ? t(key, message.args) : message.key}</p>;
}

/** Red only for what closes the launch. */
function componentLook({ state, blocksLaunch, optional }: Component): { icon: IconName; tone: string } {
	if (state === "ok") {
		return { icon: "ok", tone: "ok" };
	}
	if (state === "missing" && optional) {
		return { icon: "quiet", tone: "quiet" };
	}
	return { icon: state, tone: blocksLaunch ? "error" : "attention" };
}

function FixLine({ fix }: { fix: Fix }) {
	const { t } = useWords();
	return (
		<p className="fix">
			{fix.kind === "wizard"
				? t("diag.fixWizard", { file: WIZARD_FILE, step: t(`step.${fix.step}`) })
				: t("diag.fixFile", { file: fix.file })}
		</p>
	);
}

function ComponentRow({ component }: { component: Component }) {
	const { t } = useWords();
	const { id, optional, state, messages, fix } = component;
	return (
		<li className="component">
			<div className="component-head">
				<h3>{t(`component.${id}`)}</h3>
				{optional && <span className="later">{t("diag.optional")}</span>}
				<StateMark {...componentLook(component)}>{t(`state.${state}`)}</StateMark>
			</div>
			{messages.map((message) => (
				<MessageLine key={message.key} message={message} />
			))}
			{state !== "ok" && <FixLine fix={fix} />}
		</li>
	);
}

function ServiceRow({ name, activity, note }: { name: string; activity: Activity; note: string | null }) {
	const { t } = useWords();
	const { icon, tone } = ACTIVITY_LOOKS[activity];
	return (
		<li className="service">
			<div className="component-head">
				<h3>{name}</h3>
				<StateMark icon={icon} tone={tone}>
					{t(`activity.${activity}`)}
				</StateMark>
			</div>
			{note && <p>{note}</p>}
		</li>
	);
}

function RunningPanel({ running }: { running: ProjectState["running"] }) {
	const { t } = useWords();
	const portNote = ({ activity, port, occupiedBy }: PortService) => {
		switch (activity) {
			case "occupied":
				return t("service.occupiedBy", { port, name: occupiedBy });
			case "unknown":
				return t("service.unknownPort", { port });
			default:
				return t("service.port", { port });
		}
	};
	const databaseNote = ({ activity, processes, ports }: DatabaseService) => {
		if (activity === "unknown") {
			return t("service.unknown");
		}
		if (activity !== "running") {
			return null;
		}
		return ports?.length ? t("service.ports", { processes, ports }) : t("service.noPorts", { processes });
	};
	return (
		<section className="panel">
			<h2>{t("diag.running")}</h2>
			<ul>
				{(["database", "loginServer", "gameServer", "chatModel", "memoryModel"] as const).map((id) => (
					<ServiceRow
						key={id}
						name={t(`service.${id}`)}
						activity={running[id].activity}
						note={id === "database" ? databaseNote(running[id]) : portNote(running[id])}
					/>
				))}
			</ul>
		</section>
	);
}

function ProjectPanel({ data }: { data: ProjectState }) {
	const { lang, t } = useWords();
	const time = new Intl.DateTimeFormat(lang, { dateStyle: "medium", timeStyle: "medium" }).format(data.checkedAt);
	return (
		<section className="panel">
			<h2>{t("diag.project")}</h2>
			<dl>
				<dt>{t("diag.folder")}</dt>
				<dd>{data.root.state === "found" ? <FilePath path={data.root.path} /> : t("world.noRoot")}</dd>
				<dt>{t("diag.projectVersion")}</dt>
				<dd>{data.projectVersion ?? t("diag.unknown")}</dd>
				<dt>{t("diag.launcherVersion")}</dt>
				<dd>{data.version}</dd>
				<dt>{t("diag.checkedAt")}</dt>
				<dd>{time}</dd>
			</dl>
		</section>
	);
}

function Notice({ title, children }: { title: string; children: ReactNode }) {
	return (
		<section className="panel notice">
			<h2 className="tone-error">
				<Icon name="missing" />
				<span>{title}</span>
			</h2>
			{children}
		</section>
	);
}

function MainPanel({ check: { data, failure } }: { check: Check }) {
	const { t } = useWords();
	if (failure) {
		return (
			<Notice title={t("diag.errorTitle")}>
				<p>{t(failure.kind === "noCore" ? "diag.noCoreText" : "diag.errorText")}</p>
				{failure.kind === "failed" && (
					<details>
						<summary>{t("diag.errorDetails")}</summary>
						<p className="path">{failure.details}</p>
					</details>
				)}
			</Notice>
		);
	}
	if (!data) {
		return (
			<section className="panel notice">
				<p>{t("home.checking")}</p>
			</section>
		);
	}
	if (data.root.state !== "found") {
		return (
			<Notice title={t("diag.noRootTitle")}>
				{data.root.given && <p>{t("diag.noRootGiven", { folder: data.root.given })}</p>}
				<p>{t("diag.noRootText")}</p>
				<p>{t("diag.noRootFix")}</p>
				<p className="path">{LAUNCHER_COMMAND}</p>
			</Notice>
		);
	}
	return (
		<section className="panel">
			<h2>{t("diag.components")}</h2>
			<ul>
				{data.components.map((component) => (
					<ComponentRow key={component.id} component={component} />
				))}
			</ul>
		</section>
	);
}

export function Diagnostics({ check }: { check: Check }) {
	const { t } = useWords();
	const { data, checking, again } = check;
	return (
		<section className="diagnostics">
			<div className="diagnostics-head">
				<div>
					<h1>{t("diag.title")}</h1>
					<p>{t("diag.subtitle")}</p>
				</div>
				<button type="button" className="again" aria-disabled={checking} onClick={again}>
					<Icon name={checking ? "checking" : "again"} size={20} />
					<span>{t(checking ? "diag.checking" : "diag.again")}</span>
				</button>
			</div>
			<div className="diagnostics-panels" aria-busy={checking}>
				<MainPanel check={check} />
				{data && (
					<div className="side-panels">
						<RunningPanel running={data.running} />
						<ProjectPanel data={data} />
					</div>
				)}
			</div>
		</section>
	);
}
