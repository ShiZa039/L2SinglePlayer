/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * E10, step 5 (piercing a road to every goal - by the server): the goals the bots could not reach and that have no goal road are
 * queued (in memory); one low-priority daemon thread searches a road to each from the anchors of the offline tool
 * (kb\tools\kb_goal_roads.py candidates, kb\tools\goalroads\GoalRoadGen hop rule) and puts it into data\aibots\goal_roads_found.json;
 * the walks of the bots prove or fail the roads. Family of AiGoalRoads (the facade): called only inside the family. Logic only: JDK
 * and the methods of the module (AiPath.searchNow, AiMove.reach / groundZ, AiRoutes, AiWorldHealth, AiCraftLab), no Mobius core API.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The found roads and their counters, the queue of goals to pierce, the daemon.
 * <ul>
 * <li><b>Request</b> ({@link #queue}): a bot gave a goal up, was stuck there again and again, or its search ran out of the budget - and
 * the goal has no goal road. Requests of one goal key are one; a goal pierced without a road is not tried again for {@value #RETRY_MS} ms
 * (memory only). Lab bots, the switch off and a sick world ({@link AiWorldHealth#sick}) queue nothing.</li>
 * <li><b>Piercing</b> ({@link #step}, the daemon): the anchors of the offline tool - up to {@value #HUB_LINKS} nearest arrival / town
 * nodes within {@value #HUB_DIST}, up to {@value #NODE_LINKS} nearest nodes of the main graph component within {@value #NODE_DIST};
 * none - the fallback within {@value #FAR_DIST} ({@value #FAR_HUBS} + {@value #FAR_NODES}); the anchors of failed roads of the goal
 * are left out. From each: {@link AiPath#searchNow} with {@value #LIMIT} cells, every hop at most {@link AiMove#HOP} and
 * {@code "direct"} by {@link AiMove#reach}, the end within {@value #ARRIVE} / {@value #ARRIVE_DZ} of the goal. Every arrival / town
 * anchor with a walk gives a road, of the node anchors the shortest one. After every search the thread sleeps
 * {@value #PAUSE_FACTOR} times as long as it took.</li>
 * <li><b>States</b>: a found road is used by every bot at once ("found"); the first bot that arrives along it makes it "proved"
 * ({@code walked} counts the arrivals); {@value #FAIL_BOTS} different bots that did not get through on it while nobody arrived make it
 * "failed" - not used, kept in the file, the goal is queued again for the next anchor. A road of kb\goal_roads.json has the same
 * counters in {@code stats}; failed, it is switched off ({@code off}). A lab bot walks the roads but changes nothing; a sick world
 * changes nothing. The walking costs of AiRoutes are dropped at most every {@value #RESET_MS} ms.</li>
 * </ul>
 */
final class AiGoalRoadsPierce
{
	private static final Logger LOGGER = Logger.getLogger(AiGoalRoadsPierce.class.getName());
	/** Cells: the budget of one search of the daemon. */
	static final int LIMIT = 4_000_000;
	/** World units: a walk ends at the goal this close in plan (GoalRoadGen.ARRIVE) ... */
	static final int ARRIVE = 150;
	/** ... and this close in height (GoalRoadGen.ARRIVE_DZ); a road node this close to the goal - the goal is on the graph, no road needed. */
	static final int ARRIVE_DZ = 200;
	/** World units / count: the anchors of kb_goal_roads.py (HUB_DIST, HUB_LINKS, NODE_DIST, NODE_LINKS, FAR_DIST, FAR_HUBS, FAR_NODES). */
	static final int HUB_DIST = 16000;
	static final int HUB_LINKS = 2;
	static final int NODE_DIST = 8000;
	static final int NODE_LINKS = 6;
	static final int FAR_DIST = 40000;
	static final int FAR_HUBS = 2;
	static final int FAR_NODES = 3;
	/** Different bots that did not get through on a road nobody arrived along - the road failed. */
	static final int FAIL_BOTS = 3;
	/** Milliseconds: the walking costs of AiRoutes are dropped at most this often for the daemon's changes. */
	static final long RESET_MS = 60_000;
	/** Milliseconds: a goal pierced without a road is not tried again for this long (memory only). */
	static final long RETRY_MS = 6 * 3_600_000L;
	/** World units: a point of the bot's walk this close to a point of a road - the bot walked there. */
	static final int ON_ROAD = 400;
	/** Share of the road's points the walk of an arriving bot passes - it arrived along the road. */
	static final double COVER = 0.6;
	/** The daemon sleeps this many times as long as its last search took. */
	static final int PAUSE_FACTOR = 3;
	/** Milliseconds: the daemon looks for work this often when it has none. */
	private static final long IDLE_MS = 1_000;

	/** A found road and its counters (guarded by {@link #LOCK}); {@code road} is replaced by a copy when the state changes. */
	static final class Found
	{
		AiGoalRoads.Road road;
		String state;
		final String by;
		final long time;
		int walked;
		int failed;
		final Set<String> failedBy = new LinkedHashSet<>();

		Found(AiGoalRoads.Road road, String by, long time)
		{
			this.road = road;
			this.state = road.state();
			this.by = by;
			this.time = time;
		}
	}

	/** The counters of a key of kb\goal_roads.json (guarded by {@link #LOCK}). */
	static final class Stat
	{
		int walked;
		int failed;
		final Set<String> failedBy = new LinkedHashSet<>();
		boolean off;
	}

	/** A goal to pierce. */
	record Req(String key, int x, int y, int z, int ref, String name, String bot, String why)
	{
	}

	/** One search from an anchor: the walk (anchor first; {@code null} - none), its verdict (OK, NOGEO, BUDGET, ISLAND, HOP, END), ms. */
	record Attempt(List<int[]> pts, String verdict, long ms)
	{
	}

	/** One search from an anchor to a goal (the harness puts its own). */
	interface Search
	{
		Attempt find(int fx, int fy, int fz, int gx, int gy, int gz);
	}

	/** An anchor: group hub / node / hubfar / nodefar, the node's kind, id, name, x, y, z. */
	record Cand(String group, String kind, int id, String name, int x, int y, int z)
	{
	}

	// The seams (the harness sets its own): the search, the hop rule, the sick world, lab bots, the clock, the pause, the threads.
	static volatile Search _search = AiGoalRoadsPierce::geoSearch;
	static volatile BiPredicate<int[], int[]> _hop = (a, b) -> "direct".equals(AiMove.reach(a[0], a[1], a[2], b[0], b[1], b[2], 0));
	static volatile BooleanSupplier _sick = AiWorldHealth::sick;
	static volatile Predicate<String> _lab = AiCraftLab::isLab;
	static volatile LongSupplier _clock = System::currentTimeMillis;
	static volatile LongConsumer _sleep = ms -> LockSupport.parkNanos(Math.max(0, ms) * 1_000_000L);
	static volatile boolean _threads = true;

	private static final Object LOCK = new Object();
	private static List<AiGoalRoads.Road> _kb = List.of();
	private static final List<Found> FOUND = new ArrayList<>();
	private static final Map<String, Stat> STATS = new LinkedHashMap<>();
	private static final Map<String, Req> QUEUE = new LinkedHashMap<>();
	private static final Map<String, Long> TRIED = new LinkedHashMap<>();
	private static volatile boolean _snapDirty;
	private static volatile boolean _costsPending;
	private static volatile long _lastReset = Long.MIN_VALUE / 4;
	private static volatile Thread _daemon;
	/** The main component of the graph {@code _compGraph} (index = node id). */
	private static Object _compGraph;
	private static boolean[] _main = new boolean[0];

	private AiGoalRoadsPierce()
	{
	}

	// ---------------------------------------------------------------- the store

	/** AiGoalRoads.load: the roads and counters as read (the queue and the tried goals are forgotten). */
	static void reset(AiGoalRoadsFile.Read read)
	{
		synchronized (LOCK)
		{
			_kb = read.kb();
			FOUND.clear();
			FOUND.addAll(read.found());
			STATS.clear();
			STATS.putAll(read.stats());
			QUEUE.clear();
			TRIED.clear();
		}
		_snapDirty = false;
		AiGoalRoadsFile._root = AiGoalRoadsPierce::fileRoot;
	}

	/**
	 * The roads in use: the KB roads but those of a key switched off, then the found roads in the states found / proved whose key has no
	 * KB road in use.
	 */
	static List<AiGoalRoads.Road> usable()
	{
		synchronized (LOCK)
		{
			final List<AiGoalRoads.Road> out = new ArrayList<>();
			final Set<String> kbKeys = new HashSet<>();
			for (AiGoalRoads.Road r : _kb)
			{
				final Stat s = STATS.get(r.key());
				if ((s == null) || !s.off)
				{
					out.add(r);
					kbKeys.add(r.key());
				}
			}
			for (Found f : FOUND)
			{
				if (AiGoalRoadsFile.USED_STATES.contains(f.state) && !kbKeys.contains(f.road.key()))
				{
					out.add(f.road);
				}
			}
			return out;
		}
	}

	/** The JSON root of the found file (AiGoalRoadsFile's writer). */
	static Map<String, Object> fileRoot()
	{
		synchronized (LOCK)
		{
			return AiGoalRoadsFile.root(FOUND, STATS);
		}
	}

	/** @return a copy of the found road records (the harness) */
	static List<Found> found()
	{
		synchronized (LOCK)
		{
			return new ArrayList<>(FOUND);
		}
	}

	/** @return the counters of a KB key, or {@code null} (the harness) */
	static Stat stat(String key)
	{
		synchronized (LOCK)
		{
			return STATS.get(key);
		}
	}

	/** @return the keys waiting in the queue, in order (the harness) */
	static List<String> queued()
	{
		synchronized (LOCK)
		{
			return new ArrayList<>(QUEUE.keySet());
		}
	}

	/** The key of a goal of the server: {@code npc:<id>@x,y,z} for an NPC, the given place key ({@code zone:<id>#<i>}), else {@code xyz:x,y,z}. */
	static String key(int npcId, String place, int x, int y, int z)
	{
		if (npcId > 0)
		{
			return "npc:" + npcId + "@" + x + "," + y + "," + z;
		}
		return ((place != null) && !place.isEmpty()) ? place : "xyz:" + x + "," + y + "," + z;
	}

	// ---------------------------------------------------------------- requests and the bots' walks (a bot's thread: memory only)

	/** @return {@code true} if the goal was queued (not: merged with a waiting one, tried lately, a lab bot, a sick world) */
	static boolean queue(Req r)
	{
		if (_lab.test(r.bot()) || _sick.getAsBoolean())
		{
			return false;
		}
		final long now = _clock.getAsLong();
		synchronized (LOCK)
		{
			if (QUEUE.containsKey(r.key()))
			{
				return false;
			}
			final Long tried = TRIED.get(r.key());
			if ((tried != null) && ((now - tried) < RETRY_MS))
			{
				return false;
			}
			QUEUE.put(r.key(), r);
		}
		if (AiDebugLog.on(r.bot()))
		{
			AiDebugLog.log(r.bot(), "MOVE", "GOAL ROAD request " + r.key() + " (" + r.why() + "): no goal road there - the server will look for one");
		}
		start();
		return true;
	}

	/**
	 * A bot arrived at the goal of these roads: every road its walk passed counts an arrival (found -> proved). A walk of one point (the
	 * bot stands at the goal and is told to go there again) counts nothing.
	 */
	static void arrived(List<AiGoalRoads.Road> roads, List<int[]> trail, String bot)
	{
		if (_lab.test(bot) || _sick.getAsBoolean() || (trail == null) || (trail.size() < 2))
		{
			return;
		}
		boolean changed = false;
		for (AiGoalRoads.Road r : roads)
		{
			if (!covered(r, trail))
			{
				continue;
			}
			synchronized (LOCK)
			{
				if ("kb".equals(r.state()))
				{
					STATS.computeIfAbsent(r.key(), k -> new Stat()).walked++;
					changed = true;
					continue;
				}
				final Found f = find(r);
				if (f == null)
				{
					continue;
				}
				f.walked++;
				changed = true;
				if ("found".equals(f.state))
				{
					setState(f, "proved");
					LOGGER.info("AiGoalRoads: GOAL ROAD proved to " + r.key() + " from " + r.fromName() + " - " + bot + " arrived along it.");
				}
			}
		}
		if (changed)
		{
			AiGoalRoadsFile.changed();
		}
	}

	/** A bot gave up / was stuck again at the goal of these roads: every road its walk was on counts the bot (3 bots, no arrival - failed). */
	static void notThrough(List<AiGoalRoads.Road> roads, List<int[]> trail, String bot)
	{
		if (_lab.test(bot) || _sick.getAsBoolean() || (trail == null) || trail.isEmpty())
		{
			return;
		}
		boolean changed = false;
		for (AiGoalRoads.Road r : roads)
		{
			if (!touched(r, trail))
			{
				continue;
			}
			synchronized (LOCK)
			{
				if ("kb".equals(r.state()))
				{
					final Stat s = STATS.computeIfAbsent(r.key(), k -> new Stat());
					if (s.off || !s.failedBy.add(bot))
					{
						continue;
					}
					s.failed++;
					changed = true;
					if ((s.failed >= FAIL_BOTS) && (s.walked == 0))
					{
						s.off = true;
						LOGGER.info("AiGoalRoads: GOAL ROAD failed - the kb road(s) to " + r.key() + " switched off: " + String.join(", ", s.failedBy) + " did not get through, nobody arrived.");
						again(r);
					}
					continue;
				}
				final Found f = find(r);
				if ((f == null) || !AiGoalRoadsFile.USED_STATES.contains(f.state) || !f.failedBy.add(bot))
				{
					continue;
				}
				f.failed++;
				changed = true;
				if ((f.failed >= FAIL_BOTS) && (f.walked == 0))
				{
					setState(f, "failed");
					LOGGER.info("AiGoalRoads: GOAL ROAD failed to " + r.key() + " from " + r.fromName() + ": " + String.join(", ", f.failedBy) + " did not get through, nobody arrived - the next anchor is tried.");
					again(r);
				}
			}
		}
		if (changed)
		{
			AiGoalRoadsFile.changed();
		}
	}

	/** Under LOCK: a road of this goal failed - the goal is queued again at once (the next anchor), the snapshot built again. */
	private static void again(AiGoalRoads.Road r)
	{
		TRIED.remove(r.key());
		QUEUE.putIfAbsent(r.key(), new Req(r.key(), r.to()[0], r.to()[1], r.to()[2], r.ref(), r.name(), "-", "a road failed"));
		_snapDirty = true;
	}

	/** Under LOCK: the found record of a road of the snapshot (the points are one array for every copy of the road). */
	private static Found find(AiGoalRoads.Road r)
	{
		for (Found f : FOUND)
		{
			if (f.road.pts() == r.pts())
			{
				return f;
			}
		}
		return null;
	}

	/** Under LOCK: a new state, the road replaced by a copy with it. */
	private static void setState(Found f, String state)
	{
		final AiGoalRoads.Road r = f.road;
		f.state = state;
		f.road = new AiGoalRoads.Road(r.id(), r.key(), r.kind(), r.ref(), r.name(), r.to(), r.fromKind(), r.fromName(), r.from(), r.len(), r.pts(), state);
		_snapDirty = true;
	}

	/** The walk passed the road's anchor and at least {@value #COVER} of its points within {@value #ON_ROAD}. */
	static boolean covered(AiGoalRoads.Road r, List<int[]> trail)
	{
		return AiGoalRoads.nearWalk(r.pts()[0], trail, ON_ROAD) && (AiGoalRoads.nearCount(r.pts(), 0, trail, ON_ROAD) >= (r.pts().length * COVER));
	}

	/** The walk came within {@value #ON_ROAD} of a point of the road after its anchor (the bot was on the road). */
	static boolean touched(AiGoalRoads.Road r, List<int[]> trail)
	{
		return AiGoalRoads.nearCount(r.pts(), 1, trail, ON_ROAD) > 0;
	}

	// ---------------------------------------------------------------- the daemon

	/** Starts the daemon once (AiGoalRoads.load, the first request); without {@link #_threads} (the harness) the caller steps itself. */
	static synchronized void start()
	{
		if (!_threads || (_daemon != null))
		{
			return;
		}
		AiGoalRoadsFile.startWriter();
		_daemon = new Thread(() ->
		{
			while (true)
			{
				try
				{
					if (!step(_clock.getAsLong()))
					{
						Thread.sleep(IDLE_MS);
					}
				}
				catch (InterruptedException e)
				{
					return;
				}
				catch (Throwable e)
				{
					LOGGER.log(Level.WARNING, "AiGoalRoads: the piercing thread failed: " + e, e);
					_sleep.accept(IDLE_MS);
				}
			}
		}, "AiGoalRoads-pierce");
		_daemon.setDaemon(true);
		_daemon.setPriority(Thread.MIN_PRIORITY);
		_daemon.start();
	}

	/**
	 * One unit of the daemon's work: the snapshot built again when the store changed, the walking costs dropped when due, one goal of
	 * the queue pierced (not in a sick world, not with the goal roads off).
	 * @return {@code true} if a goal was taken
	 */
	static boolean step(long now)
	{
		if (_snapDirty)
		{
			_snapDirty = false;
			AiGoalRoads.rebuild();
			_costsPending = true;
		}
		if (_costsPending && ((now - _lastReset) >= RESET_MS))
		{
			_costsPending = false;
			_lastReset = now;
			AiRoutes.goalRoadsChanged();
		}
		if (_sick.getAsBoolean() || !AiGoalRoads.on())
		{
			return false;
		}
		final Req r;
		synchronized (LOCK)
		{
			final Iterator<Req> it = QUEUE.values().iterator();
			if (!it.hasNext())
			{
				return false;
			}
			r = it.next();
			it.remove();
		}
		pierce(r, now);
		return true;
	}

	/** @return {@code true} while the walking costs wait for their drop (the harness) */
	static boolean costsPending()
	{
		return _costsPending;
	}

	/** Searches a road to one goal from its anchors; found ones go into the store at once. */
	private static void pierce(Req r, long now)
	{
		if (AiGoalRoads.has(r.x(), r.y(), r.z()) || onGraph(r.x(), r.y(), r.z()))
		{
			return; // A road came meanwhile, or the graph itself reaches the goal.
		}
		final Set<Long> spent = new HashSet<>();
		synchronized (LOCK)
		{
			for (Found f : FOUND)
			{
				if (f.road.key().equals(r.key()))
				{
					spent.add(place(f.road.from()));
				}
			}
			final Stat s = STATS.get(r.key());
			for (AiGoalRoads.Road k : _kb)
			{
				if (k.key().equals(r.key()) && (s != null) && s.off)
				{
					spent.add(place(k.from()));
				}
			}
		}
		final List<Object[]> roads = new ArrayList<>();
		Object[] bestNode = null;
		for (Cand c : candidates(r.x(), r.y()))
		{
			if (spent.contains(place(new int[] { c.x(), c.y(), c.z() })))
			{
				continue;
			}
			if (_sick.getAsBoolean())
			{
				return; // The world got sick: nothing is changed, the goal comes again with the next request.
			}
			final Attempt a = _search.find(c.x(), c.y(), c.z(), r.x(), r.y(), r.z());
			_sleep.accept(Math.max(0, a.ms()) * PAUSE_FACTOR);
			if (!"OK".equals(a.verdict()) || (a.pts() == null))
			{
				continue;
			}
			if (c.group().startsWith("hub"))
			{
				roads.add(new Object[] { c, a });
			}
			else if ((bestNode == null) || (length(a.pts()) < length(((Attempt) bestNode[1]).pts())))
			{
				bestNode = new Object[] { c, a };
			}
		}
		if (bestNode != null)
		{
			roads.add(bestNode);
		}
		if (_sick.getAsBoolean())
		{
			return;
		}
		synchronized (LOCK)
		{
			TRIED.put(r.key(), now);
			for (Object[] o : roads)
			{
				final Cand c = (Cand) o[0];
				final List<int[]> pts = ((Attempt) o[1]).pts();
				final int[][] arr = pts.toArray(new int[0][]);
				final String kind = r.key().substring(0, Math.max(0, r.key().indexOf(':')));
				FOUND.add(new Found(new AiGoalRoads.Road(0, r.key(), kind, r.ref(), r.name(), new int[] { r.x(), r.y(), r.z() }, c.kind(), c.name(), arr[0].clone(), length(pts), arr, "found"), r.bot(), now));
				LOGGER.info("AiGoalRoads: GOAL ROAD found to " + r.key() + " (" + r.name() + ", asked by " + r.bot() + ": " + r.why() + ") from " + c.kind() + " " + c.name() + ", " + arr.length + " points, " + length(pts) + " long.");
			}
		}
		if (!roads.isEmpty())
		{
			AiGoalRoads.rebuild(); // At once for every bot; the walking costs are dropped by the next step (at most every RESET_MS).
			_costsPending = true;
			AiGoalRoadsFile.changed();
		}
	}

	private static long place(int[] p)
	{
		return ((long) p[0] << 32) | (p[1] & 0xFFFFFFFFL);
	}

	static int length(List<int[]> pts)
	{
		double len = 0;
		for (int i = 1; i < pts.size(); i++)
		{
			len += Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]);
		}
		return (int) len;
	}

	// ---------------------------------------------------------------- anchors and the search (the rules of the offline tool)

	/** A road node within {@value #ARRIVE} in plan and {@value #ARRIVE_DZ} in height of the goal: the graph reaches it. */
	static boolean onGraph(int x, int y, int z)
	{
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		final int id = AiRoutes.nodeNear(x, y, ARRIVE);
		return (id >= 0) && (id < nodes.length) && (nodes[id] != null) && (Math.abs(nodes[id].z() - z) <= ARRIVE_DZ);
	}

	/** The anchors of a goal as kb_goal_roads.py candidates(): hubs first (nearest first), then nodes of the main component; else the fallback. */
	static List<Cand> candidates(int gx, int gy)
	{
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		final boolean[] main = mainComponent(nodes);
		final List<Cand> out = pick(nodes, main, gx, gy, HUB_DIST, HUB_LINKS, NODE_DIST, NODE_LINKS, "hub", "node");
		return out.isEmpty() ? pick(nodes, main, gx, gy, FAR_DIST, FAR_HUBS, FAR_DIST, FAR_NODES, "hubfar", "nodefar") : out;
	}

	private static List<Cand> pick(AiRoutes.Node[] nodes, boolean[] main, int gx, int gy, int hubDist, int hubLinks, int nodeDist, int nodeLinks, String hubGroup, String nodeGroup)
	{
		final List<double[]> hubs = new ArrayList<>();
		final List<double[]> near = new ArrayList<>();
		for (AiRoutes.Node n : nodes)
		{
			if (n == null)
			{
				continue;
			}
			final double d = Math.hypot(n.x() - gx, n.y() - gy);
			if (n.kind().equals("town") || n.kind().equals("arrival"))
			{
				hubs.add(new double[] { d, n.id() });
			}
			if (d <= nodeDist)
			{
				near.add(new double[] { d, n.id() });
			}
		}
		final Comparator<double[]> order = Comparator.<double[]> comparingDouble(a -> a[0]).thenComparingDouble(a -> a[1]);
		hubs.sort(order);
		near.sort(order);
		final List<Cand> out = new ArrayList<>();
		final Set<Integer> used = new HashSet<>();
		for (double[] h : hubs)
		{
			if ((h[0] > hubDist) || (out.size() >= hubLinks))
			{
				break;
			}
			final AiRoutes.Node n = nodes[(int) h[1]];
			out.add(new Cand(hubGroup, n.kind(), n.id(), n.name(), n.x(), n.y(), n.z()));
			used.add(n.id());
		}
		int count = 0;
		for (double[] h : near)
		{
			if (count >= nodeLinks)
			{
				break;
			}
			final AiRoutes.Node n = nodes[(int) h[1]];
			if (used.contains(n.id()) || (n.id() >= main.length) || !main[n.id()])
			{
				continue;
			}
			out.add(new Cand(nodeGroup, "node", n.id(), n.name(), n.x(), n.y(), n.z()));
			used.add(n.id());
			count++;
		}
		return out;
	}

	/** The biggest connected component of the road graph (edges both ways), cached per graph. */
	private static synchronized boolean[] mainComponent(AiRoutes.Node[] nodes)
	{
		if (_compGraph == nodes)
		{
			return _main;
		}
		final int[] parent = new int[nodes.length];
		for (int i = 0; i < parent.length; i++)
		{
			parent[i] = i;
		}
		for (AiRoutes.Edge e : AiRoutes.allEdges())
		{
			if ((e.from() < parent.length) && (e.to() < parent.length))
			{
				final int a = root(parent, e.from());
				final int b = root(parent, e.to());
				if (a != b)
				{
					parent[a] = b;
				}
			}
		}
		final int[] size = new int[parent.length];
		int best = -1;
		for (int i = 0; i < parent.length; i++)
		{
			if (nodes[i] == null)
			{
				continue;
			}
			final int r = root(parent, i);
			size[r]++;
			if ((best < 0) || (size[r] > size[best]) || ((size[r] == size[best]) && (r < best)))
			{
				best = r;
			}
		}
		final boolean[] main = new boolean[parent.length];
		for (int i = 0; i < parent.length; i++)
		{
			main[i] = (nodes[i] != null) && (best >= 0) && (root(parent, i) == best);
		}
		_main = main;
		_compGraph = nodes;
		return main;
	}

	private static int root(int[] parent, int a)
	{
		int r = a;
		while (parent[r] != r)
		{
			parent[r] = parent[parent[r]];
			r = parent[r];
		}
		return r;
	}

	/** The real search: AiPath.searchNow from the anchor on the ground, then the hop rule ({@link #fault}). */
	static Attempt geoSearch(int fx, int fy, int fz, int gx, int gy, int gz)
	{
		final int sz = AiMove.groundZ(fx, fy, fz);
		final AiPath.Ticket t = AiPath.searchNow(fx, fy, sz, gx, gy, gz, ARRIVE, LIMIT, Set.of());
		if (t == null)
		{
			return new Attempt(null, "NOGEO", 0);
		}
		if (t.pts == null)
		{
			return new Attempt(null, t.budget ? "BUDGET" : "ISLAND", t.ms);
		}
		final List<int[]> pts = walk(new int[] { fx, fy, sz }, t.pts);
		final String fault = fault(pts, gx, gy, gz);
		return new Attempt(pts, fault == null ? "OK" : fault, t.ms);
	}

	/** The anchor, then the points of a search without repeats (GoalRoadGen.attempt). */
	static List<int[]> walk(int[] anchor, List<int[]> found)
	{
		final List<int[]> pts = new ArrayList<>();
		pts.add(anchor.clone());
		for (int[] p : found)
		{
			final int[] last = pts.get(pts.size() - 1);
			if ((p[0] != last[0]) || (p[1] != last[1]) || (p[2] != last[2]))
			{
				pts.add(p.clone());
			}
		}
		return pts;
	}

	/**
	 * The hop rule of GoalRoadGen.roadFault: every hop at most {@link AiMove#HOP} and passing {@link #_hop} ({@code "direct"} by
	 * AiMove.reach), the end within {@value #ARRIVE} / {@value #ARRIVE_DZ} of the goal.
	 * @return {@code null} when the walk is a road, else HOP or END
	 */
	static String fault(List<int[]> pts, int gx, int gy, int gz)
	{
		if (pts.size() < 2)
		{
			return "END";
		}
		for (int i = 1; i < pts.size(); i++)
		{
			final int[] a = pts.get(i - 1);
			final int[] b = pts.get(i);
			if ((Math.hypot(b[0] - a[0], b[1] - a[1]) > AiMove.HOP) || !_hop.test(a, b))
			{
				return "HOP";
			}
		}
		final int[] last = pts.get(pts.size() - 1);
		return ((Math.hypot(last[0] - gx, last[1] - gy) > ARRIVE) || (Math.abs(last[2] - gz) > ARRIVE_DZ)) ? "END" : null;
	}
}
