package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * Edge check of the coverage harness (ADR-0059 decision 5): every pair of neighbouring points of every directed road edge (node, its pts,
 * node) and of every learned route - GeoEngine#canMoveToTarget; a refusal is searched again by AiPath between the two points (the way
 * ReachTest checks the learned segments: a way found - DETOUR, no way - BROKEN). No answer (no geodata, beyond AiPath.MAX_SPAN, the time
 * limit, the search budget) - unchecked: counted in the summary, not in the list. A refused pair closer than the arrive distance of the
 * search gets the answer "already there" - NEAR: not judged, counted in the summary ("near"), not in the list and not a DETOUR of its
 * edge (on the whole world these are ~289 000 steps shorter than 50 units). Only DETOUR / BROKEN segments go into edges.json.
 */
final class CoverageEdges
{
	/** Arrive distance of the AiPath searches (as ReachTest). */
	private static final int ARRIVE = 100;
	/** AiPath tickets in flight at once (as ReachTest). */
	private static final int IN_FLIGHT = 8;
	/** One ticket gives up after this long (ms; as ReachTest). */
	private static final long TICKET_TIMEOUT = 30_000;
	/** AiLearned.JUMP (private; ReachTest.TELEPORT_JUMP): a trail gap longer than this is a teleport, not walked - not checked. */
	private static final int TELEPORT_JUMP = 1500;

	static final String BROKEN = "BROKEN";
	static final String DETOUR = "DETOUR";
	static final String UNCHECKED = "UNCHECKED";
	/** A refused pair whose ends lie within the arrive distance of the search: AiPath answers "already there" - not judged, counted only. */
	static final String NEAR = "NEAR";

	/** One AiPath search of a refused pair (shared by every segment with the same two points). */
	static final class Check
	{
		final int[] from;
		final int[] to;
		AiPath.Ticket ticket;
		long started;
		String verdict;
		String why = "";

		Check(int[] from, int[] to)
		{
			this.from = from;
			this.to = to;
		}
	}

	/** One refused segment. {@code a} / {@code b} - the nodes of an edge (-1 for a learned route), {@code key} - the route key ("" for an edge). */
	record Seg(String kind, int a, int b, String key, int seg, int[] from, int[] to, Check check)
	{
	}

	private CoverageEdges()
	{
	}

	/**
	 * @param squares the map squares to check ("tx_ty" keys), {@code null} - all
	 * @return the EDGES DONE line
	 */
	static String run(CoverageTest.GraphInfo graph, Set<String> squares, java.nio.file.Path outFile, String made) throws IOException, InterruptedException
	{
		final GeoEngine geo = GeoEngine.getInstance();
		final long begin = System.currentTimeMillis();
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		final Map<String, Check> checks = new HashMap<>();
		final List<Seg> refused = new ArrayList<>();
		final List<AiRoutes.Edge> edges = AiRoutes.allEdges();
		int edgeCount = 0;
		long asks = 0;
		final List<int[]> edgeBounds = new ArrayList<>(); // {first refused index, end} per checked edge
		for (AiRoutes.Edge e : edges)
		{
			final AiRoutes.Node na = (e.from() >= 0) && (e.from() < nodes.length) ? nodes[e.from()] : null;
			final AiRoutes.Node nb = (e.to() >= 0) && (e.to() < nodes.length) ? nodes[e.to()] : null;
			if ((na == null) || (nb == null))
			{
				continue;
			}
			final List<int[]> line = new ArrayList<>();
			addPoint(line, new int[] { na.x(), na.y(), na.z() });
			if (e.pts() != null)
			{
				for (int[] p : e.pts())
				{
					if ((p != null) && (p.length >= 3))
					{
						addPoint(line, new int[] { p[0], p[1], p[2] });
					}
				}
			}
			addPoint(line, new int[] { nb.x(), nb.y(), nb.z() });
			if (!inSquares(line, squares))
			{
				continue;
			}
			edgeCount++;
			final int first = refused.size();
			for (int i = 0; i < (line.size() - 1); i++)
			{
				final int[] a = line.get(i);
				final int[] b = line.get(i + 1);
				asks++;
				if (!geo.canMoveToTarget(a[0], a[1], a[2], b[0], b[1], b[2], 0))
				{
					refused.add(new Seg("edge", e.from(), e.to(), "", i, a, b, check(checks, a, b)));
				}
			}
			edgeBounds.add(new int[] { first, refused.size() });
		}
		System.out.println("edges: " + edgeCount + " directed edges, " + asks + " segments walked straight, " + refused.size() + " refused, " + ((System.currentTimeMillis() - begin) / 1000.0) + " s");

		final long t2 = System.currentTimeMillis();
		final List<AiLearned.Route> routes = AiLearned.routes();
		int routeCount = 0;
		long routeAsks = 0;
		final List<int[]> routeBounds = new ArrayList<>();
		for (AiLearned.Route r : routes)
		{
			final List<int[]> pts = r.pts();
			if ((pts == null) || (pts.size() < 2) || !inSquares(pts, squares))
			{
				continue;
			}
			routeCount++;
			final int first = refused.size();
			for (int i = 0; i < (pts.size() - 1); i++)
			{
				final int[] a = pts.get(i);
				final int[] b = pts.get(i + 1);
				if (Math.hypot(b[0] - a[0], b[1] - a[1]) > TELEPORT_JUMP)
				{
					continue;
				}
				routeAsks++;
				if (!geo.canMoveToTarget(a[0], a[1], a[2], b[0], b[1], b[2], 0))
				{
					refused.add(new Seg("learned", -1, -1, key(r), i, a, b, check(checks, a, b)));
				}
			}
			routeBounds.add(new int[] { first, refused.size() });
		}
		System.out.println("learned routes: " + routeCount + ", " + routeAsks + " segments walked straight, " + ((System.currentTimeMillis() - t2) / 1000.0) + " s");

		final long t3 = System.currentTimeMillis();
		System.out.println("AiPath searches of the refused pairs: " + checks.size());
		search(new ArrayList<>(checks.values()));
		System.out.println("searches done in " + ((System.currentTimeMillis() - t3) / 1000.0) + " s");

		int broken = 0;
		int detour = 0;
		int unchecked = 0;
		for (int[] bound : edgeBounds)
		{
			final String v = worst(refused, bound);
			if (BROKEN.equals(v))
			{
				broken++;
			}
			else if (DETOUR.equals(v))
			{
				detour++;
			}
			else if (UNCHECKED.equals(v))
			{
				unchecked++;
			}
		}
		int learnedBroken = 0;
		int learnedDetour = 0;
		for (int[] bound : routeBounds)
		{
			final String v = worst(refused, bound);
			if (BROKEN.equals(v))
			{
				learnedBroken++;
			}
			else if (DETOUR.equals(v))
			{
				learnedDetour++;
			}
			else if (UNCHECKED.equals(v))
			{
				unchecked++;
			}
		}

		final StringBuilder sb = new StringBuilder(1 << 16);
		sb.append("{\"format\":1,\"made\":").append(CoverageEngine.q(made));
		sb.append(",\"graph\":").append(graph.json());
		sb.append(",\"summary\":{\"edges\":").append(edgeCount).append(",\"broken\":").append(broken).append(",\"detour\":").append(detour);
		sb.append(",\"learned\":").append(routeCount).append(",\"learnedBroken\":").append(learnedBroken).append(",\"learnedDetour\":").append(learnedDetour);
		int near = 0;
		for (Seg s : refused)
		{
			near += NEAR.equals(s.check().verdict) ? 1 : 0;
		}
		sb.append(",\"unchecked\":").append(unchecked).append(",\"near\":").append(near).append(",\"aipathSearches\":").append(checks.size()).append('}');
		sb.append(",\"bad\":[");
		int written = 0;
		for (Seg s : refused)
		{
			final String v = s.check().verdict;
			if (!BROKEN.equals(v) && !DETOUR.equals(v))
			{
				continue;
			}
			sb.append(written++ > 0 ? ",\n" : "\n");
			sb.append("{\"kind\":").append(CoverageEngine.q(s.kind())).append(",\"a\":").append(s.a()).append(",\"b\":").append(s.b());
			sb.append(",\"key\":").append(CoverageEngine.q(s.key())).append(",\"seg\":").append(s.seg());
			sb.append(",\"at\":[").append(s.from()[0]).append(',').append(s.from()[1]).append(',').append(s.from()[2]).append(']');
			sb.append(",\"to\":[").append(s.to()[0]).append(',').append(s.to()[1]).append(',').append(s.to()[2]).append(']');
			sb.append(",\"verdict\":").append(CoverageEngine.q(v)).append(",\"why\":").append(CoverageEngine.q(s.check().why)).append('}');
		}
		sb.append("\n]}\n");
		CoverageTest.writeAtomic(outFile, sb.toString());
		System.out.println("edges report: " + outFile.toAbsolutePath() + " (" + written + " bad segments; unchecked edges / routes " + unchecked + ")");
		return "EDGES DONE edges=" + edgeCount + " broken=" + broken + " detour=" + detour + " learned=" + routeCount + " learnedBroken=" + learnedBroken;
	}

	/**
	 * The key of a learned route: "time:x:y" (ADR-0059 decision 2, AiLearned.key - time, then the route's end point), written here from
	 * the record fields.
	 */
	static String key(AiLearned.Route r)
	{
		return r.time() + ":" + r.x() + ":" + r.y();
	}

	private static void addPoint(List<int[]> line, int[] p)
	{
		if (!line.isEmpty())
		{
			final int[] last = line.get(line.size() - 1);
			if ((last[0] == p[0]) && (last[1] == p[1]) && (last[2] == p[2]))
			{
				return;
			}
		}
		line.add(p);
	}

	/** A line belongs to the run when any of its points lies in one of the squares ({@code null} - all). */
	private static boolean inSquares(List<int[]> line, Set<String> squares)
	{
		if (squares == null)
		{
			return true;
		}
		for (int[] p : line)
		{
			if (squares.contains(((p[0] >> 15) + 20) + "_" + ((p[1] >> 15) + 18)))
			{
				return true;
			}
		}
		return false;
	}

	private static Check check(Map<String, Check> checks, int[] a, int[] b)
	{
		return checks.computeIfAbsent(a[0] + "," + a[1] + "," + a[2] + ">" + b[0] + "," + b[1] + "," + b[2], k -> new Check(a, b));
	}

	/** The worst verdict of the refused segments of one line: BROKEN, then UNCHECKED, then DETOUR, then NEAR; {@code null} - none refused. */
	private static String worst(List<Seg> refused, int[] bound)
	{
		String out = null;
		for (int i = bound[0]; i < bound[1]; i++)
		{
			final String v = refused.get(i).check().verdict;
			if (BROKEN.equals(v))
			{
				return BROKEN;
			}
			if (UNCHECKED.equals(v) || (out == null) || (NEAR.equals(out) && DETOUR.equals(v)))
			{
				out = UNCHECKED.equals(out) ? out : v;
			}
		}
		return out;
	}

	/** The AiPath searches, at most {@value #IN_FLIGHT} in flight, each up to {@value #TICKET_TIMEOUT} ms (the waiting of ReachTest.runProbes). */
	private static void search(List<Check> all) throws InterruptedException
	{
		final Deque<Check> waiting = new ArrayDeque<>(all);
		final List<Check> flying = new ArrayList<>();
		int done = 0;
		long lastNote = System.currentTimeMillis();
		while (!waiting.isEmpty() || !flying.isEmpty())
		{
			while ((flying.size() < IN_FLIGHT) && !waiting.isEmpty())
			{
				final Check c = waiting.pollFirst();
				if (Math.hypot(c.to[0] - c.from[0], c.to[1] - c.from[1]) <= ARRIVE)
				{
					c.verdict = NEAR; // AiPath would answer "already there" (no search): not asked - on the whole world ~289 000 such steps.
					c.why = "canMoveToTarget refused; the ends are within the arrive distance " + ARRIVE + " - not judged";
					done++;
					continue;
				}
				if (Math.hypot(c.to[0] - c.from[0], c.to[1] - c.from[1]) > AiPath.MAX_SPAN)
				{
					c.verdict = UNCHECKED;
					c.why = "longer than AiPath.MAX_SPAN " + AiPath.MAX_SPAN;
					done++;
					continue;
				}
				try
				{
					c.ticket = AiPath.request(c.from[0], c.from[1], c.from[2], c.to[0], c.to[1], c.to[2], ARRIVE, 0, List.of(), "coverage edges");
				}
				catch (RuntimeException e)
				{
					c.verdict = UNCHECKED;
					c.why = "AiPath.request: " + e;
					done++;
					continue;
				}
				if (c.ticket == null)
				{
					c.verdict = UNCHECKED;
					c.why = "AiPath.request: no geodata at an end";
					done++;
					continue;
				}
				c.started = System.currentTimeMillis();
				flying.add(c);
			}
			for (int i = flying.size() - 1; i >= 0; i--)
			{
				final Check c = flying.get(i);
				final AiPath.Ticket t = c.ticket;
				if (t.done)
				{
					final String why = t.why == null ? "" : t.why;
					final boolean budget = (t.pts == null) && (t.expanded > AiPath.MAX_EXPAND);
					if ((t.pts != null) && t.pts.isEmpty())
					{
						c.verdict = NEAR; // No search happened: the goal is within ARRIVE of the start (a step shorter than a bot's hop).
						c.why = "canMoveToTarget refused; the ends are within the arrive distance " + ARRIVE + " - not judged";
					}
					else if (t.pts != null)
					{
						c.verdict = DETOUR;
						c.why = "canMoveToTarget refused; AiPath found a way of " + t.pts.size() + " points";
					}
					else if (why.startsWith("stale") || why.startsWith("error") || budget)
					{
						c.verdict = UNCHECKED;
						c.why = budget ? "search budget of " + AiPath.MAX_EXPAND + " cells used up" : why;
					}
					else
					{
						c.verdict = BROKEN;
						c.why = "canMoveToTarget refused; AiPath: no way" + (why.isEmpty() ? "" : " (" + why + ")");
					}
				}
				else if ((System.currentTimeMillis() - c.started) > TICKET_TIMEOUT)
				{
					c.verdict = UNCHECKED;
					c.why = "no AiPath answer in " + (TICKET_TIMEOUT / 1000) + " s";
				}
				else
				{
					continue;
				}
				c.ticket = null;
				flying.remove(i);
				done++;
			}
			if ((System.currentTimeMillis() - lastNote) > 30_000)
			{
				lastNote = System.currentTimeMillis();
				System.out.println("  searches done: " + done + " of " + all.size() + ", in flight " + flying.size());
			}
			Thread.sleep(10);
		}
	}
}
