package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.l2jmobius.gameserver.entity.World;

/**
 * ADR-0117 harness (owner report 25.12: Ulanor stepped back off the map): the pure rules of the edge of the world and of the leash, and
 * the places of the source that must ask them. No game, no database, no KB. The project root is the argument.
 */
public class EdgeTest
{
	private static int _ok;
	private static int _bad;

	private static void check(boolean cond, String what)
	{
		if (cond)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("FAIL: " + what);
		}
	}

	private static void has(Path root, String file, String text) throws Exception
	{
		final String src = Files.readString(root.resolve("src").resolve("aibots").resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
		check(src.contains(text), file + " lacks: " + text);
	}

	public static void main(String[] args) throws Exception
	{
		final int x0 = World.WORLD_X_MIN;
		check(AiMove.edgeDistance(x0, 0) == 0, "distance on the edge");
		check(AiMove.edgeDistance(-131076, 94219) == -4, "Ulanor 25.12 is beyond");
		check(AiMove.edgeDistance(World.WORLD_X_MAX - 10, 0) == 10, "east edge");
		check(AiMove.edgeDistance(0, World.WORLD_Y_MIN + 7) == 7, "north edge");
		check(AiMove.edgeDistance(0, World.WORLD_Y_MAX - 7) == 7, "south edge");
		check(AiMove.EDGE_RESCUE < AiMove.EDGE_STEP, "the rescue is inside the strip of no steps");
		check(AiMove.edgeSafe(0, 0, 650, 0), "a step in the middle");
		check(!AiMove.edgeSafe(x0 + 2100, 0, x0 + 1900, 0), "no step into the strip");
		check(!AiMove.edgeSafe(x0 + 1800, 0, x0 + 1600, 0), "in the strip - no step towards the edge");
		check(AiMove.edgeSafe(x0 + 1600, 0, x0 + 1900, 0), "in the strip - a step out is taken");
		check(AiMove.edgeSafe(x0 + 1600, 0, x0 + 1600, 400), "in the strip - along the edge");

		check(!AiTacticsKite.newLeash(700, 600), "the same fight keeps its leash");
		check(AiTacticsKite.newLeash(AiTacticsKite.LEASH_RESET_MS + 1, 600), "a new fight");
		check(AiTacticsKite.newLeash(700, 5000), "far from the old place");
		check(!AiTacticsKite.newLeash(700, AiTacticsKite.LEASH), "at the end of the leash it stays");

		final Path root = Path.of(args[0]);
		has(root, "AiTactics.java", "AiMove.edgeSafe(me.getX(), me.getY(), x, y) && canWalk(me, x, y, z)");
		has(root, "AiTacticsKite.java", "retreat(st, me, AiTactics.away(me, threat, step), now)");
		has(root, "AiTacticsKite.java", "!AiMove.edgeSafe(me.getX(), me.getY(), x, y)");
		has(root, "AiTacticsFight.java", "AiTacticsKite.retreat(st, me, away, now)");
		has(root, "AiTacticsFight.java", "AiTacticsKite.retreat(st, me, away(me, m, 300), now)");
		has(root, "AiHunt.java", "AiMove.edgeSafe(player.getX(), player.getY(), x, y) && geo.canMoveToTarget(");
		has(root, "AiHunt.java", "AiMove.edgeSafe(player.getX(), player.getY(), x, y) && _bot.getMove().canReach(x, y, z)");
		has(root, "AiCombat.java", "!AiMove.edgeSafe(me.getX(), me.getY(), x, y)");
		has(root, "AiBot.java", "if (edgeRescue(p))");
		has(root, "AiBot.java", "p.getLocation().setXYZ(");

		System.out.println(_bad == 0 ? "EDGE TEST ALL OK (" + _ok + ")" : "EDGE TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
		System.exit(_bad == 0 ? 0 : 1);
	}
}
