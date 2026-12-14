/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0059 (owner quiz 13.12, answer 5): walls of the map editor - a wall is a road edit of type "wall" on top of the geodata (the
 * geodata itself is never changed). Logic only: JDK and the edit records of AiRoutes, no Mobius core API.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The walls the owner drew in the map editor, as one immutable snapshot:
 * <ul>
 * <li>A wall is a polyline {@code pts} [x, y, z]; each pair of neighbouring points is a segment. The wall's height at a point of a
 * segment is z along the segment; it stops whoever is within [{@code zw - }{@value #BELOW}, {@code zw + }{@value #ABOVE}] there - a
 * bridge high above it or a cave far below it is not closed.</li>
 * <li>{@link AiRoutes#applyEdits} builds a new snapshot at every load of the road graph ({@link #set}); the stamp grows with every
 * snapshot, so AiPath's cache never serves a path found with other walls.</li>
 * <li>Readers take the snapshot with one volatile read: {@link #near} (a cell of the A* of AiPath), {@link #crosses} (a hop, a straight
 * walk of AiMove), {@link #crossesLine} (a road edge, a learned route). Without walls every reader answers {@code false} at once.</li>
 * </ul>
 * Degenerate cases (fixed here, checked by tools\walls_test):
 * <ul>
 * <li>A point with fewer than 3 numbers is dropped; two neighbouring points at the same x, y make no segment; a wall with no segment
 * left (one point) is no wall.</li>
 * <li>A move that touches a wall segment with its end, or a wall end that lies on the move, crosses it (nobody stands inside a wall).</li>
 * <li>A move along the wall's own line crosses it where the two overlap (and the height window holds somewhere on the overlap); on the
 * same line without an overlap, or parallel beside it, it does not.</li>
 * <li>A move of no length (x, y = tx, ty) crosses nothing. {@link #near} is strict: exactly {@code clearance} away is not near.</li>
 * <li>A segment whose bounding box covers more than {@value #WIDE_CELLS} cells is not put into the cell index but checked by every
 * query (a mistyped wall across the map must not fill the memory).</li>
 * </ul>
 */
final class AiWalls
{
	/** World units: the side of an index cell. */
	static final int CELL = 512;
	/** World units: a wall stops whoever is at most this far below its height there. */
	static final int BELOW = 150;
	/** World units: a wall stops whoever is at most this far above its height there. */
	static final int ABOVE = 250;
	/** Cells: a segment with a bigger bounding box is checked by every query instead of being indexed. */
	static final int WIDE_CELLS = 4096;

	/**
	 * One snapshot. Segment i is {@code seg[6i .. 6i + 5]} = ax, ay, az, bx, by, bz; {@code owner[i]} - the id of its wall edit;
	 * {@code cells} - cell key -> segment indexes; {@code wide} - the segments outside the index.
	 */
	private record Snap(int stamp, int count, int[] seg, String[] owner, Map<Long, int[]> cells, int[] wide)
	{
	}

	private static volatile Snap _snap = new Snap(0, 0, new int[0], new String[0], Map.of(), new int[0]);
	private static int _lastStamp;

	private AiWalls()
	{
	}

	/** AiRoutes.applyEdits: a new snapshot from the edits of type "wall" (others are ignored; {@code null} - no walls), stamp + 1. */
	static synchronized void set(List<AiRoutes.RouteEdit> edits)
	{
		final List<int[]> segs = new ArrayList<>();
		final List<String> owners = new ArrayList<>();
		if (edits != null)
		{
			for (AiRoutes.RouteEdit e : edits)
			{
				if ((e == null) || !"wall".equals(e.type()) || (e.pts() == null))
				{
					continue;
				}
				int[] prev = null;
				for (int[] p : e.pts())
				{
					if ((p == null) || (p.length < 3))
					{
						continue;
					}
					if ((prev != null) && ((prev[0] != p[0]) || (prev[1] != p[1])))
					{
						segs.add(new int[] { prev[0], prev[1], prev[2], p[0], p[1], p[2] });
						owners.add(e.id() == null ? "" : e.id());
					}
					prev = p;
				}
			}
		}
		final int n = segs.size();
		final int[] seg = new int[n * 6];
		final Map<Long, List<Integer>> build = new HashMap<>();
		final List<Integer> wide = new ArrayList<>();
		for (int i = 0; i < n; i++)
		{
			final int[] s = segs.get(i);
			System.arraycopy(s, 0, seg, i * 6, 6);
			final int cx0 = Math.floorDiv(Math.min(s[0], s[3]), CELL);
			final int cx1 = Math.floorDiv(Math.max(s[0], s[3]), CELL);
			final int cy0 = Math.floorDiv(Math.min(s[1], s[4]), CELL);
			final int cy1 = Math.floorDiv(Math.max(s[1], s[4]), CELL);
			if ((((long) (cx1 - cx0) + 1) * ((long) (cy1 - cy0) + 1)) > WIDE_CELLS)
			{
				wide.add(i);
				continue;
			}
			for (int cx = cx0; cx <= cx1; cx++)
			{
				for (int cy = cy0; cy <= cy1; cy++)
				{
					build.computeIfAbsent(key(cx, cy), k -> new ArrayList<>(2)).add(i);
				}
			}
		}
		final Map<Long, int[]> cells = new HashMap<>(build.size() * 2);
		build.forEach((k, v) -> cells.put(k, v.stream().mapToInt(Integer::intValue).toArray()));
		_snap = new Snap(++_lastStamp, n, seg, owners.toArray(new String[0]), cells, wide.stream().mapToInt(Integer::intValue).toArray());
	}

	/** One read: is there any wall at all. */
	static boolean any()
	{
		return _snap.count() > 0;
	}

	/** The stamp of the current snapshot (grows with every {@link #set}). */
	static int stamp()
	{
		return _snap.stamp();
	}

	/** Segments of the current snapshot that belong to the wall edit {@code id} (0 - no such wall, or it has no length). */
	static int segmentsOf(String id)
	{
		final Snap s = _snap;
		int n = 0;
		for (String o : s.owner())
		{
			if (o.equals(id))
			{
				n++;
			}
		}
		return n;
	}

	/**
	 * A cell of the A*: the point is closer than {@code clearance} (2D) to a wall segment whose height at the nearest point of the segment
	 * keeps {@code z} in its window.
	 */
	static boolean near(int wx, int wy, int z, int clearance)
	{
		final Snap s = _snap;
		if ((s.count() == 0) || (clearance <= 0))
		{
			return false;
		}
		final int cx0 = Math.floorDiv(wx - clearance, CELL);
		final int cx1 = Math.floorDiv(wx + clearance, CELL);
		final int cy0 = Math.floorDiv(wy - clearance, CELL);
		final int cy1 = Math.floorDiv(wy + clearance, CELL);
		for (int cx = cx0; cx <= cx1; cx++)
		{
			for (int cy = cy0; cy <= cy1; cy++)
			{
				final int[] list = s.cells().get(key(cx, cy));
				if (list != null)
				{
					for (int i : list)
					{
						if (nearSegment(s.seg(), i, wx, wy, z, clearance))
						{
							return true;
						}
					}
				}
			}
		}
		for (int i : s.wide())
		{
			if (nearSegment(s.seg(), i, wx, wy, z, clearance))
			{
				return true;
			}
		}
		return false;
	}

	/** A hop: the move x, y, z -> tx, ty, tz crosses a wall segment in plan, and its height at the crossing is in the wall's window. */
	static boolean crosses(int x, int y, int z, int tx, int ty, int tz)
	{
		final Snap s = _snap;
		return (s.count() > 0) && (hit(s, x, y, z, tx, ty, tz) >= 0);
	}

	/** A polyline (a road edge, a learned route): any pair of neighbouring points crosses a wall. Points without z are skipped. */
	static boolean crossesLine(int[][] pts)
	{
		return crossedBy(pts) != null;
	}

	/** Same for a list of points. */
	static boolean crossesLine(List<int[]> pts)
	{
		final Snap s = _snap;
		if ((s.count() == 0) || (pts == null))
		{
			return false;
		}
		return crossedBy(pts.toArray(new int[0][])) != null;
	}

	/** The id of the first wall edit the polyline crosses, or {@code null} (AiRouteEdits.cutByWalls counts the edges per wall). */
	static String crossedBy(int[][] pts)
	{
		final Snap s = _snap;
		if ((s.count() == 0) || (pts == null))
		{
			return null;
		}
		for (int i = 1; i < pts.length; i++)
		{
			final int[] a = pts[i - 1];
			final int[] b = pts[i];
			if ((a == null) || (b == null) || (a.length < 3) || (b.length < 3))
			{
				continue;
			}
			final int k = hit(s, a[0], a[1], a[2], b[0], b[1], b[2]);
			if (k >= 0)
			{
				return s.owner()[k];
			}
		}
		return null;
	}

	/** @return the index of a segment the move crosses, or -1 */
	private static int hit(Snap s, int x, int y, int z, int tx, int ty, int tz)
	{
		if ((x == tx) && (y == ty))
		{
			return -1;
		}
		final int cx0 = Math.floorDiv(Math.min(x, tx), CELL);
		final int cx1 = Math.floorDiv(Math.max(x, tx), CELL);
		final int cy0 = Math.floorDiv(Math.min(y, ty), CELL);
		final int cy1 = Math.floorDiv(Math.max(y, ty), CELL);
		if ((((long) (cx1 - cx0) + 1) * ((long) (cy1 - cy0) + 1)) > s.count())
		{
			// A long move over few walls: every segment once is cheaper than the cells.
			for (int i = 0; i < s.count(); i++)
			{
				if (crossSegment(s.seg(), i, x, y, z, tx, ty, tz))
				{
					return i;
				}
			}
			return -1;
		}
		for (int cx = cx0; cx <= cx1; cx++)
		{
			for (int cy = cy0; cy <= cy1; cy++)
			{
				final int[] list = s.cells().get(key(cx, cy));
				if (list != null)
				{
					for (int i : list)
					{
						if (crossSegment(s.seg(), i, x, y, z, tx, ty, tz))
						{
							return i;
						}
					}
				}
			}
		}
		for (int i : s.wide())
		{
			if (crossSegment(s.seg(), i, x, y, z, tx, ty, tz))
			{
				return i;
			}
		}
		return -1;
	}

	private static boolean nearSegment(int[] seg, int i, int wx, int wy, int z, int clearance)
	{
		final int o = i * 6;
		final double ax = seg[o];
		final double ay = seg[o + 1];
		final double dx = seg[o + 3] - ax;
		final double dy = seg[o + 4] - ay;
		final double t = Math.max(0, Math.min(1, (((wx - ax) * dx) + ((wy - ay) * dy)) / ((dx * dx) + (dy * dy))));
		final double px = ax + (t * dx);
		final double py = ay + (t * dy);
		if ((((wx - px) * (wx - px)) + ((wy - py) * (wy - py))) >= ((double) clearance * clearance))
		{
			return false;
		}
		return inWindow(z - (seg[o + 2] + (t * (seg[o + 5] - seg[o + 2]))));
	}

	/** Exact in plan (integer orientation tests); the heights at the crossing by the parameters of both segments. */
	private static boolean crossSegment(int[] seg, int i, int x, int y, int z, int tx, int ty, int tz)
	{
		final int o = i * 6;
		final int ax = seg[o];
		final int ay = seg[o + 1];
		final int az = seg[o + 2];
		final int bx = seg[o + 3];
		final int by = seg[o + 4];
		final int bz = seg[o + 5];
		final long o1 = orient(x, y, tx, ty, ax, ay);
		final long o2 = orient(x, y, tx, ty, bx, by);
		if ((o1 == 0) && (o2 == 0))
		{
			// On one line: the overlap in the move's parameter s; the height difference is linear along it, so its ends decide.
			final double rx = tx - x;
			final double ry = ty - y;
			final double rr = (rx * rx) + (ry * ry);
			final double sa = (((ax - x) * rx) + ((ay - y) * ry)) / rr;
			final double sb = (((bx - x) * rx) + ((by - y) * ry)) / rr;
			final double lo = Math.max(0, Math.min(sa, sb));
			final double hi = Math.min(1, Math.max(sa, sb));
			if (lo > hi)
			{
				return false;
			}
			final double d1 = lineDiff(x, y, z, tx, ty, tz, ax, ay, az, bx, by, bz, lo);
			final double d2 = lineDiff(x, y, z, tx, ty, tz, ax, ay, az, bx, by, bz, hi);
			return (Math.max(d1, d2) >= -BELOW) && (Math.min(d1, d2) <= ABOVE);
		}
		if ((Long.signum(o1) * Long.signum(o2)) > 0)
		{
			return false;
		}
		final long o3 = orient(ax, ay, bx, by, x, y);
		final long o4 = orient(ax, ay, bx, by, tx, ty);
		if ((Long.signum(o3) * Long.signum(o4)) > 0)
		{
			return false;
		}
		// Not parallel here (parallel lines give o1 == o2: both zero - handled above - or both of one sign).
		final double rx = tx - x;
		final double ry = ty - y;
		final double sx = bx - ax;
		final double sy = by - ay;
		final double denom = (rx * sy) - (ry * sx);
		final double qx = ax - x;
		final double qy = ay - y;
		final double s = ((qx * sy) - (qy * sx)) / denom;
		final double t = ((qx * ry) - (qy * rx)) / denom;
		final double zm = z + (s * (tz - z));
		final double zw = az + (t * (bz - az));
		return inWindow(zm - zw);
	}

	/** The height of the move minus the height of the wall at the move's parameter {@code s} (the two on one line). */
	private static double lineDiff(int x, int y, int z, int tx, int ty, int tz, int ax, int ay, int az, int bx, int by, int bz, double s)
	{
		final double px = x + (s * (tx - x));
		final double py = y + (s * (ty - y));
		final double sx = bx - ax;
		final double sy = by - ay;
		final double t = Math.max(0, Math.min(1, (((px - ax) * sx) + ((py - ay) * sy)) / ((sx * sx) + (sy * sy))));
		return (z + (s * (tz - z))) - (az + (t * (bz - az)));
	}

	private static boolean inWindow(double dz)
	{
		return (dz >= -BELOW) && (dz <= ABOVE);
	}

	/** Twice the signed area of p, q, r (exact for world coordinates: differences below 2^21, products below 2^42). */
	private static long orient(int px, int py, int qx, int qy, int rx, int ry)
	{
		return (((long) qx - px) * ((long) ry - py)) - (((long) qy - py) * ((long) rx - px));
	}

	private static long key(int cx, int cy)
	{
		return ((long) cx << 32) | (cy & 0xFFFFFFFFL);
	}
}
