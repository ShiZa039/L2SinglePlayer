/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0143 (owner quiz 25.12): the owner's side of the dungeon lab - the live GM: the showcase mode (monsters do not see him), a room
 * where he stands, "take me there", his marks, Claude's lines to him.
 * Body file: core calls are allowed here (the GM's invulnerability flag, the world around him, a teleport of the GM).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Map;
import java.util.TreeMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;

/** The family of {@link AiDungeonLab} (ARCHITECTURE 18zzzzg): called only by the family; it gives nothing to anybody and moves only the GM. */
final class AiDungeonLabOwner
{
	private AiDungeonLabOwner()
	{
	}

	// ---------------------------------------------------------------- the showcase mode, the rooms

	/** A live GM by name, or the only one in the game. */
	static Player gm(String name)
	{
		for (Player pl : World.getPlayers())
		{
			if ((pl != null) && pl.isOnline() && pl.isGM() && !AiBotManager.getInstance().isBot(pl) && ((name == null) || name.isEmpty() || pl.getName().equalsIgnoreCase(name)))
			{
				return pl;
			}
		}
		return null;
	}

	/**
	 * The showcase mode (owner 25.12: "so that the monsters do not see us - only to show the catacombs"): the GM is invulnerable - the
	 * core's monsters do not take an invulnerable GM for a target; every group stops and stands. Off - he is as before.
	 */
	static String showcase(String gmName, boolean on)
	{
		final Player gm = gm(on ? gmName : AiDungeonLab._showcase.isEmpty() ? gmName : AiDungeonLab._showcase);
		if (gm == null)
		{
			AiDungeonLab._showcase = on ? AiDungeonLab._showcase : "";
			return "no GM in the game";
		}
		if (on)
		{
			for (AiDungeonLabState.Group g : AiDungeonLabState.groups())
			{
				if (AiDungeonLab.started(g.id))
				{
					AiDungeonLab.stop(g.id);
				}
			}
			gm.setInvul(true);
			AiDungeonLab._showcase = gm.getName();
			AiSocial.labLine(gm, AiDungeonLab.CLAUDE, "Режим показа включён: монстры вас не видят, группы лаборатории стоят. Комната: кнопка на странице или строка в чат: =room название | что тут и как себя вести.");
		}
		else
		{
			gm.setInvul(false);
			AiDungeonLab._showcase = "";
			AiSocial.labLine(gm, AiDungeonLab.CLAUDE, "Режим показа выключен.");
		}
		AiDungeonLabLog.add("SYS", gm.getName(), "showcase mode " + (on ? "ON (the GM is invulnerable, monsters do not see him)" : "OFF"), gm.getX(), gm.getY(), gm.getZ());
		return null;
	}

	/** What stands around a point of the world as the GM sees it: "Lith Guard Lv 35 x4 aggr, ...". */
	static String mobsAround(Player gm, int radius)
	{
		final Map<String, Integer> seen = new TreeMap<>();
		for (Monster m : World.getVisibleObjectsInRange(gm, Monster.class, radius, m -> !m.isAlikeDead()))
		{
			seen.merge(m.getName() + " Lv " + m.getLevel() + (m.isAggressive() ? " aggr" : "") + (m.isRaid() ? " RAID" : ""), 1, Integer::sum);
		}
		final StringBuilder sb = new StringBuilder();
		seen.forEach((k, v) -> sb.append(sb.length() == 0 ? "" : ", ").append(k).append(" x").append(v));
		return sb.toString();
	}

	/** A room where the GM stands: the point, the radius, his words, the monsters around. @return the id, or "!" + the reason */
	static String roomHere(String gmName, String name, int radius, String note, String dungeon)
	{
		final Player gm = gm(gmName);
		if (gm == null)
		{
			return "!no GM in the game";
		}
		final int r = radius <= 0 ? 700 : radius;
		final String place = (dungeon == null) || dungeon.isBlank() ? nearestDungeon(gm.getX(), gm.getY(), gm.getZ()) : dungeon;
		final String id = AiDungeonLabState.putRoom("", place, (name == null) || name.isBlank() ? "room" : name, gm.getX(), gm.getY(), gm.getZ(), r, note == null ? "" : note, mobsAround(gm, r));
		if (!id.startsWith("!"))
		{
			AiDungeonLabLog.add("MARK", gm.getName(), "ROOM " + id + " (" + name + ", r" + r + "): " + (note == null ? "" : note) + " | monsters: " + AiDungeonLabState.room(id).mobs(), gm.getX(), gm.getY(), gm.getZ());
			AiSocial.labLine(gm, AiDungeonLab.CLAUDE, "Комната " + id + " записана.");
		}
		return id;
	}

	/** The dungeon whose inner point is the nearest (within 25 000 and on the same deep floor), "" - none. */
	static String nearestDungeon(int x, int y, int z)
	{
		String best = "";
		double bestD = 25_000;
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			final double dist = Math.hypot(d.x() - x, d.y() - y);
			if ((dist < bestD) && (Math.abs(d.z() - z) < 3_000))
			{
				bestD = dist;
				best = d.name();
			}
		}
		return best;
	}

	/** The GM goes to a point (a room, a group's start, a bot) - the page's "take me there". */
	static String bring(String gmName, int x, int y, int z)
	{
		final Player gm = gm(gmName);
		if (gm == null)
		{
			return "no GM in the game";
		}
		final Location loc = new Location(x, y, z + 20);
		ThreadPool.execute(() -> gm.teleToLocation(loc));
		return null;
	}

	/** The GM's place and target: the page's "here" buttons and the owner's marks. */
	static int[] placeOf(String gmName)
	{
		final Player gm = gm(gmName);
		return gm == null ? null : new int[]
		{
			gm.getX(),
			gm.getY(),
			gm.getZ()
		};
	}

	// ---------------------------------------------------------------- the owner's marks, Claude's lines

	/** The owner's mark: his words, his place and target, and what every lab bot near him does at this moment (forced fact lines). */
	static void mark(Player gm, String text)
	{
		final Creature target = gm.getTarget() instanceof Creature c ? c : null;
		AiDungeonLabLog.add("MARK", gm.getName(), text + (target == null ? "" : " | his target: " + target.getName() + (target instanceof Monster m ? " Lv " + m.getLevel() : "")), gm.getX(), gm.getY(), gm.getZ());
		for (AiDungeonLabState.Spec s : AiDungeonLabState.bots())
		{
			final AiBot bot = AiDungeonLab.botOf(s.name());
			if ((bot != null) && (bot.getPlayer().calculateDistance2D(gm) < 4_000))
			{
				AiDungeonLab.fact(bot, bot.getPlayer(), true);
			}
		}
	}

	/** Claude's line into the game: a whisper to the GM under the name "Claude". */
	static String say(String gmName, String text)
	{
		final Player gm = gm(gmName);
		AiDungeonLabLog.add("CLAUDE", AiDungeonLab.CLAUDE, text);
		if (gm == null)
		{
			return "no GM in the game - the line is only on the page";
		}
		AiSocial.labLine(gm, AiDungeonLab.CLAUDE, text);
		return null;
	}

	/** The pulse keeps the showcase: a teleport or a GM command takes the flag off; a GM who left the game is forgotten. */
	static void keep()
	{
		final String shown = AiDungeonLab._showcase;
		if (shown.isEmpty())
		{
			return;
		}
		final Player gm = gm(shown);
		if (gm == null)
		{
			AiDungeonLab._showcase = ""; // He left the game: the core does not keep the flag of a character that is gone.
		}
		else if (!gm.isInvul())
		{
			gm.setInvul(true); // A teleport or a GM command took it off.
		}
	}
}
