/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0059 (owner quiz 13.12): hot spots of walking - where the bots bounce, freeze, get stuck again or jitter on the spot. A hint on the map
 * for the user (he puts a wall himself); nothing here changes how a bot walks.
 * No Mobius core API here: the JDK and the module's data classes only.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * ADR-0059: a hot spot is a cell of {@value #CELL} x {@value #CELL} x {@value #CELL} (x &gt;&gt; 8, y &gt;&gt; 8, z &gt;&gt; 8) where the walking of the
 * bots went wrong: the signals of AiMove ({@link Why#BOUNCES}, {@link Why#FROZEN}, {@link Why#REPEATED}, {@link Why#CAUGHT}) and the
 * jitter detector of this class ({@link Why#JITTER}, {@link #sample}). A spot keeps the place of its first case, the number of cases and of
 * different bots, the first and the last time, the cases by reason and the last goal. One case per bot and cell in {@value #REPEAT_MS} ms;
 * no case while the world is sick ({@link AiWorldHealth#sick}); at most {@value #MAX_SPOTS} spots (the oldest spot with one case goes, if
 * none - the oldest one; "oldest" = the earliest last case).
 * <p>
 * File {@code data\aibots\hotspots.json}: {@code {"format":1,"spots":[{"id","x","y","z","count","bots","first","last","why":{"BOUNCES":n,...},
 * "goal"}]}}, written through a temporary file at most every {@value #WRITE_MS} ms (a "dirty" flag, a background thread), at the JVM
 * shutdown and at once after a dismissal in the map editor. A broken file is renamed {@code hotspots.json.bad-<ms>} and the spots start
 * empty; a file of a newer format is never touched (the spots live in memory only, a WARNING).
 * <p>
 * Locks: the data - this class (short, the bots' ticks take it); the disk write ({@link #WRITE}) - the snapshot and the write under one
 * lock. Order: WRITE, then the data; the data lock never waits for WRITE. A bot's jitter track - its own monitor.
 */
final class AiHotspots
{
	private static final Logger LOGGER = Logger.getLogger(AiHotspots.class.getName());

	enum Why
	{
		BOUNCES,
		FROZEN,
		REPEATED,
		CAUGHT,
		JITTER
	}

	/** The file format this build reads and writes. */
	static final int FORMAT = 1;
	/** A spot is a cell this wide (game units; x &gt;&gt; 8). */
	static final int CELL = 256;
	/** One case per bot and cell within this time, ms. */
	static final long REPEAT_MS = 60_000;
	/** Most spots kept. */
	static final int MAX_SPOTS = 2_000;
	/** The file is written at most this often, ms. */
	static final long WRITE_MS = 60_000;
	/** Jitter: the turns are counted within this window, ms ... */
	static final long JITTER_WINDOW_MS = 10_000;
	/** ... at least this many turns ... */
	static final int JITTER_TURNS = 4;
	/** ... a turn is an angle between two steps above this, degrees ... */
	static final double JITTER_ANGLE = 120;
	/** ... a step shorter than this (game units) is not a step ... */
	static final int JITTER_MIN_STEP = 16;
	/** ... every place of the window within this radius of their centre (game units) ... */
	static final int JITTER_RADIUS = 150;
	/** ... and the way to the goal shrank by less than this over the window (game units). */
	static final int JITTER_PROGRESS = 100;
	/** A bot's track holds at most this many places. */
	private static final int TRACK_MAX = 64;
	/** A track silent this long is dropped, ms. */
	private static final long TRACK_QUIET_MS = 300_000;

	/** The file (the harness points it into its own folder before the first use). */
	static volatile Path _file = Path.of("data", "aibots", "hotspots.json");
	/** The clock of the cases noted by {@link #note} and of the write, ms (the harness sets its own). */
	static volatile LongSupplier _clock = System::currentTimeMillis;
	/** The background writer and the shutdown hook may start (the harness switches them off and calls {@link #tick} itself). */
	static volatile boolean _writer = true;

	private static final class Spot
	{
		String id;
		int x;
		int y;
		int z;
		int count;
		int bots;
		long first;
		long last;
		final int[] why = new int[Why.values().length];
		String goal = "";
		/** Bots seen here since the load (lower-case); the saved number {@code bots} counts the earlier ones too. */
		final Set<String> names = new HashSet<>();
	}

	private static final Object WRITE = new Object();
	private static final Map<Long, Spot> SPOTS = new LinkedHashMap<>();
	/** bot (lower-case) + cell -> the time of its last case there, ms. */
	private static final Map<String, Long> LAST_CASE = new HashMap<>();
	private static final Map<String, ArrayDeque<long[]>> TRACKS = new ConcurrentHashMap<>();
	private static boolean _loaded;
	private static boolean _dirty;
	/** The file is of a newer format: never written. */
	private static boolean _foreign;
	private static long _written;
	private static int _writes;
	private static long _tracksPruned;
	private static volatile Thread _saver;
	/** When the last write failure was logged, ms (only the writer lock's holder touches it). */
	private static long _warned;

	private AiHotspots()
	{
	}

	// ---------------------------------------------------------------- load / save

	/** Reads the file again (the start, the harness); a broken one is renamed, a newer one is left alone. */
	static synchronized void load()
	{
		SPOTS.clear();
		LAST_CASE.clear();
		_dirty = false;
		_foreign = false;
		final Path file = _file;
		try
		{
			if (Files.exists(file))
			{
				final Object json = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
				if (!(json instanceof Map))
				{
					throw new IllegalArgumentException("not an object");
				}
				final int format = AiData.getInt(json, "format");
				if (format > FORMAT)
				{
					_foreign = true;
					LOGGER.warning("AiHotspots: " + file.toAbsolutePath() + " is of format " + format + " (this build knows " + FORMAT + ") - the file is left alone, the hot spots live in memory only.");
				}
				else
				{
					for (Object o : AiData.getList(json, "spots"))
					{
						read(o);
					}
				}
			}
		}
		catch (Exception e)
		{
			SPOTS.clear();
			final Path bad = file.resolveSibling(file.getFileName() + ".bad-" + _clock.getAsLong());
			try
			{
				Files.move(file, bad, StandardCopyOption.REPLACE_EXISTING);
				LOGGER.warning("AiHotspots: cannot read " + file.toAbsolutePath() + " (" + e.getMessage() + ") - kept as " + bad.getFileName() + ", the hot spots start empty.");
			}
			catch (Exception move)
			{
				LOGGER.log(Level.WARNING, "AiHotspots: cannot read " + file.toAbsolutePath() + " (" + e.getMessage() + ") and cannot rename it: " + move.getMessage());
			}
		}
		_loaded = true;
	}

	private static void read(Object o)
	{
		if (!(o instanceof Map))
		{
			return;
		}
		final Spot s = new Spot();
		s.x = AiData.getInt(o, "x");
		s.y = AiData.getInt(o, "y");
		s.z = AiData.getInt(o, "z");
		s.id = idOf(s.x, s.y, s.z);
		s.count = AiData.getInt(o, "count");
		s.bots = AiData.getInt(o, "bots");
		s.first = (long) AiData.getDouble(o, "first");
		s.last = (long) AiData.getDouble(o, "last");
		s.goal = AiData.getString(o, "goal", "");
		final Object why = AiData.get(o, "why");
		for (Why w : Why.values())
		{
			s.why[w.ordinal()] = AiData.getInt(why, w.name());
		}
		if (SPOTS.size() < MAX_SPOTS)
		{
			SPOTS.put(cell(s.x, s.y, s.z), s);
		}
	}

	private static void ensureLoaded()
	{
		if (!_loaded)
		{
			load();
		}
	}

	/** Writes the file if something changed since the last write (the writer thread, the shutdown hook, the map editor, the harness). */
	static void flush()
	{
		synchronized (WRITE)
		{
			final String text;
			final Path file;
			synchronized (AiHotspots.class)
			{
				if (!_dirty || _foreign)
				{
					return;
				}
				_dirty = false;
				final List<Object> spots = new ArrayList<>();
				for (Spot s : SPOTS.values())
				{
					spots.add(map(s));
				}
				final Map<String, Object> root = new LinkedHashMap<>();
				root.put("format", (double) FORMAT);
				root.put("spots", spots);
				text = AiLlm.toJsonText(root);
				file = _file;
				_written = _clock.getAsLong();
			}
			final boolean ok = write(file, text);
			synchronized (AiHotspots.class)
			{
				if (ok)
				{
					_writes++;
				}
				else
				{
					_dirty = true; // Tried again by the writer after the usual interval.
				}
			}
		}
	}

	/** Through a temporary copy (if the move fails - straight, as AiChronicle.writeAtomic); a failure logged at most once a minute. */
	private static boolean write(Path file, String text)
	{
		try
		{
			Files.createDirectories(file.toAbsolutePath().getParent());
			final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, text, StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			return true;
		}
		catch (Exception e)
		{
			try
			{
				Files.writeString(file, text, StandardCharsets.UTF_8);
				return true;
			}
			catch (Exception e2)
			{
				final long now = System.currentTimeMillis();
				if ((now - _warned) >= 60_000)
				{
					_warned = now;
					LOGGER.log(Level.WARNING, "AiHotspots: cannot write " + file.toAbsolutePath() + ": " + e2.getMessage());
				}
				return false;
			}
		}
	}

	/** Writes the file when it changed and the last write is at least {@value #WRITE_MS} ms old (the writer thread, the harness). */
	static void tick(long now)
	{
		final boolean due;
		synchronized (AiHotspots.class)
		{
			due = _dirty && !_foreign && ((now - _written) >= WRITE_MS);
		}
		if (due)
		{
			flush();
		}
	}

	/** @return how many times the file was written since the start (the harness) */
	static synchronized int writes()
	{
		return _writes;
	}

	private static synchronized void startWriter()
	{
		if (!_writer || (_saver != null))
		{
			return;
		}
		Runtime.getRuntime().addShutdownHook(new Thread(AiHotspots::flush, "AiHotspots-shutdown"));
		_saver = new Thread(() ->
		{
			while (true)
			{
				try
				{
					Thread.sleep(5_000);
					tick(_clock.getAsLong());
				}
				catch (InterruptedException e)
				{
					return;
				}
				catch (Throwable e)
				{
					LOGGER.log(Level.WARNING, "AiHotspots: deferred write failed: " + e);
				}
			}
		}, "AiHotspots-writer");
		_saver.setDaemon(true);
		_saver.start();
	}

	// ---------------------------------------------------------------- cases

	/** A walking signal of AiMove at (x, y, z) on the way to {@code goal} (a name, may be empty). */
	static void note(String bot, Why why, int x, int y, int z, String goal)
	{
		note(bot, why, x, y, z, goal, _clock.getAsLong());
	}

	private static void note(String bot, Why why, int x, int y, int z, String goal, long now)
	{
		if ((bot == null) || bot.isEmpty() || (why == null) || AiWorldHealth.sick())
		{
			return;
		}
		final long cell = cell(x, y, z);
		final String who = bot.toLowerCase();
		synchronized (AiHotspots.class)
		{
			ensureLoaded();
			final String caseKey = who + "|" + cell;
			final Long before = LAST_CASE.get(caseKey);
			if ((before != null) && ((now - before) < REPEAT_MS))
			{
				return;
			}
			if (LAST_CASE.size() > 4_096)
			{
				LAST_CASE.values().removeIf(t -> (now - t) >= REPEAT_MS);
			}
			LAST_CASE.put(caseKey, now);
			Spot s = SPOTS.get(cell);
			if (s == null)
			{
				if (SPOTS.size() >= MAX_SPOTS)
				{
					evict();
				}
				s = new Spot();
				s.x = x;
				s.y = y;
				s.z = z;
				s.id = idOf(x, y, z);
				s.first = now;
				SPOTS.put(cell, s);
			}
			s.count++;
			s.why[why.ordinal()]++;
			s.last = now;
			if (s.names.add(who))
			{
				s.bots++;
			}
			if ((goal != null) && !goal.isEmpty())
			{
				s.goal = goal;
			}
			_dirty = true;
		}
		// The bot's thread (AiMove) only raises the flag: the writer thread writes. Without the writer (the harness) the caller ticks.
		if (!_writer)
		{
			tick(now);
		}
		else if (_saver == null)
		{
			startWriter();
		}
	}

	/** The oldest spot (earliest last case) with one case goes; if there is none, the oldest one. Under the data lock. */
	private static void evict()
	{
		Map.Entry<Long, Spot> single = null;
		Map.Entry<Long, Spot> any = null;
		for (Map.Entry<Long, Spot> e : SPOTS.entrySet())
		{
			final Spot s = e.getValue();
			if ((s.count <= 1) && ((single == null) || (s.last < single.getValue().last)))
			{
				single = e;
			}
			if ((any == null) || (s.last < any.getValue().last))
			{
				any = e;
			}
		}
		final Map.Entry<Long, Spot> gone = single != null ? single : any;
		if (gone != null)
		{
			SPOTS.remove(gone.getKey());
		}
	}

	private static long cell(int x, int y, int z)
	{
		return (((long) (x >> 8) & 0x1FFFFF) << 42) | (((long) (y >> 8) & 0x1FFFFF) << 21) | ((long) (z >> 8) & 0x1FFFFF);
	}

	private static String idOf(int x, int y, int z)
	{
		return (x >> 8) + ":" + (y >> 8) + ":" + (z >> 8);
	}

	// ---------------------------------------------------------------- jitter detector

	/**
	 * A bot's place on the way to (gx, gy) at {@code now} (ms). A {@link Why#JITTER} case when within the last {@value #JITTER_WINDOW_MS}
	 * ms it turned at least {@value #JITTER_TURNS} times on the spot without coming closer to the goal ({@link #jitter}); then its window
	 * starts empty. Only notes; the bot walks on as before.
	 */
	static void sample(String bot, int x, int y, int z, int gx, int gy, long now, String goal)
	{
		if ((bot == null) || bot.isEmpty())
		{
			return;
		}
		final String who = bot.toLowerCase();
		final ArrayDeque<long[]> track = TRACKS.computeIfAbsent(who, k -> new ArrayDeque<>());
		boolean hit;
		synchronized (track)
		{
			track.addLast(new long[]
			{
				now,
				x,
				y,
				z
			});
			while ((track.size() > TRACK_MAX) || ((now - track.peekFirst()[0]) > JITTER_WINDOW_MS))
			{
				track.pollFirst();
			}
			hit = jitter(new ArrayList<>(track), gx, gy);
			if (hit)
			{
				track.clear();
			}
		}
		pruneTracks(now);
		if (hit)
		{
			note(bot, Why.JITTER, x, y, z, goal, now);
		}
	}

	/** Drops the tracks of the bots silent for {@value #TRACK_QUIET_MS} ms, at most once a minute. */
	private static void pruneTracks(long now)
	{
		synchronized (TRACKS)
		{
			if ((now - _tracksPruned) < 60_000)
			{
				return;
			}
			_tracksPruned = now;
		}
		for (Iterator<Map.Entry<String, ArrayDeque<long[]>>> it = TRACKS.entrySet().iterator(); it.hasNext();)
		{
			final ArrayDeque<long[]> track = it.next().getValue();
			synchronized (track)
			{
				if (track.isEmpty() || ((now - track.peekLast()[0]) > TRACK_QUIET_MS))
				{
					it.remove();
				}
			}
		}
	}

	/**
	 * The jitter rule over a track of places {t (ms), x, y, z}, oldest first: within {@value #JITTER_WINDOW_MS} ms of the last place, at least
	 * {@value #JITTER_TURNS} turns (an angle above {@value #JITTER_ANGLE} degrees between two steps; a step is a move of at least
	 * {@value #JITTER_MIN_STEP} from the last step's end - the shorter moves add up), every place within {@value #JITTER_RADIUS} of their
	 * centre, and the way to (gx, gy) shrank by less than {@value #JITTER_PROGRESS}.
	 */
	static boolean jitter(List<long[]> track, int gx, int gy)
	{
		if (track.size() < 3)
		{
			return false;
		}
		final long end = track.get(track.size() - 1)[0];
		final List<long[]> win = new ArrayList<>();
		for (long[] p : track)
		{
			if ((end - p[0]) <= JITTER_WINDOW_MS)
			{
				win.add(p);
			}
		}
		if (win.size() < 3)
		{
			return false;
		}
		double cx = 0;
		double cy = 0;
		for (long[] p : win)
		{
			cx += p[1];
			cy += p[2];
		}
		cx /= win.size();
		cy /= win.size();
		for (long[] p : win)
		{
			if (Math.hypot(p[1] - cx, p[2] - cy) > JITTER_RADIUS)
			{
				return false;
			}
		}
		final long[] first = win.get(0);
		final long[] last = win.get(win.size() - 1);
		if ((Math.hypot(gx - first[1], gy - first[2]) - Math.hypot(gx - last[1], gy - last[2])) >= JITTER_PROGRESS)
		{
			return false;
		}
		final double turnCos = Math.cos(Math.toRadians(JITTER_ANGLE));
		int turns = 0;
		long[] anchor = first;
		double px = 0;
		double py = 0;
		boolean hasStep = false;
		for (int i = 1; i < win.size(); i++)
		{
			final long[] p = win.get(i);
			final double dx = p[1] - anchor[1];
			final double dy = p[2] - anchor[2];
			final double len = Math.hypot(dx, dy);
			if (len < JITTER_MIN_STEP)
			{
				continue;
			}
			if (hasStep && ((((dx * px) + (dy * py)) / (len * Math.hypot(px, py))) < turnCos))
			{
				turns++;
			}
			px = dx;
			py = dy;
			hasStep = true;
			anchor = p;
		}
		return turns >= JITTER_TURNS;
	}

	// ---------------------------------------------------------------- the map's API

	/** @return {"total":N,"max":2000,"spots":[{"id","x","y","z","count","bots","first","last","why":{reason:n,...},"goal"}...]}, most cases first */
	static String json()
	{
		final List<Map<String, Object>> spots = new ArrayList<>();
		final int total;
		synchronized (AiHotspots.class)
		{
			ensureLoaded();
			for (Spot s : SPOTS.values())
			{
				spots.add(map(s));
			}
			total = SPOTS.size();
		}
		spots.sort((a, b) -> Double.compare((Double) b.get("count"), (Double) a.get("count")));
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("total", total);
		root.put("max", MAX_SPOTS);
		root.put("spots", spots);
		return AiBehavior.toJson(root);
	}

	/** {"id":"cx:cy:cz"} or {"ids":[...]}: the spots are taken off the map (written at once). @return {"ok":true,"removed":N,"missing":[...]} */
	static String dismiss(Object body)
	{
		final List<String> asked = new ArrayList<>();
		if (AiData.get(body, "id") instanceof String one)
		{
			asked.add(one);
		}
		for (Object o : AiData.getList(body, "ids"))
		{
			asked.add(String.valueOf(o));
		}
		int removed = 0;
		final List<Object> missing = new ArrayList<>();
		synchronized (AiHotspots.class)
		{
			ensureLoaded();
			for (String id : asked)
			{
				if (SPOTS.values().removeIf(s -> s.id.equals(id)))
				{
					removed++;
				}
				else
				{
					missing.add(id);
				}
			}
			if (removed > 0)
			{
				_dirty = true;
			}
		}
		flush();
		if ((removed > 0) && _writer && (_saver == null))
		{
			startWriter(); // A failed write is tried again by the writer.
		}
		return "{\"ok\":true,\"removed\":" + removed + ",\"missing\":" + AiBehavior.toJson(missing) + "}";
	}

	/** One spot as the file and the map have it. Under the data lock. */
	private static Map<String, Object> map(Spot s)
	{
		final Map<String, Object> why = new LinkedHashMap<>();
		for (Why w : Why.values())
		{
			if (s.why[w.ordinal()] > 0)
			{
				why.put(w.name(), (double) s.why[w.ordinal()]);
			}
		}
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", s.id);
		m.put("x", (double) s.x);
		m.put("y", (double) s.y);
		m.put("z", (double) s.z);
		m.put("count", (double) s.count);
		m.put("bots", (double) s.bots);
		m.put("first", (double) s.first);
		m.put("last", (double) s.last);
		m.put("why", why);
		m.put("goal", s.goal);
		return m;
	}
}
