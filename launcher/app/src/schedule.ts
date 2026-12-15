// When the launcher looks again: by the button, and quietly - when the window gets the focus back and every 10 seconds while it
// is seen. Never two checks at once. No DOM and no React here: tests\schedule.test.ts runs it on a clock of its own.

/** Between a check and the next quiet one. */
export const POLL_MS = 10_000;
/** The focus starts a new check not sooner than this after the last start. */
export const FOCUS_PAUSE_MS = 5_000;

export interface Options {
	/** quiet - without "Checking…" on the page. Never rejects. */
	check: (quiet: boolean) => Promise<void>;
	/** Whether the window is seen: nothing is asked behind the back of the player. */
	visible: () => boolean;
	now?: () => number;
}

export class Rechecker {
	private readonly check: Options["check"];
	private readonly visible: Options["visible"];
	private readonly now: () => number;
	private running: "no" | "quiet" | "loud" = "no";
	private startedAt = Number.NEGATIVE_INFINITY;
	private next: { at: number; quiet: boolean } | null = null;
	private timer: ReturnType<typeof setTimeout> | undefined;
	private stopped = false;

	constructor({ check, visible, now = () => performance.now() }: Options) {
		this.check = check;
		this.visible = visible;
		this.now = now;
	}

	/** The start of the program and the button. During a quiet check a loud one follows it at once. */
	press(): void {
		if (this.running === "no") {
			this.run(false);
		} else if (this.running === "quiet") {
			this.plan(this.now(), false);
		}
	}

	/** The window is in front again: a quiet check, at once or, sooner than the pause allows, when the pause is over. */
	focus(): void {
		this.plan(this.startedAt + FOCUS_PAUSE_MS, true);
	}

	/** The window is seen again after it was not: the quiet checks go on. */
	shown(): void {
		if (this.running === "no") {
			this.plan(this.startedAt + POLL_MS, true);
		}
	}

	stop(): void {
		this.stopped = true;
		clearTimeout(this.timer);
	}

	private plan(at: number, quiet: boolean): void {
		const next = this.next;
		this.next = next ? { at: Math.min(at, next.at), quiet: quiet && next.quiet } : { at, quiet };
		this.arm();
	}

	private arm(): void {
		clearTimeout(this.timer);
		if (!this.next || this.running !== "no" || this.stopped) {
			return;
		}
		const delay = this.next.at - this.now();
		if (delay > 0) {
			this.timer = setTimeout(() => this.due(), delay);
		} else {
			this.due();
		}
	}

	private due(): void {
		const next = this.next;
		if (next && next.quiet && !this.visible()) {
			// shown() plans it again.
			this.next = null;
		} else if (next) {
			this.run(next.quiet);
		}
	}

	private run(quiet: boolean): void {
		clearTimeout(this.timer);
		this.next = null;
		this.running = quiet ? "quiet" : "loud";
		this.startedAt = this.now();
		void this.check(quiet).then(() => {
			this.running = "no";
			this.plan(this.now() + POLL_MS, true);
		});
	}
}
