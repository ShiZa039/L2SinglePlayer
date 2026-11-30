/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11 quiz "Seven Signs"): two guides next to the priests of every big town - one sends into the necropolises, the
 * other into the catacombs, inside, where the Ziggurat gatekeeper of the entrance puts a player, free of charge, by the rules of the Seven
 * Signs (the competition week - every participant; the seal validation week - the winners holding the seal of the place; a draw - every
 * participant). The bots use them the same way (a talk, a button). And the three Mammon NPCs (Merchant, Blacksmith, Black Marketeer)
 * stand in Giran next to the priests for good - everybody, every week (their own wandering spawns stay as they are).
 * Datapack script, compiled by the game server at start; the rules live in org.l2jmobius.gameserver.aibots.AiSignsRules.
 */
package custom.SevenSignsGuides;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.aibots.AiSignsRules;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.script.Script;

public class SevenSignsGuides extends Script
{
	private static final Logger LOGGER = Logger.getLogger(SevenSignsGuides.class.getName());

	/** Priests of Dawn of the big towns {x, y, z, heading} (spawns/<Town>/<Town>NPCs.xml): the guides stand around them. */
	private static final int[][] PRIESTS =
	{
		// @formatter:off
		{-80555, 150387, -3040, 45000},  // Gludin Village (31078)
		{-13953, 121454, -2984, 33000},  // Town of Gludio (31079)
		{16354, 142870, -2696, 15000},   // Town of Dion (31080)
		{83369, 149273, -3400, 32500},   // Town of Giran (31081)
		{111386, 220908, -3544, 16000},  // Heine (31082)
		{83106, 54015, -1488, 32500},    // Town of Oren (31083)
		{146983, 26645, -2200, 16500},   // Town of Aden (31084)
		{115136, 74767, -2608, 62000},   // Hunters Village (31168)
		{148256, -55504, -2779, 60000},  // Town of Goddard (31692)
		{45664, -50368, -800, 29000},    // Town of Rune (31694)
		{86795, -143128, -1341, 21621},  // Town of Schuttgart (31997)
		// @formatter:on
	};
	/** The priest of Giran (index in PRIESTS) - the Mammon NPCs stand around him. */
	private static final int GIRAN = 3;

	private SevenSignsGuides()
	{
		addStartNpc(AiSignsRules.NECRO_GUIDE, AiSignsRules.CATA_GUIDE);
		addTalkId(AiSignsRules.NECRO_GUIDE, AiSignsRules.CATA_GUIDE);
		addFirstTalkId(AiSignsRules.NECRO_GUIDE, AiSignsRules.CATA_GUIDE);
		spawnAll();
	}

	// ------------------------------------------------------------------ spawning

	private void spawnAll()
	{
		final GeoEngine geo = GeoEngine.getInstance();
		int guides = 0;
		int mammon = 0;
		for (int i = 0; i < PRIESTS.length; i++)
		{
			final int[] priest = PRIESTS[i];
			final List<int[]> used = new ArrayList<>();
			final double facing = Math.toRadians((priest[3] & 0xFFFF) * 360.0 / 65536);
			final List<Integer> ids = new ArrayList<>(List.of(AiSignsRules.NECRO_GUIDE, AiSignsRules.CATA_GUIDE));
			if (i == GIRAN)
			{
				ids.addAll(List.of(AiSignsRules.MAMMON_MERCHANT, AiSignsRules.MAMMON_BLACKSMITH, AiSignsRules.MAMMON_MARKETEER));
			}
			for (int npcId : ids)
			{
				final int[] pos = findFreeSpot(geo, priest, facing, used);
				if (pos == null)
				{
					LOGGER.warning(getClass().getSimpleName() + ": no free spot near the priest at " + priest[0] + "," + priest[1] + " for NPC " + npcId);
					continue;
				}
				used.add(pos);
				addSpawn(npcId, pos[0], pos[1], pos[2], priest[3] & 0xFFFF, false, 0);
				if (npcId >= AiSignsRules.NECRO_GUIDE)
				{
					guides++;
				}
				else
				{
					mammon++;
				}
			}
		}
		LOGGER.info(getClass().getSimpleName() + ": spawned " + guides + " dungeon guides near " + PRIESTS.length + " town priests and " + mammon + " Mammon NPCs in Giran.");
	}

	/** A walkable spot 90-220 units from the priest, to its sides first, reachable in a straight line, 60+ units from the others. */
	private static int[] findFreeSpot(GeoEngine geo, int[] at, double facing, List<int[]> used)
	{
		final int[] angles =
		{
			70,
			-70,
			100,
			-100,
			45,
			-45,
			130,
			-130,
			25,
			-25,
			160,
			-160,
			180,
			0
		};
		for (int radius = 90; radius <= 220; radius += 30)
		{
			for (int angle : angles)
			{
				final double a = facing + Math.toRadians(angle);
				final int x = at[0] + (int) Math.round(Math.cos(a) * radius);
				final int y = at[1] + (int) Math.round(Math.sin(a) * radius);
				final int z = geo.hasGeo(x, y) ? geo.getHeight(x, y, at[2]) : at[2];
				if (Math.abs(z - at[2]) > 40)
				{
					continue;
				}
				if (geo.hasGeo(x, y) && !geo.canMoveToTarget(at[0], at[1], at[2], x, y, z, 0))
				{
					continue;
				}
				boolean free = true;
				for (int[] p : used)
				{
					if (Math.hypot(p[0] - x, p[1] - y) < 60)
					{
						free = false;
						break;
					}
				}
				if (free)
				{
					return new int[]
					{
						x,
						y,
						z
					};
				}
			}
		}
		return null;
	}

	// ------------------------------------------------------------------ dialogs

	@Override
	public String onFirstTalk(Npc npc, Player player)
	{
		return listPage(npc, player, null);
	}

	@Override
	public String onEvent(String event, Npc npc, Player player)
	{
		if ((npc == null) || (player == null))
		{
			return null;
		}
		if (!event.startsWith("go "))
		{
			return listPage(npc, player, null);
		}
		final boolean necro = npc.getId() == AiSignsRules.NECRO_GUIDE;
		final int index;
		try
		{
			index = Integer.parseInt(event.substring(3).trim());
		}
		catch (NumberFormatException e)
		{
			return listPage(npc, player, null);
		}
		if ((index < 0) || (index >= AiSignsRules.DUNGEONS.size()) || (AiSignsRules.DUNGEONS.get(index).necro() != necro))
		{
			return listPage(npc, player, null);
		}
		final String why = AiSignsRules.whyNot(player, necro);
		if (why != null)
		{
			return listPage(npc, player, why);
		}
		if (player.isInCombat() || player.isCastingNow() || player.isDead())
		{
			return listPage(npc, player, "Not in the middle of a fight.");
		}
		final AiSignsRules.Dungeon d = AiSignsRules.DUNGEONS.get(index);
		player.teleToLocation(d.x(), d.y(), d.z());
		player.setIn7sDungeon(true); // As the Ziggurat gatekeeper does: the losers are sent out at the change of the period.
		return null;
	}

	private String listPage(Npc npc, Player player, String message)
	{
		final boolean necro = npc.getId() == AiSignsRules.NECRO_GUIDE;
		final StringBuilder sb = new StringBuilder();
		sb.append("I can take you inside any ").append(necro ? "necropolis" : "catacomb").append(" at once, free of charge.<br1>");
		sb.append("<font color=\"808080\">").append(AiSignsRules.periodLine()).append("</font><br>");
		if (message != null)
		{
			sb.append("<font color=\"FF6060\">").append(message).append("</font><br><br>");
		}
		final String why = AiSignsRules.whyNot(player, necro);
		if ((why != null) && (message == null))
		{
			sb.append("<font color=\"LEVEL\">").append(why).append("</font><br><br>");
		}
		for (int i = 0; i < AiSignsRules.DUNGEONS.size(); i++)
		{
			final AiSignsRules.Dungeon d = AiSignsRules.DUNGEONS.get(i);
			if (d.necro() != necro)
			{
				continue;
			}
			final String label = d.name() + " (Lv " + d.minLevel() + "-" + d.maxLevel() + ")";
			if (why == null)
			{
				sb.append("<a action=\"bypass -h Script SevenSignsGuides go ").append(i).append("\">").append(label).append("</a><br1>");
			}
			else
			{
				sb.append("<font color=\"808080\">").append(label).append("</font><br1>");
			}
		}
		sb.append("<br><font color=\"808080\">To leave: a Scroll of Escape, or /unstuck.</font>");
		return "<html><title>" + (necro ? "Necropolis Guide" : "Catacomb Guide") + "</title><body>" + sb + "</body></html>";
	}

	public static void main(String[] args)
	{
		new SevenSignsGuides();
	}
}
