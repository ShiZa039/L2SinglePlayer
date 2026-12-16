package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Owner quiz 14.12 harness: a model analysis of the deaths refused by a busy chat model is not lost - it waits (at most one per bot,
 * up to 10 minutes from its last posting) and is asked again from the bot's tick not more often than once per 15 s. Checks the pure
 * step {@link AiCoach#waitStep} on its own clock (both sides of every boundary), the replacement of the waiting report shifting the
 * deadline, the constants of the quiz, and by the source text: the old "not queued" line is gone, the two new lines are there,
 * {@code AiBot.tick()} calls {@code _coach.tick()}. No game, no database, no KB.
 * <p>
 * Run: {@code tools\coach_wait_test\run.ps1} (compiles the module with JDK 27 against server\libs). Argument: the project folder.
 */
public class CoachWaitTest
{
	static int ok;
	static int bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("FAIL " + what);
		}
	}

	static void step(long since, long tryAt, long now, AiCoach.WaitStep want, String what)
	{
		final AiCoach.WaitStep got = AiCoach.waitStep(since, tryAt, now);
		check(got == want, what + " -> " + got + " (want " + want + ")");
	}

	public static void main(String[] args)
	{
		try
		{
			run(Path.of(args.length > 0 ? args[0] : "."));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			bad++;
		}
		if (bad == 0)
		{
			System.out.println("COACH WAIT TEST ALL OK (" + ok + ")");
			System.exit(0);
		}
		System.out.println("COACH WAIT TEST FAILED: " + bad + " of " + (ok + bad));
		System.exit(1);
	}

	static void run(Path project) throws Exception
	{
		final long retry = AiCoach.ANALYSIS_RETRY_MS;
		final long wait = AiCoach.ANALYSIS_WAIT_MS;
		check(retry == 15_000, "retry period is 15 s (" + retry + ")");
		check(wait == 600_000, "wait limit is 10 min (" + wait + ")");

		// The clock of the harness: a real-looking epoch value, so "0 = none" never collides with a time.
		final long t0 = 1_800_000_000_000L;

		// Nothing waits.
		step(0, 0, t0, AiCoach.WaitStep.NONE, "no waiting analysis");
		step(0, t0, t0 + wait + 1, AiCoach.WaitStep.NONE, "no waiting analysis, late clock");

		// Just posted (first try = posting).
		step(t0, t0, t0, AiCoach.WaitStep.WAIT, "right after the posting");
		step(t0, t0, t0 + 1_000, AiCoach.WaitStep.WAIT, "1 s after the posting");
		step(t0, t0, (t0 + retry) - 1, AiCoach.WaitStep.WAIT, "1 ms before 15 s");
		step(t0, t0, t0 + retry, AiCoach.WaitStep.RETRY, "exactly 15 s after the try (inclusive)");
		step(t0, t0, t0 + retry + 5_000, AiCoach.WaitStep.RETRY, "20 s after the try");

		// After a refused retry at t0 + 15 s the next one is 15 s later.
		final long try1 = t0 + retry;
		step(t0, try1, try1 + 1, AiCoach.WaitStep.WAIT, "just after a refused retry");
		step(t0, try1, (try1 + retry) - 1, AiCoach.WaitStep.WAIT, "1 ms before the next 15 s");
		step(t0, try1, try1 + retry, AiCoach.WaitStep.RETRY, "the next 15 s");

		// The 10-minute limit.
		final long lastTry = (t0 + wait) - 20_000;
		step(t0, lastTry, (t0 + wait) - 1, AiCoach.WaitStep.RETRY, "1 ms before 10 min, last try 20 s ago - still a retry");
		step(t0, (t0 + wait) - 5_000, (t0 + wait) - 1, AiCoach.WaitStep.WAIT, "1 ms before 10 min, last try 5 s ago - waits");
		step(t0, lastTry, t0 + wait, AiCoach.WaitStep.DROP, "exactly 10 min (inclusive) - dropped");
		step(t0, (t0 + wait) - 1, t0 + wait, AiCoach.WaitStep.DROP, "exactly 10 min, tried 1 ms ago - dropped anyway");
		step(t0, lastTry, t0 + wait + 60_000, AiCoach.WaitStep.DROP, "11 min - dropped");

		// A new failure replaces the waiting report at t0 + 9 min: the deadline counts from there.
		final long t1 = t0 + (9 * 60_000);
		step(t1, t1, t0 + wait, AiCoach.WaitStep.RETRY, "replaced at 9 min: the old 10-min mark is not a drop (60 s since the try - retry)");
		step(t1, (t0 + wait) - 5_000, t0 + wait, AiCoach.WaitStep.WAIT, "replaced at 9 min: the old 10-min mark, tried 5 s ago - waits");
		step(t1, t1, t0 + wait + 10_000, AiCoach.WaitStep.RETRY, "replaced at 9 min: 15 s after the replacement - retry");
		step(t1, t1, (t1 + wait) - 1, AiCoach.WaitStep.RETRY, "replaced at 9 min: 1 ms before its own 10 min");
		step(t1, t1, t1 + wait, AiCoach.WaitStep.DROP, "replaced at 9 min: its own 10 min - dropped");

		// A clock that stepped back does not ask again at once.
		step(t0, t0, t0 - 1_000, AiCoach.WaitStep.WAIT, "clock 1 s back - waits");

		// The source text (line ends do not matter: the text is read whole and searched with \r?\n where lines matter).
		final String coach = Files.readString(project.resolve("src/aibots/AiCoach.java"), StandardCharsets.UTF_8);
		final String bot = Files.readString(project.resolve("src/aibots/AiBot.java"), StandardCharsets.UTF_8);
		check(!coach.contains("not queued"), "AiCoach: the old \"model analysis not queued\" line is gone");
		check(coach.contains("\"model analysis waits for a free chat model (up to \""), "AiCoach: the \"waits for a free chat model\" line is there");
		check(coach.contains("\"model analysis dropped after \""), "AiCoach: the \"dropped after 10 min\" line is there");
		check(coach.contains("min) - the code's fixes stand\"") && coach.contains("min of waiting - the code's fixes stand\""), "AiCoach: both lines end with \"the code's fixes stand\"");
		check(Pattern.compile("(?m)^\\s*void tick\\(\\)\\s*\\r?\\n\\s*\\{").matcher(coach).find(), "AiCoach: has void tick()");
		check(Pattern.compile("static WaitStep waitStep\\(long pendingSince, long lastTryAt, long now\\)").matcher(coach).find(), "AiCoach: pure waitStep(pendingSince, lastTryAt, now)");
		check(!Pattern.compile("waitStep\\([^)]*System\\.currentTimeMillis").matcher(coach).find(), "AiCoach: waitStep is not fed the system clock inline");
		final int analyse = coach.indexOf("private void analyse(Report last)");
		final int tickAt = coach.indexOf("void tick()");
		check((analyse > 0) && (coach.indexOf("ask(last)", analyse) > analyse) && (coach.indexOf("ask(last)", analyse) < tickAt), "AiCoach: analyse asks the model through ask()");
		check(countOf(coach, "llm.requestJson(") == 1, "AiCoach: one requestJson call (in ask)");

		final int botTick = bot.indexOf("private void tick()");
		final int botTickEnd = botTick < 0 ? -1 : bot.indexOf("\n\t}", botTick);
		check(botTick > 0, "AiBot: private void tick() found");
		final int call = bot.indexOf("_coach.tick();");
		check((call > botTick) && (call < botTickEnd), "AiBot: _coach.tick() is called inside private void tick()");
		check(countOf(bot, "_coach.tick();") == 1, "AiBot: _coach.tick() is called once");
	}

	static int countOf(String text, String what)
	{
		int n = 0;
		for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + what.length()))
		{
			n++;
		}
		return n;
	}
}
