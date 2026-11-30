/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c, stage 6 (user quiz 18.11: auction + rent): bot clans of level 2+ save for a clan hall, bid at the core's auction (the
 * bid comes from the clan warehouse - ClanHallAuction.setBid), raise when outbid by their nature, pay the rent (the core takes it
 * from the clan warehouse) and switch on functions (HP / MP regeneration, support, teleport). Body file: halls and auctions.
 * Core 18.11d (user quiz 18.11 #2: "buffs of the manager, the hall's teleport, the gathering point"): before a raid, a siege or talks
 * the members near the hall come to its manager - his support buffs (the hall's level, data/html/clanHallManager/support*.htm) and
 * his teleport when it brings them nearer; a rich clan raises the support and the teleport functions.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.data.sql.ClanHallTable;
import org.l2jmobius.gameserver.data.xml.TeleporterData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.ClanHallManager;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.residences.AuctionableHall;
import org.l2jmobius.gameserver.entity.residences.ClanHall;
import org.l2jmobius.gameserver.entity.residences.ClanHallAuction;
import org.l2jmobius.gameserver.entity.teleporter.TeleportHolder;
import org.l2jmobius.gameserver.entity.teleporter.TeleportLocation;
import org.l2jmobius.gameserver.managers.ClanHallAuctionManager;

/**
 * Clan halls (ARCHITECTURE 18zc, stage 6). The goal "HALL:auction" (AiClan.chooseGoal) costs the bid + two weeks of rent; when the
 * treasury has it the leader bids; outbid - a kind / honest / greedy clan raises once by 10 %, a cruel or warlike one up to the
 * treasury. Owned: functions once (HP regeneration 40 %, MP 10 %, support 1, teleport 1) - the fees from the clan warehouse.
 */
final class AiClanHall
{
	private static final long GAP_MS = 10 * 60_000L;
	private static final Random RND = new Random();
	/** Support buffs of each function level - {skill id, level} pairs (data/html/clanHallManager/support1..8.htm). */
	private static final int[][] SUPPORT =
	{
		{},
		{4342, 1, 4343, 1, 4344, 1, 4346, 1, 4345, 1},
		{4342, 2, 4343, 3, 4344, 3, 4346, 4, 4345, 3},
		{4342, 2, 4343, 3, 4344, 3, 4346, 4, 4345, 3},
		{4342, 2, 4343, 3, 4344, 3, 4346, 4, 4345, 3, 4347, 2, 4349, 1, 4350, 1, 4348, 2},
		{4342, 2, 4343, 3, 4344, 3, 4346, 4, 4345, 3, 4347, 2, 4349, 1, 4350, 1, 4348, 2, 4351, 2, 4352, 1, 4353, 2, 4358, 1, 4354, 1},
		{4342, 2, 4343, 3, 4344, 3, 4346, 4, 4345, 3, 4347, 2, 4349, 1, 4350, 1, 4348, 2, 4351, 2, 4352, 1, 4353, 2, 4358, 1, 4354, 1, 4355, 1, 4356, 1, 4357, 1, 4359, 1, 4360, 1},
		{4342, 2, 4343, 3, 4344, 3, 4346, 4, 4345, 3, 4347, 6, 4349, 2, 4350, 4, 4348, 6, 4351, 6, 4352, 2, 4353, 6, 4358, 3, 4354, 4},
		{4342, 2, 4343, 3, 4344, 3, 4346, 4, 4345, 3, 4347, 6, 4349, 2, 4350, 4, 4348, 6, 4351, 6, 4352, 2, 4353, 6, 4358, 3, 4354, 4, 4355, 1, 4356, 1, 4357, 1, 4359, 1, 4360, 1}
	};
	private static final Map<Integer, ClanHallManager> MANAGERS = new ConcurrentHashMap<>();
	private static final Map<String, Long> DONE = new ConcurrentHashMap<>();
	private static final Map<String, Integer> STEP = new ConcurrentHashMap<>();
	private static long _managersAt;
	private static long _last;

	private AiClanHall()
	{
	}

	static AuctionableHall hallOf(Clan clan)
	{
		return clan == null ? null : ClanHallTable.getInstance().getClanHallByOwner(clan);
	}

	/** The cheapest open auction of a hall (not the clan's own bid). */
	private static ClanHallAuction cheapest()
	{
		ClanHallAuction best = null;
		for (ClanHallAuction a : ClanHallAuctionManager.getInstance().getAuctions())
		{
			if ((a.getEndDate() > (System.currentTimeMillis() + 600_000)) && ((best == null) || (Math.max(a.getStartingBid(), a.getCurrentBid()) < Math.max(best.getStartingBid(), best.getCurrentBid()))))
			{
				best = a;
			}
		}
		return best;
	}

	static void goalOption(AiClan.State s, Clan clan, List<String[]> options)
	{
		if ((clan.getLevel() < 2) || (hallOf(clan) != null) || (clan.getAuctionBiddedAt() > 0))
		{
			return;
		}
		final ClanHallAuction a = cheapest();
		if (a == null)
		{
			return;
		}
		final AuctionableHall hall = ClanHallTable.getInstance().getAuctionableHallById(a.getItemId());
		final long bid = (long) (Math.max(a.getStartingBid(), a.getCurrentBid()) * 1.1);
		final long cost = bid + ((hall == null ? 0 : hall.getLease()) * 2L);
		options.add(new String[]
		{
			"HALL:" + a.getId(),
			Long.toString(cost),
			"клан-холл " + a.getItemName() + " (аукцион, ставка ~" + AiClan.fmt(bid) + ")",
			(s.style == AiClan.Style.KIND) || (s.style == AiClan.Style.HONOR) ? "5" : s.style == AiClan.Style.GREED ? "4" : "3"
		});
	}

	static boolean goalDone(AiClan.State s, Clan clan)
	{
		if (!s.goal.startsWith("HALL:"))
		{
			return false;
		}
		final ClanHallAuction a = ClanHallAuctionManager.getInstance().getAuction(Integer.parseInt(s.goal.substring(5)));
		return (hallOf(clan) != null) || (a == null);
	}

	static void tick(long now)
	{
		if ((now - _last) < GAP_MS)
		{
			return;
		}
		_last = now;
		for (AiClan.State s : AiClan.states())
		{
			final Clan clan = s.clan();
			if ((clan == null) || !AiClan.botLed(clan))
			{
				continue;
			}
			final AuctionableHall hall = hallOf(clan);
			if (hall != null)
			{
				functions(s, clan, hall);
				continue;
			}
			if (!s.goal.startsWith("HALL:"))
			{
				continue;
			}
			final ClanHallAuction a = ClanHallAuctionManager.getInstance().getAuction(Integer.parseInt(s.goal.substring(5)));
			final Player leader = AiClanCore.leader(clan);
			if ((a == null) || (leader == null))
			{
				continue;
			}
			final boolean mine = a.getHighestBidderId() == clan.getId();
			if (mine)
			{
				continue;
			}
			final long treasury = AiClanCore.treasury(clan);
			final long min = (long) (Math.max(a.getStartingBid(), a.getCurrentBid()) * 1.05) + 1;
			final boolean bold = (s.style == AiClan.Style.WAR) || (s.style == AiClan.Style.CRUEL);
			final long bid = bold ? Math.min(treasury - 100_000, (long) (min * 1.3)) : min;
			if ((bid < min) || (bid > treasury) || (bid > Integer.MAX_VALUE) || ((clan.getAuctionBiddedAt() > 0) && !bold && (RND.nextDouble() > 0.5)))
			{
				continue;
			}
			a.setBid(leader, (int) bid);
			s.lastSpend = now;
			s.log("ставка " + AiClan.fmt(bid) + " на клан-холл " + a.getItemName());
			final AiBot lb = AiClan.bot(leader.getName());
			if (lb != null)
			{
				AiClanTalk.event(s, clan, lb, "Ты поставил" + lb.getPersona().g("", "а") + " " + AiClan.fmt(bid) + " из казны на аукционе клан-холла " + a.getItemName() + ". Скажи клану.", "Поставил на холл " + a.getItemName() + " " + AiClan.fmt(bid) + ". Держим кулаки.");
			}
		}
	}

	/**
	 * Functions of a new hall, once: HP 40 %, MP 10 %, support 1, teleport 1 - if the treasury pays them. Core 18.11d: then hourly a
	 * richer treasury raises the support (to 4 from 2 kk, to 6 from 6 kk) and the teleport (to 2 from 3 kk).
	 */
	private static void functions(AiClan.State s, Clan clan, AuctionableHall hall)
	{
		if (s.num("hallFuncs:" + hall.getId(), 0) > 0)
		{
			upgrade(s, clan, hall);
			return;
		}
		final Player leader = AiClanCore.leader(clan);
		if ((leader == null) || (AiClanCore.treasury(clan) < 300_000))
		{
			return;
		}
		s.set("hallFuncs:" + hall.getId(), System.currentTimeMillis());
		int on = 0;
		on += hall.updateFunctions(leader, ClanHall.FUNC_RESTORE_HP, 40, FeatureConfig.CH_HPREG2_FEE, FeatureConfig.CH_HPREG_FEE_RATIO, hall.getFunction(ClanHall.FUNC_RESTORE_HP) == null) ? 1 : 0;
		on += hall.updateFunctions(leader, ClanHall.FUNC_RESTORE_MP, 10, FeatureConfig.CH_MPREG2_FEE, FeatureConfig.CH_MPREG_FEE_RATIO, hall.getFunction(ClanHall.FUNC_RESTORE_MP) == null) ? 1 : 0;
		on += hall.updateFunctions(leader, ClanHall.FUNC_SUPPORT, 1, FeatureConfig.CH_SUPPORT1_FEE, FeatureConfig.CH_SUPPORT_FEE_RATIO, hall.getFunction(ClanHall.FUNC_SUPPORT) == null) ? 1 : 0;
		on += hall.updateFunctions(leader, ClanHall.FUNC_TELEPORT, 1, FeatureConfig.CH_TELE1_FEE, FeatureConfig.CH_TELE_FEE_RATIO, hall.getFunction(ClanHall.FUNC_TELEPORT) == null) ? 1 : 0;
		s.log("клан-холл " + hall.getName() + ": включено функций " + on);
		AiChronicle.note(AiClanCore.leaderName(clan), "клан " + clan.getName() + " обзавёлся клан-холлом " + hall.getName(), 3);
		AiClanCore.announce("Клан " + clan.getName() + " получил клан-холл " + hall.getName() + ".");
	}

	private static void upgrade(AiClan.State s, Clan clan, AuctionableHall hall)
	{
		final long now = System.currentTimeMillis();
		if ((now - s.num("hallUp:" + hall.getId(), 0)) < 3_600_000L)
		{
			return;
		}
		s.set("hallUp:" + hall.getId(), now);
		final Player leader = AiClanCore.leader(clan);
		if (leader == null)
		{
			return;
		}
		final long treasury = AiClanCore.treasury(clan);
		final ClanHall.ClanHallFunction sup = hall.getFunction(ClanHall.FUNC_SUPPORT);
		final int have = sup == null ? 0 : sup.getLevel();
		final int want = treasury >= 6_000_000 ? 6 : treasury >= 2_000_000 ? 4 : have;
		if (want > have)
		{
			final int fee = want >= 6 ? FeatureConfig.CH_SUPPORT6_FEE : FeatureConfig.CH_SUPPORT4_FEE;
			if (hall.updateFunctions(leader, ClanHall.FUNC_SUPPORT, want, fee, FeatureConfig.CH_SUPPORT_FEE_RATIO, sup == null))
			{
				s.log("клан-холл " + hall.getName() + ": поддержка " + want + " уровня (бафы управляющего)");
			}
		}
		final ClanHall.ClanHallFunction tele = hall.getFunction(ClanHall.FUNC_TELEPORT);
		if ((treasury >= 3_000_000) && ((tele == null) || (tele.getLevel() < 2)))
		{
			if (hall.updateFunctions(leader, ClanHall.FUNC_TELEPORT, 2, FeatureConfig.CH_TELE2_FEE, FeatureConfig.CH_TELE_FEE_RATIO, tele == null))
			{
				s.log("клан-холл " + hall.getName() + ": телепорт 2 уровня (дальние места)");
			}
		}
	}

	// ---------------------------------------------------------------- the hall as the clan's home (Core 18.11d)

	/** The manager NPC of a hall (found among the world's NPCs, refreshed every 30 min). */
	static ClanHallManager manager(ClanHall hall)
	{
		final long now = System.currentTimeMillis();
		if (MANAGERS.isEmpty() || ((now - _managersAt) > 1_800_000L))
		{
			_managersAt = now;
			final Map<Integer, ClanHallManager> found = new ConcurrentHashMap<>();
			for (WorldObject o : World.getVisibleObjects())
			{
				if ((o instanceof ClanHallManager m) && (m.getClanHall() != null))
				{
					found.put(m.getClanHall().getId(), m);
				}
			}
			MANAGERS.clear();
			MANAGERS.putAll(found);
		}
		return MANAGERS.get(hall.getId());
	}

	/** The hall teleport location that brings the bot nearest to the target, if much nearer than walking from here. */
	private static int teleportIndex(ClanHallManager m, int level, Player me, int x, int y, int z)
	{
		final TeleportHolder holder = TeleporterData.getInstance().getHolder(m.getId(), "tel" + level);
		if (holder == null)
		{
			return -1;
		}
		final Location to = new Location(x, y, z);
		final double now = me.calculateDistance2D(to);
		int best = -1;
		double bd = now - 6000;
		final List<TeleportLocation> list = new ArrayList<>(holder.getLocations());
		for (int i = 0; i < list.size(); i++)
		{
			final TeleportLocation l = list.get(i);
			final double d = Math.hypot(l.getX() - x, l.getY() - y);
			if ((d < bd) && (me.getAdena() >= (l.getFeeCount() + 20_000)))
			{
				bd = d;
				best = i;
			}
		}
		return best;
	}

	/**
	 * Before a raid, a siege or talks (user 18.11 #2): a member within 6000 of his clan's hall goes to its manager, takes the support
	 * buffs (one a tick - the manager casts them) and his teleport when it brings him nearer to {@code x, y}. Once per 20 minutes.
	 * @return {@code true} while the hall holds the bot
	 */
	static boolean prepare(AiBot bot, Player me, int x, int y, int z)
	{
		final String k = bot.getName().toLowerCase();
		final long now = System.currentTimeMillis();
		if ((now - DONE.getOrDefault(k, 0L)) < 1_200_000L)
		{
			return false;
		}
		final AuctionableHall hall = hallOf(me.getClan());
		final ClanHallManager m = hall == null ? null : manager(hall);
		if ((m == null) || (me.calculateDistance2D(m) > 6000) || bot.getCombat().isFighting())
		{
			DONE.put(k, now);
			return false;
		}
		final ClanHall.ClanHallFunction sup = hall.getFunction(ClanHall.FUNC_SUPPORT);
		final ClanHall.ClanHallFunction tele = hall.getFunction(ClanHall.FUNC_TELEPORT);
		final int supLevel = sup == null ? 0 : Math.min(8, sup.getLevel());
		final int step = STEP.getOrDefault(k, 0);
		final boolean buffs = (supLevel > 0) && ((step * 2) < SUPPORT[supLevel].length);
		final int teleIndex = (tele == null) || (tele.getLevel() <= 0) ? -1 : teleportIndex(m, Math.min(2, tele.getLevel()), me, x, y, z);
		if (!buffs && (teleIndex < 0))
		{
			finish(bot, k, now, step > 0 ? "взял" + bot.getPersona().g("", "а") + " бафы управляющего клан-холла " + hall.getName() : null);
			return false;
		}
		if (me.calculateDistance3D(m) > 150)
		{
			bot.go(m.getX(), m.getY(), m.getZ(), 100, "в клан-холл " + hall.getName() + " (бафы управляющего, сбор клана)");
			return true;
		}
		if (buffs)
		{
			if (!m.isCastingNow())
			{
				final int[] list = SUPPORT[supLevel];
				m.onBypassFeedback(me, "support " + list[step * 2] + " " + list[(step * 2) + 1]);
				STEP.put(k, step + 1);
			}
			return true;
		}
		finish(bot, k, now, step > 0 ? "взял" + bot.getPersona().g("", "а") + " бафы управляющего клан-холла " + hall.getName() : null);
		m.onBypassFeedback(me, "goto " + teleIndex);
		bot.event("clan", "телепорт клан-холла " + hall.getName() + " ближе к цели");
		return true;
	}

	private static void finish(AiBot bot, String k, long now, String event)
	{
		DONE.put(k, now);
		STEP.remove(k);
		if (event != null)
		{
			bot.event("clan", event);
		}
	}

	/** For the board: "Холл X (оплачен до ...)". */
	static String hallText(Clan clan)
	{
		final AuctionableHall h = hallOf(clan);
		return h == null ? "" : h.getName() + (h.getPaid() ? "" : " (не оплачен)");
	}
}
