/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0059 (plan 12.12e, iteration 2, owner quiz 13.12): data\aibots\questlab.json, the page /api/questlab and the GM's status and report of
 * the quest lab. Logic of the family AiQuestLabRun (outside the family only AiQuestLabRun.* is called): no state and no lock of its own - the
 * run hands a view of its matrix (AiQuestLabRun.View) built under its monitor and sets what was read (Loaded) under it.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Logger;

/**
 * The file and the texts of the quest lab ({@link AiQuestLabRun}): the format of {@code questlab.json} is described there.
 * <ul>
 * <li><b>Write</b>: {@link #write} - the whole file from a {@link AiQuestLabRun.View}, {@code format} first, a temp file moved over.</li>
 * <li><b>Read</b>: {@link #read} - a {@link Loaded}; the active quests of the file go back to the front of the queue and their bots are to be
 * removed. A broken file is moved aside ({@code .bad-<time>}); a newer format or a file that cannot be read - {@code frozen} (the run never
 * writes it).</li>
 * <li><b>Texts</b>: {@link #page}, {@link #status}, {@link #report} - from a {@link AiQuestLabRun.View}.</li>
 * </ul>
 * The warnings go to AiQuestLabRun's logger, as before the split.
 */
final class AiQuestLabFile
{
	private static final Logger LOGGER = Logger.getLogger(AiQuestLabRun.class.getName());

	private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");

	/**
	 * What {@link #read} found: the run, the queue (the moved back quests first), the bots to remove (the file's {@code remove} and the bots of
	 * its active quests), the results; frozen - never write the file; moved - active quests were moved back.
	 */
	record Loaded(long runId, long started, String mode, List<Integer> queue, Set<String> remove, Map<Integer, AiQuestLabRun.Result> results, boolean frozen, boolean moved)
	{
	}

	/** The parts read so far (one read's own holder - the run fields stay what was read before a broken body). */
	private static final class Parts
	{
		long runId;
		long started;
		String mode = "one";
		final ArrayDeque<Integer> queue = new ArrayDeque<>();
		final Set<String> remove = new LinkedHashSet<>();
		final Map<Integer, AiQuestLabRun.Result> results = new TreeMap<>();
		boolean frozen;

		Loaded loaded(boolean moved)
		{
			return new Loaded(runId, started, mode, new ArrayList<>(queue), remove, results, frozen, moved);
		}
	}

	private AiQuestLabFile()
	{
	}

	// ---------------------------------------------------------------- read

	/** Reads the file: the results, the queue; the active quests go back to the front of the queue and their bots are to be removed. */
	static Loaded read(Path f)
	{
		final Parts p = new Parts();
		if (!Files.exists(f))
		{
			return p.loaded(false);
		}
		final String text;
		try
		{
			text = new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			p.frozen = true; // Busy or not a file: not broken - never moved aside nor overwritten.
			LOGGER.warning("AiQuestLabRun: cannot read " + f.toAbsolutePath() + " (" + e + ") - the quest lab lives in memory, the file is not written.");
			return p.loaded(false);
		}
		final Object root;
		try
		{
			root = AiData.parseJson(text);
			if (!(root instanceof Map))
			{
				throw new IllegalArgumentException("not a JSON object");
			}
		}
		catch (RuntimeException e)
		{
			p.frozen = !moveAside(f, e);
			return p.loaded(false);
		}
		final int format = AiData.getInt(root, "format");
		if (format > AiQuestLabRun.FORMAT)
		{
			p.frozen = true;
			LOGGER.warning("AiQuestLabRun: " + f.toAbsolutePath() + " has format " + format + " (this build knows " + AiQuestLabRun.FORMAT + ") - the quest lab lives in memory, the file is not touched.");
			return p.loaded(false);
		}
		final boolean moved;
		try
		{
			moved = body(root, p);
		}
		catch (RuntimeException e)
		{
			p.queue.clear();
			p.results.clear();
			p.remove.clear();
			p.frozen = !moveAside(f, e);
			return p.loaded(false);
		}
		return p.loaded(moved);
	}

	/** @return whether active quests were moved back to the queue */
	private static boolean body(Object root, Parts p)
	{
		final Object run = AiData.get(root, "run");
		p.runId = (long) AiData.getDouble(run, "id");
		p.started = (long) AiData.getDouble(run, "started");
		p.mode = "all".equals(AiData.getString(run, "mode", "one")) ? "all" : "one";
		for (Object q : AiData.getList(root, "queue"))
		{
			if (q instanceof Double d)
			{
				p.queue.addLast(d.intValue());
			}
		}
		for (Object b : AiData.getList(root, "remove"))
		{
			if ((b instanceof String bot) && !bot.isEmpty())
			{
				p.remove.add(bot); // The bots still to remove when the file was written (no key - none).
			}
		}
		final List<Integer> back = new ArrayList<>();
		boolean activeBots = false;
		for (Object o : AiData.getList(root, "active"))
		{
			final int quest = AiData.getInt(o, "quest");
			final String bot = AiData.getString(o, "bot", "");
			if ((quest > 0) && !back.contains(quest) && !p.queue.contains(quest))
			{
				back.add(quest);
			}
			if (!bot.isEmpty())
			{
				p.remove.add(bot);
				activeBots = true;
			}
		}
		for (int i = back.size() - 1; i >= 0; i--)
		{
			p.queue.addFirst(back.get(i));
		}
		if (AiData.get(root, "results") instanceof Map<?, ?> results)
		{
			for (Map.Entry<?, ?> e : results.entrySet())
			{
				final int id;
				try
				{
					id = Integer.parseInt(String.valueOf(e.getKey()).trim());
				}
				catch (NumberFormatException ex)
				{
					continue; // A hand-written key that is no quest id.
				}
				final Object r = e.getValue();
				final String verdict = AiData.getString(r, "verdict", "");
				if (!AiQuestLabRun.PASS.equals(verdict) && !AiQuestLabRun.FAIL.equals(verdict) && !AiQuestLabRun.SKIP.equals(verdict))
				{
					continue; // A verdict of a later build.
				}
				p.results.put(id, new AiQuestLabRun.Result(id, AiData.getString(r, "name", AiQuestLabRun.nameOf(id)), verdict, AiData.getString(r, "code", ""), AiData.getInt(r, "cond"), AiData.getString(r, "step", ""), AiData.getInt(r, "x"), AiData.getInt(r, "y"), AiData.getInt(r, "z"), AiData.getInt(r, "minutes"), AiData.getString(r, "bot", ""), AiData.get(r, "classId") instanceof Double d ? d.intValue() : -1, AiData.getInt(r, "level"), AiData.getInt(r, "deaths"), (long) AiData.getDouble(r, "t")));
			}
		}
		return !back.isEmpty() || activeBots;
	}

	/** @return whether the broken file was moved aside (not moved - never overwritten either) */
	private static boolean moveAside(Path f, Exception why)
	{
		final Path bad = f.resolveSibling(f.getFileName() + ".bad-" + System.currentTimeMillis());
		try
		{
			Files.move(f, bad, StandardCopyOption.REPLACE_EXISTING);
			LOGGER.warning("AiQuestLabRun: broken " + f.toAbsolutePath() + " (" + why.getMessage() + ") - moved to " + bad.getFileName() + ", the quest lab starts empty.");
			return true;
		}
		catch (IOException e)
		{
			LOGGER.warning("AiQuestLabRun: broken " + f.toAbsolutePath() + " (" + why.getMessage() + ") and cannot move it aside (" + e + ") - the quest lab lives in memory.");
			return false;
		}
	}

	// ---------------------------------------------------------------- write

	/** The whole file, {@code format} first (the caller checks that the file is not frozen). */
	static void write(Path f, AiQuestLabRun.View v)
	{
		AiChronicle.writeAtomic(f, AiLlm.toJsonText(snapshot(v)));
	}

	private static Map<String, Object> snapshot(AiQuestLabRun.View v)
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", AiQuestLabRun.FORMAT);
		root.put("run", runMap(v, false));
		root.put("queue", new ArrayList<Object>(v.queue()));
		final List<Object> active = new ArrayList<>();
		for (AiQuestLabRun.Active a : v.active())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("bot", a.bot);
			m.put("quest", a.quest);
			m.put("since", a.since);
			m.put("cond", a.cond);
			m.put("condSince", a.condSince);
			active.add(m);
		}
		root.put("active", active);
		root.put("remove", new ArrayList<Object>(v.remove()));
		final Map<String, Object> results = new LinkedHashMap<>();
		for (AiQuestLabRun.Result r : v.results())
		{
			results.put(String.valueOf(r.quest()), resultMap(r, false));
		}
		root.put("results", results);
		return root;
	}

	private static Map<String, Object> runMap(AiQuestLabRun.View v, boolean withRunning)
	{
		final Map<String, Object> run = new LinkedHashMap<>();
		run.put("id", v.runId());
		run.put("started", v.started());
		run.put("mode", v.mode());
		run.put("batch", AiQuestLabRun.BATCH);
		run.put("limitMin", AiQuestLabRun.LIMIT_MIN);
		if (withRunning)
		{
			run.put("running", v.running());
		}
		return run;
	}

	private static Map<String, Object> resultMap(AiQuestLabRun.Result r, boolean page)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		if (page)
		{
			m.put("quest", r.quest());
		}
		m.put("name", r.name());
		m.put("verdict", r.verdict());
		m.put("code", r.code());
		m.put("cond", r.cond());
		m.put("step", r.step());
		m.put("x", r.x());
		m.put("y", r.y());
		m.put("z", r.z());
		m.put("minutes", r.minutes());
		m.put("bot", r.bot());
		m.put("classId", r.classId());
		m.put("level", r.level());
		m.put("deaths", r.deaths());
		m.put("t", r.t());
		return m;
	}

	// ---------------------------------------------------------------- the page, the GM

	/** {@code /api/questlab}. */
	static String page(AiQuestLabRun.View v, long now)
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", AiQuestLabRun.FORMAT);
		root.put("run", runMap(v, true));
		root.put("queue", v.queue().size());
		final List<Object> active = new ArrayList<>();
		for (AiQuestLabRun.Active a : v.active())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("bot", a.bot);
			m.put("quest", a.quest);
			m.put("name", AiQuestLabRun.nameOf(a.quest));
			m.put("cond", a.cond);
			m.put("minutes", a.created ? Math.max(0, (now - a.since) / 60_000L) : 0);
			m.put("x", a.x);
			m.put("y", a.y);
			m.put("z", a.z);
			active.add(m);
		}
		root.put("active", active);
		final List<Object> results = new ArrayList<>();
		for (AiQuestLabRun.Result r : v.results())
		{
			results.add(resultMap(r, true));
		}
		root.put("results", results);
		final Map<String, Object> summary = new LinkedHashMap<>();
		final int[] count = counts(v.results());
		summary.put("pass", count[0]);
		summary.put("fail", count[1]);
		summary.put("skip", count[2]);
		summary.put("left", v.queue().size() + v.active().size());
		summary.put("byCode", new LinkedHashMap<String, Object>(byCode(v.results())));
		root.put("summary", summary);
		return AiLlm.toJsonText(root);
	}

	/** PASS, FAIL, SKIP. */
	private static int[] counts(Collection<AiQuestLabRun.Result> results)
	{
		final int[] c = new int[3];
		for (AiQuestLabRun.Result r : results)
		{
			c[AiQuestLabRun.PASS.equals(r.verdict()) ? 0 : AiQuestLabRun.FAIL.equals(r.verdict()) ? 1 : 2]++;
		}
		return c;
	}

	/** The codes of the FAIL / SKIP results, the most frequent first. */
	private static Map<String, Integer> byCode(Collection<AiQuestLabRun.Result> results)
	{
		final Map<String, Integer> m = new TreeMap<>();
		for (AiQuestLabRun.Result r : results)
		{
			if (!r.code().isEmpty())
			{
				m.merge(r.code(), 1, Integer::sum);
			}
		}
		final List<Map.Entry<String, Integer>> list = new ArrayList<>(m.entrySet());
		list.sort((a, b) -> b.getValue() != a.getValue().intValue() ? Integer.compare(b.getValue(), a.getValue()) : a.getKey().compareTo(b.getKey()));
		final Map<String, Integer> out = new LinkedHashMap<>();
		for (Map.Entry<String, Integer> e : list)
		{
			out.put(e.getKey(), e.getValue());
		}
		return out;
	}

	/** {@code //aibot questlab status}: the run, the active bots, the codes (English - the client has no Cyrillic). */
	static List<String> status(AiQuestLabRun.View v, long now)
	{
		final List<String> out = new ArrayList<>();
		final int[] c = counts(v.results());
		if (!v.running() && v.results().isEmpty())
		{
			out.add("Quest lab: idle. //aibot questlab <id> | all");
			return out;
		}
		out.add("Quest lab" + (v.started() > 0 ? " since " + time(v.started()) + " (" + v.mode() + ")" : "") + ": queue " + v.queue().size() + ", active " + v.active().size() + "/" + AiQuestLabRun.BATCH + ", PASS " + c[0] + ", FAIL " + c[1] + ", SKIP " + c[2] + (v.running() ? "" : " - done"));
		for (AiQuestLabRun.Active a : v.active())
		{
			out.add("  " + a.bot + " #" + a.quest + " " + AiQuestLabRun.nameOf(a.quest) + ": " + (a.created ? "cond " + a.cond + ", " + ((now - a.since) / 60_000L) + " min, deaths " + a.deaths : "being created"));
		}
		final Map<String, Integer> codes = byCode(v.results());
		if (!codes.isEmpty())
		{
			final StringBuilder sb = new StringBuilder("codes:");
			codes.forEach((k, n) -> sb.append(' ').append(k).append(' ').append(n));
			out.add(sb.toString());
		}
		return out;
	}

	/** The text report: the totals, the codes, one line per FAIL. */
	static List<String> report(AiQuestLabRun.View v, long now)
	{
		final List<String> out = new ArrayList<>(status(v, now));
		out.add("FAIL: quest | code | cond step | place | min | bot class Lv | deaths");
		for (AiQuestLabRun.Result r : v.results())
		{
			if (AiQuestLabRun.FAIL.equals(r.verdict()))
			{
				out.add("#" + r.quest() + " " + r.name() + " | " + r.code() + " | " + r.cond() + " " + r.step() + " | " + r.x() + "," + r.y() + "," + r.z() + " | " + r.minutes() + " | " + (r.bot().isEmpty() ? "-" : r.bot() + " " + r.classId() + " Lv " + r.level()) + " | " + r.deaths());
			}
		}
		return out;
	}

	private static String time(long ms)
	{
		return ms <= 0 ? "-" : LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).format(HM);
	}
}
