package org.l2jmobius.gameserver.aibots;

import java.awt.geom.Path2D;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * Core 26.11 harness: the castle plans of AiSiegePlan on the real geodata, Doors.xml and the castle zones - the front, the HQ spot in an
 * HQ zone, the rally outside the battlefield, the gates on the assault way in order, the way through a wall, the seal spot's height.
 * Closed doors are simulated by AiPath's avoid points (no DoorData in a harness).
 */
public class SiegePlanTest
{
	record Castle(int id, String name, String prefix, int ax, int ay, int az)
	{
	}

	public static void main(String[] args) throws Exception
	{
		final Path dp = Path.of(args[0]);
		GeoEngineConfig.GEODATA_PATH = Path.of(args[1]);
		GeoEngineConfig.PATHFINDING = 2;
		GeoEngineConfig.PATHFIND_BUFFERS = "100x6;128x6;192x6;256x4;320x4;384x4;500x2";
		ServerConfig.DATAPACK_ROOT = Files.createTempDirectory("dp").toFile();
		final GeoEngine geo = GeoEngine.getInstance();
		final List<Castle> castles = List.of(new Castle(1, "Gludio", "gludio", -18113, 107972, -2480), new Castle(2, "Dion", "dion", 22073, 161778, -2672), new Castle(3, "Giran", "giran", 117950, 145096, -2544), new Castle(4, "Oren", "oren", 84026, 37191, -2272), new Castle(5, "Aden", "aden", 147463, 1529, -373), new Castle(6, "Innadril", "innadrile", 116024, 250557, -798), new Castle(7, "Goddard", "godad", 146601, -50441, -1496), new Castle(8, "Rune", "rune", 9132, -49152, 1088), new Castle(9, "Schuttgart", "schutt", 78442, -154520, 224));
		final String doorsXml = Files.readString(dp.resolve("Doors.xml"));
		final Map<Integer, List<Path2D>> siege = zones(Files.readString(dp.resolve("zones/castle_siege.xml")));
		final Map<Integer, List<Path2D>> hq = zones(Files.readString(dp.resolve("zones/castle_hq.xml")));
		final Pattern door = Pattern.compile("<door id=\"(\\d+)\" name=\"([a-z_0-9]+)\"([^>]*?)pos=\"(-?\\d+),(-?\\d+),(-?\\d+)\" node1=\"(-?\\d+),(-?\\d+)\" node2=\"(-?\\d+),(-?\\d+)\" node3=\"(-?\\d+),(-?\\d+)\" node4=\"(-?\\d+),(-?\\d+)\" nodeZ=\"(-?\\d+)\"");
		int bad = 0;
		for (Castle c : castles)
		{
			final List<AiSiegePlan.DoorInfo> doors = new ArrayList<>();
			final Matcher m = door.matcher(doorsXml);
			while (m.find())
			{
				final String name = m.group(2);
				if (!name.startsWith(c.prefix() + "_castle") || name.contains("agit"))
				{
					continue;
				}
				final boolean wall = m.group(3).contains("is_wall=\"true\"");
				final int[] nx =
				{
					Integer.parseInt(m.group(7)),
					Integer.parseInt(m.group(9)),
					Integer.parseInt(m.group(11)),
					Integer.parseInt(m.group(13))
				};
				final int[] ny =
				{
					Integer.parseInt(m.group(8)),
					Integer.parseInt(m.group(10)),
					Integer.parseInt(m.group(12)),
					Integer.parseInt(m.group(14))
				};
				final Matcher hm = Pattern.compile("height=\"(\\d+)\"").matcher(m.group(3));
				final int h = hm.find() ? Integer.parseInt(hm.group(1)) : 200;
				final int bottom = Integer.parseInt(m.group(15));
				doors.add(new AiSiegePlan.DoorInfo(Integer.parseInt(m.group(1)), name, wall, nx, ny, bottom, bottom + h, Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5))));
			}
			final AiSiegePlan.Pt art = new AiSiegePlan.Pt(c.ax(), c.ay(), geo.getHeight(c.ax(), c.ay(), c.az()));
			final AiSiegePlan.Geometry g = AiSiegePlan.geometry(art, doors, (x, y) -> inside(siege.get(c.id()), x, y), (x, y) -> inside(hq.get(c.id()), x, y), (x, y, z) -> geo.hasGeo(x, y) ? geo.getHeight(x, y, z) : z);
			System.out.println("=== " + c.name() + ": " + doors.size() + " doors, artifact " + art + " (spawn z " + c.az() + ")");
			if (g == null)
			{
				System.out.println("  NO OUTER GATE");
				bad++;
				continue;
			}
			System.out.println("  outer " + g.outer() + "  camp " + g.camp() + "  HQ " + g.hq() + (g.hq() == null ? " (none on the line)" : " in HQ zone: " + inside(hq.get(c.id()), g.hq().x(), g.hq().y())) + "  rally " + g.rally() + " outside battlefield: " + !inside(siege.get(c.id()), g.rally().x(), g.rally().y()));
			final Set<Integer> walls = new HashSet<>();
			final Set<Integer> outer = AiSiegePlan.outerIds(doors);
			for (AiSiegePlan.DoorInfo d : doors)
			{
				if (d.wall())
				{
					walls.add(d.id());
				}
			}
			final AiPath.Ticket main = AiPath.requestPlan(g.camp().x(), g.camp().y(), g.camp().z(), g.seal().x(), g.seal().y(), g.seal().z(), 120, Set.of(), AiSiegePlan.outline(doors, walls), "test " + c.name());
			final Map<Integer, AiPath.Ticket> wallTickets = new LinkedHashMap<>();
			for (int w : walls)
			{
				final Set<Integer> shut = new HashSet<>(walls);
				shut.remove(w);
				shut.addAll(outer);
				wallTickets.put(w, AiPath.requestPlan(g.camp().x(), g.camp().y(), g.camp().z(), g.seal().x(), g.seal().y(), g.seal().z(), 120, Set.of(), AiSiegePlan.outline(doors, shut), "test wall " + c.name()));
			}
			wait(main);
			if (main.pts == null)
			{
				System.out.println("  MAIN ROUTE: NO PATH " + main.describe());
				bad++;
			}
			else
			{
				final List<AiSiegePlan.Gate> gates = AiSiegePlan.gatesOn(main.pts, doors, false);
				final int[] before = main.pts.get(Math.max(0, main.pts.size() - 6));
				final AiSiegePlan.Pt seal = AiSiegePlan.sealSpot(art, before, (x, y, z) -> geo.getHeight(x, y, z));
				final int sz = seal.z();
				final int d = (int) Math.hypot(seal.x() - art.x(), seal.y() - art.y());
				System.out.println("  MAIN ROUTE " + main.describe() + ": " + labels(gates) + " -> artifact; seal spot " + seal + " ground z " + sz + " (art z " + art.z() + ", " + d + " from it, ok " + ((sz >= art.z()) && (Math.abs(sz - art.z()) <= 45) && (Math.hypot(d, sz - art.z()) < 200)) + ")");
				for (AiSiegePlan.Gate gt : gates)
				{
					System.out.println("     " + gt.label() + " doors " + gt.doors + " out " + gt.out + " in " + gt.in);
				}
				if (gates.isEmpty())
				{
					bad++;
				}
			}
			for (Map.Entry<Integer, AiPath.Ticket> e : wallTickets.entrySet())
			{
				wait(e.getValue());
				final AiPath.Ticket t = e.getValue();
				if (t.pts == null)
				{
					System.out.println("  via wall " + e.getKey() + ": no path (" + t.describe() + ")");
					continue;
				}
				final List<AiSiegePlan.Gate> gates = AiSiegePlan.gatesOn(t.pts, doors, true);
				final boolean ok = !gates.isEmpty() && gates.get(0).wall && gates.stream().noneMatch(x -> x.doors.stream().anyMatch(outer::contains));
				System.out.println("  via wall " + e.getKey() + " " + t.describe() + ": " + labels(gates) + (ok ? "  <- WALL ROUTE" : ""));
			}
		}
		System.out.println("BAD " + bad);
		System.exit(0);
	}

	private static void wait(AiPath.Ticket t) throws InterruptedException
	{
		final long end = System.currentTimeMillis() + 60_000;
		while ((t != null) && !t.done && (System.currentTimeMillis() < end))
		{
			Thread.sleep(50);
		}
	}

	private static String labels(List<AiSiegePlan.Gate> gates)
	{
		final List<String> out = new ArrayList<>();
		for (AiSiegePlan.Gate g : gates)
		{
			out.add(g.label());
		}
		return String.join(" -> ", out);
	}

	private static boolean inside(List<Path2D> polys, int x, int y)
	{
		if (polys == null)
		{
			return false;
		}
		for (Path2D p : polys)
		{
			if (p.contains(x, y))
			{
				return true;
			}
		}
		return false;
	}

	private static Map<Integer, List<Path2D>> zones(String xml)
	{
		final Map<Integer, List<Path2D>> out = new LinkedHashMap<>();
		final Matcher z = Pattern.compile("<zone [^>]*>(.*?)</zone>", Pattern.DOTALL).matcher(xml);
		while (z.find())
		{
			final String body = z.group(1);
			final Matcher id = Pattern.compile("name=\"castleId\" val=\"(\\d+)\"").matcher(body);
			if (!id.find())
			{
				continue;
			}
			final Path2D p = new Path2D.Double();
			final Matcher n = Pattern.compile("<node X=\"(-?\\d+)\" Y=\"(-?\\d+)\"").matcher(body);
			boolean first = true;
			while (n.find())
			{
				if (first)
				{
					p.moveTo(Integer.parseInt(n.group(1)), Integer.parseInt(n.group(2)));
					first = false;
				}
				else
				{
					p.lineTo(Integer.parseInt(n.group(1)), Integer.parseInt(n.group(2)));
				}
			}
			p.closePath();
			out.computeIfAbsent(Integer.parseInt(id.group(1)), k -> new ArrayList<>()).add(p);
		}
		return out;
	}
}
