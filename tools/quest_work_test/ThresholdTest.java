package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * ADR-0056 (owner 12.12: "there is an arch, they walked in - why can they not walk out?"): the one-way threshold of the trader
 * Harmony's shop in Gludio on the real geodata (region 19_21) - {@link AiPath#threshold} finds the way out of the closed place, the
 * way goes on from outside, the way in stays, open ground is not a "closed place".
 * Arguments: the geodata folder, an empty folder (the datapack root). No region file - "THRESHOLD TEST SKIPPED" and code 2.
 */
public final class ThresholdTest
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
			System.out.println("FAILED: " + what);
		}
	}
	
	private static List<int[]> path(int[] f, int[] t) throws InterruptedException
	{
		final AiPath.Ticket k = AiPath.request(f[0], f[1], f[2], t[0], t[1], t[2], 60, 0, List.of(), "threshold test");
		final long end = System.currentTimeMillis() + 30_000;
		while ((k != null) && !k.done && (System.currentTimeMillis() < end))
		{
			Thread.sleep(20);
		}
		return k == null ? null : k.pts;
	}
	
	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			if (!Files.exists(Path.of(args[0], "19_21.l2j")))
			{
				System.out.println("THRESHOLD TEST SKIPPED: no 19_21.l2j in " + args[0]);
				System.out.flush();
				System.exit(2);
			}
			GeoEngineConfig.GEODATA_PATH = Path.of(args[0]);
			GeoEngineConfig.PATHFINDING = 2;
			GeoEngineConfig.PATHFIND_BUFFERS = "100x6;128x6;192x6;256x4;320x4;384x4;500x2";
			ServerConfig.DATAPACK_ROOT = new File(args[1]);
			final GeoEngine geo = GeoEngine.getInstance();
			final int[] street = {-15541, 124130, -3112};
			final int[] mirella = {-12641, 122761, -3112};
			final int[][] inside = {{-15009, 124441, -3120}, {-15009, 124591, -3120}, {-14993, 124521, -3120}};
			check(geo.hasGeo(street[0], street[1]), "region 19_21 is loaded");
			for (int[] in : inside)
			{
				final String at = in[0] + "," + in[1] + "," + in[2];
				check(path(in, mirella) == null, "run 12.12: the geodata has no way out from " + at + " (if this fails the geodata was fixed - the rule is not needed here)");
				check(path(street, in) != null, "the way from the street into the shop to " + at + " stays");
				final AiPath.Threshold t = AiPath.threshold(in[0], in[1], in[2], mirella[0], mirella[1]);
				check(t != null, "a threshold is found from " + at);
				if (t == null)
				{
					continue;
				}
				check(t.cells() <= AiPath.POCKET_CELLS, "the closed place is small: " + t.cells() + " cells");
				check(Math.abs(t.inZ() - t.outZ()) <= AiPath.THRESHOLD_HEIGHT, "both cells of the threshold stand at one height (" + t.inZ() + " / " + t.outZ() + ")");
				check(Math.hypot(t.inX() - t.outX(), t.inY() - t.outY()) <= 16, "the step over the threshold is one cell");
				check(geo.canMoveToTarget(t.outX(), t.outY(), t.outZ(), t.inX(), t.inY(), t.inZ(), 0), "the geodata lets through this edge from outside (the way the bot came in)");
				check(!geo.canMoveToTarget(t.inX(), t.inY(), t.inZ(), t.outX(), t.outY(), t.outZ(), 0), "and refuses it from inside");
				check(geo.canMoveToTarget(in[0], in[1], in[2], t.inX(), t.inY(), t.inZ(), 0) || (path(in, new int[] {t.inX(), t.inY(), t.inZ()}) != null), "the bot can walk to the cell at the threshold");
				check(path(new int[] {t.outX(), t.outY(), t.outZ()}, mirella) != null, "from the cell outside the way to Mirella exists");
				check(AiPath.threshold(t.outX(), t.outY(), t.outZ(), mirella[0], mirella[1]) == null, "the cell outside is open ground - no second threshold");
			}
			check(AiPath.threshold(street[0], street[1], street[2], mirella[0], mirella[1]) == null, "the street is not a closed place");
			check(AiPath.threshold(-15176, 124321, -3112, mirella[0], mirella[1]) == null, "the square by the shop is not a closed place");
			System.out.println(_bad == 0 ? "THRESHOLD TEST ALL OK (" + _ok + ")" : "THRESHOLD TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("THRESHOLD TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}
}
