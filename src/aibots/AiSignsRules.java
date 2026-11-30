/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11 quiz "Seven Signs"): the rules shared by the datapack NPCs (scripts/custom/SevenSignsGuides) and the bots -
 * the 14 dungeons of the Seven Signs (where the Ziggurat gatekeeper of the entrance puts a player inside), the access to them by the
 * rules of the game, the Mammon NPCs.
 * Logic only, read-only core calls (SevenSigns getters).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;

import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.mechanics.sevensigns.SevenSigns;

/**
 * Who may enter a necropolis / a catacomb - the same check as the datapack's Ziggurat gatekeeper (DungeonGatekeeper "necro" / "cata"):
 * the competition week (and the 15-minute recruiting / results periods) - every registered participant; the seal validation week - when
 * a side won, only that side and only if it also holds the seal of the place (Avarice - necropolises, Gnosis - catacombs); a draw - every
 * participant. The server options "open necropolis / catacombs" (Feature.ini) open them for everyone.
 */
public final class AiSignsRules
{
	/** Core 19.11b NPCs next to the priests of every big town (data/stats/npcs/custom/LiveServer.xml). */
	public static final int NECRO_GUIDE = 50130;
	public static final int CATA_GUIDE = 50131;
	/** User 19.11: the Mammon NPCs stand in Giran for good (scripts/custom/SevenSignsGuides), besides their own wandering spawns. */
	public static final int MAMMON_MERCHANT = SevenSigns.MAMMON_MERCHANT_ID;
	public static final int MAMMON_BLACKSMITH = SevenSigns.MAMMON_BLACKSMITH_ID;
	public static final int MAMMON_MARKETEER = SevenSigns.MAMMON_MARKETEER_ID;
	public static final int ANCIENT_ADENA = 5575;
	public static final int BLANK_SCROLL = 5965;

	/**
	 * One dungeon: the name on the guide's list, necropolis or catacomb, the spot inside where the entrance gatekeeper puts a player
	 * (data/teleporters/dungeon/311xx.xml), the level of its monsters (kb hunting_zones.json) and the datapack spawn file of its
	 * monsters (the hunting zones of the bots are matched by it).
	 */
	public record Dungeon(String name, boolean necro, int x, int y, int z, int minLevel, int maxLevel, String spawnFile)
	{
	}

	// @formatter:off
	public static final List<Dungeon> DUNGEONS = List.of(
		new Dungeon("Necropolis of Sacrifice", true, -41570, 209785, -5089, 20, 30, "NecropolisOfSacrifice"),
		new Dungeon("The Pilgrim's Necropolis", true, 45251, 123890, -5415, 32, 40, "NecropolisOfThePilgrims"),
		new Dungeon("Necropolis of Worship", true, 111273, 174015, -5417, 42, 51, "NecropolisOfWorship"),
		new Dungeon("The Patriot's Necropolis", true, -21726, 77385, -5177, 52, 60, "NecropolisOfThePatriots"),
		new Dungeon("Necropolis of Devotion", true, -52254, 79103, -4743, 60, 67, "NecropolisOfDevotion"),
		new Dungeon("Necropolis of Martyrdom", true, 118308, 132800, -4833, 65, 72, "NecropolisOfMartyrdom"),
		new Dungeon("The Saint's Necropolis", true, 83000, 209213, -5443, 70, 78, "NecropolisOfTheSaints"),
		new Dungeon("Disciple's Necropolis", true, 172251, -17605, -4903, 70, 80, "NecropolisOfTheDisciples"),
		new Dungeon("Catacomb of the Heretic", false, -53174, -250275, -7911, 30, 40, "CatacombOfTheHeretic"),
		new Dungeon("Catacomb of the Branded", false, 46217, 170290, -4983, 40, 51, "CatacombOfTheBranded"),
		new Dungeon("Catacomb of the Apostate", false, -20230, -250780, -8168, 50, 60, "CatacombOfTheApostate"),
		new Dungeon("Catacomb of the Witch", false, 140404, 79678, -5431, 60, 72, "CatacombOfTheWitch"),
		new Dungeon("Catacomb of Dark Omens", false, -19500, 13508, -4905, 72, 80, "CatacombOfDarkOmens"),
		new Dungeon("Catacomb of the Forbidden Path", false, 12521, -248481, -9585, 75, 80, "CatacombOfTheForbiddenPath"));
	// @formatter:on

	private AiSignsRules()
	{
	}

	/** The dungeon of a datapack spawn file name ("NecropolisOfWorship"), or {@code null}. */
	public static Dungeon bySpawnFile(String file)
	{
		for (Dungeon d : DUNGEONS)
		{
			if (d.spawnFile().equalsIgnoreCase(file))
			{
				return d;
			}
		}
		return null;
	}

	/** @return {@code null} if the player may enter a dungeon of this kind now, else the reason (English, for the NPC window). */
	public static String whyNot(Player player, boolean necro)
	{
		if (player == null)
		{
			return "Nobody to send.";
		}
		if (necro ? FeatureConfig.ALT_SEVENSIGNS_OPEN_NECROPOLIS : FeatureConfig.ALT_SEVENSIGNS_OPEN_CATACUMBS)
		{
			return null;
		}
		final SevenSigns ss = SevenSigns.getInstance();
		final int cabal = ss.getPlayerCabal(player.getObjectId());
		if (cabal == SevenSigns.CABAL_NULL)
		{
			return "Only the participants of the Seven Signs may enter. Register with a Priest of Dawn or a Dusk Priestess first.";
		}
		if (!ss.isSealValidationPeriod())
		{
			return null; // The competition week: every participant.
		}
		final int winner = ss.getCabalHighestScore();
		if (winner == SevenSigns.CABAL_NULL)
		{
			return null; // A draw: every participant.
		}
		final int seal = necro ? SevenSigns.SEAL_AVARICE : SevenSigns.SEAL_GNOSIS;
		if ((cabal != winner) || (ss.getSealOwner(seal) != winner))
		{
			return "This week only the " + SevenSigns.getCabalName(winner) + " holding the " + SevenSigns.getSealName(seal, false) + " may enter the " + (necro ? "necropolises." : "catacombs.");
		}
		return null;
	}

	/** {@code true} if the player may enter a dungeon of this kind now. */
	public static boolean canEnter(Player player, boolean necro)
	{
		return whyNot(player, necro) == null;
	}

	/** The week's state in a short English line (the guides' windows, the GM page). */
	public static String periodLine()
	{
		final SevenSigns ss = SevenSigns.getInstance();
		final long mins = Math.max(0, ss.getMilliToPeriodChange() / 60_000);
		final String left = mins >= 1440 ? (mins / 1440) + " d " + ((mins % 1440) / 60) + " h" : mins >= 60 ? (mins / 60) + " h " + (mins % 60) + " min" : mins + " min";
		final StringBuilder sb = new StringBuilder(ss.getCurrentPeriodName()).append(" (cycle ").append(ss.getCurrentCycle()).append("), changes in ").append(left);
		if (ss.isSealValidationPeriod())
		{
			final int winner = ss.getCabalHighestScore();
			sb.append(". Winner: ").append(winner == SevenSigns.CABAL_NULL ? "draw" : SevenSigns.getCabalName(winner));
			sb.append(", Avarice: ").append(SevenSigns.getCabalShortName(ss.getSealOwner(SevenSigns.SEAL_AVARICE)));
			sb.append(", Gnosis: ").append(SevenSigns.getCabalShortName(ss.getSealOwner(SevenSigns.SEAL_GNOSIS)));
			sb.append(", Strife: ").append(SevenSigns.getCabalShortName(ss.getSealOwner(SevenSigns.SEAL_STRIFE)));
		}
		else
		{
			sb.append(". Score dawn ").append(ss.getCurrentScore(SevenSigns.CABAL_DAWN)).append(" / dusk ").append(ss.getCurrentScore(SevenSigns.CABAL_DUSK));
			sb.append(", members ").append(ss.getTotalMembers(SevenSigns.CABAL_DAWN)).append(" / ").append(ss.getTotalMembers(SevenSigns.CABAL_DUSK));
		}
		return sb.toString();
	}
}
