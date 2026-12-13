/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0059 (owner quiz 13.12): "potential junk" among the learned routes - a mark for the map editor's filter, computed, never stored.
 * No Mobius core API here: the module's data classes only. Family of AiLearned: outside it only AiLearned.* is called.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-0059: why a learned route may be junk ({@link #why}) and how many are ({@link #counts}). The routes are read only through
 * {@link AiLearned#routes()} (a copy), the wall through {@link AiLearned#throughWall}; no lock of AiLearned is taken here, nothing is
 * changed or written. The road nodes near the ends are found on a grid of {@value #JUNK_NODE_NEAR} built once per road graph.
 */
final class AiLearnedJunk
{
	/** ADR-0059: a route of at most this many points ... */
	static final int JUNK_POINTS = 3;
	/** ... or shorter than this (game units) is potential junk ({@code SHORT}). */
	static final int JUNK_LENGTH = 800;
	/** ADR-0059: both ends this close (game units) to the two nodes of one road edge - potential junk ({@code ON_GRAPH}). */
	static final int JUNK_NODE_NEAR = 300;

	/** The road nodes on a grid of {@value #JUNK_NODE_NEAR} cells and the node pairs joined by an edge, of one graph (its nodes array). */
	private record GraphIndex(AiRoutes.Node[] nodes, Map<Long, List<AiRoutes.Node>> grid, Set<Long> pairs)
	{
	}

	private static volatile GraphIndex _index;

	private AiLearnedJunk()
	{
	}

	/**
	 * Why the route may be junk, the first that fits: {@code SHORT} - at most {@value #JUNK_POINTS} points or shorter than
	 * {@value #JUNK_LENGTH}; {@code ON_GRAPH} - both ends within {@value #JUNK_NODE_NEAR} of the two nodes of one road edge; {@code WALL} -
	 * a walked leg (between teleport jumps) crosses a wall of the user. Only a mark for the editor's filter - nothing is removed.
	 * @return the reason, or "" (a useful route)
	 */
	static String why(AiLearned.Route r)
	{
		final List<int[]> pts = r.pts();
		if ((pts.size() <= JUNK_POINTS) || (AiLearned.length(pts) < JUNK_LENGTH))
		{
			return "SHORT";
		}
		if (onGraph(pts.get(0), pts.get(pts.size() - 1)))
		{
			return "ON_GRAPH";
		}
		return AiWalls.any() && AiLearned.throughWall(r) ? "WALL" : "";
	}

	/** @return {"total": routes, "junk": potential junk, "SHORT": n, "ON_GRAPH": n, "WALL": n} (the reasons do not overlap) */
	static Map<String, Integer> counts()
	{
		final Map<String, Integer> out = new LinkedHashMap<>();
		for (String k : List.of("total", "junk", "SHORT", "ON_GRAPH", "WALL"))
		{
			out.put(k, 0);
		}
		for (AiLearned.Route r : AiLearned.routes())
		{
			out.merge("total", 1, Integer::sum);
			final String why = why(r);
			if (!why.isEmpty())
			{
				out.merge("junk", 1, Integer::sum);
				out.merge(why, 1, Integer::sum);
			}
		}
		return out;
	}

	/** @return {@code true} if a and b are within {@value #JUNK_NODE_NEAR} of two different nodes joined by a road edge */
	private static boolean onGraph(int[] a, int[] b)
	{
		final GraphIndex index = index();
		for (AiRoutes.Node na : nodesNear(index, a))
		{
			for (AiRoutes.Node nb : nodesNear(index, b))
			{
				if ((na.id() != nb.id()) && index.pairs().contains(pair(na.id(), nb.id())))
				{
					return true;
				}
			}
		}
		return false;
	}

	private static GraphIndex index()
	{
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		final GraphIndex known = _index;
		if ((known != null) && (known.nodes() == nodes))
		{
			return known;
		}
		final Map<Long, List<AiRoutes.Node>> grid = new HashMap<>();
		for (AiRoutes.Node n : nodes)
		{
			if (n != null)
			{
				grid.computeIfAbsent(cell(Math.floorDiv(n.x(), JUNK_NODE_NEAR), Math.floorDiv(n.y(), JUNK_NODE_NEAR)), k -> new ArrayList<>()).add(n);
			}
		}
		final Set<Long> pairs = new HashSet<>();
		for (AiRoutes.Edge e : AiRoutes.allEdges())
		{
			pairs.add(pair(e.from(), e.to()));
		}
		final GraphIndex made = new GraphIndex(nodes, grid, pairs);
		_index = made;
		return made;
	}

	private static List<AiRoutes.Node> nodesNear(GraphIndex index, int[] p)
	{
		final List<AiRoutes.Node> out = new ArrayList<>();
		final int cx = Math.floorDiv(p[0], JUNK_NODE_NEAR);
		final int cy = Math.floorDiv(p[1], JUNK_NODE_NEAR);
		for (int dx = -1; dx <= 1; dx++)
		{
			for (int dy = -1; dy <= 1; dy++)
			{
				for (AiRoutes.Node n : index.grid().getOrDefault(cell(cx + dx, cy + dy), List.of()))
				{
					if (Math.hypot(n.x() - p[0], n.y() - p[1]) < JUNK_NODE_NEAR)
					{
						out.add(n);
					}
				}
			}
		}
		return out;
	}

	private static long cell(int cx, int cy)
	{
		return ((long) cx << 32) ^ (cy & 0xffffffffL);
	}

	/** An edge joins its two nodes whichever way it runs. */
	private static long pair(int a, int b)
	{
		return ((long) Math.min(a, b) << 32) | Math.max(a, b);
	}
}
