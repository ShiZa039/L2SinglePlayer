/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Core (06.11): "one goal at a time" for a bot. No core calls - only data; AiMove reports every new walking goal, the errands
 * claim the body before they walk.
 * <ul>
 * <li><b>Claims</b>: an errand (newbie buffs, a quest helper's wait, a money request) claims the body with a priority and a
 * budget. While the claim holds, a lower or equal priority claim of another owner is refused; a higher one preempts it. A claim
 * that outlives its budget is dropped and its owner cools down: the bot does not start the same thing again at once.</li>
 * <li><b>Oscillation</b>: 06.11 Torard / Pervin walked a bridge back and forth for 8 min - two goals (a quest NPC and the newbie
 * guide) took turns every 36 s. Every new walking goal is noted here; {@value #OSC_SWITCHES} switches between the same two
 * owners within {@value #OSC_WINDOW_MS} ms while the bot stays within {@value #OSC_MOVE} of where it started = oscillation, seen
 * in ~2 min instead of the 8 min watchdog. The owner with the lower priority cools down for {@value #OSC_COOL_MS} ms.</li>
 * </ul>
 */
final class AiIntent
{
	/** Priorities of the owners (higher wins). Danger and player orders never go through here: they always come first. */
	static final int PRIO_ERRAND = 10; // Newbie buffs and similar side trips.
	static final int PRIO_HUNT = 20; // Walking to a hunting zone / spot.
	static final int PRIO_HELP = 25; // Waiting for help (a guide, money) at a quest problem.
	static final int PRIO_QUEST = 30; // Quest NPC / quest monsters.
	static final int PRIO_TRIP = 40; // Town trip (supplies, gear, bank).
	static final int PRIO_ESCAPE = 50; // Watchdog / town re-plan.

	static final String NEWBIE = "newbie";

	private static final int OSC_SWITCHES = 4;
	private static final long OSC_WINDOW_MS = 180_000;
	private static final int OSC_MOVE = 3500;
	private static final long OSC_COOL_MS = 20 * 60_000;

	record Claim(String owner, int priority, long since, long until, String what)
	{
	}

	private record Switch(String owner, long at, int x, int y)
	{
	}

	private final AiBot _bot;
	private Claim _claim;
	private final Map<String, Long> _cool = new HashMap<>();
	private final Deque<Switch> _switches = new ArrayDeque<>();
	private String _lastOwner = "";

	AiIntent(AiBot bot)
	{
		_bot = bot;
	}

	private void dbg(String message)
	{
		if (AiDebugLog.on(_bot.getName()))
		{
			AiDebugLog.log(_bot.getName(), "INTENT", message);
		}
	}

	/**
	 * @return {@code true} if the owner may act now (it holds the body or took it); {@code false} while a stronger claim holds
	 *         or the owner cools down
	 */
	synchronized boolean claim(String owner, int priority, long budgetMs, String what)
	{
		final long now = System.currentTimeMillis();
		if (cooling(owner, now))
		{
			return false;
		}
		final Claim c = _claim;
		if ((c != null) && c.owner().equals(owner))
		{
			if (now > c.until())
			{
				_claim = null;
				cool(owner, OSC_COOL_MS, "budget " + ((c.until() - c.since()) / 1000) + " s spent on \"" + c.what() + "\"");
				return false;
			}
			return true;
		}
		if ((c != null) && (now <= c.until()) && (c.priority() >= priority))
		{
			return false;
		}
		if ((c != null) && (now <= c.until()))
		{
			dbg("PREEMPT \"" + c.owner() + "\" (" + c.what() + ") by \"" + owner + "\" (" + what + ")");
		}
		_claim = new Claim(owner, priority, now, now + budgetMs, what);
		dbg("CLAIM \"" + owner + "\" prio " + priority + ", budget " + (budgetMs / 1000) + " s: " + what);
		return true;
	}

	/** The owner is done (success) or gives the body back (failure: it cools down for {@code coolMs}). */
	synchronized void release(String owner, boolean success, long coolMs, String outcome)
	{
		final Claim c = _claim;
		if ((c != null) && c.owner().equals(owner))
		{
			_claim = null;
			dbg("RELEASE \"" + owner + "\" after " + ((System.currentTimeMillis() - c.since()) / 1000) + " s: " + (success ? "done" : "failed") + " - " + outcome);
		}
		if (!success && (coolMs > 0))
		{
			cool(owner, coolMs, outcome);
		}
	}

	synchronized boolean holds(String owner)
	{
		final Claim c = _claim;
		return (c != null) && c.owner().equals(owner) && (System.currentTimeMillis() <= c.until());
	}

	synchronized boolean cooling(String owner)
	{
		return cooling(owner, System.currentTimeMillis());
	}

	private boolean cooling(String owner, long now)
	{
		final Long until = _cool.get(owner);
		if ((until != null) && (until > now))
		{
			return true;
		}
		if (until != null)
		{
			_cool.remove(owner);
		}
		return false;
	}

	synchronized void cool(String owner, long ms, String why)
	{
		_cool.put(owner, System.currentTimeMillis() + ms);
		dbg("COOL \"" + owner + "\" for " + (ms / 60_000) + " min: " + why);
	}

	/** The claim in force, for STATE lines ("" without one). */
	synchronized String describe()
	{
		final Claim c = _claim;
		return (c == null) || (System.currentTimeMillis() > c.until()) ? "" : ", intent " + c.owner() + " " + ((System.currentTimeMillis() - c.since()) / 1000) + "s/" + ((c.until() - c.since()) / 1000) + "s";
	}

	/**
	 * Owner of a walking goal: the errand that claims the body, else the activity the walk serves. Core 06.11b: all 27
	 * "oscillations" of the 06.11 run were one activity - hunting ("идёт к мобу Wolf" / "идёт к мобу Elder Wolf" / "бродит по месту
	 * охоты"): each sent the bot to town for nothing. Walks of one quest (its NPC far = "идёт на охоту: NPC .. (квест «Q»)", near =
	 * "идёт к X по квесту «Q»") are one owner too.
	 */
	String ownerOf(String why)
	{
		final Claim c = _claim;
		if ((c != null) && (System.currentTimeMillis() <= c.until()))
		{
			return c.owner();
		}
		final int q = why.indexOf("квест «");
		if (q >= 0)
		{
			final int end = why.indexOf('»', q);
			return "quest " + (end > q ? why.substring(q + 7, end) : why.substring(q + 7)).trim();
		}
		if (why.startsWith("идёт к мобу") || why.startsWith("бродит по месту охоты") || why.startsWith("идёт на охоту"))
		{
			return "hunt";
		}
		final int colon = why.indexOf(':');
		return (colon > 0 ? why.substring(0, colon) : why).trim();
	}

	/**
	 * AiMove: a new walking goal was set; {@code x, y} = where the bot stands.
	 * @return the two owners that take turns (lower priority first), or {@code null}
	 */
	synchronized String[] newGoal(String why, int x, int y)
	{
		final long now = System.currentTimeMillis();
		final String owner = ownerOf(why);
		if (owner.equals(_lastOwner))
		{
			return null;
		}
		_lastOwner = owner;
		_switches.addLast(new Switch(owner, now, x, y));
		while (!_switches.isEmpty() && ((now - _switches.peekFirst().at()) > OSC_WINDOW_MS))
		{
			_switches.removeFirst();
		}
		if (_switches.size() < OSC_SWITCHES)
		{
			return null;
		}
		final Set<String> owners = new LinkedHashSet<>();
		int minX = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int minY = Integer.MAX_VALUE;
		int maxY = Integer.MIN_VALUE;
		for (Switch s : _switches)
		{
			owners.add(s.owner());
			minX = Math.min(minX, s.x());
			maxX = Math.max(maxX, s.x());
			minY = Math.min(minY, s.y());
			maxY = Math.max(maxY, s.y());
		}
		if ((owners.size() != 2) || (Math.hypot(maxX - minX, maxY - minY) > OSC_MOVE))
		{
			return null;
		}
		_switches.clear();
		final String[] pair = owners.toArray(new String[0]);
		final int p0 = priorityOf(pair[0]);
		final int p1 = priorityOf(pair[1]);
		final String low = p0 <= p1 ? pair[0] : pair[1];
		final String high = low.equals(pair[0]) ? pair[1] : pair[0];
		dbg("OSCILLATION between \"" + low + "\" and \"" + high + "\" (" + OSC_SWITCHES + " switches in " + (OSC_WINDOW_MS / 1000) + " s within " + OSC_MOVE + ")");
		cool(low, OSC_COOL_MS, "took turns with \"" + high + "\"");
		if ((_claim != null) && _claim.owner().equals(low))
		{
			_claim = null;
		}
		return new String[]
		{
			low,
			high
		};
	}

	/** Priority of an owner: claimed errands by their claim, walks by their reason text (AiMove "why" prefixes). */
	int priorityOf(String owner)
	{
		if (owner.equals(NEWBIE) || owner.contains("помощнику новичков"))
		{
			return PRIO_ERRAND;
		}
		if (owner.contains("в город"))
		{
			return PRIO_TRIP;
		}
		if (owner.startsWith("quest ") || owner.contains("по квесту") || owner.contains("квест"))
		{
			return PRIO_QUEST;
		}
		if (owner.startsWith("help"))
		{
			return PRIO_HELP;
		}
		return PRIO_HUNT;
	}
}
