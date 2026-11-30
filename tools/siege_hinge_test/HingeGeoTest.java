package org.l2jmobius.gameserver.aibots;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.geodata.Cell;
import org.l2jmobius.gameserver.geoengine.geodata.regions.Region;

/** Core 27.11g harness: the melee spots by the hinge of Gludio's outer gate on the real geodata 19_21. */
public class HingeGeoTest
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

	public static void main(String[] args) throws Exception
	{
		final ByteBuffer bb = ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN);
		final Region r = new Region(bb);
		final AiSiegeSeal.Geo g = new AiSiegeSeal.Geo()
		{
			@Override
			public boolean has(int gx, int gy)
			{
				return true;
			}

			@Override
			public int nearestZ(int gx, int gy, int z)
			{
				return r.getNearestZ(gx, gy, z);
			}

			@Override
			public boolean can(int gx, int gy, int z, int dir)
			{
				final int flag = dir == AiSiegeSeal.EAST ? Cell.NSWE_EAST : dir == AiSiegeSeal.WEST ? Cell.NSWE_WEST : dir == AiSiegeSeal.SOUTH ? Cell.NSWE_SOUTH : Cell.NSWE_NORTH;
				return r.checkNearestNswe(gx, gy, z, flag);
			}

			@Override
			public int geoX(int x)
			{
				return GeoEngine.getGeoX(x);
			}

			@Override
			public int geoY(int y)
			{
				return GeoEngine.getGeoY(y);
			}

			@Override
			public int worldX(int gx)
			{
				return GeoEngine.getWorldX(gx);
			}

			@Override
			public int worldY(int gy)
			{
				return GeoEngine.getWorldY(gy);
			}
		};
		final AiSiegePlan.Pt from = new AiSiegePlan.Pt(-18370, 113350, -2765);
		// 19210001 gludio_castle_outter_001: pos -18481,113065, nodes -18481..-18351 x 113059..113071, bottom -2799
		final AiSiegeSeal.DoorBox d1 = new AiSiegeSeal.DoorBox(-18481, 113065, new int[]
		{
			-18481,
			-18351,
			-18351,
			-18481
		}, new int[]
		{
			113059,
			113059,
			113071,
			113071
		}, -2799);
		final AiSiegeSeal.DoorBox d2 = new AiSiegeSeal.DoorBox(-18219, 113065, new int[]
		{
			-18350,
			-18219,
			-18219,
			-18350
		}, new int[]
		{
			113059,
			113059,
			113071,
			113071
		}, -2799);
		for (AiSiegeSeal.DoorBox d : List.of(d1, d2))
		{
			final List<AiSiegePlan.Pt> spots = AiSiegeSeal.hitSpots(g, d, from, AiSiegeWar.HIT_REACH, AiSiegeWar.HIT_SLOTS);
			System.out.println("door pos " + d.px() + "," + d.py() + ": " + spots.size() + " spots");
			for (AiSiegePlan.Pt p : spots)
			{
				System.out.println("     " + p + " d=" + (int) Math.hypot(p.x() - d.px(), p.y() - d.py()) + " face-off=" + (p.y() - 113071));
			}
			check(spots.size() >= 3, "at least 3 melee spots by the hinge " + d.px());
			check(spots.stream().allMatch(p -> Math.hypot(p.x() - d.px(), p.y() - d.py()) <= AiSiegeWar.HIT_REACH), "every spot within " + AiSiegeWar.HIT_REACH + " of the position");
			check(spots.stream().allMatch(p -> p.y() >= (113071 + AiSiegeSeal.HIT_OFF_FACE)), "every spot outside, off the face");
			check(spots.stream().allMatch(p -> Math.abs(p.z() - (-2768)) < 40), "every spot on the bridge floor (~-2768)");
		}
		// The old face of 27.11b: 115 from the position (Dimus' 3 minutes) - out of reach.
		check(Math.hypot(-18457 - -18481, 113178 - 113065) > AiSiegeWar.HIT_REACH, "where Dimus stood (-18457,113178) is out of reach (115)");
		// A wall: its position is the centre - no melee spots.
		final AiSiegeSeal.DoorBox wall = new AiSiegeSeal.DoorBox(-19912, 111381, new int[]
		{
			-19975,
			-19849,
			-19848,
			-19975
		}, new int[]
		{
			111082,
			111082,
			111680,
			111680
		}, -2922);
		check(AiSiegeSeal.hitSpots(g, wall, new AiSiegePlan.Pt(-20300, 111381, -2900), AiSiegeWar.HIT_REACH, 5).isEmpty(), "a wall - no melee spots (machines only)");
		System.out.println(bad == 0 ? "ALL OK, " + ok + " checks" : "FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
