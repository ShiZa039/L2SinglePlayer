import { useWords } from "../i18n";
import type { Check } from "../project";
import { Icon } from "./icons";
import { PageHead } from "./PageHead";
import { ServerMemoryCard } from "./ServerMemoryCard";
import { Unready } from "./Unready";

interface Props {
	check: Check;
	/** Whether the launcher asks about the memory before the world wakes. */
	asks: boolean;
	onAsks: (asks: boolean) => void;
}

function QuestionCard({ asks, onAsks }: Omit<Props, "check">) {
	const { t } = useWords();
	return (
		<section className="panel card">
			<h2>
				<Icon name="world" size={28} />
				<span>{t("ask.title")}</span>
			</h2>
			<div className="actions">
				{/* It stays when there is nothing to bring back: a button that goes away takes the focus with it. */}
				<button type="button" className="secondary action" aria-disabled={asks} onClick={() => asks || onAsks(true)}>
					<span>{t("ask.again")}</span>
				</button>
				<p className="action-note" role="status">
					{t(asks ? "ask.on" : "ask.off")}
				</p>
			</div>
		</section>
	);
}

export function Settings({ check, asks, onAsks }: Props) {
	const { t } = useWords();
	const memory = check.data?.serverMemory;
	return (
		<section className="section">
			<PageHead title={t("nav.settings")} subtitle={t("settings.subtitle")} />
			{memory ? (
				<>
					<ServerMemoryCard check={check} memory={memory} />
					<QuestionCard asks={asks} onAsks={onAsks} />
				</>
			) : (
				<Unready check={check} />
			)}
		</section>
	);
}
