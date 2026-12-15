import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App } from "./App";
import type { Loader } from "./project";
import "./styles.css";

async function start(): Promise<void> {
	let demo: { load: Loader; badge: string } | undefined;
	if (import.meta.env.DEV) {
		// Invented answers for the look of the pages; the release build has no such file.
		demo = (await import("./demo")).demoFromAddress();
	}
	createRoot(document.getElementById("root")!).render(
		<StrictMode>
			<App load={demo?.load} badge={demo?.badge} />
		</StrictMode>,
	);
}

void start();
