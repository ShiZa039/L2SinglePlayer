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
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.World;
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
	/** Owner 29.12: a bot alone looks for company inside the dungeon this often (ms), this far, of a level this near, up to this many in a party. */
	static final long JOIN_GAP_MS = 10_000;
	static final int JOIN_RANGE = 1_500;
	static final int JOIN_LEVELS = 6;
	static final int JOIN_MAX = 5;
	/** Who joined a party inside a dungeon: it leaves that party when its outing is over. */
	private static final Set<String> JOINED = ConcurrentHashMap.newKeySet();
	private static final Map<String, Long> LOOKED = new ConcurrentHashMap<>();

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
			if (!me.isInParty())
			{
				joins(bot, me);
			}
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

	/**
	 * Owner 29.12 ("two of them hang about in one room and do not join ... inside one catacomb they must join each other
	 * readily"): a bot alone on its outing sees another bot of the outings near - alone, or the leader of the bots' party - and
	 * joins it: they walk the rooms as one group. Of two bots alone the one with the greater id joins the other.
	 */
	private static void joins(AiBot bot, Player me)
	{
		final long now = System.currentTimeMillis();
		final Long last = LOOKED.get(bot.getName());
		if (((last != null) && ((now - last) < JOIN_GAP_MS)) || bot.isUnderAttack())
		{
			return;
		}
		LOOKED.put(bot.getName(), now);
		for (Player near : World.getVisibleObjectsInRange(me, Player.class, JOIN_RANGE))
		{
			final Player lead = near.isInParty() ? near.getParty().getLeader() : near;
			if ((lead == null) || (lead == me) || lead.isDead() || near.isDead() || (Math.abs(near.getZ() - me.getZ()) > 300) || (Math.abs(lead.getLevel() - me.getLevel()) > JOIN_LEVELS) || !AiBotManager.getInstance().isBot(lead))
			{
				continue;
			}
			final AiBot other = AiBotManager.getInstance().getBot(lead.getName());
			if ((other == null) || (other.getHunt().dungeonUntil() <= 0) || (lead.isInParty() ? lead.getParty().getMemberCount() >= JOIN_MAX : lead.getObjectId() > me.getObjectId()))
			{
				continue;
			}
			final String why = AiSocial.acceptPartyInvite(me, lead);
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "SIGNS", "WALK " + (why == null ? "joins " + lead.getName() + " inside the dungeon - they walk the rooms together" : "does not join " + lead.getName() + ": " + why));
			}
			if (why == null)
			{
				JOINED.add(bot.getName().toLowerCase(Locale.ROOT));
				final int id = AiSignsTactic.walkKey(me.getObjectId());
				GROUPS.remove(id);
				TIMES.remove(id);
				AiDungeonLabDrive.liveCloses(id);
				return;
			}
		}
	}

	/** AiHunt.leaveDungeon: the outing of the bot is over - a party made inside the dungeon does not go on outside it. */
	static void left(AiBot bot)
	{
		final Player me = bot.getPlayer();
		final boolean joined = JOINED.remove(bot.getName().toLowerCase(Locale.ROOT));
		LOOKED.remove(bot.getName());
		if (me != null)
		{
			// The review of 29.12 ("a new outing gets the walk of the last one"): the walk named after this bot ends with its outing -
			// the next outing begins a new one, in the dungeon it enters then.
			final int id = AiSignsTactic.walkKey(me.getObjectId());
			GROUPS.remove(id);
			TIMES.remove(id);
			AiDungeonLabDrive.liveCloses(id);
		}
		if ((me == null) || !me.isInParty())
		{
			return;
		}
		try
		{
			if (joined)
			{
				AiSocial.leaveParty(me);
			}
			else if (me.getParty().isLeader(me))
			{
				for (Player m : new ArrayList<>(me.getParty().getMembers()))
				{
					if ((m != me) && JOINED.remove(m.getName().toLowerCase(Locale.ROOT)))
					{
						AiSocial.leaveParty(m); // Its leader is gone: it walks the rooms alone again and may join another.
					}
				}
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiSignsWalk: left of " + bot.getName(), e);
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
		AiDungeonLabState.Group g = GROUPS.get(id);
		final long[] t = TIMES.get(id);
		if ((g != null) && make && (t != null) && ((System.currentTimeMillis() - t[1]) > GONE_MS))
		{
			// The review of 29.12: a walk nobody stepped for GONE_MS is an old one (its end was missed) - it is not gone on with.
			GROUPS.remove(id);
			TIMES.remove(id);
			AiDungeonLabDrive.liveCloses(id);
			g = null;
		}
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
