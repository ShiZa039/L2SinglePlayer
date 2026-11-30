/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 27.11c (user 27.11: "the owner's leader and officers may open and close the doors between the halls - not without need: only when
 * there is no enemy in the next hall and the position must change, and shut them right after"; quiz 27.11: "as the situation is - fewer
 * enemies than ours at the door: wait, more: shut"; "why the defence changes halls: the gate fell - back; reinforcement; a sortie and
 * back - very rare").
 * Logic file: who waits at which door, the keeper, when to open and shut.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.mechanics.siege.Castle;
import org.l2jmobius.gameserver.mechanics.siege.Siege;

/**
 * The doors between the halls in a siege (ARCHITECTURE 18zn).
 * <ul>
 * <li>A <b>hall</b> is the room between two gates of the castle's route; the side of a gate a point is on - by the gate's line (towards its
 * inner post: inside), within 2500 of it.</li>
 * <li>A defender whose post is behind a <b>shut</b> gate (the gate it held fell - it goes back; a reinforcement goes out; a sortie goes out
 * and comes back) <b>waits</b> by that gate on its own side and fights there; nobody else opens a siege gate.</li>
 * <li>The <b>keeper</b>: the owner clan's leader or an officer (a bot of the war, alive, the nearest to the gate) comes to the gate (any
 * side, 140 from it) and opens it: own men going <b>out</b> into a hall - only if that hall has no enemy near the gate; own men coming
 * <b>in</b> - when the enemies at the gate are none or fewer than ours there ("as the situation is").</li>
 * <li>Open: it <b>shuts</b> as soon as everybody waiting has passed, at once when the enemies at the gate outnumber ours, after 25 s at
 * most (the rest wait for the next time). Without a keeper bot the door stays shut: the waiting ones hold it from their side.</li>
 * </ul>
 */
final class AiSiegeDoors
{
	private static final int SIDE_RANGE = 2500;
	private static final int KEEPER_RANGE = 350;
	private static final long WAIT_TTL_MS = 12_000;
	private static final long OPEN_MAX_MS = 25_000;
	private static final long SAY_GAP_MS = 30_000;

	/** One defender waiting: which side it wants, since when. */
	record Need(boolean inward, long since, long seen)
	{
	}

	/** The traffic of one gate. */
	static final class Job
	{
		final int castleId;
		final AiSiegePlan.Gate gate;
		final Map<String, Need> waiters = new ConcurrentHashMap<>();
		volatile String keeper = "";
		volatile boolean opened;
		volatile long openedAt;
		volatile long saidAt;
		volatile String why = "";
		volatile int passed;

		Job(int castleId, AiSiegePlan.Gate gate)
		{
			this.castleId = castleId;
			this.gate = gate;
		}
	}

	/** "castle:gate" -> its traffic. */
	private static final Map<String, Job> JOBS = new ConcurrentHashMap<>();

	private AiSiegeDoors()
	{
	}

	// ---------------------------------------------------------------- sides

	/**
	 * +1 - the gate's inner side (towards its inner post), -1 - the outer side, 0 - too far to tell. A straight line to the inner post
	 * through a leaf of this gate - outside, to the outer post through a leaf - inside; else by the gate's line.
	 */
	static int side(int x, int y, AiSiegePlan.Gate g)
	{
		if ((g.in == null) || (g.out == null) || (Math.hypot(x - g.x, y - g.y) > SIDE_RANGE))
		{
			return 0;
		}
		final boolean toIn = throughLeaf(x, y, g.in.x(), g.in.y(), g);
		final boolean toOut = throughLeaf(x, y, g.out.x(), g.out.y(), g);
		if (toIn != toOut)
		{
			return toIn ? -1 : 1;
		}
		final double nx = g.in.x() - g.out.x();
		final double ny = g.in.y() - g.out.y();
		return (((x - g.x) * nx) + ((y - g.y) * ny)) >= 0 ? 1 : -1;
	}

	/** The straight walk crosses an outline edge of a leaf of the gate. */
	private static boolean throughLeaf(int ax, int ay, int bx, int by, AiSiegePlan.Gate g)
	{
		for (int id : g.doors)
		{
			final Door d = AiSiegePlan.door(id);
			if (d == null)
			{
				continue;
			}
			for (int i = 0; i < 4; i++)
			{
				final int j = (i + 1) % 4;
				if (cross(ax, ay, bx, by, d.getX(i), d.getY(i), d.getX(j), d.getY(j)))
				{
					return true;
				}
			}
		}
		return false;
	}

	private static boolean cross(double ax, double ay, double bx, double by, double cx, double cy, double dx, double dy)
	{
		final double d1 = ((bx - ax) * (cy - ay)) - ((by - ay) * (cx - ax));
		final double d2 = ((bx - ax) * (dy - ay)) - ((by - ay) * (dx - ax));
		final double d3 = ((dx - cx) * (ay - cy)) - ((dy - cy) * (ax - cx));
		final double d4 = ((dx - cx) * (by - cy)) - ((dy - cy) * (bx - cx));
		return (((d1 > 0) && (d2 < 0)) || ((d1 < 0) && (d2 > 0))) && (((d3 > 0) && (d4 < 0)) || ((d3 < 0) && (d4 > 0)));
	}

	/** The owner's leader (always) or an officer of its clan (the bots' clan life). */
	private static boolean chief(Player m, AiClan.State st)
	{
		return m.isClanLeader() || ((st != null) && AiClan.isChief(st, m.getName()));
	}

	/** A shut gate of the route (no wall) between the two points: the one nearest to {@code from}; null - the way is free. */
	static AiSiegePlan.Gate between(AiSiegePlan.Plan p, int fx, int fy, int tx, int ty)
	{
		AiSiegePlan.Gate best = null;
		double bd = Double.MAX_VALUE;
		for (AiSiegePlan.Gate g : p.route)
		{
			if (g.wall || g.down())
			{
				continue;
			}
			final int a = side(fx, fy, g);
			final int b = side(tx, ty, g);
			if ((a != 0) && (b != 0) && (a != b))
			{
				final double d = Math.hypot(fx - g.x, fy - g.y);
				if (d < bd)
				{
					bd = d;
					best = g;
				}
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- a defender

	/**
	 * A defender going to {@code to}: a shut gate in the way - it waits by it on its own side (fights there) for the keeper.
	 * @return 0 - free to go; 1 - waits (done for this tick); 2 - outside the outer gate and the enemies there outnumber ours: the caller
	 *         hunts outside instead
	 */
	static int blocked(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, AiSiegePlan.Pt to, AiSiegeWar.Squad q)
	{
		final String key = bot.getName().toLowerCase();
		if (!s.isInProgress() || (me.getClanId() <= 0) || !p.ready)
		{
			unwait(key);
			return 0;
		}
		final AiSiegePlan.Gate g = between(p, me.getX(), me.getY(), to.x(), to.y());
		if (g == null)
		{
			unwait(key);
			return 0;
		}
		final Job j = JOBS.computeIfAbsent(c.getResidenceId() + ":" + g.name, k -> new Job(c.getResidenceId(), g));
		for (Job o : JOBS.values())
		{
			if (o != j)
			{
				o.waiters.remove(key);
			}
		}
		final long now = System.currentTimeMillis();
		final boolean inward = side(to.x(), to.y(), g) > 0;
		final Need had = j.waiters.get(key);
		j.waiters.put(key, new Need(inward, (had != null) && (had.inward() == inward) ? had.since() : now, now));
		final boolean outer = side(me.getX(), me.getY(), g) < 0;
		final int enemies = enemiesAt(me, s, g);
		final int ours = oursAt(me, s, g);
		if (outer && (g == firstGate(p)) && (enemies > ours) && (enemies > 0))
		{
			q.doing = "за внешними воротами: ждёт, пока у " + g.label() + " станет чище (врагов " + enemies + ", своих " + ours + ")";
			return 2;
		}
		final AiSiegePlan.Pt spot = AiSiegeWar.ring(outer ? g.out : g.in, q, me, 130);
		final Player foe = AiSiegeWar.nearestFoeTo(spot.x(), spot.y(), me, s, 500);
		if ((foe != null) && (AiTactics.role(me) != AiTactics.Role.HEALER))
		{
			bot.getCombat().engage(foe, "осада " + c.getName() + ": ждёт у " + g.label() + " - бьёт " + foe.getName());
		}
		else
		{
			AiSiegeWar.go(bot, me, spot, 90, "ждёт у " + g.label() + " (откроет КЛ / офицер)");
		}
		q.doing = "ждёт у " + g.label() + (keeper(c, s) == null ? " - открыть некому (нет КЛа / офицера-бота)" : " - откроет " + (j.keeper.isEmpty() ? "КЛ / офицер" : j.keeper));
		return 1;
	}

	/** It no longer waits anywhere. */
	static void unwait(String key)
	{
		for (Job j : JOBS.values())
		{
			j.waiters.remove(key);
		}
	}

	/** How long the bot has waited at a door (0 - it does not wait). */
	static long waitMs(String name)
	{
		final String key = name.toLowerCase();
		for (Job j : JOBS.values())
		{
			final Need n = j.waiters.get(key);
			if (n != null)
			{
				return System.currentTimeMillis() - n.since();
			}
		}
		return 0;
	}

	// ---------------------------------------------------------------- the keeper

	/** A keeper of this castle that is a bot and alive (the leader or an officer of the owner clan). */
	static Player keeper(Castle c, Siege s)
	{
		final AiSiegeWar.War w = AiSiegeWar.war(c.getResidenceId());
		if ((w == null) || (c.getOwnerId() <= 0))
		{
			return null;
		}
		final AiClan.State st = AiClan.state(c.getOwnerId());
		for (String n : w.byBot.keySet())
		{
			final Player m = AiSiegeWar.player(n);
			if ((m != null) && !m.isDead() && (m.getClanId() == c.getOwnerId()) && chief(m, st))
			{
				return m;
			}
		}
		return null;
	}

	/** The keeper's move: to the gate it serves (any side, 140 from it), fights only right there. @return busy */
	static boolean keeperAct(AiBot bot, Player me, Castle c, Siege s, AiSiegeWar.Squad q)
	{
		final String key = bot.getName().toLowerCase();
		for (Job j : JOBS.values())
		{
			if ((j.castleId != c.getResidenceId()) || !j.keeper.equals(key) || (j.waiters.isEmpty() && !j.opened))
			{
				continue;
			}
			final AiSiegePlan.Gate g = j.gate;
			if (g.doors.stream().map(AiSiegePlan::door).anyMatch(d -> (d == null) || d.isDead()))
			{
				return false; // Broken: nothing to keep.
			}
			final AiSiegePlan.Pt base = side(me.getX(), me.getY(), g) > 0 ? g.in : g.out;
			final AiSiegePlan.Pt spot = AiSiegeWar.behind(base, new AiSiegePlan.Pt(g.x, g.y, g.z), (int) Math.max(0, base.dist(new AiSiegePlan.Pt(g.x, g.y, g.z)) - 140));
			final Player foe = AiSiegeWar.nearestFoeTo(spot.x(), spot.y(), me, s, 300);
			if (foe != null)
			{
				bot.getCombat().engage(foe, "осада " + c.getName() + ": у " + g.label() + " (ключник) - " + foe.getName());
			}
			else
			{
				AiSiegeWar.go(bot, me, spot, 70, "к " + g.label() + " - открыть своим");
			}
			q.doing = "ключник у " + g.label() + (j.why.isEmpty() ? "" : ": " + j.why);
			return true;
		}
		return false;
	}

	/** The siege fight drops the keeper's fights far from its gate (AiSiegeDefence.leash). */
	static AiSiegePlan.Pt keeping(String name)
	{
		final String key = name.toLowerCase();
		for (Job j : JOBS.values())
		{
			if (j.keeper.equals(key) && (!j.waiters.isEmpty() || j.opened))
			{
				return new AiSiegePlan.Pt(j.gate.x, j.gate.y, j.gate.z);
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- the war tick (3 s)

	static void tick(Castle c, Siege s, AiSiegePlan.Plan p, long now)
	{
		if (!s.isInProgress())
		{
			reset(c.getResidenceId());
			return;
		}
		for (Map.Entry<String, Job> e : JOBS.entrySet())
		{
			final Job j = e.getValue();
			if (j.castleId != c.getResidenceId())
			{
				continue;
			}
			final AiSiegePlan.Gate g = j.gate;
			boolean broken = false;
			boolean open = false;
			for (int id : g.doors)
			{
				final Door d = AiSiegePlan.door(id);
				broken |= (d == null) || d.isDead();
				open |= (d != null) && d.isOpen();
			}
			if (broken)
			{
				JOBS.remove(e.getKey());
				continue; // A hole: nothing to open or shut.
			}
			// The waiting ones: gone, dead, passed (on the side they wanted) - out.
			j.waiters.entrySet().removeIf(w ->
			{
				final Player m = AiSiegeWar.player(w.getKey());
				if ((m == null) || m.isDead() || ((now - w.getValue().seen()) > WAIT_TTL_MS))
				{
					return true;
				}
				if ((side(m.getX(), m.getY(), g) > 0) == w.getValue().inward())
				{
					j.passed++;
					return true;
				}
				return false;
			});
			final Player keeper = pickKeeper(c, j);
			j.keeper = keeper == null ? "" : keeper.getName().toLowerCase();
			final Player ref = keeper != null ? keeper : anyWaiter(j);
			final int enemies = ref == null ? 0 : enemiesAt(ref, s, g);
			final int ours = ref == null ? 0 : oursAt(ref, s, g);
			if (!open)
			{
				if (j.opened)
				{
					j.opened = false; // Shut by somebody (the core, a player).
				}
				if (j.waiters.isEmpty())
				{
					JOBS.remove(e.getKey());
					continue;
				}
				if (keeper == null)
				{
					say(c, j, now, "у " + g.label() + " ждут " + j.waiters.size() + " - открыть некому (КЛ / офицеры владельца не боты или мертвы)");
					continue;
				}
				if (!near(keeper, g, KEEPER_RANGE) || (waitingNear(j, g, 600) == 0))
				{
					j.why = "идёт к воротам";
					continue;
				}
				final boolean in = j.waiters.values().stream().anyMatch(Need::inward);
				final boolean ok = in ? (enemies == 0) || (enemies < ours) : enemies == 0;
				if (!ok)
				{
					j.why = "у двери врагов " + enemies + (in ? ", своих " + ours + " - не открывает" : " - в соседнем зале враг, не выходит");
					say(c, j, now, keeper.getName() + " не открывает " + g.label() + ": " + j.why);
					continue;
				}
				for (int id : g.doors)
				{
					final Door d = AiSiegePlan.door(id);
					if ((d != null) && !d.isOpen())
					{
						d.openMe();
					}
				}
				j.opened = true;
				j.openedAt = now;
				j.passed = 0;
				j.why = "открыл";
				AiSiegeDebug.log(c, keeper.getName() + " открыл " + g.label() + ": " + (in ? "свои заходят" : "свои выходят") + " (ждут " + j.waiters.size() + ", своих у двери " + ours + ", врагов " + enemies + ")");
				continue;
			}
			if (!j.opened)
			{
				continue; // Opened by somebody else (a player, the core): not ours to shut.
			}
			String shut = null;
			if (waitingNear(j, g, 1200) == 0)
			{
				shut = "все прошли (" + j.passed + ")";
			}
			else if (enemies > ours)
			{
				shut = "врагов у двери больше (" + enemies + " против " + ours + ")";
			}
			else if ((now - j.openedAt) > OPEN_MAX_MS)
			{
				shut = "открыто " + (OPEN_MAX_MS / 1000) + " с - хватит";
			}
			if (shut == null)
			{
				j.why = "держит открытыми (своих " + ours + ", врагов " + enemies + ")";
				continue;
			}
			final Player closer = (keeper != null) && near(keeper, g, KEEPER_RANGE + 50) ? keeper : chiefNear(c, g);
			if (closer == null)
			{
				say(c, j, now, g.label() + " открыты, а закрыть некому рядом (" + shut + ")");
				continue;
			}
			for (int id : g.doors)
			{
				final Door d = AiSiegePlan.door(id);
				if ((d != null) && d.isOpen() && !d.isDead())
				{
					d.closeMe();
				}
			}
			j.opened = false;
			j.why = "закрыл: " + shut;
			AiSiegeDebug.log(c, closer.getName() + " закрыл " + g.label() + ": " + shut + (j.waiters.isEmpty() ? "" : "; за дверью ещё " + j.waiters.size()));
			if (j.waiters.isEmpty())
			{
				JOBS.remove(e.getKey());
			}
		}
	}

	static void reset(int castleId)
	{
		JOBS.values().removeIf(j -> j.castleId == castleId);
	}

	/** For the map: the gates with traffic. */
	static String json(int castleId)
	{
		final StringBuilder sb = new StringBuilder("[");
		boolean first = true;
		for (Job j : JOBS.values())
		{
			if (j.castleId != castleId)
			{
				continue;
			}
			sb.append(first ? "" : ",").append("{\"gate\":").append(AiLlm.jsonString(j.gate.label())).append(",\"x\":").append(j.gate.x).append(",\"y\":").append(j.gate.y).append(",\"keeper\":").append(AiLlm.jsonString(j.keeper)).append(",\"open\":").append(j.opened).append(",\"waiting\":").append(j.waiters.size()).append(",\"why\":").append(AiLlm.jsonString(j.why)).append('}');
			first = false;
		}
		return sb.append(']').toString();
	}

	// ---------------------------------------------------------------- helpers

	private static Player pickKeeper(Castle c, Job j)
	{
		final AiSiegeWar.War w = AiSiegeWar.war(c.getResidenceId());
		if ((w == null) || (c.getOwnerId() <= 0))
		{
			return null;
		}
		final AiClan.State st = AiClan.state(c.getOwnerId());
		Player best = null;
		double bd = Double.MAX_VALUE;
		for (String n : w.byBot.keySet())
		{
			final Player m = AiSiegeWar.player(n);
			if ((m == null) || m.isDead() || (m.getClanId() != c.getOwnerId()) || !chief(m, st) || AiSiege.isLeaderSealing(m))
			{
				continue;
			}
			boolean busy = false;
			for (Job o : JOBS.values())
			{
				busy |= (o != j) && o.keeper.equals(n) && (!o.waiters.isEmpty() || o.opened);
			}
			if (busy)
			{
				continue;
			}
			double d = Math.hypot(m.getX() - j.gate.x, m.getY() - j.gate.y);
			if (n.equals(j.keeper))
			{
				d -= 800; // Keeps the one already on the way.
			}
			if (d < bd)
			{
				bd = d;
				best = m;
			}
		}
		return best;
	}

	private static Player chiefNear(Castle c, AiSiegePlan.Gate g)
	{
		final AiClan.State st = AiClan.state(c.getOwnerId());
		final AiSiegeWar.War w = AiSiegeWar.war(c.getResidenceId());
		if (w == null)
		{
			return null;
		}
		for (String n : w.byBot.keySet())
		{
			final Player m = AiSiegeWar.player(n);
			if ((m != null) && !m.isDead() && (m.getClanId() == c.getOwnerId()) && chief(m, st) && near(m, g, KEEPER_RANGE + 50))
			{
				return m;
			}
		}
		return null;
	}

	private static Player anyWaiter(Job j)
	{
		for (String n : j.waiters.keySet())
		{
			final Player m = AiSiegeWar.player(n);
			if ((m != null) && !m.isDead())
			{
				return m;
			}
		}
		return null;
	}

	private static boolean near(Player m, AiSiegePlan.Gate g, int range)
	{
		return (Math.hypot(m.getX() - g.x, m.getY() - g.y) <= range) && (Math.abs(m.getZ() - g.z) < 400);
	}

	private static int waitingNear(Job j, AiSiegePlan.Gate g, int range)
	{
		int n = 0;
		for (String w : j.waiters.keySet())
		{
			final Player m = AiSiegeWar.player(w);
			if ((m != null) && !m.isDead() && (Math.hypot(m.getX() - g.x, m.getY() - g.y) <= range))
			{
				n++;
			}
		}
		return n;
	}

	/** Enemies at the gate: within 800 of its outer post or 500 of the gate itself ("the next hall"). */
	static int enemiesAt(Player ref, Siege s, AiSiegePlan.Gate g)
	{
		int n = 0;
		for (Player o : World.getVisibleObjectsInRange(ref, Player.class, 2500))
		{
			if (AiSiegeWar.foe(ref, s, o) && ((Math.hypot(o.getX() - g.out.x(), o.getY() - g.out.y()) <= 800) || (Math.hypot(o.getX() - g.x, o.getY() - g.y) <= 500)))
			{
				n++;
			}
		}
		return n;
	}

	/** Ours at the gate (both sides, 500), {@code ref} counted. */
	static int oursAt(Player ref, Siege s, AiSiegePlan.Gate g)
	{
		int n = 0;
		for (Player o : World.getVisibleObjectsInRange(ref, Player.class, 2500))
		{
			if (!o.isDead() && (ref.getClan() != null) && (o.getClan() != null) && (AiSiegeWar.side(s, ref.getClan()) != 0) && (AiSiegeWar.side(s, o.getClan()) == AiSiegeWar.side(s, ref.getClan())) && (Math.hypot(o.getX() - g.x, o.getY() - g.y) <= 500))
			{
				n++;
			}
		}
		return n + ((Math.hypot(ref.getX() - g.x, ref.getY() - g.y) <= 500) ? 1 : 0);
	}

	private static AiSiegePlan.Gate firstGate(AiSiegePlan.Plan p)
	{
		for (AiSiegePlan.Gate g : p.route)
		{
			if (!g.wall)
			{
				return g;
			}
		}
		return null;
	}

	private static void say(Castle c, Job j, long now, String line)
	{
		if ((now - j.saidAt) > SAY_GAP_MS)
		{
			j.saidAt = now;
			AiSiegeDebug.log(c, line);
		}
	}
}
