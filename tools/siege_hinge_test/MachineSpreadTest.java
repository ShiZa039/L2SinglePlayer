package org.l2jmobius.gameserver.aibots;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Core 27.11g harness: the dwarves' machines - one on the gate, the others on the walls, the rest on the gate in other places. */
public class MachineSpreadTest
{
	static int ok;
	static int bad;

	static void check(boolean c, String what)
	{
		System.out.println((c ? "ok   " : "FAIL ") + what);
		if (c)
		{
			ok++;
		}
		else
		{
			bad++;
		}
	}

	static AiSiegePlan.Gate gate(String name, boolean wall, int x, int y)
	{
		final AiSiegePlan.Gate g = new AiSiegePlan.Gate(name, wall);
		g.x = x;
		g.y = y;
		g.z = -2768;
		g.out = new AiSiegePlan.Pt(x, y + 250, -2768);
		g.in = new AiSiegePlan.Pt(x, y - 250, -2768);
		return g;
	}

	public static void main(String[] args)
	{
		org.l2jmobius.gameserver.config.GeoEngineConfig.GEODATA_PATH = java.nio.file.Path.of(args[0]);
		final AiSiegePlan.Plan p = new AiSiegePlan.Plan(1, "Gludio");
		p.hq = new AiSiegePlan.Pt(-18408, 114313, -2776);
		final AiSiegePlan.Gate outer = gate("outter", false, -18350, 113065);
		final AiSiegePlan.Gate inner = gate("inner", false, -18113, 110520);
		final AiSiegePlan.Gate wallW = gate("wall", true, -19912, 111381);
		final AiSiegePlan.Gate wallE = gate("wall", true, -16586, 111382);
		p.route.add(outer);
		p.route.add(inner);
		p.wallRoute.add(wallW);
		p.walls.add(wallW);
		p.walls.add(wallE);
		check(AiSiegeWar.machineTargetOf(p, 0) == outer, "dwarf 1 - the outer gate");
		check(AiSiegeWar.machineTargetOf(p, 1) == wallW, "dwarf 2 - the wall of the shortest way");
		check(AiSiegeWar.machineTargetOf(p, 2) == wallE, "dwarf 3 - the other wall");
		check(AiSiegeWar.machineTargetOf(p, 3) == outer, "dwarf 4 - the gate again");
		final List<String> dw = List.of("jorus", "noror", "oran", "perar", "wilin");
		final Set<String> spots = new HashSet<>();
		for (int i = 0; i < dw.size(); i++)
		{
			final AiSiegePlan.Gate t = AiSiegeWar.machineTargetOf(p, i);
			final int lane = AiSiegeWar.machineLane(p, dw, i, t);
			final AiSiegePlan.Pt s = AiSiegeWar.machineSpot(p, t, 299, lane);
			System.out.println("     " + dw.get(i) + " -> " + t.name + " lane " + lane + " at " + s.x() + "," + s.y());
			spots.add(s.x() + "," + s.y());
		}
		check(spots.size() == dw.size(), "five dwarves - five different machine places");
		final AiSiegePlan.Pt a = AiSiegeWar.machineSpot(p, outer, 299, 0);
		final AiSiegePlan.Pt b = AiSiegeWar.machineSpot(p, outer, 299, 1);
		final AiSiegePlan.Pt c = AiSiegeWar.machineSpot(p, outer, 299, 2);
		check(Math.abs(Math.hypot(a.x() - b.x(), a.y() - b.y()) - 220) < 3, "the second Hog at the gate 220 aside");
		check(Math.abs(Math.hypot(b.x() - c.x(), b.y() - c.y()) - 440) < 3, "the third on the other side");
		// Core 27.11i: the outer gate fell - the gate's dwarf goes on to the inner gate (was: the wall), the others stay on the walls.
		outer.doors.add(19210001); // No door object in the harness: down() reads a missing door as broken.
		check(AiSiegeWar.machineTargetOf(p, 0) == inner, "outer gate down - dwarf 1 on the inner gate (27.11i)");
		check(AiSiegeWar.machineTargetOf(p, 1) == wallW, "outer gate down - dwarf 2 still on its wall");
		inner.doors.add(19210005);
		check(AiSiegeWar.machineTargetOf(p, 0) == wallW, "both gates down - dwarf 1 on the way's wall");
		outer.doors.clear();
		inner.doors.clear();
		// No walls in the plan (another castle's build) - everybody on the main target.
		final AiSiegePlan.Plan q = new AiSiegePlan.Plan(2, "X");
		q.hq = p.hq;
		q.route.add(outer);
		check((AiSiegeWar.machineTargetOf(q, 1) == outer) && (AiSiegeWar.machineTargetOf(q, 2) == outer), "no walls - all on the gate");
		System.out.println(bad == 0 ? "ALL OK, " + ok + " checks" : "FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
