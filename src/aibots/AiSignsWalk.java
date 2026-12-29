/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1005 (owner 28.12: "I asked to transfer the logic, how we walked there - it all worked"): the bots of the world walk a Seven
 * Signs dungeon the way the groups of the dungeon lab do - by the same driver (AiDungeonLabDrive, mode AUTO), not by a copy of it.
 * Body file: core calls are allowed here (the party, the monsters' templates).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;

/**
 * A bot alone, or a party of bots led by a bot, inside a dungeon of the Seven Signs is a group of the lab's driver made on the spot:
 * its rooms are the rooms of the dungeon as the datapack draws them ({@link AiDungeonPlan}), in the order of a walk from where the
 * group stands; its members are the bots of the party that are inside. The driver then does what it does in the lab: up to
 * "corridorMax" members - everybody walks to a point before the room, the puller brings a pack, the group rests; more - the room is
 * cleared where the group stands; only the rooms of the group's level; an empty room - the next one. The numbers are the released
 * ones of the textbook ({@link AiDungeonLabTactic#live}).
 * <p>
 * What is the world's own (owner 28.12): a room where strangers stand is passed by while a free one of the level is ahead
 * ({@link #givesWay}); the party's leader is not changed; a room with no way to it is passed by; no room left - the outing ends
 * "empty" ({@link AiHunt#dungeonCleared}).
 */
final class AiSignsWalk
{
	private static final Logger LOGGER = Logger.getLogger(AiSignsWalk.class.getName());
	/** A member farther than this from its leader is not of the walk now (it walks to the party by itself). */
	static final int FAR = 6_000;
	/** The group's pulse - not more often than this (ms). */
	static final long PULSE_MS = 1_000;
	/** A group nobody ticked for this long is forgotten (ms). */
	static final long GONE_MS = 120_000;

	private static final Map<Integer, AiDungeonLabState.Group> GROUPS = new ConcurrentHashMap<>();
	private static final Map<Integer, long[]> TIMES = new ConcurrentHashMap<>();
	private static volatile long _swept;

	private AiSignsWalk()
	{
	}

	/** AiSignsDungeon.tick: the outing's hunt - by the walk; no walk for this bot now - its usual hunt. */
	static void hunt(AiBot bot, Player me)
	{
		if (!tick(bot, me))
		{
			bot.huntTick();
		}
	}

	/**
	 * One step of the bot inside the dungeon.
	 * @return {@code true} - the walk led it this tick; {@code false} - no walk (a party led by a player, no plan of the dungeon,
	 *         the walk is over): the bot's usual behaviour
	 */
	static boolean tick(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead() || (bot.getHunt().dungeonUntil() <= 0))
		{
			return false;
		}
		try
		{
			final AiDungeonLabState.Group g = groupOf(me, true);
			if ((g == null) || g.liveRooms.isEmpty())
			{
				return false;
			}
			final long now = System.currentTimeMillis();
			synchronized (g)
			{
				g.liveNames = members(me);
				if (g.liveNames.stream().noneMatch(bot.getName()::equalsIgnoreCase))
				{
					return false;
				}
				final long[] t = TIMES.computeIfAbsent(g.id, k -> new long[2]);
				t[1] = now;
				AiDungeonLabTactic.live(true);
				try
				{
					if ((now - t[0]) >= PULSE_MS)
					{
						t[0] = now;
						AiDungeonLabDrive.liveGroup(g, now);
					}
					if ("DONE".equals(g.phase))
					{
						bot.getHunt().dungeonCleared(); // AiSignsDungeon.outingTick ends the outing "empty" in a quiet moment.
						return false;
					}
					AiDungeonLabDrive.liveBot(bot, me, g);
				}
				finally
				{
					AiDungeonLabTactic.live(false);
				}
			}
			sweep(now);
			return true;
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiSignsWalk: tick of " + bot.getName(), e);
			return false;
		}
	}

	/**
	 * AiRival (owner 28.12: "a room is taken - they try another room before they argue for it; every room is taken - then they may
	 * fight"): strangers took a monster of the bot's group inside a dungeon.
	 * @return {@code true} - the group goes to a free room of its level, no quarrel; {@code false} - no free room (or no walk): the usual dispute
	 */
	static boolean givesWay(AiBot bot, Player me, String stranger)
	{
		if ((me == null) || me.isDead() || (bot.getHunt().dungeonUntil() <= 0))
		{
			return false;
		}
		try
		{
			final AiDungeonLabState.Group g = groupOf(me, false);
			if ((g == null) || g.liveRooms.isEmpty() || (g.liveNames == null))
			{
				return false;
			}
			final boolean gone;
			synchronized (g)
			{
				AiDungeonLabTactic.live(true);
				try
				{
					gone = AiDungeonLabDrive.liveGivesWay(g, System.currentTimeMillis());
				}
				finally
				{
					AiDungeonLabTactic.live(false);
				}
			}
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "SIGNS", "WALK " + stranger + " took our monster: " + (gone ? "a free room is ahead - we go there, no quarrel" : "no free room of our level - the usual dispute for the place"));
			}
			return gone;
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiSignsWalk: givesWay of " + bot.getName(), e);
			return false;
		}
	}

	/** The one the group is named after: the bot alone, or the bot that leads its party; {@code null} - a player leads. */
	private static Player leadOf(Player me)
	{
		final Player lead = me.isInParty() ? me.getParty().getLeader() : me;
		if ((lead == null) || !AiBotManager.getInstance().isBot(lead))
		{
			return null;
		}
		final AiBot bot = AiBotManager.getInstance().getBot(lead.getName());
		return (bot != null) && (bot.getHunt().dungeonUntil() > 0) ? lead : null;
	}

	private static AiDungeonLabState.Group groupOf(Player me, boolean make)
	{
		final Player lead = leadOf(me);
		if (lead == null)
		{
			return null;
		}
		final int id = AiSignsTactic.walkKey(lead.getObjectId());
		final AiDungeonLabState.Group g = GROUPS.get(id);
		return (g != null) || !make ? g : GROUPS.computeIfAbsent(id, k -> build(k, lead));
	}

	/** The bots of the walk now, in the party's order: inside the dungeon, not far from the leader. */
	private static List<String> members(Player me)
	{
		final List<String> out = new ArrayList<>();
		if (!me.isInParty())
		{
			out.add(me.getName());
			return out;
		}
		final Player lead = me.getParty().getLeader();
		for (Player m : me.getParty().getMembers())
		{
			final AiBot b = AiBotManager.getInstance().isBot(m) ? AiBotManager.getInstance().getBot(m.getName()) : null;
			if ((b != null) && (b.getHunt().dungeonUntil() > 0) && ((lead == null) || (m.calculateDistance2D(lead) <= FAR)))
			{
				out.add(m.getName());
			}
		}
		return out;
	}

	/** The group of the walk: the rooms of the dungeon the leader stands in, nearest first from room to room. */
	private static AiDungeonLabState.Group build(int id, Player lead)
	{
		final AiDungeonLabState.Group g = new AiDungeonLabState.Group(id);
		g.mode = AiDungeonLabState.Mode.AUTO;
		g.liveRooms = new ArrayList<>();
		g.liveNames = new ArrayList<>();
		AiSignsRules.Dungeon in = null;
		double best = Double.MAX_VALUE;
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			final double far = Math.hypot(lead.getX() - d.x(), lead.getY() - d.y());
			if ((far < best) && !AiDungeonPlan.areas(d.name()).isEmpty())
			{
				best = far;
				in = d;
			}
		}
		if ((in == null) || (best > AiSignsDungeon.OUT_OF_DUNGEON))
		{
			return g; // No plan of this dungeon (no spawn files): the bot hunts as before.
		}
		g.dungeon = in.name();
		final List<AiDungeonPlan.Area> areas = AiDungeonPlan.areas(in.name());
		// Owner 29.12 ("I do not see their pull points, I cannot move one"): a room of the walk carries the lab's room that stands in
		// it - the pull point is written to it, shown on the map, and the owner's fixed one is taken. No lab room yet: made from the plan.
		String[] labIds = labRooms(areas);
		if (java.util.Arrays.asList(labIds).contains(""))
		{
			AiDungeonLabOwner.roomsFromSpawns(in.name());
			labIds = labRooms(areas);
		}
		final int[][] points = new int[areas.size()][];
		for (int i = 0; i < points.length; i++)
		{
			points[i] = new int[]
			{
				areas.get(i).x(),
				areas.get(i).y()
			};
		}
		for (int at : AiSignsTactic.walkOrder(points, lead.getX(), lead.getY()))
		{
			final AiDungeonPlan.Area a = areas.get(at);
			final StringBuilder mobs = new StringBuilder();
			for (int[] npc : a.npcs())
			{
				final NpcTemplate t = NpcData.getInstance().getTemplate(npc[0]);
				if (t != null)
				{
					mobs.append(mobs.length() == 0 ? "" : ", ").append(t.getName()).append(" Lv ").append(t.getLevel()).append(" x").append(npc.length > 1 ? npc[1] : 1);
				}
			}
			final String rid = "w" + (at + 1);
			g.rooms.add(rid);
			g.liveRooms.add(new AiDungeonLabState.Room(rid, in.name(), AiDungeonLabTactic.roomName(in.name(), at + 1), a.x(), a.y(), a.z(), AiDungeonLabTactic.roomRadius(a.reach()), labIds[at], mobs.toString()));
		}
		if (AiDebugLog.on(lead.getName()))
		{
			AiDebugLog.log(lead.getName(), "SIGNS", "WALK begins in " + in.name() + ": " + g.liveRooms.size() + " room(s) of its plan, the first " + (g.liveRooms.isEmpty() ? "-" : g.liveRooms.get(0).name()));
		}
		return g;
	}

	/** For every room of the plan: the id of the lab's room that stands inside it, "" - none. */
	private static String[] labRooms(List<AiDungeonPlan.Area> areas)
	{
		final List<AiDungeonLabState.Room> lab = AiDungeonLabState.rooms();
		final String[] out = new String[areas.size()];
		for (int i = 0; i < out.length; i++)
		{
			final AiDungeonPlan.Area a = areas.get(i);
			out[i] = "";
			for (AiDungeonLabState.Room r : lab)
			{
				if ((r.z() >= (a.minZ() - 400)) && (r.z() <= (a.maxZ() + 400)) && AiDungeonPlan.inside(a.outline(), r.x(), r.y()))
				{
					out[i] = r.id();
					break;
				}
			}
		}
		return out;
	}

	private static void sweep(long now)
	{
		if ((now - _swept) < GONE_MS)
		{
			return;
		}
		_swept = now;
		for (Map.Entry<Integer, long[]> e : TIMES.entrySet())
		{
			if ((now - e.getValue()[1]) > GONE_MS)
			{
				TIMES.remove(e.getKey());
				GROUPS.remove(e.getKey());
				AiDungeonLabDrive.liveCloses(e.getKey());
			}
		}
	}

	/** For the debug page: how many groups walk now. */
	static String state()
	{
		return String.format(Locale.ROOT, "%d group(s) of the world walk the dungeons", GROUPS.size());
	}
}
