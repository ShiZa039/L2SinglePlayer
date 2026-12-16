package org.l2jmobius.gameserver.aibots;

import java.util.Arrays;
import java.util.List;

import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * The places of the real geodata: one probe per geodata block (8 x 8 cells = 128 x 128 world units), every layer of the probed cell
 * top-down. Dense arrays, no object per place: the column of a place, its height, a byte of walk answers (lazy: GeoEngine#canMoveToTarget
 * is asked the first time a link is walked and kept).
 * <p>
 * A column: slot * 65536 + by * 256 + bx (slot - the loaded map square, bx / by - the block within it, from its smaller X / Y). The probed
 * cell is cell 4 of the block in both axes: world = squareMin + block * 128 + 72 (GeoEngine#getWorldX: cell * 16 + 8).
 */
final class CoverageGrid implements CoverageEngine.Mesh
{
	static final int STEP = 128;
	static final int BLOCKS = 256;
	static final int COLUMNS_PER_SQUARE = BLOCKS * BLOCKS;
	/** World offset of the probed cell within its block (cell 4: 4 * 16 + 8). */
	static final int PROBE_OFFSET = 72;
	/** Cells per block side (IBlock.BLOCK_CELLS_X) and per map square side (IRegion.REGION_CELLS_X). */
	private static final int BLOCK_CELLS = 8;
	private static final int SQUARE_CELLS = 2048;
	/** A neighbour layer differs in height by at most this (world units over 128 of distance); the walk itself is asked of the geodata. */
	static final int NEIGHBOR_DZ = 384;
	/** Layers read per cell at most. */
	private static final int MAX_LAYERS = 64;
	/** Map squares: X and Y below this (GeoEngine: 32 regions per axis). */
	private static final int SQUARES = 32;

	private final GeoEngine _geo;
	private final int[][] _slotOf = new int[SQUARES][SQUARES];
	final int[] slotTx;
	final int[] slotTy;
	private int[] _colStart;
	private short[] _z;
	private int[] _col;
	private byte[] _cache;
	private int _places;
	long walkAsks;

	CoverageGrid(GeoEngine geo, List<int[]> squares)
	{
		_geo = geo;
		for (int[] row : _slotOf)
		{
			Arrays.fill(row, -1);
		}
		slotTx = new int[squares.size()];
		slotTy = new int[squares.size()];
		for (int s = 0; s < squares.size(); s++)
		{
			slotTx[s] = squares.get(s)[0];
			slotTy[s] = squares.get(s)[1];
			_slotOf[slotTx[s]][slotTy[s]] = s;
		}
	}

	int slots()
	{
		return slotTx.length;
	}

	/** @return the slot of map square (tx, ty), or -1 when it is not loaded */
	int slotOf(int tx, int ty)
	{
		return (tx < 0) || (ty < 0) || (tx >= SQUARES) || (ty >= SQUARES) ? -1 : _slotOf[tx][ty];
	}

	/** Reads every layer of every probe of the loaded squares; prints each square (time, places). */
	void scan()
	{
		final int slots = slotTx.length;
		_colStart = new int[(slots * COLUMNS_PER_SQUARE) + 1];
		short[] zs = new short[1 << 20];
		int count = 0;
		final int[] buf = new int[MAX_LAYERS];
		final long begin = System.currentTimeMillis();
		for (int s = 0; s < slots; s++)
		{
			final long t = System.currentTimeMillis();
			final int before = count;
			final int baseX = slotTx[s] * SQUARE_CELLS;
			final int baseY = slotTy[s] * SQUARE_CELLS;
			for (int by = 0; by < BLOCKS; by++)
			{
				for (int bx = 0; bx < BLOCKS; bx++)
				{
					_colStart[(s * COLUMNS_PER_SQUARE) + (by * BLOCKS) + bx] = count;
					final int gx = baseX + (bx * BLOCK_CELLS) + 4;
					final int gy = baseY + (by * BLOCK_CELLS) + 4;
					final int n = CoverageEngine.layers(w -> _geo.getNextLowerZ(gx, gy, w), w -> _geo.getNearestZ(gx, gy, w), buf);
					if ((count + n) > zs.length)
					{
						zs = Arrays.copyOf(zs, Math.max(zs.length * 2, count + n));
					}
					for (int i = 0; i < n; i++)
					{
						zs[count++] = (short) buf[i];
					}
				}
			}
			System.out.println("  scan " + slotTx[s] + "_" + slotTy[s] + " (" + (s + 1) + "/" + slots + "): " + (count - before) + " places in " + ((System.currentTimeMillis() - t) / 1000.0) + " s");
		}
		_colStart[slots * COLUMNS_PER_SQUARE] = count;
		_places = count;
		_z = Arrays.copyOf(zs, count);
		_col = new int[count];
		for (int c = 0; c < (slots * COLUMNS_PER_SQUARE); c++)
		{
			for (int p = _colStart[c]; p < _colStart[c + 1]; p++)
			{
				_col[p] = c;
			}
		}
		_cache = new byte[count];
		System.out.println("scan: " + count + " places in " + slots + " squares, " + ((System.currentTimeMillis() - begin) / 1000.0) + " s");
	}

	@Override
	public int places()
	{
		return _places;
	}

	int slotOfPlace(int p)
	{
		return _col[p] >>> 16;
	}

	@Override
	public int x(int p)
	{
		final int c = _col[p];
		return ((slotTx[c >>> 16] - 20) * CoverageEngine.SQUARE) + ((c & (BLOCKS - 1)) * STEP) + PROBE_OFFSET;
	}

	@Override
	public int y(int p)
	{
		final int c = _col[p];
		return ((slotTy[c >>> 16] - 18) * CoverageEngine.SQUARE) + (((c >>> 8) & (BLOCKS - 1)) * STEP) + PROBE_OFFSET;
	}

	@Override
	public int z(int p)
	{
		return _z[p];
	}

	@Override
	public int columnFirst(int p)
	{
		return _colStart[_col[p]];
	}

	@Override
	public int columnEnd(int p)
	{
		return _colStart[_col[p] + 1];
	}

	/** @return the column next to {@code col} in {@code dir}, or -1 (its square is not loaded) */
	private int neighborColumn(int col, int dir)
	{
		final int slot = col >>> 16;
		int bx = col & (BLOCKS - 1);
		int by = (col >>> 8) & (BLOCKS - 1);
		int tx = slotTx[slot];
		int ty = slotTy[slot];
		switch (dir)
		{
			case CoverageEngine.EAST:
			{
				bx++;
				break;
			}
			case CoverageEngine.WEST:
			{
				bx--;
				break;
			}
			case CoverageEngine.SOUTH:
			{
				by++;
				break;
			}
			default:
			{
				by--;
				break;
			}
		}
		if (bx < 0)
		{
			bx += BLOCKS;
			tx--;
		}
		else if (bx >= BLOCKS)
		{
			bx -= BLOCKS;
			tx++;
		}
		if (by < 0)
		{
			by += BLOCKS;
			ty--;
		}
		else if (by >= BLOCKS)
		{
			by -= BLOCKS;
			ty++;
		}
		final int s = slotOf(tx, ty);
		return s < 0 ? -1 : (s * COLUMNS_PER_SQUARE) + (by * BLOCKS) + bx;
	}

	/** @return the place of column {@code col} nearest in height to {@code z} within {@value #NEIGHBOR_DZ}, or -1 */
	private int nearestIn(int col, int z)
	{
		int best = -1;
		int bestDz = NEIGHBOR_DZ + 1;
		for (int p = _colStart[col]; p < _colStart[col + 1]; p++)
		{
			final int dz = Math.abs(_z[p] - z);
			if (dz < bestDz)
			{
				bestDz = dz;
				best = p;
			}
		}
		return best;
	}

	@Override
	public int neighbor(int p, int dir)
	{
		final int c = _col[p];
		final int c2 = neighborColumn(c, dir);
		if (c2 < 0)
		{
			return -1;
		}
		final int q = nearestIn(c2, _z[p]);
		if (q < 0)
		{
			return -1;
		}
		return nearestIn(c, _z[q]) == p ? q : -1;
	}

	@Override
	public boolean pass(int p, int dir)
	{
		final int known = 1 << dir;
		final int ok = 1 << (dir + 4);
		final int cached = _cache[p];
		if ((cached & known) != 0)
		{
			return (cached & ok) != 0;
		}
		final int q = neighbor(p, dir);
		boolean walk = false;
		if (q >= 0)
		{
			walkAsks++;
			walk = _geo.canMoveToTarget(x(p), y(p), _z[p], x(q), y(q), _z[q], 0);
		}
		_cache[p] = (byte) (cached | known | (walk ? ok : 0));
		return walk;
	}

	/** @return the column of a world point, or -1 (its square is not loaded) */
	int columnAt(int x, int y)
	{
		final int tx = (x >> 15) + 20;
		final int ty = (y >> 15) + 18;
		final int s = slotOf(tx, ty);
		if (s < 0)
		{
			return -1;
		}
		final int bx = (x - ((tx - 20) * CoverageEngine.SQUARE)) / STEP;
		final int by = (y - ((ty - 18) * CoverageEngine.SQUARE)) / STEP;
		return (s * COLUMNS_PER_SQUARE) + (by * BLOCKS) + bx;
	}

	/**
	 * The place a point of the data (a road node, an entrance) stands at: of its column and the 8 around it, the layers within {@code dzMax}
	 * in height, nearest first, the first the point walks to (GeoEngine#canMoveToTarget from the point to the place).
	 * @return the place, or -1
	 */
	int attach(int x, int y, int z, int dzMax)
	{
		final int center = columnAt(x, y);
		if (center < 0)
		{
			return -1;
		}
		final int[] cand = new int[9 * MAX_LAYERS];
		final double[] dist = new double[cand.length];
		int n = 0;
		final int[] cols =
		{
			center,
			neighborColumn(center, CoverageEngine.EAST),
			neighborColumn(center, CoverageEngine.WEST),
			neighborColumn(center, CoverageEngine.SOUTH),
			neighborColumn(center, CoverageEngine.NORTH),
			-1,
			-1,
			-1,
			-1
		};
		cols[5] = cols[1] < 0 ? -1 : neighborColumn(cols[1], CoverageEngine.SOUTH);
		cols[6] = cols[1] < 0 ? -1 : neighborColumn(cols[1], CoverageEngine.NORTH);
		cols[7] = cols[2] < 0 ? -1 : neighborColumn(cols[2], CoverageEngine.SOUTH);
		cols[8] = cols[2] < 0 ? -1 : neighborColumn(cols[2], CoverageEngine.NORTH);
		for (int col : cols)
		{
			if (col < 0)
			{
				continue;
			}
			for (int p = _colStart[col]; (p < _colStart[col + 1]) && (n < cand.length); p++)
			{
				final int dz = Math.abs(_z[p] - z);
				if (dz <= dzMax)
				{
					cand[n] = p;
					dist[n] = Math.hypot(x(p) - x, y(p) - y) + dz;
					n++;
				}
			}
		}
		for (int i = 0; i < n; i++)
		{
			int best = i;
			for (int j = i + 1; j < n; j++)
			{
				if (dist[j] < dist[best])
				{
					best = j;
				}
			}
			final int p = cand[best];
			cand[best] = cand[i];
			dist[best] = dist[i];
			cand[i] = p;
			if (_geo.canMoveToTarget(x, y, z, x(p), y(p), _z[p], 0))
			{
				return p;
			}
		}
		return -1;
	}
}
