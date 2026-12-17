/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0059: the new road edits of the map editor - a node moved, a road closed in one direction, the roads cut by walls. Pure functions
 * over the freshly loaded road graph of AiRoutes.applyEdits (its node list and edge lists). No Mobius core API here.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The edits added by ADR-0059 to route_edits.json (the file's layout is the same, only new {@code type} values):
 * <ul>
 * <li>{@code move}: {@code pts = [the node's old place, its new place]} - the road node at the old place (within
 * {@value AiRoutes#MATCH} in plan and {@value AiRoutes#SNAP_DZ} in height, as a "block" edit matches its ends; the nearest one)
 * moves to the new place; every edge from it or to it gets the new end point and the length changed by as much as its end segment
 * changed. Town gatekeepers and teleport arrivals never move (the journey planner counts on their places).</li>
 * <li>{@code block} with {@code "oneway": true}: only the edges from the node at {@code pts[0]} to the node at {@code pts[last]} close.</li>
 * <li>{@code wall}: after all other edits every directed edge whose polyline crosses a wall ({@link AiWalls#crossedBy}) is removed -
 * a drawn road too.</li>
 * </ul>
 */
final class AiRouteEdits
{
	private AiRouteEdits()
	{
	}

	/**
	 * Moves the road node at {@code from} to {@code to}.
	 * @param nodes the node list (index = id; may hold {@code null}); the node's record is replaced
	 * @param out the edge lists by node; the edges from / to the node are replaced (same ids)
	 * @return the line of the edit's result: "moved ..." or "skipped: ..."
	 */
	static String move(List<AiRoutes.Node> nodes, List<List<AiRoutes.Edge>> out, int[] from, int[] to)
	{
		if ((from == null) || (to == null) || (from.length < 3) || (to.length < 3))
		{
			return "skipped: a point without height";
		}
		AiRoutes.Node node = null;
		double best = Double.MAX_VALUE;
		for (AiRoutes.Node n : nodes)
		{
			if ((n == null) || !AiRoutes.near(n, from))
			{
				continue;
			}
			final double d = Math.hypot(n.x() - from[0], n.y() - from[1]);
			if (d < best)
			{
				best = d;
				node = n;
			}
		}
		if (node == null)
		{
			return "skipped: no road node within " + AiRoutes.MATCH + " of " + from[0] + "," + from[1] + "," + from[2];
		}
		if (node.kind().equals("town") || node.kind().equals("arrival"))
		{
			return "skipped: node " + node.id() + " is a " + (node.kind().equals("town") ? "town gatekeeper" : "teleport arrival") + " - it does not move";
		}
		final int id = node.id();
		final int[] place =
		{
			to[0],
			to[1],
			to[2]
		};
		nodes.set(id, new AiRoutes.Node(id, node.kind(), to[0], to[1], to[2], node.ref(), node.name()));
		int ends = 0;
		for (List<AiRoutes.Edge> list : out)
		{
			for (int i = 0; i < list.size(); i++)
			{
				final AiRoutes.Edge e = list.get(i);
				if ((e.from() != id) && (e.to() != id))
				{
					continue;
				}
				final int[][] pts = e.pts().clone();
				double len = e.len();
				if ((e.from() == id) && (pts.length > 0))
				{
					len += shift(pts, 0, 1, place);
					ends++;
				}
				if ((e.to() == id) && (pts.length > 0))
				{
					len += shift(pts, pts.length - 1, pts.length - 2, place);
					ends++;
				}
				list.set(i, new AiRoutes.Edge(e.from(), e.to(), (int) Math.max(0, Math.round(len)), pts, e.id()));
			}
		}
		return "moved node " + id + " (" + node.name() + ") by " + (int) Math.hypot(to[0] - node.x(), to[1] - node.y()) + " to " + to[0] + "," + to[1] + "," + to[2] + ", " + ends + " edge end(s) changed";
	}

	/**
	 * Puts {@code place} at {@code pts[at]} (a new array; the old point arrays are shared with other edges and stay as they are).
	 * @param other the neighbouring point index of the end segment (out of range - no segment)
	 * @return how much the end segment grew (2D, may be negative)
	 */
	private static double shift(int[][] pts, int at, int other, int[] place)
	{
		final int[] old = pts[at];
		pts[at] = place.clone();
		if ((other < 0) || (other >= pts.length) || (other == at))
		{
			return 0;
		}
		final int[] o = pts[other];
		return Math.hypot(place[0] - o[0], place[1] - o[1]) - Math.hypot(old[0] - o[0], old[1] - o[1]);
	}

	/**
	 * Closes the road in one direction: the edges from a node at {@code a} to a node at {@code b} (matched as a "block" edit matches its
	 * ends); the edges from b to a stay.
	 * @return the directed edges removed
	 */
	static int blockOneWay(List<AiRoutes.Node> nodes, List<List<AiRoutes.Edge>> out, int[] a, int[] b)
	{
		int removed = 0;
		for (List<AiRoutes.Edge> list : out)
		{
			final int before = list.size();
			list.removeIf(e ->
			{
				final AiRoutes.Node f = nodes.get(e.from());
				final AiRoutes.Node t = nodes.get(e.to());
				return (f != null) && (t != null) && AiRoutes.near(f, a) && AiRoutes.near(t, b);
			});
			removed += before - list.size();
		}
		return removed;
	}

	/**
	 * Removes every directed edge whose polyline (node to node) crosses a wall of the current snapshot ({@link AiWalls#set} first).
	 * @param results wall edit id -> the edges it closed (a number as text, added up), may be {@code null}
	 * @return the directed edges removed
	 */
	static int cutByWalls(List<List<AiRoutes.Edge>> out, Map<String, String> results)
	{
		if (!AiWalls.any())
		{
			return 0;
		}
		int removed = 0;
		for (List<AiRoutes.Edge> list : out)
		{
			final Iterator<AiRoutes.Edge> it = list.iterator();
			while (it.hasNext())
			{
				final String wall = AiWalls.crossedBy(it.next().pts());
				if (wall == null)
				{
					continue;
				}
				it.remove();
				removed++;
				if (results != null)
				{
					results.merge(wall, "1", (x, y) -> String.valueOf(Integer.parseInt(x) + Integer.parseInt(y)));
				}
			}
		}
		return removed;
	}
}
