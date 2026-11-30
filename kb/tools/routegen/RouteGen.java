/*
 * L2_Bot_Build - road graph generator for kb\routes.json (R1). Runs in the cloud (Claude) against the server geodata,
 * NOT part of the game server. Uses the Mobius GeoEngine classes for the geodata itself (same cells, layers and NSWE flags
 * as the game), but its own unlimited A* (the game's PathFinding stops after 7000 nodes / ~3500 units, which is why bots
 * could not find long ways - e.g. down from the Orc Town plateau).
 *
 * Usage: java -Xmx5g --enable-preview -cp <mobius core classes>:. RouteGen <geodata dir> nodes.txt pairs.txt edges.txt [threads]
 *   [threads] [water.txt]
 *   nodes.txt: "id kind x y z ref" per line; pairs.txt: "a b" per line; water.txt: "x1 y1 x2 y2 minZ maxZ" (kb_routes.py prepare).
 *   edges.txt: "a b OK len x,y,z ... | x,y,z ..." (hops a->b, then b->a), "a b ONEWAY len x,y,z ..." (only a->b: a cliff
 *   to climb on the way back) or "a b NOPATH|NOGEO n". Cells under water (deeper than {@value #WADE_DEPTH}) are not walked:
 *   bots do not swim across the sea to the next island.
 * Every hop of a found path is checked with a copy of GeoEngine#canMoveToTarget (without doors / fences: those need the
 * whole server) in both directions; a hop that is fine only from a to b makes the edge ONEWAY (a drop from a ledge).
 */
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.geodata.Cell;
import org.l2jmobius.gameserver.geoengine.util.GridLineIterator2D;
import org.l2jmobius.gameserver.util.GeoUtils;

public class RouteGen
{
	/** Longest hop of a chain (AiMove gives the core orders up to 2500; straight hops need no core path search). */
	static final int MAX_HOP = 2000;
	/** A* gives up after this many expanded cells (~a 60k x 60k detour). */
	static final int MAX_EXPAND = 1_500_000;
	static final int HEIGHT_INCREASE_LIMIT = 40; // GeoEngine.HEIGHT_INCREASE_LIMIT
	static final int PATH_CONTINUITY_TOLERANCE = 16; // GeoEngine.PATH_CONTINUITY_TOLERANCE
	static final double HEURISTIC_WEIGHT = 1.25; // Slightly greedy A*: roads, not the shortest path to the unit.
	static final int WADE_DEPTH = 60;
	/** Highest step down one cell may have on a way that jumps down ledges (used only when there is no road). */
	static final int MAX_DROP = 400;
	/** Water cuboids by 32768-tile: x1, y1, x2, y2, minZ, maxZ. */
	static final Map<Long, List<int[]>> WATER = new HashMap<>();
	
	static void loadWater(Path file) throws Exception
	{
		for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
		{
			final String[] p = line.trim().split("\\s+");
			if (p.length < 6)
			{
				continue;
			}
			final int[] c = new int[6];
			for (int i = 0; i < 6; i++)
			{
				c[i] = Integer.parseInt(p[i]);
			}
			for (int tx = Math.min(c[0], c[2]) >> 15; tx <= (Math.max(c[0], c[2]) >> 15); tx++)
			{
				for (int ty = Math.min(c[1], c[3]) >> 15; ty <= (Math.max(c[1], c[3]) >> 15); ty++)
				{
					WATER.computeIfAbsent(((long) tx << 32) | (ty & 0xFFFFFFFFL), k -> new ArrayList<>()).add(c);
				}
			}
		}
	}
	
	/** @return {@code true} if a character standing at (x, y, z) would swim (deeper than {@value #WADE_DEPTH}) */
	static boolean underWater(int x, int y, int z)
	{
		final List<int[]> list = WATER.get(((long) (x >> 15) << 32) | ((y >> 15) & 0xFFFFFFFFL));
		if (list == null)
		{
			return false;
		}
		for (int[] c : list)
		{
			if ((x >= Math.min(c[0], c[2])) && (x <= Math.max(c[0], c[2])) && (y >= Math.min(c[1], c[3])) && (y <= Math.max(c[1], c[3])) && (z >= c[4]) && (z < (c[5] - WADE_DEPTH)))
			{
				return true;
			}
		}
		return false;
	}
	static final GeoEngine GEO = initGeo();

	static GeoEngine initGeo()
	{
		return null;
	}

	record Node(int id, String kind, int x, int y, int z)
	{
	}

	public static void main(String[] args) throws Exception
	{
		GeoEngineConfig.GEODATA_PATH = Path.of(args[0]);
		GeoEngineConfig.PATHFINDING = 2;
		GeoEngineConfig.AVOID_OBSTRUCTED_PATH_NODES = true;
		final GeoEngine geo = GeoEngine.getInstance();
		final Map<Integer, Node> nodes = new HashMap<>();
		for (String line : Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8))
		{
			final String[] p = line.trim().split("\\s+");
			if (p.length >= 5)
			{
				final int x = Integer.parseInt(p[2]);
				final int y = Integer.parseInt(p[3]);
				final int z = Integer.parseInt(p[4]);
				nodes.put(Integer.parseInt(p[0]), new Node(Integer.parseInt(p[0]), p[1], x, y, geo.hasGeo(x, y) ? geo.getHeight(x, y, z) : z));
			}
		}
		final List<int[]> pairs = new ArrayList<>();
		for (String line : Files.readAllLines(Path.of(args[2]), StandardCharsets.UTF_8))
		{
			final String[] p = line.trim().split("\\s+");
			if (p.length >= 2)
			{
				pairs.add(new int[]
				{
					Integer.parseInt(p[0]),
					Integer.parseInt(p[1])
				});
			}
		}
		final int threads = args.length > 4 ? Integer.parseInt(args[4]) : Runtime.getRuntime().availableProcessors();
		if (args.length > 5)
		{
			loadWater(Path.of(args[5]));
		}
		final String[] results = new String[pairs.size()];
		final AtomicInteger done = new AtomicInteger();
		final AtomicInteger found = new AtomicInteger();
		final long t0 = System.currentTimeMillis();
		final ExecutorService pool = Executors.newFixedThreadPool(threads);
		final ThreadLocal<AStar> astar = ThreadLocal.withInitial(AStar::new);
		for (int i = 0; i < pairs.size(); i++)
		{
			final int index = i;
			pool.execute(() ->
			{
				final Node a = nodes.get(pairs.get(index)[0]);
				final Node b = nodes.get(pairs.get(index)[1]);
				results[index] = connect(geo, astar.get(), a, b);
				if (results[index].contains(" OK ") || results[index].contains(" ONEWAY "))
				{
					found.incrementAndGet();
				}
				final int n = done.incrementAndGet();
				if ((n % 250) == 0)
				{
					System.out.println(n + "/" + pairs.size() + " pairs, " + found.get() + " connected, " + ((System.currentTimeMillis() - t0) / 1000) + " s");
				}
			});
		}
		pool.shutdown();
		pool.awaitTermination(10, TimeUnit.HOURS);
		try (BufferedWriter w = Files.newBufferedWriter(Path.of(args[3]), StandardCharsets.UTF_8))
		{
			for (String r : results)
			{
				w.write(r);
				w.newLine();
			}
		}
		System.out.println("done: " + pairs.size() + " pairs, " + found.get() + " connected, " + ((System.currentTimeMillis() - t0) / 1000) + " s");
	}

	static String connect(GeoEngine geo, AStar astar, Node a, Node b)
	{
		final String head = a.id() + " " + b.id() + " ";
		if (!geo.hasGeo(a.x(), a.y()) || !geo.hasGeo(b.x(), b.y()))
		{
			return head + "NOGEO 0";
		}
		// A road first (steps down no steeper than up: walkable both ways); only if there is none, a way that jumps down ledges.
		List<int[]> cells = astar.find(geo, a.x(), a.y(), a.z(), b.x(), b.y(), b.z(), HEIGHT_INCREASE_LIMIT);
		if (cells == null)
		{
			cells = astar.find(geo, a.x(), a.y(), a.z(), b.x(), b.y(), b.z(), MAX_DROP);
		}
		if (cells == null)
		{
			return head + "NOPATH " + astar.lastExpanded;
		}
		final List<int[]> forward = chain(geo, cells, true);
		final List<int[]> reversedCells = new ArrayList<>(cells);
		java.util.Collections.reverse(reversedCells);
		final List<int[]> backward = chain(geo, reversedCells, false);
		final StringBuilder sb = new StringBuilder(head).append(backward == null ? "ONEWAY " : "OK ").append((int) length(forward));
		append(sb, forward);
		if (backward != null)
		{
			sb.append(" |");
			append(sb, backward);
		}
		return sb.toString();
	}
	
	private static void append(StringBuilder sb, List<int[]> hops)
	{
		for (int[] h : hops)
		{
			sb.append(' ').append(h[0]).append(',').append(h[1]).append(',').append(h[2]);
		}
	}
	
	private static double length(List<int[]> hops)
	{
		double length = 0;
		for (int i = 1; i < hops.size(); i++)
		{
			length += Math.hypot(hops.get(i)[0] - hops.get(i - 1)[0], hops.get(i)[1] - hops.get(i - 1)[1]);
		}
		return length;
	}
	
	/**
	 * Chain of hops along a cell path: from the current point the farthest path cell (<= MAX_HOP) the GeoEngine move check
	 * accepts. A neighbour cell the check refuses is kept as a tiny hop if it does not rise more than the climb limit (layer
	 * seam, the core walks it); otherwise the path cannot be walked this way (a cliff to climb) and {@code null} is returned,
	 * unless {@code lenient} (the A* direction, where every cell step already respects the climb limit).
	 */
	static List<int[]> chain(GeoEngine geo, List<int[]> cells, boolean lenient)
	{
		final List<int[]> hops = new ArrayList<>();
		int[] cur = cells.get(0);
		hops.add(cur);
		int i = 0;
		while (i < (cells.size() - 1))
		{
			int best = -1;
			for (int j = cells.size() - 1; j > i; j--)
			{
				final int[] c = cells.get(j);
				if ((Math.abs(c[0] - cur[0]) > MAX_HOP) || (Math.abs(c[1] - cur[1]) > MAX_HOP) || (Math.hypot(c[0] - cur[0], c[1] - cur[1]) > MAX_HOP))
				{
					continue;
				}
				if (canMove(geo, cur[0], cur[1], cur[2], c[0], c[1], c[2]))
				{
					best = j;
					break;
				}
			}
			if (best < 0)
			{
				best = i + 1;
				if (!lenient && ((cells.get(best)[2] - cells.get(i)[2]) > HEIGHT_INCREASE_LIMIT))
				{
					return null;
				}
			}
			cur = cells.get(best);
			hops.add(cur);
			i = best;
		}
		return hops;
	}
	
	/** GeoEngine#canMoveToTarget without the door / fence checks (same steps, same limits). */
	static boolean canMove(GeoEngine geo, int fromX, int fromY, int fromZ, int toX, int toY, int toZ)
	{
		final int geoX = GeoEngine.getGeoX(fromX);
		final int geoY = GeoEngine.getGeoY(fromY);
		final int nearestFromZ = geo.getNearestZ(geoX, geoY, fromZ);
		final int targetGeoX = GeoEngine.getGeoX(toX);
		final int targetGeoY = GeoEngine.getGeoY(toY);
		final int nearestToZ = geo.getNearestZ(targetGeoX, targetGeoY, toZ);
		final GridLineIterator2D it = new GridLineIterator2D(geoX, geoY, targetGeoX, targetGeoY);
		it.next();
		int previousX = it.x();
		int previousY = it.y();
		int previousZ = nearestFromZ;
		while (it.next())
		{
			final int currentX = it.x();
			final int currentY = it.y();
			final int rawCurrentZ = geo.getNearestZ(currentX, currentY, previousZ);
			final int currentZ;
			if ((rawCurrentZ - previousZ) > HEIGHT_INCREASE_LIMIT)
			{
				if (!hasNeighbourLayerNear(geo, currentX, currentY, previousZ))
				{
					return false;
				}
				currentZ = previousZ;
			}
			else
			{
				currentZ = rawCurrentZ;
			}
			if (geo.hasGeoPos(previousX, previousY))
			{
				final int nswe = GeoUtils.computeNswe(previousX, previousY, currentX, currentY);
				if (!geo.checkNearestNswe(previousX, previousY, previousZ, nswe) || !geo.checkNearestNsweAntiCornerCut(previousX, previousY, previousZ, nswe))
				{
					return false;
				}
			}
			previousX = currentX;
			previousY = currentY;
			previousZ = currentZ;
		}
		return !geo.hasGeoPos(previousX, previousY) || (previousZ == nearestToZ);
	}

	static boolean hasNeighbourLayerNear(GeoEngine geo, int geoX, int geoY, int worldZ)
	{
		final int[] dx =
		{
			1,
			-1,
			0,
			0
		};
		final int[] dy =
		{
			0,
			0,
			1,
			-1
		};
		for (int i = 0; i < 4; i++)
		{
			if (geo.hasGeoPos(geoX + dx[i], geoY + dy[i]) && (Math.abs(geo.getNearestZ(geoX + dx[i], geoY + dy[i], worldZ) - worldZ) <= PATH_CONTINUITY_TOLERANCE))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * A* over geodata cells with layers: a state is (geoX, geoY, z of the layer). Moves like the game's NodeBuffer: N/E/S/W
	 * when the cell's NSWE flag allows, diagonals when both side cells allow; plus the move check's rule that one cell may
	 * rise at most {@value #HEIGHT_INCREASE_LIMIT}. Cells next to walls cost more (paths keep off the walls).
	 */
	static final class AStar
	{
		private final LongIntMap _index = new LongIntMap(1 << 23);
		private int[] _gx = new int[1 << 20];
		private int[] _gy = new int[1 << 20];
		private short[] _z = new short[1 << 20];
		private int[] _parent = new int[1 << 20];
		private float[] _g = new float[1 << 20];
		private boolean[] _closed = new boolean[1 << 20];
		private int _count;
		private final MinHeap _open = new MinHeap();
		int lastExpanded;

		private int state(long key, int gx, int gy, int z)
		{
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

		private static long key(int gx, int gy, int z)
		{
			return ((long) gx << 40) | ((long) (gy & 0xFFFFF) << 20) | ((z + 0x80000) & 0xFFFFF);
		}

		private int _maxDrop;
		
		List<int[]> find(GeoEngine geo, int x, int y, int z, int tx, int ty, int tz, int maxDrop)
		{
			_maxDrop = maxDrop;
			_index.clear();
			_count = 0;
			_open.clear();
			final int sgx = GeoEngine.getGeoX(x);
			final int sgy = GeoEngine.getGeoY(y);
			final int sz = geo.getNearestZ(sgx, sgy, z);
			final int tgx = GeoEngine.getGeoX(tx);
			final int tgy = GeoEngine.getGeoY(ty);
			final int tgz = geo.getNearestZ(tgx, tgy, tz);
			final int start = state(key(sgx, sgy, sz), sgx, sgy, sz);
			_g[start] = 0;
			_open.push(start, h(sgx, sgy, tgx, tgy));
			int expanded = 0;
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
				if ((Math.abs(cx - tgx) <= 1) && (Math.abs(cy - tgy) <= 1) && (Math.abs(cz - tgz) < 64))
				{
					lastExpanded = expanded;
					return path(s);
				}
				if (++expanded > (_maxDrop > HEIGHT_INCREASE_LIMIT ? MAX_EXPAND / 2 : MAX_EXPAND))
				{
					break;
				}
				final boolean n = geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_NORTH);
				final boolean e = geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_EAST);
				final boolean so = geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_SOUTH);
				final boolean w = geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_WEST);
				final int zN = n ? relax(geo, s, cx, cy - 1, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				final int zE = e ? relax(geo, s, cx + 1, cy, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				final int zS = so ? relax(geo, s, cx, cy + 1, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				final int zW = w ? relax(geo, s, cx - 1, cy, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				if ((zN != Integer.MIN_VALUE) && (zE != Integer.MIN_VALUE) && geo.checkNearestNswe(cx + 1, cy, zE, Cell.NSWE_NORTH) && geo.checkNearestNswe(cx, cy - 1, zN, Cell.NSWE_EAST))
				{
					relax(geo, s, cx + 1, cy - 1, cz, 1.414f, tgx, tgy);
				}
				if ((zN != Integer.MIN_VALUE) && (zW != Integer.MIN_VALUE) && geo.checkNearestNswe(cx - 1, cy, zW, Cell.NSWE_NORTH) && geo.checkNearestNswe(cx, cy - 1, zN, Cell.NSWE_WEST))
				{
					relax(geo, s, cx - 1, cy - 1, cz, 1.414f, tgx, tgy);
				}
				if ((zS != Integer.MIN_VALUE) && (zE != Integer.MIN_VALUE) && geo.checkNearestNswe(cx + 1, cy, zE, Cell.NSWE_SOUTH) && geo.checkNearestNswe(cx, cy + 1, zS, Cell.NSWE_EAST))
				{
					relax(geo, s, cx + 1, cy + 1, cz, 1.414f, tgx, tgy);
				}
				if ((zS != Integer.MIN_VALUE) && (zW != Integer.MIN_VALUE) && geo.checkNearestNswe(cx - 1, cy, zW, Cell.NSWE_SOUTH) && geo.checkNearestNswe(cx, cy + 1, zS, Cell.NSWE_WEST))
				{
					relax(geo, s, cx - 1, cy + 1, cz, 1.414f, tgx, tgy);
				}
			}
			lastExpanded = expanded;
			return null;
		}

		/** @return the neighbour's layer z, or MIN_VALUE when the step is refused (rises too much / no geodata) */
		private int relax(GeoEngine geo, int from, int nx, int ny, int cz, float step, int tgx, int tgy)
		{
			if (!geo.hasGeoPos(nx, ny))
			{
				return Integer.MIN_VALUE;
			}
			final int nz = geo.getNearestZ(nx, ny, cz);
			if (((nz - cz) > HEIGHT_INCREASE_LIMIT) || ((cz - nz) > _maxDrop) || underWater(GeoEngine.getWorldX(nx), GeoEngine.getWorldY(ny), nz))
			{
				return Integer.MIN_VALUE;
			}
			final int s = state(key(nx, ny, nz), nx, ny, nz);
			if (_closed[s])
			{
				return nz;
			}
			float cost = step;
			if (!geo.checkNearestNswe(nx, ny, nz, Cell.NSWE_ALL))
			{
				cost += 2; // Next to a wall / edge.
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

		private static float h(int x, int y, int tx, int ty)
		{
			final int dx = Math.abs(x - tx);
			final int dy = Math.abs(y - ty);
			return (float) (HEURISTIC_WEIGHT * (Math.max(dx, dy) + (0.414 * Math.min(dx, dy))));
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
			final List<int[]> path = new ArrayList<>(reversed.size());
			for (int i = reversed.size() - 1; i >= 0; i--)
			{
				path.add(reversed.get(i));
			}
			return path;
		}
	}

	/** Open addressing long -> int map (no boxing; millions of states per search). */
	static final class LongIntMap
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
			long h = key * 0x9E3779B97F4A7C15L;
			return (int) (h ^ (h >>> 32));
		}
	}

	/** Binary min-heap of (state, priority) with lazy deletion. */
	static final class MinHeap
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
