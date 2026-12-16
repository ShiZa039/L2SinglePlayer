package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Craft KB harness, part 2 (14.12, owner): AiData reads the new KB - the D / C gear recipes with their recipe item (first, count 1, its name at
 * the same place), the B / A / S gear recipes with theirs, the resource / supply recipes without; the farm monsters of kb\trade.json "mobs"
 * (AiData.getFarmMobs) equal the file row by row, name existing zones, best yield first; an old trade.json without "mobs" loads as before
 * (same goods, no farm monsters) and a reload brings them back; malformed rows are skipped. Runs in a folder with data\aibots\kb (copies of
 * kb\*.json); args: the project folder (git show HEAD:kb/trade.json is read from it).
 */
public class CraftKbTest
{
	static int ok;
	static int bad;

	static void check(boolean cond, String what)
	{
		if (cond)
		{
			ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("  FAIL " + what);
		}
	}

	/** Number of loaded trade goods (AiData._goods, by reflection - AiData has no getter for the whole map). */
	static int goodCount() throws ReflectiveOperationException
	{
		final java.lang.reflect.Field f = AiData.class.getDeclaredField("_goods");
		f.setAccessible(true);
		return ((Map<?, ?>) f.get(null)).size();
	}

	static int count(int[][] ing, int item)
	{
		int n = 0;
		for (int[] w : ing)
		{
			n += w[0] == item ? 1 : 0;
		}
		return n;
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			final Path project = Path.of(args[0]);
			final Path trade = AiData.KB_DIR.resolve("trade.json");
			final String newTrade = Files.readString(trade, StandardCharsets.UTF_8);
			AiData.loadKb();

			System.out.println("J1 recipes as AiData reads them");
			int dc = 0;
			int dcOk = 0;
			int bas = 0;
			int basOk = 0;
			int other = 0;
			int otherOk = 0;
			for (AiData.Crafter c : AiData.getCrafters())
			{
				final String cat = c.category();
				for (List<Integer> page : c.pages())
				{
					for (int id : page)
					{
						final AiData.Recipe r = AiData.getRecipe(id);
						if (r == null)
						{
							continue;
						}
						final boolean names = r.ingredientNames().size() == r.ingredients().length;
						if (cat.equals("armD") || cat.equals("armC") || cat.equals("weapD") || cat.equals("weapC"))
						{
							dc++;
							final int[] first = r.ingredients()[0];
							dcOk += names && (first[0] == r.recipeItem()) && (first[1] == 1) && (count(r.ingredients(), r.recipeItem()) == 1) && r.ingredientNames().get(0).startsWith("Recipe") ? 1 : 0;
						}
						else if (cat.startsWith("arm") || cat.startsWith("weap"))
						{
							bas++;
							basOk += names && (count(r.ingredients(), r.recipeItem()) == 1) ? 1 : 0;
						}
						else
						{
							other++;
							otherOk += names ? 1 : 0;
						}
					}
				}
			}
			check((dc == 275) && (dcOk == dc), "D / C gear recipes: the recipe item first, count 1, once, its name first: " + dcOk + " / " + dc + " (275 expected)");
			check((bas > 0) && (basOk == bas), "B / A / S gear recipes: their recipe item once: " + basOk + " / " + bas);
			check((other > 0) && (otherOk == other), "resource / supply recipes read, names aligned: " + otherOk + " / " + other);
			final AiData.Recipe r79 = AiData.getRecipe(79);
			check((r79 != null) && (r79.recipeItem() == 2186) && Arrays.equals(r79.ingredients()[0], new int[] { 2186, 1 }) && r79.ingredientNames().get(0).equals("Recipe: Brigandine Tunic"), "recipe 79 Brigandine Tunic: Recipe: Brigandine Tunic x1 first");

			System.out.println("J2 farm monsters (AiData.getFarmMobs) against kb\\trade.json \"mobs\"");
			final Object root = AiData.readKb("trade.json");
			int goods = 0;
			int withMobs = 0;
			int equal = 0;
			int zonesOk = 0;
			int sorted = 0;
			int rows = 0;
			for (Map.Entry<?, ?> e : ((Map<?, ?>) AiData.get(root, "items")).entrySet())
			{
				goods++;
				final int id = Integer.parseInt(String.valueOf(e.getKey()));
				final List<?> json = AiData.getList(e.getValue(), "mobs");
				final List<AiData.FarmMob> mobs = AiData.getFarmMobs(id);
				withMobs += mobs.isEmpty() ? 0 : 1;
				boolean same = json.size() == mobs.size();
				boolean zones = mobs.size() <= 12;
				boolean order = true;
				for (int i = 0; same && (i < mobs.size()); i++)
				{
					final List<?> w = (List<?>) json.get(i);
					final AiData.FarmMob m = mobs.get(i);
					same &= (m.zoneId() == ((Double) w.get(0)).intValue()) && (m.npcId() == ((Double) w.get(1)).intValue()) && (m.level() == ((Double) w.get(2)).intValue()) && (m.spoil() == "spoil".equals(w.get(3))) && (m.chance() == (Double) w.get(4)) && (m.count() == ((Double) w.get(5)).intValue());
					zones &= (AiData.getZone(m.zoneId()) != null) && (m.level() > 0) && (m.count() > 0) && (m.chance() > 0);
					order &= (i == 0) || ((mobs.get(i - 1).chance() * mobs.get(i - 1).count()) >= (m.chance() * m.count()));
					rows++;
				}
				equal += same ? 1 : 0;
				zonesOk += zones ? 1 : 0;
				sorted += order ? 1 : 0;
			}
			check((goods == goodCount()) && (equal == goods), "every good: getFarmMobs equals its \"mobs\" row by row: " + equal + " / " + goods + " (" + rows + " rows)");
			check(zonesOk == goods, "every farm monster names a loaded zone, level, count and chance > 0, at most 12 per good: " + zonesOk + " / " + goods);
			check(sorted == goods, "best yield (chance x count) first: " + sorted + " / " + goods);
			check(withMobs > 0, "goods with farm monsters: " + withMobs);
			final List<AiData.FarmMob> temper = AiData.getFarmMobs(1941);
			check(!temper.isEmpty() && (AiData.getZone(temper.get(0).zoneId()) != null), "1941 Brigandine Temper: " + temper.size() + " farm monsters, first " + (temper.isEmpty() ? "-" : temper.get(0) + " in " + AiData.getZone(temper.get(0).zoneId()).name()));
			final List<AiData.FarmMob> recipe = AiData.getFarmMobs(2186);
			check(!recipe.isEmpty(), "2186 Recipe: Brigandine Tunic: " + recipe.size() + " farm monsters, first " + (recipe.isEmpty() ? "-" : recipe.get(0)));
			check(AiData.getFarmMobs(57).isEmpty() && AiData.getFarmMobs(-1).isEmpty(), "not a trade good (adena 57, -1): no farm monsters, no exception");
			boolean immutable;
			try
			{
				temper.clear();
				immutable = false;
			}
			catch (UnsupportedOperationException e)
			{
				immutable = true;
			}
			check(immutable, "the list of getFarmMobs is read only");
			final AiData.Good good = AiData.getGood(1941);

			System.out.println("J3 an old trade.json (git HEAD, no \"mobs\") loads as before; reload; malformed rows");
			final Process git = new ProcessBuilder("git", "-C", project.toString(), "show", "HEAD:kb/trade.json").redirectOutput(trade.toFile()).redirectErrorStream(false).start();
			check(git.waitFor() == 0, "git show HEAD:kb/trade.json");
			check(!Files.readString(trade, StandardCharsets.UTF_8).contains("\"mobs\""), "the HEAD trade.json has no \"mobs\"");
			AiData.loadKb();
			final AiData.Good oldGood = AiData.getGood(1941);
			check(goodCount() == goods, "old file: the same number of goods " + goodCount() + " / " + goods);
			check((oldGood != null) && oldGood.name().equals(good.name()) && oldGood.cls().equals(good.cls()) && (oldGood.value() == good.value()) && (oldGood.top() == good.top()) && oldGood.products().equals(good.products()) && (oldGood.zones().size() == good.zones().size()) && Arrays.equals(oldGood.zones().get(0), good.zones().get(0)), "old file: 1941 reads the same name, class, value, top, products, zones");
			check(AiData.getFarmMobs(1941).isEmpty() && AiData.getFarmMobs(2186).isEmpty(), "old file: no farm monsters");
			Files.writeString(trade, newTrade, StandardCharsets.UTF_8);
			AiData.loadKb();
			check(AiData.getFarmMobs(1941).size() == temper.size(), "reload of the new file: 1941 has its " + temper.size() + " farm monsters again");
			Files.writeString(trade, "{\"items\":{\"1941\":{\"name\":\"x\",\"cls\":\"part\",\"value\":1,\"top\":false,\"products\":[],\"zones\":[],\"mobs\":[[1,20563,40,\"drop\",1.5,4],[1,2],\"x\",[1,2,3,\"sweep\",1,1],[1,2,3,4,5,6],[2,20554,38,\"spoil\",0.25,7]]},\"2186\":{\"name\":\"y\",\"cls\":\"recipe\",\"value\":1,\"top\":false,\"products\":[],\"zones\":[],\"mobs\":\"bad\"}}}", StandardCharsets.UTF_8);
			AiData.loadKb();
			final List<AiData.FarmMob> mal = AiData.getFarmMobs(1941);
			check((mal.size() == 2) && mal.get(0).equals(new AiData.FarmMob(1, 20563, 40, false, 1.5, 4)) && mal.get(1).equals(new AiData.FarmMob(2, 20554, 38, true, 0.25, 7)), "malformed rows skipped, the good ones read: " + mal);
			check(AiData.getFarmMobs(2186).isEmpty() && (AiData.getGood(2186) != null), "\"mobs\" not a list: no farm monsters, the good still loads");
			Files.writeString(trade, newTrade, StandardCharsets.UTF_8);
			System.out.println("CRAFTKBTEST " + ok + " ok, " + bad + " failed");
			System.exit(bad == 0 ? 0 : 1);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("CRAFTKBTEST crashed: " + t);
			System.exit(2);
		}
	}
}
