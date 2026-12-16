/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0059 (iteration 2 of plan 12.12e, section 8): the paths of the new parts of the map editor - the quest journal, the quest lab,
 * the hot spots, the reports of the offline harnesses, the potential junk of the learned routes and their bulk delete.
 * Logic only: no Mobius core API; the data through AiQuestLog, AiQuestLab, AiHotspots, AiLearned, the files through the JDK.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The new parts of the map editor (ADR-0059): {@link #handle} answers its paths with a JSON text, or {@code null} for a path that is not
 * its own (AiMap goes on as before). The web server (AiMap) has already checked the host and, for POST, the header {@code X-AiMap}.
 * <ul>
 * <li>Every path that changes something ({@link #WRITES}) needs POST: without it the answer is {@value #ERR_POST_ONLY} and nothing runs.</li>
 * <li>An error is {@code {"ok":false,"error":"..."}} with HTTP 200, as in AiConsole.</li>
 * <li>A report is read only by a name of {@link #REPORTS}: the file name put into the path is the constant of the list, never the text of
 * the request.</li>
 * </ul>
 */
final class AiMapApi
{
	private static final Logger LOGGER = Logger.getLogger(AiMapApi.class.getName());

	static final String QUESTS = "/api/quests";
	static final String QUESTLAB = "/api/questlab";
	static final String QUESTLAB_COMMAND = "/api/questlab/command";
	static final String HOTSPOTS = "/api/hotspots";
	static final String HOTSPOTS_DISMISS = "/api/hotspots/dismiss";
	static final String REPORTS_PREFIX = "/api/reports/";
	static final String LEARNED_JUNK = "/api/learned/junk";
	static final String LEARNED_DELETE_MANY = "/api/learned/delete-many";
	/** Every fixed path; the reports are {@value #REPORTS_PREFIX} + a name. */
	static final Set<String> PATHS = Set.of(QUESTS, QUESTLAB, QUESTLAB_COMMAND, HOTSPOTS, HOTSPOTS_DISMISS, LEARNED_JUNK, LEARNED_DELETE_MANY);
	/** The paths that change something: POST only. */
	static final Set<String> WRITES = Set.of(QUESTLAB_COMMAND, HOTSPOTS_DISMISS, LEARNED_DELETE_MANY);

	/** The reports of the offline harnesses (ADR-0059 section 3): name in the path -> file in {@link #reportsDir}. */
	static final Map<String, String> REPORTS = Map.of("coverage", "coverage.json", "edges", "edges.json", "quest_audit", "quest_audit.json");
	/** A report bigger than this (bytes, 32 MB) is not sent. */
	static final long REPORT_MAX_BYTES = 32L * 1024 * 1024;
	/** The folder of the reports (relative to the game server folder); the harness points it to its own folder. */
	static volatile Path reportsDir = Path.of("data", "aibots", "reports");

	/** The words of {@code questlab} besides a quest id ({@code AiQuestLab.command}). */
	static final Set<String> LAB_WORDS = Set.of("all", "status", "stop", "end", "clear", "report");
	/** The longest quest id of the lab command (digits). */
	static final int LAB_ID_DIGITS = 5;
	/** The longest {@code rest} of the lab command (signs, one line). */
	static final int LAB_REST_MAX = 200;
	/** The most keys of one bulk delete of learned routes. */
	static final int DELETE_MANY_MAX = 5000;

	static final String ERR_POST_ONLY = "POST only";
	static final String ERR_NOT_OBJECT = "the body is not a JSON object";

	private AiMapApi()
	{
	}

	// ---------------------------------------------------------------- dispatch

	/**
	 * One request of the editor.
	 * @param path the path of the request
	 * @param post the request is a POST (it carried the header X-AiMap - AiMap checks it)
	 * @param q the query parameters
	 * @param body the parsed JSON body of a POST ({@code null} without one)
	 * @return the JSON answer, or {@code null} for a path that is not this family's
	 */
	static String handle(String path, boolean post, Map<String, String> q, Object body)
	{
		if ((path == null) || (!PATHS.contains(path) && !path.startsWith(REPORTS_PREFIX)))
		{
			return null;
		}
		if (!post && WRITES.contains(path))
		{
			return error(ERR_POST_ONLY);
		}
		try
		{
			if (path.startsWith(REPORTS_PREFIX))
			{
				return report(path.substring(REPORTS_PREFIX.length()));
			}
			return switch (path)
			{
				case QUESTS -> AiQuestLog.json(q == null ? Map.of() : q);
				case QUESTLAB -> AiQuestLab.json();
				case QUESTLAB_COMMAND -> labCommand(body);
				case HOTSPOTS -> AiHotspots.json();
				case HOTSPOTS_DISMISS -> body instanceof Map<?, ?> ? AiHotspots.dismiss(body) : error(ERR_NOT_OBJECT);
				case LEARNED_JUNK -> learnedJunk();
				case LEARNED_DELETE_MANY -> deleteMany(body);
				default -> null;
			};
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiMapApi: " + path + " failed", e);
			return error("server error (" + e.getClass().getSimpleName() + "), see the server log");
		}
	}

	// ---------------------------------------------------------------- the quest lab

	/** {@code {"sub": "<id>|all|status|stop|end|clear", "rest": ""}} -> {@code {"ok":true,"lines":[...]}}. */
	private static String labCommand(Object body)
	{
		if (!(body instanceof Map<?, ?> map))
		{
			return error(ERR_NOT_OBJECT);
		}
		final String sub = map.get("sub") instanceof String s ? s.trim().toLowerCase(Locale.ROOT) : "";
		if (!labSubOk(sub))
		{
			return error("sub must be a quest id or one of: all, status, stop, end, clear, report");
		}
		final Object rawRest = map.get("rest");
		if ((rawRest != null) && !(rawRest instanceof String))
		{
			return error("rest must be a string");
		}
		final String rest = rawRest == null ? "" : ((String) rawRest).trim();
		if ((rest.length() > LAB_REST_MAX) || (rest.indexOf('\n') >= 0) || (rest.indexOf('\r') >= 0))
		{
			return error("rest must be one line of at most " + LAB_REST_MAX + " signs");
		}
		final List<String> lines = AiQuestLab.command(null, sub, rest);
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", true);
		m.put("lines", lines == null ? new ArrayList<Object>() : new ArrayList<Object>(lines));
		return AiConsole.json(m);
	}

	/** @return {@code true} if the sub-command is a quest id (1..{@value #LAB_ID_DIGITS} digits, above 0) or a word of {@link #LAB_WORDS} */
	static boolean labSubOk(String sub)
	{
		if ((sub == null) || sub.isEmpty())
		{
			return false;
		}
		if (LAB_WORDS.contains(sub))
		{
			return true;
		}
		if (sub.length() > LAB_ID_DIGITS)
		{
			return false;
		}
		for (int i = 0; i < sub.length(); i++)
		{
			if ((sub.charAt(i) < '0') || (sub.charAt(i) > '9'))
			{
				return false;
			}
		}
		return Integer.parseInt(sub) > 0;
	}

	// ---------------------------------------------------------------- the reports

	/**
	 * A report of an offline harness as the file has it. Not in {@link #REPORTS} - an error, nothing is read; no file -
	 * {@code {"missing":true,"name":"<name>"}}; bigger than {@value #REPORT_MAX_BYTES} bytes - an error. Read at every request (no cache).
	 */
	static String report(String name)
	{
		final String file = REPORTS.get(name);
		if (file == null)
		{
			return error("unknown report - one of: coverage, edges, quest_audit");
		}
		final Path p = reportsDir.resolve(file);
		if (!Files.isRegularFile(p))
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("missing", true);
			m.put("name", name);
			return AiConsole.json(m);
		}
		try
		{
			final long size = Files.size(p);
			if (size > REPORT_MAX_BYTES)
			{
				return error("the report " + name + " is " + (size / (1024 * 1024)) + " MB - more than " + (REPORT_MAX_BYTES / (1024 * 1024)) + " MB, it is not sent");
			}
			return Files.readString(p, StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiMapApi: cannot read " + p.toAbsolutePath() + ": " + e.getMessage());
			return error("cannot read the report " + name + ": " + e.getMessage());
		}
	}

	// ---------------------------------------------------------------- the learned routes

	/**
	 * {@code {"routes":N,"junk":N,"byWhy":{"SHORT":n,"ON_GRAPH":n,"WALL":n},"keys":[{"key","why"}...]}} - the counts of
	 * {@code AiLearned.junkCounts}, the keys of the potential junk from the same list as {@code /api/learned}.
	 */
	private static String learnedJunk()
	{
		final Map<String, Integer> counts = AiLearned.junkCounts();
		final List<Object> keys = new ArrayList<>();
		for (AiLearned.Route r : AiLearned.routes())
		{
			final String why = AiLearned.junkWhy(r);
			if (!why.isEmpty())
			{
				final Map<String, Object> k = new LinkedHashMap<>();
				k.put("key", AiLearned.key(r));
				k.put("why", why);
				keys.add(k);
			}
		}
		final Map<String, Object> byWhy = new LinkedHashMap<>();
		for (String why : List.of("SHORT", "ON_GRAPH", "WALL"))
		{
			byWhy.put(why, counts.getOrDefault(why, 0));
		}
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("routes", counts.getOrDefault("total", 0));
		m.put("junk", counts.getOrDefault("junk", 0));
		m.put("byWhy", byWhy);
		m.put("keys", keys);
		return AiConsole.json(m);
	}

	/** {@code {"keys":["time:x:y", ...]}} -> {@code {"ok":true,"removed":N}}; one write of the file (AiLearned.removeRoutes). */
	static String deleteMany(Object body)
	{
		final List<String> keys = deleteKeys(body);
		if (keys == null)
		{
			return error("keys must be a non-empty list of strings \"time:x:y\", at most " + DELETE_MANY_MAX);
		}
		final int removed = AiLearned.removeRoutes(keys);
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", true);
		m.put("removed", removed);
		return AiConsole.json(m);
	}

	/** @return the keys of a bulk delete without repeats, or {@code null} - no list, an empty list, not a string, a blank key, too many */
	static List<String> deleteKeys(Object body)
	{
		if (!(AiData.get(body, "keys") instanceof List<?> list) || list.isEmpty() || (list.size() > DELETE_MANY_MAX))
		{
			return null;
		}
		final Set<String> keys = new LinkedHashSet<>();
		for (Object o : list)
		{
			if (!(o instanceof String s) || s.isBlank())
			{
				return null;
			}
			keys.add(s.trim());
		}
		return new ArrayList<>(keys);
	}

	// ---------------------------------------------------------------- JSON

	static String error(String why)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", false);
		m.put("error", why);
		return AiConsole.json(m);
	}
}
