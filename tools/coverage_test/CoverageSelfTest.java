package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

/**
 * CoverageTest --selftest: the pure parts on synthetic data, no geodata, no KB - road graph components, the layers of a cell, the walk and
 * the reasons on tiny fake grids (a wall, a one-way passage, dropped / entrance marks, water, a floor above, a piece too small), the
 * biggest holes, the tile bytes and their base64, the area shapes and sums, the JSON text, the key of a learned route.
 * The last line: "COVERAGE SELFTEST ALL OK (N)" or "COVERAGE SELFTEST FAILED (...)".
 */
final class CoverageSelfTest
{
	private static int _checks;
	private static final List<String> FAILS = new ArrayList<>();

	private CoverageSelfTest()
	{
	}

	static boolean run()
	{
		try
		{
			components();
			layers();
			wall();
			oneWay();
			marks();
			water();
			floor();
			tiles();
			areas();
			text();
		}
		catch (RuntimeException e)
		{
			e.printStackTrace(System.out);
			FAILS.add("exception: " + e);
		}
		if (FAILS.isEmpty() && (_checks > 0))
		{
			System.out.println("COVERAGE SELFTEST ALL OK (" + _checks + ")");
			return true;
		}
		for (String f : FAILS)
		{
			System.out.println("  FAIL " + f);
		}
		System.out.println("COVERAGE SELFTEST FAILED (" + FAILS.size() + " of " + _checks + ")");
		return false;
	}

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (!ok)
		{
			FAILS.add(what);
		}
	}

	private static void eq(long got, long want, String what)
	{
		check(got == want, what + ": got " + got + ", want " + want);
	}

	/** A fake world: w x h columns 128 apart, ground z 0 in every column plus the given upper layers {cx, cy, z}. */
	static final class FakeMesh implements CoverageEngine.Mesh
	{
		static final int DZ = 200;
		final int w;
		final int h;
		final int[] colStart;
		final int[] zs;
		final int[] colOf;
		final Set<Long> blocked = new HashSet<>();

		FakeMesh(int w, int h, int[][] upper)
		{
			this.w = w;
			this.h = h;
			final List<List<Integer>> cols = new ArrayList<>();
			for (int i = 0; i < (w * h); i++)
			{
				final List<Integer> l = new ArrayList<>();
				l.add(0);
				cols.add(l);
			}
			for (int[] u : upper)
			{
				cols.get((u[1] * w) + u[0]).add(u[2]);
			}
			int count = 0;
			for (List<Integer> l : cols)
			{
				count += l.size();
			}
			colStart = new int[(w * h) + 1];
			zs = new int[count];
			colOf = new int[count];
			int p = 0;
			for (int c = 0; c < (w * h); c++)
			{
				final List<Integer> l = cols.get(c);
				l.sort((a, b) -> Integer.compare(b, a));
				colStart[c] = p;
				for (int z : l)
				{
					zs[p] = z;
					colOf[p] = c;
					p++;
				}
			}
			colStart[w * h] = p;
		}

		int at(int cx, int cy, int z)
		{
			final int c = (cy * w) + cx;
			for (int p = colStart[c]; p < colStart[c + 1]; p++)
			{
				if (zs[p] == z)
				{
					return p;
				}
			}
			throw new IllegalArgumentException("no layer " + z + " at " + cx + "," + cy);
		}

		int at(int cx, int cy)
		{
			return at(cx, cy, 0);
		}

		void block(int p, int dir)
		{
			blocked.add((((long) p) << 2) | dir);
		}

		/** A wall between column (x, y) and (x + 1, y), both ways. */
		void wall(int x, int y)
		{
			block(at(x, y), CoverageEngine.EAST);
			block(at(x + 1, y), CoverageEngine.WEST);
		}

		/** From (x, y) east to (x + 1, y) only. */
		void oneWayEast(int x, int y)
		{
			block(at(x + 1, y), CoverageEngine.WEST);
		}

		private int nearest(int c, int z)
		{
			int best = -1;
			int bestDz = DZ + 1;
			for (int p = colStart[c]; p < colStart[c + 1]; p++)
			{
				final int dz = Math.abs(zs[p] - z);
				if (dz < bestDz)
				{
					bestDz = dz;
					best = p;
				}
			}
			return best;
		}

		@Override
		public int places()
		{
			return zs.length;
		}

		@Override
		public int neighbor(int p, int dir)
		{
			final int c = colOf[p];
			int cx = c % w;
			int cy = c / w;
			switch (dir)
			{
				case CoverageEngine.EAST:
				{
					cx++;
					break;
				}
				case CoverageEngine.WEST:
				{
					cx--;
					break;
				}
				case CoverageEngine.SOUTH:
				{
					cy++;
					break;
				}
				default:
				{
					cy--;
					break;
				}
			}
			if ((cx < 0) || (cy < 0) || (cx >= w) || (cy >= h))
			{
				return -1;
			}
			final int c2 = (cy * w) + cx;
			final int q = nearest(c2, zs[p]);
			if (q < 0)
			{
				return -1;
			}
			return nearest(c, zs[q]) == p ? q : -1;
		}

		@Override
		public boolean pass(int p, int dir)
		{
			return (neighbor(p, dir) >= 0) && !blocked.contains((((long) p) << 2) | dir);
		}

		@Override
		public int x(int p)
		{
			return (colOf[p] % w) * CoverageGrid.STEP;
		}

		@Override
		public int y(int p)
		{
			return (colOf[p] / w) * CoverageGrid.STEP;
		}

		@Override
		public int z(int p)
		{
			return zs[p];
		}

		@Override
		public int columnFirst(int p)
		{
			return colStart[colOf[p]];
		}

		@Override
		public int columnEnd(int p)
		{
			return colStart[colOf[p] + 1];
		}
	}

	/** 20 x 20, a wall between x 10 and 11 on every row (left 220 places, right 180). */
	private static FakeMesh walled()
	{
		final FakeMesh m = new FakeMesh(20, 20, new int[0][]);
		for (int y = 0; y < 20; y++)
		{
			m.wall(10, y);
		}
		return m;
	}

	private static long count(CoverageEngine e, FakeMesh m, IntPredicate what)
	{
		long n = 0;
		for (int p = 0; p < m.places(); p++)
		{
			if (what.test(p))
			{
				n++;
			}
		}
		return n;
	}

	// ---------------------------------------------------------------- checks

	private static void components()
	{
		final boolean[] present =
		{
			true,
			true,
			true,
			true,
			true,
			true,
			false
		};
		final int[] from =
		{
			0,
			1,
			3,
			4
		};
		final int[] to =
		{
			1,
			2,
			4,
			6
		};
		final int[] label = CoverageEngine.components(present, from, to);
		check(label[0] == label[2], "components: 0 and 2 joined through 1");
		check(label[0] != label[3], "components: 0 and 3 apart");
		check(label[3] == label[4], "components: 3 and 4 joined");
		eq(label[6], -1, "components: a missing node has no label");
		final int[] main = CoverageEngine.mainComponent(label);
		eq(main[1], 3, "components: main size");
		eq(main[2], 3, "components: count (0-1-2, 3-4, 5 alone)");
		check(main[0] == label[0], "components: main is the 0-1-2 component");
	}

	/** A fake cell: {nextLower, nearest} as GeoEngine answers them for these layers. */
	private static IntUnaryOperator[] cell(int... layers)
	{
		final IntUnaryOperator lower = w ->
		{
			int best = Integer.MIN_VALUE;
			for (int l : layers)
			{
				if (l == w)
				{
					return l;
				}
				if ((l < w) && (l > best))
				{
					best = l;
				}
			}
			return best == Integer.MIN_VALUE ? w : best;
		};
		final IntUnaryOperator nearest = w ->
		{
			int best = layers[0];
			for (int l : layers)
			{
				if (Math.abs(l - w) < Math.abs(best - w))
				{
					best = l;
				}
			}
			return best;
		};
		return new IntUnaryOperator[]
		{
			lower,
			nearest
		};
	}

	private static void layers()
	{
		final int[] buf = new int[8];
		IntUnaryOperator[] c = cell(500, 0, -800);
		eq(CoverageEngine.layers(c[0], c[1], buf), 3, "layers: three layers");
		check((buf[0] == 500) && (buf[1] == 0) && (buf[2] == -800), "layers: top-down order " + Arrays.toString(buf));
		c = cell(100);
		eq(CoverageEngine.layers(c[0], c[1], buf), 1, "layers: a flat cell");
		eq(buf[0], 100, "layers: the flat height");
		c = cell(10, 9);
		eq(CoverageEngine.layers(c[0], c[1], buf), 2, "layers: a layer right below another (the answer equals the height asked)");
		c = cell(300, 200, 100);
		eq(CoverageEngine.layers(c[0], c[1], new int[2]), 2, "layers: at most the buffer length");
	}

	private static void wall()
	{
		final FakeMesh m = walled();
		final CoverageEngine e = new CoverageEngine(m, false);
		e.run(new int[] { m.at(0, 0) }, 5, 16, p -> false, p -> m.x(p) <= (7 * CoverageGrid.STEP));
		eq(e.code(m.at(0, 0)), CoverageEngine.COVERED, "wall: the seed is covered");
		eq(e.code(m.at(3, 2)), CoverageEngine.COVERED, "wall: 5 links away is near");
		eq(e.code(m.at(3, 3)), CoverageEngine.NOPATH, "wall: 6 links away, a node close - NOPATH");
		eq(e.code(m.at(10, 19)), CoverageEngine.NO_GRID, "wall: linked, no node close - NO_GRID");
		eq(e.code(m.at(15, 10)), CoverageEngine.ISLAND, "wall: behind the wall - ISLAND");
		eq(count(e, m, p -> e.code(p) != CoverageEngine.NO_LAND), 400, "wall: counted places");
		eq(count(e, m, p -> (e.code(p) != CoverageEngine.NO_LAND) && e.linked(p)), 220, "wall: linked places");
		eq(count(e, m, p -> e.code(p) == CoverageEngine.COVERED), 21, "wall: near places (x + y <= 5)");
		eq(e.pieces, 2, "wall: pieces");
		final List<CoverageEngine.Hole> holes = e.holes(10);
		eq(holes.size(), 3, "wall: hole groups");
		if (holes.size() == 3)
		{
			check((holes.get(0).code() == CoverageEngine.ISLAND) && (holes.get(0).size() == 180), "wall: biggest hole ISLAND 180, got " + holes.get(0));
			check((holes.get(1).code() == CoverageEngine.NOPATH) && (holes.get(1).size() == 139), "wall: second hole NOPATH 139, got " + holes.get(1));
			check((holes.get(2).code() == CoverageEngine.NO_GRID) && (holes.get(2).size() == 60), "wall: third hole NO_GRID 60, got " + holes.get(2));
		}
		final List<CoverageEngine.Hole> top = e.holes(1);
		check((top.size() == 1) && (top.get(0).size() == 180), "wall: the top 1 keeps the biggest");
	}

	private static void oneWay()
	{
		final FakeMesh m = new FakeMesh(20, 20, new int[0][]);
		for (int y = 0; y < 20; y++)
		{
			if (y == 5)
			{
				m.oneWayEast(10, y);
			}
			else
			{
				m.wall(10, y);
			}
		}
		final CoverageEngine e = new CoverageEngine(m, false);
		e.run(new int[] { m.at(0, 0) }, 5, 16, p -> false, p -> false);
		final int far = m.at(15, 10);
		check(((e.flags(far) & CoverageEngine.FWD) != 0) && ((e.flags(far) & CoverageEngine.BWD) == 0), "one way: reached forward, not back");
		eq(e.code(far), CoverageEngine.ONEWAY, "one way: ONEWAY");
		eq(count(e, m, e::linked), 220, "one way: linked stays the left half");
		eq(e.pieces, 1, "one way: one piece (a one-way link joins)");
	}

	private static void marks()
	{
		FakeMesh m = walled();
		CoverageEngine e = new CoverageEngine(m, false);
		e.markDropped(m.at(15, 15));
		e.markEntrance(m.at(16, 16));
		e.run(new int[] { m.at(0, 0) }, 5, 16, p -> false, p -> false);
		eq(e.code(m.at(12, 3)), CoverageEngine.DROPPED, "marks: a dropped node in the piece - DROPPED (before ENTRANCE)");
		m = walled();
		e = new CoverageEngine(m, false);
		e.markEntrance(m.at(16, 16));
		e.run(new int[] { m.at(0, 0) }, 5, 16, p -> false, p -> false);
		eq(e.code(m.at(12, 3)), CoverageEngine.ENTRANCE, "marks: an entrance lands in the piece - ENTRANCE");
		m = walled();
		e = new CoverageEngine(m, false);
		e.markDropped(m.at(2, 2));
		e.run(new int[] { m.at(0, 0) }, 5, 16, p -> false, p -> false);
		eq(e.code(m.at(15, 10)), CoverageEngine.ISLAND, "marks: a mark on the linked side does not reach another piece");
	}

	private static void water()
	{
		final FakeMesh m = walled();
		final int left = m.at(3, 15);
		final int right = m.at(15, 10);
		final int seed = m.at(0, 0);
		final CoverageEngine e = new CoverageEngine(m, false);
		e.markDropped(right);
		e.run(new int[] { seed }, 5, 16, p -> (p == left) || (p == right) || (p == seed), p -> true);
		eq(e.code(left), CoverageEngine.WATER, "water: linked, not near, under water - WATER before NOPATH");
		eq(e.code(right), CoverageEngine.WATER, "water: unlinked under water - WATER before DROPPED");
		eq(e.code(seed), CoverageEngine.COVERED, "water: a near place stays covered");
		eq(e.code(m.at(3, 14)), CoverageEngine.NOPATH, "water: the dry neighbour - NOPATH");
	}

	private static void floor()
	{
		final List<int[]> upper = new ArrayList<>();
		for (int x = 2; x <= 6; x++)
		{
			for (int y = 2; y <= 6; y++)
			{
				upper.add(new int[] { x, y, 1000 });
			}
		}
		for (int x = 12; x <= 14; x++)
		{
			for (int y = 12; y <= 14; y++)
			{
				upper.add(new int[] { x, y, 1000 });
			}
		}
		final FakeMesh m = new FakeMesh(20, 20, upper.toArray(new int[0][]));
		final CoverageEngine e = new CoverageEngine(m, false);
		e.run(new int[] { m.at(0, 0) }, 100, 16, p -> false, p -> false);
		eq(e.code(m.at(4, 4)), CoverageEngine.COVERED, "floor: the ground under is covered");
		eq(e.code(m.at(4, 4, 1000)), CoverageEngine.FLOOR, "floor: the floor above - FLOOR");
		eq(e.code(m.at(13, 13, 1000)), CoverageEngine.NO_LAND, "floor: a piece of 9 places is not counted");
		eq(count(e, m, p -> e.code(p) != CoverageEngine.NO_LAND), 425, "floor: counted places (400 + 25)");
		eq(e.pieces, 3, "floor: pieces");
		eq(e.countedPieces, 2, "floor: counted pieces");
	}

	private static void tiles()
	{
		eq(CoverageEngine.tileIndex(65536 + 10, 131072 + 10, 22, 22), 0, "tiles: the north-west corner of 22_22");
		eq(CoverageEngine.tileIndex(65536 + 512, 131072, 22, 22), 1, "tiles: one tile east");
		eq(CoverageEngine.tileIndex(65536, 131072 + 512, 22, 22), 64, "tiles: one tile south");
		eq(CoverageEngine.tileIndex(65536 + 32767, 131072 + 32767, 22, 22), 4095, "tiles: the south-east corner");
		eq(CoverageEngine.tileIndex(-32768 + 600, 98304 + 1100, 19, 21), 129, "tiles: a square of negative X");
		final int codes = CoverageEngine.CODES;
		final int[] counts = new int[CoverageEngine.TILES * CoverageEngine.TILES * codes];
		counts[CoverageEngine.COVERED] = 3;
		counts[CoverageEngine.ISLAND] = 1;
		counts[codes + CoverageEngine.ISLAND] = 5;
		counts[codes + CoverageEngine.COVERED] = 1;
		counts[(2 * codes) + CoverageEngine.WATER] = 2;
		counts[(2 * codes) + CoverageEngine.NOPATH] = 2;
		final byte[][] b = CoverageEngine.tileBytes(counts);
		eq(b[0][0], CoverageEngine.COVERED, "tiles: mostly covered - 1");
		eq(b[1][0], 75, "tiles: 3 of 4 covered - 75");
		eq(b[0][1], CoverageEngine.ISLAND, "tiles: mostly ISLAND - 7");
		eq(b[1][1], 16, "tiles: 1 of 6 covered - 16 (rounded down)");
		eq(b[0][2], CoverageEngine.WATER, "tiles: a tie - the lower code");
		eq(b[1][2], 0, "tiles: none covered - 0");
		eq(b[0][65], 0, "tiles: no counted place - 0");
		eq(b[1][65] & 0xFF, 255, "tiles: no counted place - percent 255");
		final String text = CoverageEngine.base64(b[0]);
		eq(text.length(), 5464, "tiles: base64 of 4096 bytes");
		check(Arrays.equals(Base64.getDecoder().decode(text), b[0]), "tiles: base64 decodes back");
	}

	private static void areas()
	{
		final CoverageAreas.Area a = new CoverageAreas.Area("t", "owner");
		a.shapes.add(new CoverageAreas.Shape(CoverageAreas.Shape.SQUARE_BAND, 22, 22, 0, 0, -1000, 1000));
		a.shapes.add(new CoverageAreas.Shape(CoverageAreas.Shape.CIRCLE, 0, 0, 100, 0, 0, 0));
		check(a.contains(70000, 140000, 0), "areas: inside the square band");
		check(!a.contains(70000, 140000, 2000), "areas: above the band");
		check(a.contains(50, 50, 99999), "areas: the circle takes any height");
		check(!a.contains(200, 0, 0), "areas: outside the circle");
		check(a.touches(22, 22) && a.touches(20, 18) && a.touches(19, 17), "areas: squares touched");
		check(!a.touches(21, 22), "areas: a square not touched");
		final CoverageAreas.Shape rect = new CoverageAreas.Shape(CoverageAreas.Shape.RECT, 10, 10, -10, -10, -5, 5);
		check(rect.contains(0, 0, 0) && !rect.contains(0, 0, 6) && !rect.contains(11, 0, 0), "areas: a rectangle with swapped corners and a band");
		final CoverageAreas.Shape band = new CoverageAreas.Shape(CoverageAreas.Shape.CIRCLE_BAND, 0, 0, 100, 0, -300, 500);
		check(band.contains(0, 0, 0) && !band.contains(0, 0, 600) && !band.contains(150, 0, 0), "areas: a dungeon band");
		a.add(CoverageEngine.COVERED, true);
		a.add(CoverageEngine.ISLAND, false);
		a.add(CoverageEngine.NOPATH, true);
		check((a.sites == 3) && (a.linked == 2) && (a.near == 1), "areas: sums " + a.sites + "/" + a.linked + "/" + a.near);
		check((a.holes[CoverageEngine.ISLAND] == 1) && (a.holes[CoverageEngine.NOPATH] == 1), "areas: hole sums");
		check(a.pct() == 33.3, "areas: percent " + a.pct());
	}

	private static void text()
	{
		check(CoverageEngine.q("a\"b\\c\n").equals("\"a\\\"b\\\\c\\n\""), "json: escapes");
		final long[] holes = new long[CoverageEngine.CODES];
		holes[CoverageEngine.WATER] = 4;
		check(CoverageEngine.holesJson(holes).startsWith("{\"WATER\":4,\"DROPPED\":0"), "json: hole sums " + CoverageEngine.holesJson(holes));
		check(CoverageEngine.holesJson(holes).endsWith("\"NO_GRID\":0}"), "json: hole sums end with NO_GRID");
		final AiLearned.Route r = new AiLearned.Route("x", 0, 10, 20, 30, "b", "h", 123L, List.of(new int[] { 0, 0, 0 }, new int[] { 1, 1, 1 }));
		check(CoverageEdges.key(r).equals("123:10:20"), "edges: route key time:x:y, got " + CoverageEdges.key(r));
	}
}
