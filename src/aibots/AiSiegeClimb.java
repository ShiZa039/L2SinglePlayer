/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 27.11d (user 27.11 with a screenshot: "the leaders don't find the place to cast and stand under it - they don't go up the stairs;
 * teach them to climb"): a walk by a geodata path to a point on another floor (the artifact's balcony), the foot of the stairs on it.
 * Logic file: a path ticket per bot, its points one by one.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * A walk to a point of another floor (ARCHITECTURE 18zo): the bots' ordinary walk counts the arrival in the plane - under a balcony it is
 * "there" and stands (Wilix, 27.11 10:25: "FROZEN, 79 to the goal" under the Gludio artifact). Here: a path search to the point itself
 * (AiPath, the floors of the geodata), then its points one by one (each a short straight walk the core makes at that point's height); the
 * point reached when within 60 in the plane and 50 in height. A failed search - "no way" for 10 s (the caller takes another point).
 * <p>
 * The <b>foot of the stairs</b>: the last point of the path still on the floor it started from (within 40 in height) before it rises to
 * the goal - the place the leader's escort blocks.
 */
final class AiSiegeClimb
{
	enum Result
	{
		THERE,
		WALKING,
		NO_WAY
	}

	private static final class Walk
	{
		final AiSiegePlan.Pt goal;
		final AiPath.Ticket ticket;
		final long at;
		volatile int next;
		volatile long noWayUntil;

		Walk(AiSiegePlan.Pt goal, AiPath.Ticket ticket)
		{
			this.goal = goal;
			this.ticket = ticket;
			at = System.currentTimeMillis();
		}
	}

	private static final Map<String, Walk> WALKS = new ConcurrentHashMap<>();
	/** The foot of the stairs on the last path found for a bot (kept after it arrives: the escort blocks it then). */
	private static final Map<String, AiSiegePlan.Pt> FEET = new ConcurrentHashMap<>();
	private static final long SEARCH_MAX_MS = 20_000;
	private static final long NO_WAY_MS = 10_000;

	private AiSiegeClimb()
	{
	}

	static boolean there(Player me, AiSiegePlan.Pt goal)
	{
		return (Math.hypot(me.getX() - goal.x(), me.getY() - goal.y()) <= 60) && (Math.abs(me.getZ() - goal.z()) <= 50);
	}

	/** One step of the walk to {@code goal} (any floor). */
	static Result walk(AiBot bot, Player me, AiSiegePlan.Pt goal, String why)
	{
		final String key = bot.getName().toLowerCase();
		if (there(me, goal))
		{
			WALKS.remove(key);
			return Result.THERE;
		}
		Walk w = WALKS.get(key);
		final long now = System.currentTimeMillis();
		if ((w != null) && (w.goal.dist(goal) > 30))
		{
			w = null;
		}
		if ((w != null) && (w.noWayUntil > now))
		{
			return Result.NO_WAY;
		}
		if ((w == null) || (w.noWayUntil != 0))
		{
			final AiPath.Ticket t = AiPath.request(me.getX(), me.getY(), me.getZ(), goal.x(), goal.y(), goal.z(), 40, 0, List.of(), "siege climb " + bot.getName());
			w = new Walk(goal, t);
			WALKS.put(key, w);
		}
		if (w.ticket == null)
		{
			w.noWayUntil = now + NO_WAY_MS;
			return Result.NO_WAY;
		}
		if (!w.ticket.done)
		{
			if ((now - w.at) > SEARCH_MAX_MS)
			{
				w.noWayUntil = now + NO_WAY_MS;
				return Result.NO_WAY;
			}
			return Result.WALKING; // Searching.
		}
		final List<int[]> pts = w.ticket.pts;
		if ((pts == null) || pts.isEmpty() || !ends(pts, goal))
		{
			w.noWayUntil = now + NO_WAY_MS;
			return Result.NO_WAY;
		}
		if (w.next == 0)
		{
			final AiSiegePlan.Pt f = foot(pts, goal);
			if (f != null)
			{
				FEET.put(key, f);
			}
		}
		while ((w.next < pts.size()) && near(me, pts.get(w.next)))
		{
			w.next++;
		}
		if (w.next >= pts.size())
		{
			AiTactics.moveTo(me, new Location(goal.x(), goal.y(), goal.z()));
			return Result.WALKING;
		}
		final int[] p = pts.get(w.next);
		if (!me.isMoving())
		{
			AiTactics.moveTo(me, new Location(p[0], p[1], p[2]));
			bot.setLastMove("осада: " + why + " (путь " + (w.next + 1) + "/" + pts.size() + ", этаж " + p[2] + ")");
			if (AiDebugLog.on(bot.getName()) && ((w.next % 4) == 0))
			{
				AiDebugLog.log(bot.getName(), "MOVE", "осада: " + why + " - путь по этажам " + (w.next + 1) + "/" + pts.size() + " к " + goal + " (сейчас z " + me.getZ() + ")");
			}
		}
		return Result.WALKING;
	}

	private static boolean near(Player me, int[] p)
	{
		return (Math.hypot(me.getX() - p[0], me.getY() - p[1]) <= 60) && (Math.abs(me.getZ() - p[2]) <= 80);
	}

	private static boolean ends(List<int[]> pts, AiSiegePlan.Pt goal)
	{
		final int[] last = pts.get(pts.size() - 1);
		// Core 27.11e: 60 in the plane, 40 in height (120 / 80 took a path ending on the floor under Gludio's dais for "there").
		return (Math.hypot(last[0] - goal.x(), last[1] - goal.y()) <= 60) && (Math.abs(last[2] - goal.z()) <= 40);
	}

	/** The foot of the stairs on the walk of this bot to its goal (null - no path yet or no rise on it). */
	static AiSiegePlan.Pt stairsFoot(String botName)
	{
		return FEET.get(botName.toLowerCase());
	}

	/** The last point of the path on its first floor before it rises (or falls) to the goal's height. */
	static AiSiegePlan.Pt foot(List<int[]> pts, AiSiegePlan.Pt goal)
	{
		final int z0 = pts.get(0)[2];
		if (Math.abs(goal.z() - z0) < 60)
		{
			return null; // One floor: no stairs.
		}
		int[] foot = null;
		for (int[] p : pts)
		{
			if (Math.abs(p[2] - z0) <= 40)
			{
				foot = p;
			}
			else if (Math.abs(p[2] - goal.z()) <= 40)
			{
				break;
			}
		}
		return foot == null ? null : new AiSiegePlan.Pt(foot[0], foot[1], foot[2]);
	}

	static void forget(AiBot bot)
	{
		WALKS.remove(bot.getName().toLowerCase());
	}

	static void reset()
	{
		WALKS.clear();
		FEET.clear();
	}
}
