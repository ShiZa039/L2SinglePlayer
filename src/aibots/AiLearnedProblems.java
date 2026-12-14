/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Dead ends of the bots (R4-fix U3): data\aibots\route_problems.json - moved out of AiLearned by the file size limit (ADR-0059).
 * No Mobius core API here: the module's data classes only. Family of AiLearned: outside it only AiLearned.* is called.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;

/**
 * <b>Dead ends</b> {@code data\aibots\route_problems.json}: a goal not reached in {@value AiLearned#PROBLEM_MINUTES} min - bot, target,
 * start, the walked path and where it stood still - for the user (route editor, U4) or to lead the bot himself. Core 07.12: one noted in a
 * sick world goes to {@link AiDisputed}. The lock is the monitor of {@code AiLearned.class} (the one {@link AiLearned#load} holds while it
 * reads the file again); the log lines are AiLearned's.
 */
final class AiLearnedProblems
{
	private static final Logger LOGGER = Logger.getLogger(AiLearned.class.getName());
	static final Path PROBLEMS_FILE = Path.of("data", "aibots", "route_problems.json");
	private static final int MAX_PROBLEMS = 200;
	private static final List<Map<String, Object>> PROBLEMS = new CopyOnWriteArrayList<>();

	private AiLearnedProblems()
	{
	}

	/** The list is emptied and read from the file again (AiLearned.load, under its lock). @throws Exception a broken file */
	static void read() throws Exception
	{
		PROBLEMS.clear();
		if (Files.exists(PROBLEMS_FILE))
		{
			final Object json = AiData.parseJson(Files.readString(PROBLEMS_FILE, StandardCharsets.UTF_8));
			for (Object p : AiData.getList(json, "problems"))
			{
				if (p instanceof Map<?, ?> m)
				{
					final Map<String, Object> copy = new LinkedHashMap<>();
					m.forEach((k, v) -> copy.put(String.valueOf(k), v));
					PROBLEMS.add(copy);
				}
			}
		}
	}

	/**
	 * A goal not reached in {@value AiLearned#PROBLEM_MINUTES} minutes: one record in route_problems.json.
	 * @param path walked points, oldest first
	 * @param stuckAt points where the bot stood still
	 */
	static void reportProblem(String bot, String target, int tx, int ty, int tz, int[] from, List<int[]> path, List<int[]> stuckAt, long ms)
	{
		AiLearned.ensureLoaded();
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("time", java.time.LocalDateTime.now().withNano(0).toString());
		m.put("bot", bot);
		m.put("target", target);
		m.put("x", (double) tx);
		m.put("y", (double) ty);
		m.put("z", (double) tz);
		m.put("from", List.of((double) from[0], (double) from[1], (double) from[2]));
		m.put("minutes", Math.round(ms / 6000.0) / 10.0);
		final List<Object> walked = new ArrayList<>();
		for (int[] p : path)
		{
			walked.add(List.of((double) p[0], (double) p[1], (double) p[2]));
		}
		m.put("path", walked);
		final List<Object> stuck = new ArrayList<>();
		for (int[] p : stuckAt)
		{
			stuck.add(List.of((double) p[0], (double) p[1], (double) p[2]));
		}
		m.put("stuck", stuck);
		if (AiWorldHealth.sick())
		{
			// Core 07.12 (user quiz 07.12): noted in a sick world - disputed, not used until the user confirms it.
			final String why = AiWorldHealth.why();
			AiDisputed.problem(m, why);
			LOGGER.info("AiLearned: dead end (disputed: " + why + ") - " + bot + " could not reach " + target + " at " + tx + "," + ty + "," + tz + " in " + (ms / 60_000) + " min (route_disputed.json).");
			return;
		}
		PROBLEMS.add(m);
		while (PROBLEMS.size() > MAX_PROBLEMS)
		{
			PROBLEMS.remove(0);
		}
		saveProblems();
		LOGGER.info("AiLearned: dead end - " + bot + " could not reach " + target + " at " + tx + "," + ty + "," + tz + " in " + (ms / 60_000) + " min (route_problems.json).");
	}

	/**
	 * Core 07.12 (user quiz 07.12): a disputed dead end confirmed in the map editor becomes a real record (without id, why, n, last).
	 * @return {@code false} if the same record (time, bot, target point) is already real
	 */
	static boolean confirmProblem(Map<String, Object> disputed)
	{
		synchronized (AiLearned.class)
		{
			AiLearned.ensureLoaded();
			final Map<String, Object> m = new LinkedHashMap<>(disputed);
			m.remove("id");
			m.remove("why");
			m.remove("n");
			m.remove("last");
			for (Map<String, Object> p : PROBLEMS)
			{
				if (String.valueOf(p.get("time")).equals(String.valueOf(m.get("time"))) && String.valueOf(p.get("bot")).equals(String.valueOf(m.get("bot"))) && (AiData.getInt(p, "x") == AiData.getInt(m, "x")) && (AiData.getInt(p, "y") == AiData.getInt(m, "y")))
				{
					return false;
				}
			}
			PROBLEMS.add(m);
			while (PROBLEMS.size() > MAX_PROBLEMS)
			{
				PROBLEMS.remove(0);
			}
			saveProblems();
			LOGGER.info("AiLearned: dead end of " + m.get("bot") + " at " + AiData.getInt(m, "x") + "," + AiData.getInt(m, "y") + " confirmed in the map editor.");
			return true;
		}
	}

	private static void saveProblems()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("comment", "Dead ends of the AI bots (R4-fix U3): a goal not reached in " + AiLearned.PROBLEM_MINUTES + " min. Fix the way in the route editor or lead the bot there yourself (\"иди за мной, покажу\" ... \"вот он\").");
		root.put("problems", new ArrayList<Object>(PROBLEMS));
		AiLearned.write(PROBLEMS_FILE, root);
	}

	/** @return {@code true} if some bot reported a dead end at this point (a player walking there teaches the way) */
	static boolean isProblem(int x, int y)
	{
		AiLearned.ensureLoaded();
		for (Map<String, Object> p : PROBLEMS)
		{
			if (Math.hypot(AiData.getInt(p, "x") - x, AiData.getInt(p, "y") - y) <= AiLearned.END_NEAR)
			{
				return true;
			}
		}
		return false;
	}

	static int problemCount()
	{
		AiLearned.ensureLoaded();
		return PROBLEMS.size();
	}

	/** U4 (map editor): the dead-end reports, oldest first (copies). */
	static List<Map<String, Object>> problems()
	{
		AiLearned.ensureLoaded();
		return new ArrayList<>(PROBLEMS);
	}

	/**
	 * U4 (map editor): the user fixed the way - the dead-end report at this target (its time and point) is removed from
	 * route_problems.json. @return {@code true} if one was removed
	 */
	static boolean removeProblem(String time, int x, int y)
	{
		synchronized (AiLearned.class)
		{
			AiLearned.ensureLoaded();
			Map<String, Object> found = null;
			for (Map<String, Object> p : PROBLEMS)
			{
				if (String.valueOf(p.get("time")).equals(time) && (AiData.getInt(p, "x") == x) && (AiData.getInt(p, "y") == y))
				{
					found = p;
					break;
				}
			}
			if ((found == null) || !PROBLEMS.remove(found))
			{
				return false;
			}
			saveProblems();
			LOGGER.info("AiLearned: dead end at " + x + "," + y + " (" + time + ") removed in the map editor.");
			return true;
		}
	}
}
