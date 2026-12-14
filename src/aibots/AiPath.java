/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Geodata path search without the core's length limit (Core 06.11b, user: "they must always find the way").
 * Part of the bot body: like AiMove it may call the Mobius core (geodata and closed doors only).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.DoorData;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.geodata.Cell;

/**
 * Exact walking paths on the server geodata, from anywhere to anywhere within {@value #MAX_SPAN}.
 * <p>
 * Why (06.11 run, 50 bots x 2.8 h): the core's own path search ({@code PathFinding}, buffers up to 500 cells) stops at ~3500 units
 * and ignores closed doors, the road graph (kb\routes.json) has nodes only at gatekeepers and mob camps, and between them the
 * bots guessed with straight hops and +-165 degree detours. 1 492 "cannot get onto the road", 1 266 "NO WAY", 88 quests given up
 * "no way" - and 7 bots stood up to 85 min inside a closed clan hall door (the core's path went through it, the move check
 * then stopped the bot on the door line, from where no move is accepted any more).
 * <p>
 * How: the A* of the road generator (kb\tools\routegen\RouteGen.java, the same cells, layers and NSWE flags as the game) runs on
 * one background thread: a state is a geodata cell with its layer; N/E/S/W moves where the cell's NSWE flag allows, diagonals
 * when both sides allow; one cell may rise at most {@value #CLIMB} (the move check's limit) and drop at most {@value #MAX_DROP}
 * (jumping off a ledge, dearer than walking); cells next to walls are dearer (paths keep off the walls); cells on or next to a
 * <b>closed door</b> are walls. The cell path is cut into hops of up to {@value #HOP}, each accepted by the core's own
 * {@code GeoEngine#canMoveToTarget} (doors and fences included) - so the core walks every hop straight, without its own search.
 * Results are cached for {@value #CACHE_MS} ms by start and goal (128-unit buckets).
 */
final class AiPath
{
	private static final Logger LOGGER = Logger.getLogger(AiPath.class.getName());

	/** A request for a goal farther than this (straight) is refused: roads and teleports are for long ways. */
	static final int MAX_SPAN = 14_000;
	/** Expanded cells per search (~ a 12000 x 12000 area of free search, ~0.5 s; directed searches reach much farther). */
	static final int MAX_EXPAND = 600_000;
	/** Longest hop of a found path (the core accepts straight orders up to 3000 without its own search). */
	static final int HOP = 1200;
	private static final int CLIMB = 40; // GeoEngine.HEIGHT_INCREASE_LIMIT
	private static final int CONTINUITY = 16; // GeoEngine.PATH_CONTINUITY_TOLERANCE
	private static final int MAX_DROP = 400;
	private static final double HEURISTIC = 1.25;
	/** A cell centre this close to a closed door is a wall (doors are 2-unit lines in a doorway). */
	private static final int DOOR_CLEARANCE = 30;
	/** A cell centre this close to an avoided point (where the bot got stuck) is a wall for this search. */
	private static final int AVOID_RADIUS = 40;
	/** ADR-0059: a cell centre closer than this to a wall of the map editor ({@link AiWalls}) is a wall. */
	private static final int WALL_CLEARANCE = 24;
	/**
	 * 06.11 22:09 (Iska ran through a camp of skeletons to Peros and died): circles of aggressive monsters (their aggro range) cost
	 * this many extra cells per cell walked inside them (x the danger weight of the monster) - a path goes round a camp when the way
	 * round is shorter than ~{@value #DANGER_COST} cells per cell inside, and still goes through when there is no other way.
	 */
	private static final float DANGER_COST = 3f;
	/** Danger map buckets (world units). */
	private static final int DANGER_BUCKET_SHIFT = 6;
	private static final long CACHE_MS = 10 * 60_000L;
	private static final int CACHE_SIZE = 600;
	private static final long STALE_MS = 20_000; // A request nobody waited for this long is dropped.

	/** One search; {@link #done} turns true when {@link #result} is set (null pts = no way within the budget). */
	static final class Ticket
	{
		final int x;
		final int y;
		final int z;
		final int tx;
		final int ty;
		final int tz;
		final int arrive;
		final int instanceId;
		final List<int[]> avoid;
		/** Circles to keep out of: {x, y, radius, weight x 10} (aggressive monsters), may be empty. */
		final List<int[]> danger;
		final String who;
		/** Core 26.11 (sieges): door ids this search walks through as if open (a planned breach), may be empty. */
		final java.util.Set<Integer> pass;
		/** Core 26.11: a planning search - the raw cell line (every 4th cell), no hops checked by the core (doors may be closed). */
		final boolean plan;
		final long created = System.currentTimeMillis();
		volatile boolean done;
		volatile List<int[]> pts;
		volatile int expanded;
		volatile long ms;
		volatile String why = "";

		Ticket(int x, int y, int z, int tx, int ty, int tz, int arrive, int instanceId, List<int[]> avoid, List<int[]> danger, String who)
		{
			this(x, y, z, tx, ty, tz, arrive, instanceId, avoid, danger, who, java.util.Set.of(), false);
		}

		Ticket(int x, int y, int z, int tx, int ty, int tz, int arrive, int instanceId, List<int[]> avoid, List<int[]> danger, String who, java.util.Set<Integer> pass, boolean plan)
		{
			this.pass = pass == null ? java.util.Set.of() : java.util.Set.copyOf(pass);
			this.plan = plan;
			this.x = x;
			this.y = y;
			this.z = z;
			this.tx = tx;
			this.ty = ty;
			this.tz = tz;
			this.arrive = arrive;
			this.instanceId = instanceId;
			this.avoid = avoid == null ? List.of() : List.copyOf(avoid);
			this.danger = danger == null ? List.of() : List.copyOf(danger);
			this.who = who;
		}

		/** Path length (straight segments), 0 without a path. */
		double length()
		{
			final List<int[]> p = pts;
			if ((p == null) || p.isEmpty())
			{
				return 0;
			}
			double len = Math.hypot(p.get(0)[0] - x, p.get(0)[1] - y);
			for (int i = 1; i < p.size(); i++)
			{
				len += Math.hypot(p.get(i)[0] - p.get(i - 1)[0], p.get(i)[1] - p.get(i - 1)[1]);
			}
			return len;
		}

		String describe()
		{
			return (pts == null ? "NO PATH" : pts.size() + " hops, length " + (int) length()) + " (" + expanded + " cells, " + ms + " ms" + (why.isEmpty() ? "" : ", " + why) + ")";
		}
	}

	/** {@code walls} - the {@link AiWalls#stamp} the path was searched with: another one, and the path is not served. */
	private record Cached(List<int[]> pts, long time, int walls)
	{
	}

	private static final LinkedBlockingDeque<Ticket> QUEUE = new LinkedBlockingDeque<>();
	private static final Map<String, Cached> CACHE = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest)
		{
			return size() > CACHE_SIZE;
		}
	});
	private static final int WORKERS = 2;
	private static final Thread[] _workers = new Thread[WORKERS];
	private static final java.util.concurrent.atomic.AtomicLong _searches = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _found = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _totalMs = new java.util.concurrent.atomic.AtomicLong();

	private AiPath()
	{
	}

	/**
	 * Asks for a path (answered on the worker thread, usually in 5-300 ms; a cached one at once).
	 * @param arrive the goal counts as reached this close (an NPC stands on a cell nobody can enter)
	 * @param avoid points to keep away from (where the bot got stuck), may be empty
	 * @return the ticket to poll, or {@code null} for a goal farther than {@value #MAX_SPAN} or without geodata
	 */
	static Ticket request(int x, int y, int z, int tx, int ty, int tz, int arrive, int instanceId, List<int[]> avoid, String who)
	{
		return request(x, y, z, tx, ty, tz, arrive, instanceId, avoid, List.of(), who);
	}

	/**
	 * Same, keeping out of {@code danger} circles where there is a way round ({x, y, radius, weight x 10}: aggressive monsters).
	 * Such paths are not cached (the monsters walk).
	 */
	static Ticket request(int x, int y, int z, int tx, int ty, int tz, int arrive, int instanceId, List<int[]> avoid, List<int[]> danger, String who)
	{
		if (Math.hypot(tx - x, ty - y) > MAX_SPAN)
		{
			return null;
		}
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y) || !geo.hasGeo(tx, ty))
		{
			return null;
		}
		final Ticket t = new Ticket(x, y, z, tx, ty, tz, arrive, instanceId, avoid, danger, who);
		if (t.avoid.isEmpty() && t.danger.isEmpty())
		{
			final Cached c = CACHE.get(key(t));
			if ((c != null) && ((System.currentTimeMillis() - c.time()) < CACHE_MS) && (c.walls() == AiWalls.stamp()) && valid(c.pts(), x, y, z, instanceId))
			{
				t.pts = c.pts();
				t.why = "cached";
				t.done = true;
				return t;
			}
		}
		ensureWorker();
		QUEUE.offerLast(t);
		return t;
	}

	/**
	 * Core 26.11 (sieges): a planning search from a point to a point where the doors in {@code pass} count as open (broken). The answer
	 * is the cell line itself (every 4th cell, with z), not walking hops - it only tells which way leads through which doors. Not cached.
	 * @return the ticket to poll, or {@code null} for a goal farther than {@value #MAX_SPAN} or without geodata
	 */
	static Ticket requestPlan(int x, int y, int z, int tx, int ty, int tz, int arrive, java.util.Set<Integer> pass, String who)
	{
		return requestPlan(x, y, z, tx, ty, tz, arrive, pass, List.of(), who);
	}

	/** Same, keeping {@value #AVOID_RADIUS} off the {@code avoid} points (a gate that must count as shut even when it is broken). */
	static Ticket requestPlan(int x, int y, int z, int tx, int ty, int tz, int arrive, java.util.Set<Integer> pass, List<int[]> avoid, String who)
	{
		if (Math.hypot(tx - x, ty - y) > MAX_SPAN)
		{
			return null;
		}
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y) || !geo.hasGeo(tx, ty))
		{
			return null;
		}
		final Ticket t = new Ticket(x, y, z, tx, ty, tz, arrive, 0, avoid, List.of(), who, pass, true);
		ensureWorker();
		QUEUE.offerLast(t);
		return t;
	}

	/** Searches made / found, average time - for the debug status. */
	static String stats()
	{
		final long n = _searches.get();
		return "geodata paths: " + n + " searches, " + _found.get() + " found, avg " + (n == 0 ? 0 : _totalMs.get() / n) + " ms, queue " + QUEUE.size() + ", cache " + CACHE.size();
	}

	private static String key(Ticket t)
	{
		return (t.x >> 7) + "," + (t.y >> 7) + "," + (t.z >> 6) + ">" + (t.tx >> 7) + "," + (t.ty >> 7) + "," + (t.tz >> 6) + "/" + (t.arrive >> 6) + "/" + t.instanceId;
	}

	/** A cached path still starts where the bot can walk straight to its first hop (another 128-bucket corner). */
	private static boolean valid(List<int[]> pts, int x, int y, int z, int instanceId)
	{
		if ((pts == null) || pts.isEmpty())
		{
			return false;
		}
		final int[] p = pts.get(0);
		return GeoEngine.getInstance().canMoveToTarget(x, y, z, p[0], p[1], p[2], instanceId) && (!AiWalls.any() || !AiWalls.crosses(x, y, z, p[0], p[1], p[2]));
	}

	private static synchronized void ensureWorker()
	{
		for (int i = 0; i < WORKERS; i++)
		{
			if ((_workers[i] == null) || !_workers[i].isAlive())
			{
				final Thread t = new Thread(AiPath::work, "AiPath-" + (i + 1));
				t.setDaemon(true);
				t.setPriority(Thread.NORM_PRIORITY - 1);
				_workers[i] = t;
				t.start();
			}
		}
	}

	private static void work()
	{
		final Search search = new Search();
		while (true)
		{
			Ticket t = null;
			try
			{
				t = QUEUE.takeFirst();
				if ((System.currentTimeMillis() - t.created) > STALE_MS)
				{
					t.why = "stale, dropped";
					t.done = true;
					continue;
				}
				final long start = System.currentTimeMillis();
				final int walls = AiWalls.stamp(); // ADR-0059: taken BEFORE the search - a path found across a change of walls is not served.
				final List<int[]> pts = search.find(t);
				t.ms = System.currentTimeMillis() - start;
				t.expanded = search.expanded;
				t.pts = pts;
				_searches.incrementAndGet();
				_totalMs.addAndGet(t.ms);
				if (pts != null)
				{
					_found.incrementAndGet();
					if (t.avoid.isEmpty() && t.danger.isEmpty() && !t.plan && t.pass.isEmpty())
					{
						CACHE.put(key(t), new Cached(pts, System.currentTimeMillis(), walls));
					}
				}
				t.done = true;
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				return;
			}
			catch (Throwable e)
			{
				LOGGER.log(Level.WARNING, "AiPath: search failed", e);
				if (t != null)
				{
					t.why = "error " + e;
					t.done = true;
				}
			}
		}
	}

	/** ADR-0056: a place whose cells, walked by the geodata from inside, are fewer than this is closed in (a shop corner, a room). */
	static final int POCKET_CELLS = 400;
	/** ADR-0056: the two cells of a threshold stand at the same height - not more than this apart. */
	static final int THRESHOLD_HEIGHT = 16;
	private static final int[] STEP_X =
	{
		0,
		1,
		0,
		-1
	};
	private static final int[] STEP_Y =
	{
		-1,
		0,
		1,
		0
	};
	private static final int[] STEP_NSWE =
	{
		Cell.NSWE_NORTH,
		Cell.NSWE_EAST,
		Cell.NSWE_SOUTH,
		Cell.NSWE_WEST
	};
	private static final int[] BACK_NSWE =
	{
		Cell.NSWE_SOUTH,
		Cell.NSWE_WEST,
		Cell.NSWE_NORTH,
		Cell.NSWE_EAST
	};

	/** A threshold: the cell inside to stand on, the cell outside to step to, the cells of the closed place. */
	record Threshold(int inX, int inY, int inZ, int outX, int outY, int outZ, int cells)
	{
	}

	/** Cells {geoX, geoY, z} walked from a cell by the geodata's own edges, at most {@code limit} + 1 of them. */
	private static List<int[]> flood(GeoEngine geo, int gx, int gy, int z, int limit)
	{
		final List<int[]> cells = new ArrayList<>();
		final java.util.HashSet<Long> seen = new java.util.HashSet<>();
		cells.add(new int[]
		{
			gx,
			gy,
			z
		});
		seen.add((((long) gx) << 32) | (gy & 0xFFFFFFFFL));
		for (int i = 0; (i < cells.size()) && (cells.size() <= limit); i++)
		{
			final int[] c = cells.get(i);
			for (int d = 0; d < 4; d++)
			{
				final int nx = c[0] + STEP_X[d];
				final int ny = c[1] + STEP_Y[d];
				if (geo.checkNearestNswe(c[0], c[1], c[2], STEP_NSWE[d]) && seen.add((((long) nx) << 32) | (ny & 0xFFFFFFFFL)))
				{
					cells.add(new int[]
					{
						nx,
						ny,
						geo.getNearestZ(nx, ny, c[2])
					});
				}
			}
		}
		return cells;
	}

	/**
	 * ADR-0056 (run 12.12, Gludio, the trader Harmony's shop; owner 12.12: "there is an arch, they walked in - why can they not walk
	 * out?"): the geodata of the shop's threshold is one-way - the cells outside allow the step in, the cells inside refuse the step
	 * out, at the same height. A player's client walks him over it (the core takes the client's position); a bot has no client and
	 * stood inside (8 bots, 245 "NO WAY", up to 28 min). The way out is the way in: a cell edge the geodata lets through from the
	 * other side, between two cells not more than {@value #THRESHOLD_HEIGHT} apart in height, with open ground behind it.
	 * @param x the bot
	 * @param y the bot
	 * @param z the bot
	 * @param tx where it goes (the threshold nearest to it is taken)
	 * @param ty where it goes
	 * @return the threshold, or {@code null}: the bot is not closed in (its place is wider than {@value #POCKET_CELLS} cells) or the
	 *         place has no such edge (a real pit)
	 */
	static Threshold threshold(int x, int y, int z, int tx, int ty)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y))
		{
			return null;
		}
		final int gx = GeoEngine.getGeoX(x);
		final int gy = GeoEngine.getGeoY(y);
		final List<int[]> inside = flood(geo, gx, gy, geo.getNearestZ(gx, gy, z), POCKET_CELLS);
		if (inside.size() > POCKET_CELLS)
		{
			return null;
		}
		final java.util.HashSet<Long> mine = new java.util.HashSet<>();
		for (int[] c : inside)
		{
			mine.add((((long) c[0]) << 32) | (c[1] & 0xFFFFFFFFL));
		}
		Threshold best = null;
		double bestD = Double.MAX_VALUE;
		for (int[] c : inside)
		{
			for (int d = 0; d < 4; d++)
			{
				final int nx = c[0] + STEP_X[d];
				final int ny = c[1] + STEP_Y[d];
				if (mine.contains((((long) nx) << 32) | (ny & 0xFFFFFFFFL)))
				{
					continue;
				}
				final int nz = geo.getNearestZ(nx, ny, c[2]);
				if ((Math.abs(nz - c[2]) > THRESHOLD_HEIGHT) || !geo.checkNearestNswe(nx, ny, nz, BACK_NSWE[d]))
				{
					continue;
				}
				final int wx = GeoEngine.getWorldX(nx);
				final int wy = GeoEngine.getWorldY(ny);
				final double dist = Math.hypot(wx - tx, wy - ty);
				if ((dist < bestD) && (flood(geo, nx, ny, nz, POCKET_CELLS).size() > POCKET_CELLS))
				{
					bestD = dist;
					best = new Threshold(GeoEngine.getWorldX(c[0]), GeoEngine.getWorldY(c[1]), c[2], wx, wy, nz, inside.size());
				}
			}
		}
		return best;
	}

	/**
	 * Closed doors with collision around a point (for the "frozen in a doorway" check of AiMove).
	 * @return the nearest such door within {@code range}, or {@code null}
	 */
	static Door closedDoorNear(int x, int y, int z, int range, int instanceId)
	{
		Door best = null;
		double bestD = range;
		for (Door door : DoorData.getInstance().getDoors())
		{
			if (!blocking(door, instanceId) || (z < (door.getZMin() - 200)) || (z > (door.getZMax() + 200)))
			{
				continue;
			}
			final double d = doorDistance(door, x, y);
			if (d <= bestD)
			{
				bestD = d;
				best = door;
			}
		}
		return best;
	}

	/** @return {@code true} if a straight walk between the points crosses a closed door (the core's own check) */
	static boolean doorBetween(int x, int y, int z, int tx, int ty, int tz, int instanceId)
	{
		return DoorData.getInstance().checkIfDoorsBetween(x, y, z, tx, ty, tz, instanceId, false);
	}

	private static boolean blocking(Door door, int instanceId)
	{
		return (door != null) && (door.getInstanceId() == instanceId) && !door.isOpen() && !door.isDead() && door.checkCollision() && (door.getX(0) != 0);
	}

	/** Distance from a point to the door's outline (4 nodes). */
	static double doorDistance(Door door, int x, int y)
	{
		double best = Double.MAX_VALUE;
		for (int i = 0; i < 4; i++)
		{
			final int j = (i + 1) % 4;
			best = Math.min(best, segmentDistance(x, y, door.getX(i), door.getY(i), door.getX(j), door.getY(j)));
		}
		return best;
	}

	private static double segmentDistance(double px, double py, double ax, double ay, double bx, double by)
	{
		final double dx = bx - ax;
		final double dy = by - ay;
		final double len2 = (dx * dx) + (dy * dy);
		double t = len2 == 0 ? 0 : (((px - ax) * dx) + ((py - ay) * dy)) / len2;
		t = Math.max(0, Math.min(1, t));
		return Math.hypot(px - (ax + (t * dx)), py - (ay + (t * dy)));
	}

	/** One A* search (one instance per worker thread: big arrays reused). */
	private static final class Search
	{
		private final LongIntMap _index = new LongIntMap(1 << 20);
		private int[] _gx = new int[1 << 18];
		private int[] _gy = new int[1 << 18];
		private short[] _z = new short[1 << 18];
		private int[] _parent = new int[1 << 18];
		private float[] _g = new float[1 << 18];
		private boolean[] _closed = new boolean[1 << 18];
		private int _count;
		private final MinHeap _open = new MinHeap();
		int expanded;
		/** ADR-0056: cells this search may expand ({@link #MAX_EXPAND}; the pocket check asks for a few). */
		int limit = MAX_EXPAND;
		private GeoEngine _geo;
		private List<Door> _doors;
		private List<int[]> _avoid;
		/** Danger bucket -> extra cost per cell (empty: no danger in this search). */
		private final java.util.HashMap<Long, Float> _danger = new java.util.HashMap<>();
		private int _sgx;
		private int _sgy;
		/** ADR-0059: the map editor has walls ({@link AiWalls#any}, read once per search) - only then are they checked. */
		private boolean _walls;

		List<int[]> find(Ticket t)
		{
			_geo = GeoEngine.getInstance();
			_walls = AiWalls.any();
			expanded = 0;
			_index.clear();
			_count = 0;
			_open.clear();
			_avoid = t.avoid;
			buildDanger(t.danger);
			// Closed doors in the search box (start..goal + margin).
			final int margin = 6000;
			final int minX = Math.min(t.x, t.tx) - margin;
			final int maxX = Math.max(t.x, t.tx) + margin;
			final int minY = Math.min(t.y, t.ty) - margin;
			final int maxY = Math.max(t.y, t.ty) + margin;
			_doors = new ArrayList<>();
			for (Door door : DoorData.getInstance().getDoors())
			{
				if (blocking(door, t.instanceId) && !t.pass.contains(door.getId()) && (door.getX(0) >= minX) && (door.getX(0) <= maxX) && (door.getY(0) >= minY) && (door.getY(0) <= maxY))
				{
					_doors.add(door);
				}
			}
			final int sgx = GeoEngine.getGeoX(t.x);
			final int sgy = GeoEngine.getGeoY(t.y);
			_sgx = sgx;
			_sgy = sgy;
			final int sz = _geo.getNearestZ(sgx, sgy, t.z);
			final int tgx = GeoEngine.getGeoX(t.tx);
			final int tgy = GeoEngine.getGeoY(t.ty);
			// The goal's layer; an NPC spawned under a roof (06.11: Lector on Talking Island, geodata -3456, NPC -3717) is
			// approached on its own height, not on the roof above it.
			final int nearestToZ = _geo.getNearestZ(tgx, tgy, t.tz);
			final int tgz = Math.abs(nearestToZ - t.tz) > 64 ? t.tz : nearestToZ;
			// Any cell this close to the goal counts (in cells): an NPC often stands where nobody can step (06.11: Herbiel behind
			// his counter, the last cells to Keen Claws' NPC walkable only away from him).
			final int tol = Math.max(1, Math.min(10, (t.arrive - 20) / 16));
			final int tol2 = tol * tol;
			final int start = state(sgx, sgy, sz);
			_g[start] = 0;
			_open.push(start, h(sgx, sgy, tgx, tgy));
			int bestEnd = -1;
			while (!_open.isEmpty())
			{
				final int s = _open.pop();
				if (_closed[s])
				{
					continue;
				}
				_closed[s] = true;
				final int cx = _gx[s];
				final int cy = _gy[s];
				final int cz = _z[s];
				if (((((cx - tgx) * (cx - tgx)) + ((cy - tgy) * (cy - tgy))) <= tol2) && (Math.abs(cz - tgz) < 128))
				{
					bestEnd = s;
					break;
				}
				if (++expanded > limit)
				{
					break;
				}
				final boolean n = _geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_NORTH);
				final boolean e = _geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_EAST);
				final boolean so = _geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_SOUTH);
				final boolean w = _geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_WEST);
				final int zN = n ? relax(s, cx, cy - 1, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				final int zE = e ? relax(s, cx + 1, cy, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				final int zS = so ? relax(s, cx, cy + 1, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				final int zW = w ? relax(s, cx - 1, cy, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				if ((zN != Integer.MIN_VALUE) && (zE != Integer.MIN_VALUE) && _geo.checkNearestNswe(cx + 1, cy, zE, Cell.NSWE_NORTH) && _geo.checkNearestNswe(cx, cy - 1, zN, Cell.NSWE_EAST))
				{
					relax(s, cx + 1, cy - 1, cz, 1.414f, tgx, tgy);
				}
				if ((zN != Integer.MIN_VALUE) && (zW != Integer.MIN_VALUE) && _geo.checkNearestNswe(cx - 1, cy, zW, Cell.NSWE_NORTH) && _geo.checkNearestNswe(cx, cy - 1, zN, Cell.NSWE_WEST))
				{
					relax(s, cx - 1, cy - 1, cz, 1.414f, tgx, tgy);
				}
				if ((zS != Integer.MIN_VALUE) && (zE != Integer.MIN_VALUE) && _geo.checkNearestNswe(cx + 1, cy, zE, Cell.NSWE_SOUTH) && _geo.checkNearestNswe(cx, cy + 1, zS, Cell.NSWE_EAST))
				{
					relax(s, cx + 1, cy + 1, cz, 1.414f, tgx, tgy);
				}
				if ((zS != Integer.MIN_VALUE) && (zW != Integer.MIN_VALUE) && _geo.checkNearestNswe(cx - 1, cy, zW, Cell.NSWE_SOUTH) && _geo.checkNearestNswe(cx, cy + 1, zS, Cell.NSWE_WEST))
				{
					relax(s, cx - 1, cy + 1, cz, 1.414f, tgx, tgy);
				}
			}
			if (bestEnd < 0)
			{
				return null;
			}
			final List<int[]> cells = path(bestEnd);
			if (t.plan)
			{
				final List<int[]> line = new ArrayList<>();
				for (int i = 0; i < cells.size(); i += 4)
				{
					line.add(cells.get(i));
				}
				if ((cells.size() % 4) != 1)
				{
					line.add(cells.get(cells.size() - 1));
				}
				return line;
			}
			final List<int[]> hops = chain(cells, t.instanceId);
			// The goal itself as the last point, when it can be walked to from the last hop (the cell centre is up to 8 units off).
			final int[] last = hops.isEmpty() ? new int[]
			{
				t.x,
				t.y,
				t.z
			} : hops.get(hops.size() - 1);
			final int gz = _geo.hasGeo(t.tx, t.ty) ? _geo.getHeight(t.tx, t.ty, t.tz) : t.tz;
			if (((last[0] != t.tx) || (last[1] != t.ty)) && (Math.hypot(t.tx - last[0], t.ty - last[1]) <= HOP) && _geo.canMoveToTarget(last[0], last[1], last[2], t.tx, t.ty, gz, t.instanceId) && (!_walls || !AiWalls.crosses(last[0], last[1], last[2], t.tx, t.ty, gz)))
			{
				hops.add(new int[]
				{
					t.tx,
					t.ty,
					gz
				});
			}
			return hops;
		}

		private int state(int gx, int gy, int z)
		{
			final long key = ((long) gx << 40) | ((long) (gy & 0xFFFFF) << 20) | ((z + 0x80000) & 0xFFFFF);
			final int existing = _index.get(key);
			if (existing >= 0)
			{
				return existing;
			}
			if (_count == _gx.length)
			{
				final int n = _gx.length * 2;
				_gx = Arrays.copyOf(_gx, n);
				_gy = Arrays.copyOf(_gy, n);
				_z = Arrays.copyOf(_z, n);
				_parent = Arrays.copyOf(_parent, n);
				_g = Arrays.copyOf(_g, n);
				_closed = Arrays.copyOf(_closed, n);
			}
			final int s = _count++;
			_gx[s] = gx;
			_gy[s] = gy;
			_z[s] = (short) z;
			_parent[s] = -1;
			_g[s] = Float.MAX_VALUE;
			_closed[s] = false;
			_index.put(key, s);
			return s;
		}

		/** @return the neighbour's layer z, or MIN_VALUE when the step is refused */
		private int relax(int from, int nx, int ny, int cz, float step, int tgx, int tgy)
		{
			if (!_geo.hasGeoPos(nx, ny))
			{
				return Integer.MIN_VALUE;
			}
			int nz = _geo.getNearestZ(nx, ny, cz);
			if ((nz - cz) > CLIMB)
			{
				// The move check's single-cell layer seam: a neighbour with a layer near cz means the surface goes on.
				if (!seam(nx, ny, cz))
				{
					return Integer.MIN_VALUE;
				}
				nz = cz;
			}
			if ((cz - nz) > MAX_DROP)
			{
				return Integer.MIN_VALUE;
			}
			final int wx = GeoEngine.getWorldX(nx);
			final int wy = GeoEngine.getWorldY(ny);
			if (blocked(wx, wy, nz) && ((Math.abs(nx - _sgx) > 2) || (Math.abs(ny - _sgy) > 2)))
			{
				return Integer.MIN_VALUE;
			}
			final int s = state(nx, ny, nz);
			if (_closed[s])
			{
				return nz;
			}
			float cost = step;
			if (!_danger.isEmpty())
			{
				cost += step * dangerAt(wx, wy);
			}
			if (!_geo.checkNearestNswe(nx, ny, nz, Cell.NSWE_ALL))
			{
				cost += 2; // Next to a wall / an edge.
			}
			if ((cz - nz) > CLIMB)
			{
				cost += (cz - nz) / 20f; // A jump down: only when walking around is much longer.
			}
			final float g = _g[from] + cost;
			if (g < _g[s])
			{
				_g[s] = g;
				_parent[s] = from;
				_open.push(s, g + h(nx, ny, tgx, tgy));
			}
			return nz;
		}

		private boolean seam(int gx, int gy, int z)
		{
			return near(gx + 1, gy, z) || near(gx - 1, gy, z) || near(gx, gy + 1, z) || near(gx, gy - 1, z);
		}

		private boolean near(int gx, int gy, int z)
		{
			return _geo.hasGeoPos(gx, gy) && (Math.abs(_geo.getNearestZ(gx, gy, z) - z) <= CONTINUITY);
		}

		/** A closed door, an avoided point or (ADR-0059) a wall of the map editor is here. */
		private boolean blocked(int wx, int wy, int z)
		{
			for (int i = 0; i < _doors.size(); i++)
			{
				final Door door = _doors.get(i);
				if ((z >= (door.getZMin() - 64)) && (z <= (door.getZMax() + 64)) && (Math.abs(door.getX(0) - wx) < 400) && (Math.abs(door.getY(0) - wy) < 400) && (doorDistance(door, wx, wy) < DOOR_CLEARANCE))
				{
					return true;
				}
			}
			for (int i = 0; i < _avoid.size(); i++)
			{
				final int[] p = _avoid.get(i);
				if ((Math.abs(p[0] - wx) < AVOID_RADIUS) && (Math.abs(p[1] - wy) < AVOID_RADIUS) && (Math.abs(p[2] - z) < 200))
				{
					return true;
				}
			}
			return _walls && AiWalls.near(wx, wy, z, WALL_CLEARANCE);
		}

		/** Danger circles -> buckets: each bucket keeps the highest weight of the circles covering its centre. */
		private void buildDanger(List<int[]> circles)
		{
			_danger.clear();
			final int b = 1 << DANGER_BUCKET_SHIFT;
			for (int[] c : circles)
			{
				final int r = c[2];
				final float weight = (c[3] / 10f) * DANGER_COST;
				for (int bx = (c[0] - r) >> DANGER_BUCKET_SHIFT; bx <= ((c[0] + r) >> DANGER_BUCKET_SHIFT); bx++)
				{
					for (int by = (c[1] - r) >> DANGER_BUCKET_SHIFT; by <= ((c[1] + r) >> DANGER_BUCKET_SHIFT); by++)
					{
						final int cx = (bx << DANGER_BUCKET_SHIFT) + (b / 2);
						final int cy = (by << DANGER_BUCKET_SHIFT) + (b / 2);
						if (Math.hypot(cx - c[0], cy - c[1]) <= r)
						{
							_danger.merge(dangerKey(bx, by), weight, Math::max);
						}
					}
				}
			}
		}

		private static long dangerKey(int bx, int by)
		{
			return ((long) bx << 32) | (by & 0xFFFFFFFFL);
		}

		/** Extra cost per cell at a world point (0 outside every danger circle). */
		private float dangerAt(int wx, int wy)
		{
			final Float w = _danger.get(dangerKey(wx >> DANGER_BUCKET_SHIFT, wy >> DANGER_BUCKET_SHIFT));
			return w == null ? 0 : w;
		}

		/** Danger along a straight line, sampled every 16 units (one cell). */
		private float lineDanger(int[] a, int[] b)
		{
			final double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
			final int n = Math.max(1, (int) (len / 16));
			float sum = 0;
			for (int k = 1; k <= n; k++)
			{
				sum += dangerAt(a[0] + (int) (((b[0] - a[0]) * (long) k) / n), a[1] + (int) (((b[1] - a[1]) * (long) k) / n));
			}
			return sum;
		}

		/** Danger of the cell path between two indexes (one sample per cell). */
		private float cellsDanger(List<int[]> cells, int from, int to)
		{
			float sum = 0;
			for (int k = from + 1; k <= to; k++)
			{
				sum += dangerAt(cells.get(k)[0], cells.get(k)[1]);
			}
			return sum;
		}

		private static float h(int x, int y, int tx, int ty)
		{
			final int dx = Math.abs(x - tx);
			final int dy = Math.abs(y - ty);
			return (float) (HEURISTIC * (Math.max(dx, dy) + (0.414 * Math.min(dx, dy))));
		}

		private List<int[]> path(int end)
		{
			final List<int[]> reversed = new ArrayList<>();
			for (int s = end; s >= 0; s = _parent[s])
			{
				reversed.add(new int[]
				{
					GeoEngine.getWorldX(_gx[s]),
					GeoEngine.getWorldY(_gy[s]),
					_z[s]
				});
			}
			Collections.reverse(reversed);
			return reversed;
		}

		/**
		 * Hops along the cell path: from the current point the farthest path cell (within {@value #HOP}) the core's move check
		 * accepts; a neighbour the check refuses (a layer seam, a drop) is kept as a tiny hop - the core walks it.
		 */
		private List<int[]> chain(List<int[]> cells, int instanceId)
		{
			final List<int[]> hops = new ArrayList<>();
			if (cells.size() < 2)
			{
				return hops;
			}
			int[] cur = cells.get(0);
			int i = 0;
			while (i < (cells.size() - 1))
			{
				int best = -1;
				for (int j = Math.min(cells.size() - 1, i + (HOP / 16) + 8); j > i; j--)
				{
					final int[] c = cells.get(j);
					if (Math.hypot(c[0] - cur[0], c[1] - cur[1]) > HOP)
					{
						continue;
					}
					if (!_danger.isEmpty() && (lineDanger(cur, c) > (cellsDanger(cells, i, j) + 0.5f)))
					{
						continue; // The straight hop would cut through a monster camp the cell path went round.
					}
					if (_geo.canMoveToTarget(cur[0], cur[1], cur[2], c[0], c[1], c[2], instanceId) && (!_walls || !AiWalls.crosses(cur[0], cur[1], cur[2], c[0], c[1], c[2])))
					{
						best = j;
						break;
					}
				}
				if (best < 0)
				{
					best = i + 1;
				}
				cur = cells.get(best);
				hops.add(cur);
				i = best;
			}
			return hops;
		}
	}

	/** Open addressing long -> int map (no boxing; hundreds of thousands of states per search). */
	private static final class LongIntMap
	{
		private long[] _keys;
		private int[] _values;
		private int _size;
		private int _mask;

		LongIntMap(int capacity)
		{
			_keys = new long[capacity];
			_values = new int[capacity];
			_mask = capacity - 1;
			Arrays.fill(_values, -1);
		}

		void clear()
		{
			if (_size > 0)
			{
				Arrays.fill(_values, -1);
				_size = 0;
			}
		}

		int get(long key)
		{
			int i = mix(key) & _mask;
			while (_values[i] >= 0)
			{
				if (_keys[i] == key)
				{
					return _values[i];
				}
				i = (i + 1) & _mask;
			}
			return -1;
		}

		void put(long key, int value)
		{
			if ((_size * 2) > _keys.length)
			{
				grow();
			}
			int i = mix(key) & _mask;
			while (_values[i] >= 0)
			{
				if (_keys[i] == key)
				{
					_values[i] = value;
					return;
				}
				i = (i + 1) & _mask;
			}
			_keys[i] = key;
			_values[i] = value;
			_size++;
		}

		private void grow()
		{
			final long[] keys = _keys;
			final int[] values = _values;
			_keys = new long[keys.length * 2];
			_values = new int[keys.length * 2];
			Arrays.fill(_values, -1);
			_mask = _keys.length - 1;
			_size = 0;
			for (int i = 0; i < keys.length; i++)
			{
				if (values[i] >= 0)
				{
					put(keys[i], values[i]);
				}
			}
		}

		private static int mix(long key)
		{
			final long h = key * 0x9E3779B97F4A7C15L;
			return (int) (h ^ (h >>> 32));
		}
	}

	/** Binary min-heap of (state, priority) with lazy deletion. */
	private static final class MinHeap
	{
		private int[] _items = new int[1 << 16];
		private float[] _prio = new float[1 << 16];
		private int _size;

		void clear()
		{
			_size = 0;
		}

		boolean isEmpty()
		{
			return _size == 0;
		}

		void push(int item, float prio)
		{
			if (_size == _items.length)
			{
				_items = Arrays.copyOf(_items, _size * 2);
				_prio = Arrays.copyOf(_prio, _size * 2);
			}
			int i = _size++;
			while (i > 0)
			{
				final int p = (i - 1) >>> 1;
				if (_prio[p] <= prio)
				{
					break;
				}
				_items[i] = _items[p];
				_prio[i] = _prio[p];
				i = p;
			}
			_items[i] = item;
			_prio[i] = prio;
		}

		int pop()
		{
			final int top = _items[0];
			final int lastItem = _items[--_size];
			final float lastPrio = _prio[_size];
			int i = 0;
			final int half = _size >>> 1;
			while (i < half)
			{
				int c = (2 * i) + 1;
				if (((c + 1) < _size) && (_prio[c + 1] < _prio[c]))
				{
					c++;
				}
				if (lastPrio <= _prio[c])
				{
					break;
				}
				_items[i] = _items[c];
				_prio[i] = _prio[c];
				i = c;
			}
			_items[i] = lastItem;
			_prio[i] = lastPrio;
			return top;
		}
	}
}
