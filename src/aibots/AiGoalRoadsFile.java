/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * E10 (piercing a road to every goal): the files of the goal roads - kb\goal_roads.json (offline tool, in git; on the server in
 * data\aibots\kb; read only) and data\aibots\goal_roads_found.json (written by the server only: the deferred writer below). Family of
 * AiGoalRoads (the facade): called only inside the family. Logic only: JDK and the module's JSON reader / writer, no Mobius core API.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Both files have {@code "format": 1} and a list {@code "roads"} of the same records ({@code key, kind, ref, name, to, from {kind, name,
 * xyz}, len, pts}); a found road has besides {@code state} ({@code found | proved | failed}), {@code by}, {@code time}, {@code walked},
 * {@code failed} and {@code failedBy} (the bots that did not get through on it), the found file a map {@code "stats"} (key of a KB
 * road -> {@code walked, failed, failedBy, off}).
 * <ul>
 * <li>No file - no roads from it, no warning. Not JSON, or a format other than {@value #FORMAT} - one warning, no roads from it.</li>
 * <li>A record without a key, a goal [x, y, z] or two points [x, y, z] is skipped (counted in the load line).</li>
 * <li>Which roads are used decides {@link AiGoalRoadsPierce#usable} (a KB road hides the found ones of its key, "found" / "proved" only,
 * a KB key with {@code "off": true} - none of its roads).</li>
 * <li>The found file is written at most every {@value #WRITE_MS} ms by a daemon thread and at the shutdown ({@link #changed}); a failed
 * write keeps the "dirty" flag; a bot's thread never writes.</li>
 * </ul>
 */
final class AiGoalRoadsFile
{
	private static final Logger LOGGER = Logger.getLogger(AiGoalRoadsFile.class.getName());
	/** The only format this build reads and writes (a one-way road; a return road would be a new number). */
	static final int FORMAT = 1;
	static final Path KB_FILE = AiData.KB_DIR.resolve("goal_roads.json");
	static final Path FOUND_FILE = Path.of("data", "aibots", "goal_roads_found.json");
	/** The states of a found road that are used. */
	static final Set<String> USED_STATES = Set.of("found", "proved");
	/** Milliseconds: the found file is written at most this often (and at the shutdown). */
	static final long WRITE_MS = 30_000;
	/** Milliseconds: the writer thread looks at the flag this often. */
	private static final long WRITER_SLEEP_MS = 5_000;

	/** The clock of the deferred write, ms (the harness sets its own). */
	static volatile LongSupplier _clock = System::currentTimeMillis;
	/** The writer thread and the shutdown hook may start (the harness switches them off and calls {@link #tick} itself). */
	static volatile boolean _writer = true;
	/** The file the found roads go to (the harness points it into its own folder). */
	static volatile Path _foundFile = FOUND_FILE;
	/** What is written: the JSON root of the found roads (set by the family at the load). */
	static volatile Supplier<Map<String, Object>> _root = () -> null;
	private static final Object WRITE = new Object();
	private static volatile boolean _dirty;
	private static volatile long _written;
	private static volatile int _writes;
	private static volatile Thread _saver;
	private static volatile long _warned;

	/**
	 * What one read gave.
	 * @param kb the roads of kb\goal_roads.json, in its order
	 * @param found every found road of the server's file (any state), in its order
	 * @param stats the counters of the KB keys
	 * @param kbNote / foundNote one phrase per file for the load line
	 */
	record Read(List<AiGoalRoads.Road> kb, List<AiGoalRoadsPierce.Found> found, Map<String, AiGoalRoadsPierce.Stat> stats, String kbNote, String foundNote)
	{
	}

	/** One file: its roads and records, the stats, the phrase for the load line. */
	private record Part(List<AiGoalRoads.Road> roads, List<AiGoalRoadsPierce.Found> found, Map<String, AiGoalRoadsPierce.Stat> stats, String note)
	{
	}

	private AiGoalRoadsFile()
	{
	}

	// ---------------------------------------------------------------- reading

	/** Reads both files (see the class comment). Never throws. */
	static Read read(Path kbFile, Path foundFile)
	{
		final Part kb = part(kbFile, false);
		final Part found = part(foundFile, true);
		final Set<String> kbKeys = new HashSet<>();
		int off = 0;
		for (AiGoalRoads.Road r : kb.roads())
		{
			kbKeys.add(r.key());
			final AiGoalRoadsPierce.Stat s = found.stats().get(r.key());
			off += (s != null) && s.off ? 1 : 0;
		}
		int hidden = 0;
		int unused = 0;
		for (AiGoalRoadsPierce.Found f : found.found())
		{
			if (!USED_STATES.contains(f.state))
			{
				unused++;
			}
			else if (kbKeys.contains(f.road.key()))
			{
				hidden++;
			}
		}
		final String kbNote = kb.note() + (off > 0 ? " (" + off + " switched off in the stats of the found file)" : "");
		final String foundNote = found.note() + ((hidden + unused) > 0 ? " (" + hidden + " hidden by kb roads, " + unused + " failed or of an unknown state)" : "");
		return new Read(List.copyOf(kb.roads()), found.found(), found.stats(), kbNote, foundNote);
	}

	private static Part part(Path file, boolean found)
	{
		final String name = file.getFileName().toString();
		if (!Files.exists(file))
		{
			return new Part(List.of(), new ArrayList<>(), new LinkedHashMap<>(), "no " + name + (found ? "" : " - the goals are walked as before"));
		}
		final Object root;
		try
		{
			root = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.warning("AiGoalRoads: " + file.toAbsolutePath() + " is not readable JSON (" + e.getMessage() + ") - no road read from it.");
			return new Part(List.of(), new ArrayList<>(), new LinkedHashMap<>(), name + " not readable");
		}
		final Object format = AiData.get(root, "format");
		if (!(format instanceof Double d) || (d.doubleValue() != FORMAT))
		{
			LOGGER.warning("AiGoalRoads: " + file.toAbsolutePath() + " has format " + format + ", this build reads only " + FORMAT + " - no road read from it.");
			return new Part(List.of(), new ArrayList<>(), new LinkedHashMap<>(), name + " of an unknown format");
		}
		final List<AiGoalRoads.Road> roads = new ArrayList<>();
		final List<AiGoalRoadsPierce.Found> records = new ArrayList<>();
		int skipped = 0;
		for (Object o : AiData.getList(root, "roads"))
		{
			final AiGoalRoads.Road r = road(o, found ? AiData.getString(o, "state", "") : "kb");
			if (r == null)
			{
				skipped++;
			}
			else if (!found)
			{
				roads.add(r);
			}
			else
			{
				final AiGoalRoadsPierce.Found f = new AiGoalRoadsPierce.Found(r, AiData.getString(o, "by", ""), (long) AiData.getDouble(o, "time"));
				f.walked = AiData.getInt(o, "walked");
				counters(o, f.failedBy);
				f.failed = Math.max(AiData.getInt(o, "failed"), f.failedBy.size());
				records.add(f);
			}
		}
		final Map<String, AiGoalRoadsPierce.Stat> stats = new LinkedHashMap<>();
		if (found && (AiData.get(root, "stats") instanceof Map<?, ?> map))
		{
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				final AiGoalRoadsPierce.Stat s = new AiGoalRoadsPierce.Stat();
				s.walked = AiData.getInt(e.getValue(), "walked");
				counters(e.getValue(), s.failedBy);
				s.failed = Math.max(AiData.getInt(e.getValue(), "failed"), s.failedBy.size());
				s.off = AiData.getBoolean(e.getValue(), "off", false);
				stats.put(String.valueOf(e.getKey()), s);
			}
		}
		final int count = found ? records.size() : roads.size();
		return new Part(roads, records, stats, name + ": " + count + " road(s)" + (skipped > 0 ? ", " + skipped + " broken record(s) skipped" : ""));
	}

	/** The names of {@code "failedBy"} into {@code into}. */
	private static void counters(Object o, Set<String> into)
	{
		for (Object n : AiData.getList(o, "failedBy"))
		{
			if (n instanceof String s)
			{
				into.add(s);
			}
		}
	}

	/** One road record, or {@code null} if it has no key, no goal [x, y, z] or fewer than two points [x, y, z]. */
	static AiGoalRoads.Road road(Object o, String state)
	{
		final String key = AiData.getString(o, "key", "");
		final int[] to = xyz(AiData.get(o, "to"));
		final List<?> raw = AiData.getList(o, "pts");
		if (key.isEmpty() || (to == null) || (raw.size() < 2))
		{
			return null;
		}
		final int[][] pts = new int[raw.size()][];
		for (int i = 0; i < pts.length; i++)
		{
			pts[i] = xyz(raw.get(i));
			if (pts[i] == null)
			{
				return null;
			}
		}
		final Object from = AiData.get(o, "from");
		final int[] start = xyz(AiData.get(from, "xyz"));
		final int len = AiData.get(o, "len") instanceof Double d ? d.intValue() : AiGoalRoads.length(pts);
		return new AiGoalRoads.Road(AiData.getInt(o, "id"), key, AiData.getString(o, "kind", ""), AiData.getInt(o, "ref"), AiData.getString(o, "name", ""), to, AiData.getString(from, "kind", ""), AiData.getString(from, "name", ""), start == null ? pts[0].clone() : start, len, pts, state);
	}

	/** [x, y, z] of a JSON list of at least three numbers, or {@code null}. */
	private static int[] xyz(Object o)
	{
		if (!(o instanceof List<?> l) || (l.size() < 3))
		{
			return null;
		}
		final int[] p = new int[3];
		for (int i = 0; i < 3; i++)
		{
			if (!(l.get(i) instanceof Double d))
			{
				return null;
			}
			p[i] = d.intValue();
		}
		return p;
	}

	// ---------------------------------------------------------------- the JSON of the found file

	/** The JSON root of the found file: format, comment, every found road (any state) and the stats of the KB keys. */
	static Map<String, Object> root(List<AiGoalRoadsPierce.Found> found, Map<String, AiGoalRoadsPierce.Stat> stats)
	{
		final List<Object> roads = new ArrayList<>();
		for (AiGoalRoadsPierce.Found f : found)
		{
			final AiGoalRoads.Road r = f.road;
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", (double) r.id());
			m.put("key", r.key());
			m.put("kind", r.kind());
			m.put("ref", (double) r.ref());
			m.put("name", r.name());
			m.put("to", point(r.to()));
			final Map<String, Object> from = new LinkedHashMap<>();
			from.put("kind", r.fromKind());
			from.put("name", r.fromName());
			from.put("xyz", point(r.from()));
			m.put("from", from);
			m.put("len", (double) r.len());
			final List<Object> pts = new ArrayList<>();
			for (int[] p : r.pts())
			{
				pts.add(point(p));
			}
			m.put("pts", pts);
			m.put("state", f.state);
			m.put("by", f.by);
			m.put("time", (double) f.time);
			m.put("walked", (double) f.walked);
			m.put("failed", (double) f.failed);
			m.put("failedBy", new ArrayList<Object>(f.failedBy));
			roads.add(m);
		}
		final Map<String, Object> st = new LinkedHashMap<>();
		for (Map.Entry<String, AiGoalRoadsPierce.Stat> e : stats.entrySet())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("walked", (double) e.getValue().walked);
			m.put("failed", (double) e.getValue().failed);
			m.put("failedBy", new ArrayList<Object>(e.getValue().failedBy));
			m.put("off", e.getValue().off);
			st.put(e.getKey(), m);
		}
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", (double) FORMAT);
		root.put("comment", "Goal roads found by the server (E10): state found | proved | failed, walked - arrivals along the road, failed / failedBy - the bots that did not get through on it; stats - the same counters of the roads of kb\\goal_roads.json (off - not used). Written by the server only.");
		root.put("roads", roads);
		root.put("stats", st);
		return root;
	}

	private static List<Object> point(int[] p)
	{
		return List.of((double) p[0], (double) p[1], (double) p[2]);
	}

	// ---------------------------------------------------------------- the deferred write

	/** Something of the found file changed: the flag only; the writer thread writes (without it - the caller ticks itself). */
	static void changed()
	{
		_dirty = true;
		if (!_writer)
		{
			tick(_clock.getAsLong());
		}
		else if (_saver == null)
		{
			startWriter();
		}
	}

	/** Writes when the found file changed and the last write is at least {@value #WRITE_MS} ms old (the writer thread, the harness). */
	static void tick(long now)
	{
		if (_dirty && ((now - _written) >= WRITE_MS))
		{
			flush();
		}
	}

	/** Writes the found file if something is not written yet (the writer, the shutdown hook). A failed write keeps the flag. */
	static void flush()
	{
		synchronized (WRITE)
		{
			if (!_dirty)
			{
				return;
			}
			_dirty = false;
			final Map<String, Object> root = _root.get();
			final boolean ok = (root != null) && write(_foundFile, root);
			_written = _clock.getAsLong();
			if (ok)
			{
				_writes++;
			}
			else
			{
				_dirty = true;
			}
		}
	}

	/** @return the flag "something is not written yet" (the harness) */
	static boolean dirty()
	{
		return _dirty;
	}

	/** @return how many times the found file was written since the start (the harness) */
	static int writes()
	{
		return _writes;
	}

	/** Starts the writer thread and the shutdown hook once (AiGoalRoads.load, the first change). */
	static synchronized void startWriter()
	{
		if (!_writer || (_saver != null))
		{
			return;
		}
		Runtime.getRuntime().addShutdownHook(new Thread(AiGoalRoadsFile::flush, "AiGoalRoads-shutdown"));
		_saver = new Thread(() ->
		{
			while (true)
			{
				try
				{
					Thread.sleep(WRITER_SLEEP_MS);
					tick(_clock.getAsLong());
				}
				catch (InterruptedException e)
				{
					return;
				}
				catch (Throwable e)
				{
					LOGGER.log(Level.WARNING, "AiGoalRoads: deferred write failed: " + e);
				}
			}
		}, "AiGoalRoads-writer");
		_saver.setDaemon(true);
		_saver.start();
	}

	/** Writes the JSON through a temporary file; a failure is logged at most once a minute. @return {@code true} if written */
	private static boolean write(Path file, Map<String, Object> root)
	{
		final String text = AiLlm.toJsonText(root);
		try
		{
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, text, StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			return true;
		}
		catch (Exception e)
		{
			final long now = System.currentTimeMillis();
			if ((now - _warned) >= 60_000)
			{
				_warned = now;
				LOGGER.log(Level.WARNING, "AiGoalRoads: cannot write " + file.toAbsolutePath() + ": " + e.getMessage());
			}
			return false;
		}
	}
}
