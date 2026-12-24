import { invoke, isTauri } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { useCallback, useEffect, useState, type ReactNode } from "react";
import { heightToAsk } from "./fit";
import { initialLang, LangContext, saveLang, type Lang } from "./i18n";
import { asksAboutMemory, saveAsksAboutMemory } from "./memory";
import { LAUNCHER, useProject, type Action, type Core } from "./project";
import { useReport } from "./report";
import { CloseQuestion } from "./ui/CloseQuestion";
import { Diagnostics } from "./ui/Diagnostics";
import { Footer } from "./ui/Footer";
import { Home } from "./ui/Home";
import { MemoryQuestionDialog } from "./ui/MemoryQuestionDialog";
import { Settings } from "./ui/Settings";
import { SideMenu } from "./ui/SideMenu";
import { TitleBar } from "./ui/TitleBar";
import { WebPage } from "./ui/WebPage";

const SCREENS = ["home", "world", "mind", "settings", "diagnostics"] as const;
export type Screen = (typeof SCREENS)[number];

function initialScreen(): Screen {
	const asked = import.meta.env.DEV && new URLSearchParams(location.search).get("screen");
	return SCREENS.find((screen) => screen === asked) ?? "home";
}

/** Asks the core to keep the window high enough for every screen (src-tauri\src\fit.rs). Nothing to ask in a browser (development). */
function useWindowFit(): void {
	useEffect(() => {
		if (!isTauri()) {
			return;
		}
		const frame = [...document.querySelectorAll(".title-bar, .footer")];
		// As high as their content whatever the window is. They stay in the page for good, so once is enough to find them.
		const pages = [...document.querySelectorAll(".home-block, .section")];
		const heightOf = (element: Element) => element.getBoundingClientRect().height;
		let asked: number | null = null;
		const observer = new ResizeObserver(() => {
			const height = heightToAsk(frame.map(heightOf), pages.map(heightOf), asked);
			if (height !== null) {
				asked = height;
				void invoke("fit_window", { height });
			}
		});
		for (const element of [...frame, ...pages]) {
			observer.observe(element);
		}
		return () => observer.disconnect();
	}, []);
}

/** The core asks before the window closes while the world works (src-tauri\src\closing.rs); here the question opens and closes. */
function useCloseQuestion(openAtStart: boolean): { open: boolean; stay: () => void } {
	const [open, setOpen] = useState(openAtStart);
	useEffect(() => {
		if (!isTauri()) {
			return;
		}
		const listening = listen("close-question", () => setOpen(true));
		// A page that was loaded anew has lost the question, and the core still takes it for shown: the next cross would close the
		// window without a word.
		void listening.then(() => invoke("stay"));
		return () => void listening.then((stop) => stop());
	}, []);
	const stay = useCallback(() => {
		setOpen(false);
		if (isTauri()) {
			void invoke("stay");
		}
	}, []);
	return { open, stay };
}

interface Props {
	/** Another source of the answer and its mark on the screen (development only). */
	core?: Core;
	badge?: string;
	/** The question before the window closes is open from the start (development only). */
	closeQuestion?: boolean;
}

export function App({ core = LAUNCHER, badge, closeQuestion = false }: Props) {
	const [lang, setLang] = useState<Lang>(initialLang);
	const [screen, setScreen] = useState<Screen>(initialScreen);
	const [asks, setAsks] = useState(asksAboutMemory);
	const check = useProject(core);
	const report = useReport(core);
	const { open, stay } = useCloseQuestion(closeQuestion);
	useWindowFit();

	useEffect(() => {
		document.documentElement.lang = lang;
	}, [lang]);

	const chooseLang = (next: Lang) => {
		saveLang(next);
		setLang(next);
	};

	const chooseAsks = (next: boolean) => {
		saveAsksAboutMemory(next);
		setAsks(next);
	};

	const start = (action: Action) => check.perform(action === "wake" ? { kind: "wake", anyway: !asks } : { kind: "play" });

	const wakeAnyway = (never: boolean) => {
		if (never) {
			chooseAsks(false);
		}
		check.closeQuestion();
		check.perform({ kind: "wake", anyway: true });
	};

	const pages: Record<Screen, ReactNode> = {
		home: <Home check={check} onStart={start} />,
		world: <WebPage check={check} kind="map" />,
		mind: <WebPage check={check} kind="ai" />,
		settings: <Settings check={check} asks={asks} onAsks={chooseAsks} core={core} shown={screen === "settings"} />,
		diagnostics: <Diagnostics check={check} report={report} />,
	};

	return (
		<LangContext value={lang}>
			<div className="app">
				<TitleBar onLang={chooseLang} badge={badge} />
				<SideMenu screen={screen} onScreen={setScreen} />
				<main className="content">
					{/* All are always here, so that the window is high enough for any and the way from one to another changes nothing. */}
					{SCREENS.map((one) => (
						<div key={one} className="page" inert={screen !== one}>
							{pages[one]}
						</div>
					))}
				</main>
				<Footer check={check} />
				{check.question && (
					<MemoryQuestionDialog question={check.question} onCancel={check.closeQuestion} onAnyway={wakeAnyway} />
				)}
				{open && <CloseQuestion world={check.data?.verdict.world} onStay={stay} />}
			</div>
		</LangContext>
	);
}
