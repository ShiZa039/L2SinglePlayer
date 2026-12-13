package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

/**
 * The pure part of the coverage harness (ADR-0059 decision 5): the walk over the places, the pieces, the reasons of the holes, the tile
 * bytes, the JSON text (the areas - CoverageAreas). The geodata is behind {@link Mesh} - CoverageGrid gives the real one, CoverageSelfTest a tiny fake one.
 * <p>
 * A place is one layer of one probe column. Its links are the 4 neighbours (east, west, south, north); a neighbour is the layer of the
 * next column nearest in height - only when that relation is mutual ({@link Mesh#neighbor}), so a link seen from both ends is the same
 * link. Walking a link is asked per direction ({@link Mesh#pass}).
 */
final class CoverageEngine
{
	static final int EAST = 0;
	static final int WEST = 1;
	static final int SOUTH = 2;
	static final int NORTH = 3;

	/** Reason codes of a place and of a tile byte. 0 - not counted (no land / a piece under {@link CoverageTest#MIN_PIECE} places). */
	static final int NO_LAND = 0;
	static final int COVERED = 1;
	static final int WATER = 2;
	static final int DROPPED = 3;
	static final int ENTRANCE = 4;
	static final int ONEWAY = 5;
	static final int FLOOR = 6;
	static final int ISLAND = 7;
	static final int NOPATH = 8;
	static final int NO_GRID = 9;
	static final int CODES = 10;
	/** The first hole code. */
	static final int HOLE_FIRST = WATER;
	static final String[] CODE_NAMES =
	{
		"NONE",
		"COVERED",
		"WATER",
		"DROPPED",
		"ENTRANCE",
		"ONEWAY",
		"FLOOR",
		"ISLAND",
		"NOPATH",
		"NO_GRID"
	};

	/** Place flags. */
	static final int FWD = 1;
	static final int BWD = 2;
	static final int DENOM = 4;
	static final int NEAR = 8;
	private static final int SEEN = 16;
	private static final int PIECE_DROPPED = 32;
	private static final int PIECE_ENTRANCE = 64;
	private static final int LINKED = FWD | BWD;

	/** Marks kept in the code array until the classification overwrites it. */
	private static final int MARK_DROPPED = 1;
	private static final int MARK_ENTRANCE = 2;

	/** The first height asked of a cell: above every layer (geodata heights are shorts). */
	static final int TOP_Z = Short.MAX_VALUE;

	/** Tile bytes: a tile of {@value #TILE} world units, {@value #TILES} x {@value #TILES} tiles per map square of {@value #SQUARE}. */
	static final int TILE = 512;
	static final int TILES = 64;
	static final int SQUARE = 32768;

	/** The places of the world as the harness sees them. */
	interface Mesh
	{
		int places();

		/** @return the mutual neighbour of {@code p} in {@code dir}, or -1 */
		int neighbor(int p, int dir);

		/** @return {@code true} if a character walks from {@code p} to its neighbour in {@code dir} */
		boolean pass(int p, int dir);

		int x(int p);

		int y(int p);

		int z(int p);

		/** The places of the column of {@code p}: [first, end). */
		int columnFirst(int p);

		int columnEnd(int p);
	}

	/** One hole of the report: a linked group of places with one reason. */
	record Hole(int place, int size, int code)
	{
	}

	private final Mesh _mesh;
	private final int _n;
	private final byte[] _flags;
	private final byte[] _code;
	private final int[] _queue;
	private final boolean _verbose;
	int pieces;
	int countedPieces;

	CoverageEngine(Mesh mesh, boolean verbose)
	{
		_mesh = mesh;
		_n = mesh.places();
		_flags = new byte[_n];
		_code = new byte[_n];
		_queue = new int[Math.max(1, _n)];
		_verbose = verbose;
	}

	/** A graph node of another component of the road graph stands at this place. */
	void markDropped(int p)
	{
		if (p >= 0)
		{
			_code[p] |= MARK_DROPPED;
		}
	}

	/** An NPC entrance, a Seven Signs dungeon or a teleport lands at this place. */
	void markEntrance(int p)
	{
		if (p >= 0)
		{
			_code[p] |= MARK_ENTRANCE;
		}
	}

	int flags(int p)
	{
		return _flags[p] & 0xFF;
	}

	int code(int p)
	{
		return _code[p];
	}

	boolean linked(int p)
	{
		return (_flags[p] & LINKED) == LINKED;
	}

	/**
	 * Every phase in order: reach from the seeds forward and back, the pieces (the counted ones - at least {@code minPiece} places), the
	 * near walk ({@code nearSteps} links from a seed), the pieces of the places not linked, the reasons.
	 * @param water a place under water deeper than wading
	 * @param nodeClose a node of the main component lies close to the place in a straight line
	 */
	void run(int[] seeds, int nearSteps, int minPiece, IntPredicate water, IntPredicate nodeClose)
	{
		long t = System.currentTimeMillis();
		reach(seeds, true);
		note("reach forward", t);
		t = System.currentTimeMillis();
		reach(seeds, false);
		note("reach back", t);
		t = System.currentTimeMillis();
		pieces(minPiece);
		note("pieces " + pieces + " (counted " + countedPieces + ")", t);
		t = System.currentTimeMillis();
		near(seeds, nearSteps);
		note("near walk", t);
		t = System.currentTimeMillis();
		unlinkedPieces();
		note("pieces of the unlinked places", t);
		t = System.currentTimeMillis();
		classify(water, nodeClose);
		note("reasons", t);
	}

	private void note(String phase, long since)
	{
		if (_verbose)
		{
			System.out.println("  phase " + phase + ": " + ((System.currentTimeMillis() - since) / 1000.0) + " s");
		}
	}

	private void progress(String phase, long done, long[] last)
	{
		if (_verbose && ((System.currentTimeMillis() - last[0]) > 30_000))
		{
			last[0] = System.currentTimeMillis();
			System.out.println("    " + phase + ": " + done + " of " + _n + " places");
		}
	}

	/** Forward: places a seed walks to; back: places that walk to a seed. */
	private void reach(int[] seeds, boolean forward)
	{
		final int bit = forward ? FWD : BWD;
		final long[] last =
		{
			System.currentTimeMillis()
		};
		int head = 0;
		int tail = 0;
		for (int s : seeds)
		{
			if ((s >= 0) && ((_flags[s] & bit) == 0))
			{
				_flags[s] |= bit;
				_queue[tail++] = s;
			}
		}
		while (head < tail)
		{
			final int p = _queue[head++];
			for (int d = 0; d < 4; d++)
			{
				final int q = _mesh.neighbor(p, d);
				if ((q < 0) || ((_flags[q] & bit) != 0))
				{
					continue;
				}
				if (forward ? _mesh.pass(p, d) : _mesh.pass(q, d ^ 1))
				{
					_flags[q] |= bit;
					_queue[tail++] = q;
				}
			}
			progress(forward ? "reach forward" : "reach back", head, last);
		}
	}

	/** An undirected link: walked in at least one direction. */
	private boolean joined(int p, int d, int q)
	{
		return _mesh.pass(p, d) || _mesh.pass(q, d ^ 1);
	}

	private void clearSeen()
	{
		for (int i = 0; i < _n; i++)
		{
			_flags[i] &= ~SEEN;
		}
	}

	/** Pieces over the undirected links; the places of a piece of at least {@code minPiece} places are counted (DENOM). */
	private void pieces(int minPiece)
	{
		final long[] last =
		{
			System.currentTimeMillis()
		};
		for (int start = 0; start < _n; start++)
		{
			if ((_flags[start] & SEEN) != 0)
			{
				continue;
			}
			pieces++;
			int head = 0;
			int tail = 0;
			_flags[start] |= SEEN;
			_queue[tail++] = start;
			while (head < tail)
			{
				final int p = _queue[head++];
				for (int d = 0; d < 4; d++)
				{
					final int q = _mesh.neighbor(p, d);
					if ((q >= 0) && ((_flags[q] & SEEN) == 0) && joined(p, d, q))
					{
						_flags[q] |= SEEN;
						_queue[tail++] = q;
					}
				}
			}
			if (tail >= minPiece)
			{
				countedPieces++;
				for (int i = 0; i < tail; i++)
				{
					_flags[_queue[i]] |= DENOM;
				}
			}
			progress("pieces", start, last);
		}
		clearSeen();
	}

	/** Walk from the seeds forward up to {@code steps} links; a linked place reached is NEAR. */
	private void near(int[] seeds, int steps)
	{
		int head = 0;
		int tail = 0;
		for (int s : seeds)
		{
			if ((s >= 0) && ((_flags[s] & SEEN) == 0))
			{
				_flags[s] |= SEEN;
				_queue[tail++] = s;
			}
		}
		int depth = 0;
		int levelEnd = tail;
		while (head < tail)
		{
			if (head == levelEnd)
			{
				depth++;
				levelEnd = tail;
			}
			final int p = _queue[head++];
			if (linked(p))
			{
				_flags[p] |= NEAR;
			}
			if (depth >= steps)
			{
				continue;
			}
			for (int d = 0; d < 4; d++)
			{
				final int q = _mesh.neighbor(p, d);
				if ((q >= 0) && ((_flags[q] & SEEN) == 0) && _mesh.pass(p, d))
				{
					_flags[q] |= SEEN;
					_queue[tail++] = q;
				}
			}
		}
		clearSeen();
	}

	/** Pieces of the places not linked (links between two unlinked places only): a dropped node or an entrance marks the whole piece. */
	private void unlinkedPieces()
	{
		for (int start = 0; start < _n; start++)
		{
			if (((_flags[start] & SEEN) != 0) || linked(start))
			{
				continue;
			}
			int head = 0;
			int tail = 0;
			_flags[start] |= SEEN;
			_queue[tail++] = start;
			int marks = 0;
			while (head < tail)
			{
				final int p = _queue[head++];
				marks |= _code[p];
				for (int d = 0; d < 4; d++)
				{
					final int q = _mesh.neighbor(p, d);
					if ((q >= 0) && ((_flags[q] & SEEN) == 0) && !linked(q) && joined(p, d, q))
					{
						_flags[q] |= SEEN;
						_queue[tail++] = q;
					}
				}
			}
			final int pieceBits = ((marks & MARK_DROPPED) != 0 ? PIECE_DROPPED : 0) | ((marks & MARK_ENTRANCE) != 0 ? PIECE_ENTRANCE : 0);
			if (pieceBits != 0)
			{
				for (int i = 0; i < tail; i++)
				{
					_flags[_queue[i]] |= pieceBits;
				}
			}
		}
		clearSeen();
	}

	/** The code of every place: 0 not counted, COVERED, else the first hole reason that fits (ADR-0059 decision 5 order). */
	private void classify(IntPredicate water, IntPredicate nodeClose)
	{
		for (int p = 0; p < _n; p++)
		{
			final int f = _flags[p] & 0xFF;
			final int code;
			if ((f & DENOM) == 0)
			{
				code = NO_LAND;
			}
			else if ((f & NEAR) != 0)
			{
				code = COVERED;
			}
			else if (water.test(p))
			{
				code = WATER;
			}
			else if ((f & LINKED) != LINKED)
			{
				if ((f & PIECE_DROPPED) != 0)
				{
					code = DROPPED;
				}
				else if ((f & PIECE_ENTRANCE) != 0)
				{
					code = ENTRANCE;
				}
				else if ((f & LINKED) != 0)
				{
					code = ONEWAY; // reached one way only
				}
				else if (coveredFloor(p))
				{
					code = FLOOR;
				}
				else
				{
					code = ISLAND;
				}
			}
			else
			{
				code = nodeClose.test(p) ? NOPATH : NO_GRID;
			}
			_code[p] = (byte) code;
		}
	}

	/** Another layer of the same column is covered. */
	private boolean coveredFloor(int p)
	{
		final int end = _mesh.columnEnd(p);
		for (int i = _mesh.columnFirst(p); i < end; i++)
		{
			if ((i != p) && ((_flags[i] & NEAR) != 0))
			{
				return true;
			}
		}
		return false;
	}

	/** The biggest holes: groups of hole places of one reason over undirected links, at most {@code max}, biggest first. */
	List<Hole> holes(int max)
	{
		final PriorityQueue<Hole> best = new PriorityQueue<>((a, b) -> Integer.compare(a.size(), b.size()));
		for (int start = 0; start < _n; start++)
		{
			final int code = _code[start];
			if ((code < HOLE_FIRST) || ((_flags[start] & SEEN) != 0))
			{
				continue;
			}
			int head = 0;
			int tail = 0;
			_flags[start] |= SEEN;
			_queue[tail++] = start;
			while (head < tail)
			{
				final int p = _queue[head++];
				for (int d = 0; d < 4; d++)
				{
					final int q = _mesh.neighbor(p, d);
					if ((q >= 0) && (_code[q] == code) && ((_flags[q] & SEEN) == 0) && joined(p, d, q))
					{
						_flags[q] |= SEEN;
						_queue[tail++] = q;
					}
				}
			}
			if (best.size() < max)
			{
				best.add(new Hole(start, tail, code));
			}
			else if ((max > 0) && (best.peek().size() < tail))
			{
				best.poll();
				best.add(new Hole(start, tail, code));
			}
		}
		clearSeen();
		final List<Hole> out = new ArrayList<>(best);
		out.sort((a, b) -> b.size() != a.size() ? Integer.compare(b.size(), a.size()) : Integer.compare(a.place(), b.place()));
		return out;
	}

	// ---------------------------------------------------------------- layers of a cell

	/**
	 * The layers of one geodata cell top-down. {@code nextLower} is GeoEngine#getNextLowerZ: the highest layer at or below the height asked,
	 * or the height asked itself when there is none - a real layer exactly at the height asked is told from "none" by {@code nearest}
	 * (GeoEngine#getNearestZ) answering that same height.
	 * @return the number of layers written into {@code out} (at most its length)
	 */
	static int layers(IntUnaryOperator nextLower, IntUnaryOperator nearest, int[] out)
	{
		int count = 0;
		int z = nextLower.applyAsInt(TOP_Z);
		if ((z == TOP_Z) && (nearest.applyAsInt(TOP_Z) != TOP_Z))
		{
			return 0;
		}
		out[count++] = z;
		while (count < out.length)
		{
			final int q = z - 1;
			final int next = nextLower.applyAsInt(q);
			if ((next == q) && (nearest.applyAsInt(q) != q))
			{
				break;
			}
			out[count++] = next;
			z = next;
		}
		return count;
	}

	// ---------------------------------------------------------------- road graph components

	/**
	 * Components of the road graph, edges taken without direction.
	 * @param present the node exists (the node array of AiRoutes may have gaps)
	 * @return the component label (its root node) of every node; -1 for a missing node
	 */
	static int[] components(boolean[] present, int[] from, int[] to)
	{
		final int n = present.length;
		final int[] parent = new int[n];
		for (int i = 0; i < n; i++)
		{
			parent[i] = i;
		}
		for (int i = 0; i < from.length; i++)
		{
			final int a = from[i];
			final int b = to[i];
			if ((a < 0) || (b < 0) || (a >= n) || (b >= n) || !present[a] || !present[b])
			{
				continue;
			}
			final int ra = root(parent, a);
			final int rb = root(parent, b);
			if (ra != rb)
			{
				parent[ra] = rb;
			}
		}
		final int[] label = new int[n];
		for (int i = 0; i < n; i++)
		{
			label[i] = present[i] ? root(parent, i) : -1;
		}
		return label;
	}

	private static int root(int[] parent, int i)
	{
		int r = i;
		while (parent[r] != r)
		{
			r = parent[r];
		}
		int c = i;
		while (parent[c] != r)
		{
			final int next = parent[c];
			parent[c] = r;
			c = next;
		}
		return r;
	}

	/** @return {main label, nodes in it, number of components} of a label array of {@link #components} */
	static int[] mainComponent(int[] label)
	{
		final int[] size = new int[label.length];
		int components = 0;
		int main = -1;
		for (int l : label)
		{
			if (l < 0)
			{
				continue;
			}
			if (size[l]++ == 0)
			{
				components++;
			}
			if ((main < 0) || (size[l] > size[main]) || ((size[l] == size[main]) && (l < main)))
			{
				main = l;
			}
		}
		return new int[]
		{
			main,
			main < 0 ? 0 : size[main],
			components
		};
	}

	// ---------------------------------------------------------------- tile bytes

	/**
	 * The tile of a point within its map square (tx, ty): column = (x - squareMinX) / 512 from west to east, row = (y - squareMinY) / 512
	 * from the smaller world Y (north on the game map) to the bigger; byte index = row * 64 + column.
	 */
	static int tileIndex(int x, int y, int tx, int ty)
	{
		final int col = (x - ((tx - 20) * SQUARE)) / TILE;
		final int row = (y - ((ty - 18) * SQUARE)) / TILE;
		return (Math.min(TILES - 1, Math.max(0, row)) * TILES) + Math.min(TILES - 1, Math.max(0, col));
	}

	/**
	 * Tile bytes of one map square from the counts ({@code counts[tile * CODES + code]}, codes 1..9): the reason byte - 0 no counted place,
	 * else the code with the most places (covered = 1; a tie - the lower code); the percent byte - covered places * 100 / counted places,
	 * rounded down, 255 - no counted place.
	 * @return {reason bytes, percent bytes}, 4096 each
	 */
	static byte[][] tileBytes(int[] counts)
	{
		final byte[] cls = new byte[TILES * TILES];
		final byte[] pct = new byte[TILES * TILES];
		for (int i = 0; i < (TILES * TILES); i++)
		{
			int sites = 0;
			int best = 0;
			for (int c = COVERED; c < CODES; c++)
			{
				final int v = counts[(i * CODES) + c];
				sites += v;
				if ((v > 0) && ((best == 0) || (v > counts[(i * CODES) + best])))
				{
					best = c;
				}
			}
			if (sites == 0)
			{
				cls[i] = 0;
				pct[i] = (byte) 255;
			}
			else
			{
				cls[i] = (byte) best;
				pct[i] = (byte) ((counts[(i * CODES) + COVERED] * 100L) / sites);
			}
		}
		return new byte[][]
		{
			cls,
			pct
		};
	}

	static String base64(byte[] bytes)
	{
		return Base64.getEncoder().encodeToString(bytes);
	}

	// ---------------------------------------------------------------- JSON text

	static String q(String s)
	{
		final StringBuilder sb = new StringBuilder(s.length() + 2);
		sb.append('"');
		for (int i = 0; i < s.length(); i++)
		{
			final char c = s.charAt(i);
			switch (c)
			{
				case '"':
				{
					sb.append("\\\"");
					break;
				}
				case '\\':
				{
					sb.append("\\\\");
					break;
				}
				case '\n':
				{
					sb.append("\\n");
					break;
				}
				case '\r':
				{
					sb.append("\\r");
					break;
				}
				case '\t':
				{
					sb.append("\\t");
					break;
				}
				default:
				{
					if (c < 0x20)
					{
						sb.append(String.format("\\u%04x", (int) c));
					}
					else
					{
						sb.append(c);
					}
				}
			}
		}
		return sb.append('"').toString();
	}

	/** {"WATER":n,...} of the hole codes. */
	static String holesJson(long[] holes)
	{
		final StringBuilder sb = new StringBuilder("{");
		for (int c = HOLE_FIRST; c < CODES; c++)
		{
			sb.append(c > HOLE_FIRST ? "," : "").append(q(CODE_NAMES[c])).append(':').append(holes[c]);
		}
		return sb.append('}').toString();
	}
}
