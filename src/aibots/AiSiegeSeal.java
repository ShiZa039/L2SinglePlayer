/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 27.11e (user 27.11 12:11 with screenshots: "they still cannot go up the small stairs to the place of the cast - they stand under
 * the dais; kill the defenders there, go up and cast"): where on the artifact's dais the leader can really stand, by the server's
 * geodata. Logic file: one search over the cells round the artifact.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.geodata.Cell;

/**
 * The seal spots of a castle (ARCHITECTURE 18zp). Gludio 27.11 (the geodata of 19_21 read cell by cell): the artifact stands on a strip
 * at its own height behind a railing; the way up is a stair 3 cells wide (two passes of one cell) from the room's floor (z -2576) to a
 * round top (z -2448); only the round top is within the core's rule (within 200, not below the artifact, at most 45 above) - 32 cells
 * 105-200 from it. The old ring of points round the artifact took the strip behind the railing: no way there, the leader stood under the
 * dais.
 * <p>
 * How: a search over the geodata cells (the moves the game allows: the cell's NSWE flag, at most {@value #CLIMB} up, at most
 * {@value #DROP} down) from a point of the floor before the artifact, within {@code box} of it; every reached cell the core's rule
 * accepts is a seal spot; the best first (nearest the artifact, not at an edge), at least {@value #SPACING} apart (several leaders). The
 * <b>foot of the stairs</b>: on the way from the floor to the best spot, the lowest cell near the climb - the place the leader's escort
 * blocks.
 */
final class AiSiegeSeal
{
	/** The geodata the search reads (the server's GeoEngine, or a test's region file). */
	interface Geo
	{
		boolean has(int gx, int gy);

		int nearestZ(int gx, int gy, int z);

		/** The cell's NSWE flag {@code dir} at that height (a move out of the cell that way is allowed). */
		boolean can(int gx, int gy, int z, int dir);

		int geoX(int x);

		int geoY(int y);

		int worldX(int gx);

		int worldY(int gy);
	}

	/** The result: the spots best first, the foot of the stairs (null - one floor), the cells reached, a note for the log. */
	record Result(List<AiSiegePlan.Pt> spots, AiSiegePlan.Pt foot, int reached, String note)
	{
	}

	static final int EAST = 1;
	static final int WEST = 2;
	static final int SOUTH = 4;
	static final int NORTH = 8;
	/** One cell may rise this much (GeoEngine's move check). */
	static final int CLIMB = 40;
	static final int DROP = 400;
	/** The core takes 200 (3D, with the collision radii); a margin for the leader's own collision and a step. */
	static final int RANGE = 185;
	/** The core takes 45 above the artifact. */
	static final int ABOVE = 42;
	static final int SPACING = 28;
	static final int MAX_SPOTS = 8;
	private static final int MAX_STATES = 200_000;

	private AiSiegeSeal()
	{
	}

	/** The server's geodata. */
	static final Geo SERVER = new Geo()
	{
		@Override
		public boolean has(int gx, int gy)
		{
			return GeoEngine.getInstance().hasGeoPos(gx, gy);
		}

		@Override
		public int nearestZ(int gx, int gy, int z)
		{
			return GeoEngine.getInstance().getNearestZ(gx, gy, z);
		}

		@Override
		public boolean can(int gx, int gy, int z, int dir)
		{
			final byte flag = dir == EAST ? Cell.NSWE_EAST : dir == WEST ? Cell.NSWE_WEST : dir == SOUTH ? Cell.NSWE_SOUTH : Cell.NSWE_NORTH;
			return GeoEngine.getInstance().checkNearestNswe(gx, gy, z, flag);
		}

		@Override
		public int geoX(int x)
		{
			return GeoEngine.getGeoX(x);
		}

		@Override
		public int geoY(int y)
		{
			return GeoEngine.getGeoY(y);
		}

		@Override
		public int worldX(int gx)
		{
			return GeoEngine.getWorldX(gx);
		}

		@Override
		public int worldY(int gy)
		{
			return GeoEngine.getWorldY(gy);
		}
	};

	private static long key(int gx, int gy, int z)
	{
		return ((long) (gx & 0xFFFF) << 32) | ((long) (gy & 0xFFFF) << 16) | ((z + 32768) & 0xFFFF);
	}

	private static int kx(long k)
	{
		return (int) ((k >>> 32) & 0xFFFF);
	}

	private static int ky(long k)
	{
		return (int) ((k >>> 16) & 0xFFFF);
	}

	private static int kz(long k)
	{
		return (int) (k & 0xFFFF) - 32768;
	}

	/**
	 * The seal spots reachable from {@code from} (a point on a floor before the artifact).
	 * @param box how far round the artifact the search goes (the start must be inside)
	 */
	static Result find(Geo g, AiSiegePlan.Pt art, AiSiegePlan.Pt from, int box)
	{
		final int ax = g.geoX(art.x());
		final int ay = g.geoY(art.y());
		final int cells = Math.max(8, box / 16);
		final int sx = g.geoX(from.x());
		final int sy = g.geoY(from.y());
		if ((Math.abs(sx - ax) > cells) || (Math.abs(sy - ay) > cells))
		{
			return new Result(List.of(), null, 0, "старт поиска дальше " + box + " от артефакта");
		}
		if (!g.has(sx, sy))
		{
			return new Result(List.of(), null, 0, "нет геодаты у старта");
		}
		final long start = key(sx, sy, g.nearestZ(sx, sy, from.z()));
		final Map<Long, Long> parent = new HashMap<>();
		parent.put(start, -1L);
		final ArrayDeque<Long> open = new ArrayDeque<>();
		open.add(start);
		final int[][] dirs =
		{
			{
				0,
				-1,
				NORTH
			},
			{
				0,
				1,
				SOUTH
			},
			{
				1,
				0,
				EAST
			},
			{
				-1,
				0,
				WEST
			}
		};
		while (!open.isEmpty() && (parent.size() < MAX_STATES))
		{
			final long cur = open.poll();
			final int cx = kx(cur);
			final int cy = ky(cur);
			final int cz = kz(cur);
			for (int[] d : dirs)
			{
				if (!g.can(cx, cy, cz, d[2]))
				{
					continue;
				}
				final int nx = cx + d[0];
				final int ny = cy + d[1];
				if ((Math.abs(nx - ax) > cells) || (Math.abs(ny - ay) > cells) || !g.has(nx, ny))
				{
					continue;
				}
				final int nz = g.nearestZ(nx, ny, cz);
				if (((nz - cz) > CLIMB) || ((cz - nz) > DROP))
				{
					continue;
				}
				final long k = key(nx, ny, nz);
				if (!parent.containsKey(k))
				{
					parent.put(k, cur);
					open.add(k);
				}
			}
		}
		// Every reached cell the core's rule accepts.
		final List<long[]> cand = new ArrayList<>(); // {key, score}
		for (long k : parent.keySet())
		{
			final int z = kz(k);
			if ((z < art.z()) || ((z - art.z()) > ABOVE))
			{
				continue;
			}
			final int x = g.worldX(kx(k));
			final int y = g.worldY(ky(k));
			final double d3 = Math.sqrt(Math.pow(x - art.x(), 2) + Math.pow(y - art.y(), 2) + Math.pow(z - art.z(), 2));
			if (d3 > RANGE)
			{
				continue;
			}
			// An edge cell (a neighbour on this floor not reached - a railing, a drop) costs more: the leader stands off the rail.
			int edge = 0;
			for (int[] d : dirs)
			{
				boolean found = false;
				for (int dz = -16; dz <= 16; dz += 4)
				{
					if (parent.containsKey(key(kx(k) + d[0], ky(k) + d[1], z + dz)))
					{
						found = true;
						break;
					}
				}
				edge += found ? 0 : 1;
			}
			cand.add(new long[]
			{
				k,
				Math.round(d3 + (edge * 20))
			});
		}
		cand.sort((a, b) -> Long.compare(a[1], b[1]));
		final List<AiSiegePlan.Pt> spots = new ArrayList<>();
		for (long[] c : cand)
		{
			final AiSiegePlan.Pt p = new AiSiegePlan.Pt(g.worldX(kx(c[0])), g.worldY(ky(c[0])), kz(c[0]));
			boolean far = true;
			for (AiSiegePlan.Pt o : spots)
			{
				if (Math.hypot(o.x() - p.x(), o.y() - p.y()) < SPACING)
				{
					far = false;
					break;
				}
			}
			if (far)
			{
				spots.add(p);
				if (spots.size() >= MAX_SPOTS)
				{
					break;
				}
			}
		}
		if (spots.isEmpty())
		{
			return new Result(List.of(), null, parent.size(), "ни одной клетки печати не достать (" + parent.size() + " клеток пройдено)");
		}
		// The way to the best spot, back to the start: the foot = the first cell near the lowest point of the last stretch.
		final AiSiegePlan.Pt best = spots.get(0);
		long k = -1;
		for (long[] c : cand)
		{
			if ((g.worldX(kx(c[0])) == best.x()) && (g.worldY(ky(c[0])) == best.y()) && (kz(c[0]) == best.z()))
			{
				k = c[0];
				break;
			}
		}
		final List<Long> path = new ArrayList<>();
		while (k != -1)
		{
			path.add(k);
			k = parent.getOrDefault(k, -1L);
		}
		AiSiegePlan.Pt foot = null;
		int zmin = Integer.MAX_VALUE;
		for (int i = 0; (i < path.size()) && (i < 48); i++)
		{
			zmin = Math.min(zmin, kz(path.get(i)));
		}
		if ((best.z() - zmin) >= 60)
		{
			for (int i = 0; (i < path.size()) && (i < 48); i++)
			{
				final long c = path.get(i);
				if (kz(c) <= (zmin + 8))
				{
					foot = new AiSiegePlan.Pt(g.worldX(kx(c)), g.worldY(ky(c)), kz(c));
					break;
				}
			}
		}
		return new Result(spots, foot, parent.size(), spots.size() + " точк(и) печати из " + cand.size() + " клеток, путь " + path.size() + " клеток" + (foot == null ? ", один этаж" : ", подножие лестницы " + foot));
	}

	/**
	 * The start of the search on a plan's line: from its end back, the first point 250-800 from the artifact (the floor before it); else
	 * 400 out along the line's last direction on the ground below the artifact.
	 */
	static AiSiegePlan.Pt startOn(List<int[]> line, AiSiegePlan.Pt art)
	{
		if (line != null)
		{
			for (int i = line.size() - 1; i >= 0; i--)
			{
				final int[] p = line.get(i);
				final double d = Math.hypot(p[0] - art.x(), p[1] - art.y());
				if ((d >= 250) && (d <= 800))
				{
					return new AiSiegePlan.Pt(p[0], p[1], p[2]);
				}
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- Core 27.11h: where a melee hits a gate leaf from

	/**
	 * A door's box: its position (the server measures the distance to a door from it - for a gate leaf a corner, the hinge: Doors.xml
	 * {@code pos}), the four nodes, its bottom.
	 */
	record DoorBox(int px, int py, int[] nx, int[] ny, int bottom)
	{
	}

	/** Spots of one leaf at least this far apart - one geodata cell (Gludio 27.11g: the west hinge sits in the arch, 3 cells reach it). */
	static final int HIT_SPACING = 16;
	/** A spot stands off the leaf's face at least this much (not inside the door's box). */
	static final int HIT_OFF_FACE = 12;

	/**
	 * Core 27.11h (the test of 27.11 17:59: 35 attackers at the outer gate of Gludio three minutes in "attack" - not one hit; the core
	 * takes the door's distance from its position, the leaf's corner at the wall, and reaches it with the weapon's range + both collision
	 * radii (a melee ~65); the bots stood 100-115 off in the middle of the leaf, and the core does not walk anybody into a door): the cells
	 * a melee hits this leaf from - reached from {@code from} (the gate's out post) by the geodata's moves, on the outer side (the side of
	 * {@code from}) off the face, within {@code reach} of the position; nearest first, {@value #HIT_SPACING} apart, at most {@code max}.
	 * A wall (its position is the box's centre, deep inside the stone) - none: a melee never reaches it (and only siege machines hurt a
	 * wall anyway).
	 */
	static List<AiSiegePlan.Pt> hitSpots(Geo g, DoorBox d, AiSiegePlan.Pt from, int reach, int max)
	{
		double cx = 0;
		double cy = 0;
		for (int i = 0; i < 4; i++)
		{
			cx += d.nx()[i] / 4.0;
			cy += d.ny()[i] / 4.0;
		}
		double ux = cx - d.px();
		double uy = cy - d.py();
		final double ul = Math.hypot(ux, uy);
		if (ul < 10)
		{
			return List.of(); // The position is the centre: a wall.
		}
		ux /= ul;
		uy /= ul;
		double nx = -uy;
		double ny = ux;
		if ((((from.x() - cx) * nx) + ((from.y() - cy) * ny)) < 0)
		{
			nx = -nx;
			ny = -ny;
		}
		double half = 0; // The face: the farthest node on the outer side.
		for (int i = 0; i < 4; i++)
		{
			half = Math.max(half, ((d.nx()[i] - d.px()) * nx) + ((d.ny()[i] - d.py()) * ny));
		}
		final int px = g.geoX(d.px());
		final int py = g.geoY(d.py());
		final int sx = g.geoX(from.x());
		final int sy = g.geoY(from.y());
		final int cells = Math.max(Math.abs(sx - px), Math.abs(sy - py)) + 8;
		if ((cells > 80) || !g.has(sx, sy))
		{
			return List.of();
		}
		final long start = key(sx, sy, g.nearestZ(sx, sy, from.z()));
		final Map<Long, Long> seen = new HashMap<>();
		seen.put(start, -1L);
		final ArrayDeque<Long> open = new ArrayDeque<>();
		open.add(start);
		final int[][] dirs =
		{
			{
				0,
				-1,
				NORTH
			},
			{
				0,
				1,
				SOUTH
			},
			{
				1,
				0,
				EAST
			},
			{
				-1,
				0,
				WEST
			}
		};
		final double faceOff = half + HIT_OFF_FACE;
		while (!open.isEmpty() && (seen.size() < 40_000))
		{
			final long cur = open.poll();
			final int cx0 = kx(cur);
			final int cy0 = ky(cur);
			final int cz = kz(cur);
			for (int[] dd : dirs)
			{
				if (!g.can(cx0, cy0, cz, dd[2]))
				{
					continue;
				}
				final int gx = cx0 + dd[0];
				final int gy = cy0 + dd[1];
				if ((Math.abs(gx - px) > cells) || (Math.abs(gy - py) > cells) || !g.has(gx, gy))
				{
					continue;
				}
				final int gz = g.nearestZ(gx, gy, cz);
				if (((gz - cz) > CLIMB) || ((cz - gz) > 100))
				{
					continue;
				}
				// Never through the door: the cells on its face or behind it are not walked (the door is not in the geodata).
				final int wx = g.worldX(gx);
				final int wy = g.worldY(gy);
				if ((((wx - d.px()) * nx) + ((wy - d.py()) * ny)) < (half + 4))
				{
					final double along = ((wx - d.px()) * ux) + ((wy - d.py()) * uy);
					if ((along > -24) && (along < (ul * 2) + 24))
					{
						continue;
					}
				}
				final long k = key(gx, gy, gz);
				if (!seen.containsKey(k))
				{
					seen.put(k, cur);
					open.add(k);
				}
			}
		}
		final List<long[]> cand = new ArrayList<>(); // {key, distance x10}
		for (long k : seen.keySet())
		{
			final int wx = g.worldX(kx(k));
			final int wy = g.worldY(ky(k));
			final double dist = Math.hypot(wx - d.px(), wy - d.py());
			if ((dist > reach) || ((((wx - d.px()) * nx) + ((wy - d.py()) * ny)) < faceOff) || (Math.abs(kz(k) - from.z()) > 150))
			{
				continue;
			}
			cand.add(new long[]
			{
				k,
				Math.round(dist * 10)
			});
		}
		cand.sort((a, b) -> Long.compare(a[1], b[1]));
		final List<AiSiegePlan.Pt> spots = new ArrayList<>();
		for (long[] c : cand)
		{
			final AiSiegePlan.Pt p = new AiSiegePlan.Pt(g.worldX(kx(c[0])), g.worldY(ky(c[0])), kz(c[0]));
			boolean far = true;
			for (AiSiegePlan.Pt o : spots)
			{
				if (Math.hypot(o.x() - p.x(), o.y() - p.y()) < HIT_SPACING)
				{
					far = false;
					break;
				}
			}
			if (far)
			{
				spots.add(p);
				if (spots.size() >= max)
				{
					break;
				}
			}
		}
		return spots;
	}
}
