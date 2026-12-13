package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * ADR-0058 (owner quiz 13.12, run 12.12: 89 bots bought 221 Harvesters and ~20 000 seeds - bought at the Manor Manager, stored by the
 * bag as unknown, bought again): the pure rules of the manor loop - the needed seed, the spare ones, what the warehouse gives back, what
 * is bought, the Harvester, the Market's price and "the Market or the castle"; the contract of AiManor.marketSeeds / seedAsk by
 * reflection; the wiring of AiManor, AiManorTown (ADR-0058: the town job split out) and AiBag by the text of src\aibots (the project root
 * is found upwards from the harness classes or the working folder; line endings do not matter). No game, no database, no KB, no manor data.
 * The last line: "MANOR SEED TEST ALL OK (N)" or "MANOR SEED TEST FAILED (...)".
 */
public final class ManorSeedTest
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

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			constants();
			needed();
			surplus();
			take();
			buy();
			harvester();
			market();
			uses();
			loop();
			contract();
			wiring();
			System.out.println(_bad == 0 ? "MANOR SEED TEST ALL OK (" + _ok + ")" : "MANOR SEED TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("MANOR SEED TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}

	private static void constants()
	{
		check(AiManor.HARVESTER == 5125, "Harvester is item 5125 (kb items.json, the Manor Managers' buylists)");
		check(AiManor.SEEDS_KEEP == 5, "the reserve of a kind is 5 seeds");
		check(AiManor.SEEDS_BUY == 20, "20 seeds of a kind are bought at once");
		check(AiManor.SEEDS_NORM == 25, "owner quiz 13.12: the norm of a needed kind is 25 (5 + 20)");
		check(AiManor.SEED_ASK_PERCENT == 70, "owner quiz 13.12: a spare seed on the Market at 70 % of its reference price");
	}

	private static void needed()
	{
		check(AiManor.seedFits(1, 40, 1, 44), "a seed of the fight's castle, 4 levels below the monster - fits");
		check(AiManor.seedFits(1, 40, 1, 35), "5 levels above the monster - fits (Sow.java +-5)");
		check(!AiManor.seedFits(1, 40, 1, 46), "6 levels below the monster - does not fit");
		check(!AiManor.seedFits(1, 40, 2, 40), "a seed of another castle's land - does not fit");
		check(!AiManor.seedFits(0, 40, 0, 40), "no castle (a land without a manor) - nothing fits");
		check(AiManor.seedNeeded(true, true), "a fight remembered and the seed fits it - needed");
		check(!AiManor.seedNeeded(true, false), "fights remembered, the seed fits none - spare");
		check(AiManor.seedNeeded(false, false), "no fight remembered (a restart) - nothing thrown away");
	}

	private static void surplus()
	{
		check(AiManor.seedSurplus(true, 25, 0, 25) == 0, "25 of a needed kind in the bag - none spare");
		check(AiManor.seedSurplus(true, 0, 200, 25) == 175, "run 12.12: 0 in the bag, 200 in the warehouse - 175 spare");
		check(AiManor.seedSurplus(true, 30, 0, 25) == 5, "30 of a needed kind - 5 spare");
		check(AiManor.seedSurplus(true, 10, 10, 25) == 0, "10 + 10 of a needed kind - under the norm, none spare");
		check(AiManor.seedSurplus(false, 10, 5, 25) == 15, "a kind not needed - all 15 spare (bag + warehouse)");
		check(AiManor.seedSurplus(false, 0, 0, 25) == 0, "nothing held - nothing spare");
		check(AiManor.seedSurplus(true, -3, 0, 25) == 0, "a negative count is no seed");
		check(AiManor.seedSurplus(false, Integer.MAX_VALUE, Integer.MAX_VALUE, 25) == Integer.MAX_VALUE, "huge counts do not overflow");
	}

	private static void take()
	{
		check(AiManor.seedsTakeCount(0, 200, 5, 25) == 25, "0 in the bag, 200 in the warehouse - 25 taken out");
		check(AiManor.seedsTakeCount(4, 200, 5, 25) == 21, "4 in the bag - 21 taken out (25 in the bag)");
		check(AiManor.seedsTakeCount(5, 200, 5, 25) == 0, "5 in the bag (the reserve) - nothing taken");
		check(AiManor.seedsTakeCount(0, 3, 5, 25) == 3, "only 3 in the warehouse - 3 taken");
		check(AiManor.seedsTakeCount(0, 0, 5, 25) == 0, "nothing in the warehouse - nothing taken");
	}

	private static void buy()
	{
		check(AiManor.seedsBuyCount(0, 200, 5, 20, 1000) == 0, "run 12.12: 0 in the bag and 200 in the warehouse - nothing bought");
		check(AiManor.seedsBuyCount(0, 0, 5, 20, 1000) == 20, "none anywhere - 20 bought");
		check(AiManor.seedsBuyCount(4, 0, 5, 20, 1000) == 20, "4 in the bag - 20 bought (24 held)");
		check(AiManor.seedsBuyCount(2, 2, 5, 20, 1000) == 20, "2 + 2 - 20 bought (24 held)");
		check(AiManor.seedsBuyCount(0, 5, 5, 20, 1000) == 0, "5 in the warehouse - nothing bought");
		check(AiManor.seedsBuyCount(3, 2, 5, 20, 1000) == 0, "3 + 2 = the reserve - nothing bought");
		check(AiManor.seedsBuyCount(25, 0, 5, 20, 1000) == 0, "25 in the norm - nothing bought");
		check(AiManor.seedsBuyCount(0, 0, 5, 20, 7) == 7, "the castle has 7 on sale - 7 bought");
		check(AiManor.seedsBuyCount(0, 0, 5, 20, 0) == 0, "the castle has none on sale - nothing bought");
		for (int bag = 0; bag <= 30; bag++)
		{
			for (int wh = 0; wh <= 30; wh++)
			{
				final int n = AiManor.seedsBuyCount(bag, wh, AiManor.SEEDS_KEEP, AiManor.SEEDS_BUY, 1000);
				// A purchase (n > 0) must not lift the stock above the norm nor happen at the reserve; a stock already above the norm with nothing bought is fine.
				if ((n < 0) || ((n > 0) && (((bag + wh + n) > AiManor.SEEDS_NORM) || ((bag + wh) >= AiManor.SEEDS_KEEP))))
				{
					check(false, "bag " + bag + " + warehouse " + wh + ": bought " + n + " - above the norm or above the reserve");
				}
			}
		}
		check(true, "no purchase ever goes above the norm of 25, none while bag + warehouse hold the reserve (31 x 31 cases)");
	}

	private static void harvester()
	{
		check(AiManor.harvesterToBuy(true, 0, 0), "seeds to sow, no Harvester anywhere - bought");
		check(!AiManor.harvesterToBuy(true, 0, 1), "a Harvester in the warehouse - not bought (taken out)");
		check(!AiManor.harvesterToBuy(true, 1, 0), "a Harvester in the bag - not bought");
		check(!AiManor.harvesterToBuy(false, 0, 0), "no seeds to sow - no Harvester bought");
		check(AiManor.harvestersExtra(3, 0) == 2, "3 Harvesters in the bag - 2 extra");
		check(AiManor.harvestersExtra(1, 2) == 2, "1 in the bag and 2 in the warehouse - 2 extra");
		check(AiManor.harvestersExtra(0, 3) == 2, "3 in the warehouse - 2 extra");
		check(AiManor.harvestersExtra(1, 0) == 0, "one Harvester - none extra");
		check(AiManor.harvestersExtra(0, 0) == 0, "none - none extra");
	}

	private static void market()
	{
		check(AiManor.seedAskFor(500) == 350, "reference 500 - 350 a piece on the Market");
		check(AiManor.seedAskFor(10) == 7, "reference 10 - 7");
		check(AiManor.seedAskFor(1) == 1, "reference 1 - at least 1");
		check(AiManor.seedAskFor(0) == 1, "reference 0 - at least 1");
		check(AiManor.seedAskFor(-5) == 1, "a negative reference - at least 1");
		check(AiManor.marketFirst(350, 400), "the Market cheaper than the castle - the Market first");
		check(AiManor.marketFirst(400, 400), "the same price - the Market first (no dearer than the castle)");
		check(!AiManor.marketFirst(401, 400), "the Market dearer - the castle");
		check(!AiManor.marketFirst(0, 400), "a lot priced in items (0 adena) - not taken");
	}

	private static void uses()
	{
		check(AiManor.seedUse(true) == AiBrain.Use.KEEP, "a needed seed stays in the bag");
		check(AiManor.seedUse(false) == AiBrain.Use.TRADE, "a spare seed waits for the Market (TRADE, like a Moonstone Shard)");
		check(AiManor.seedUse(false) != AiBrain.Use.SELL, "a spare seed never goes to the merchant");
		check(AiManor.seedUse(true) != AiBrain.Use.STORE && AiManor.seedUse(false) != AiBrain.Use.STORE, "no seed is STORE (the warehouse as unknown)");
		check(AiManor.harvesterUse(true) == AiBrain.Use.KEEP, "the kept Harvester stays");
		check(AiManor.harvesterUse(false) == AiBrain.Use.SELL, "an extra Harvester goes to the merchant");
	}

	/** Run 12.12 replayed on the rules: the loop "buy - store - buy again" does not come back. */
	private static void loop()
	{
		int bag = 0;
		int wh = 200;
		int bought = 0;
		for (int visit = 0; visit < 10; visit++)
		{
			final int taken = AiManor.seedsTakeCount(bag, wh, AiManor.SEEDS_KEEP, AiManor.SEEDS_NORM);
			bag += taken;
			wh -= taken;
			final int n = AiManor.seedsBuyCount(bag, wh, AiManor.SEEDS_KEEP, AiManor.SEEDS_BUY, 1000);
			bag += n;
			bought += n;
			// The bag keeps the needed seeds (AiManor.seedUse(true) == KEEP): nothing goes back to the warehouse.
		}
		check(bought == 0, "10 visits with 200 in the warehouse - not one seed bought: " + bought);
		check(bag == 25, "the bag holds the norm (25): " + bag);
		check(AiManor.seedSurplus(true, bag, wh, AiManor.SEEDS_NORM) == 175, "the other 175 go to the Market");
		int harvesters = 0;
		int harvestersBought = 0;
		for (int visit = 0; visit < 10; visit++)
		{
			if (AiManor.harvesterToBuy(true, harvesters, 0))
			{
				harvesters++;
				harvestersBought++;
			}
		}
		check(harvestersBought == 1, "10 visits with seeds to sow - one Harvester bought: " + harvestersBought);
		// Sowing down to 4 in the bag, none in the warehouse: one purchase of 20.
		check(AiManor.seedsBuyCount(4, 0, AiManor.SEEDS_KEEP, AiManor.SEEDS_BUY, 1000) == 20, "sown down to 4 - 20 bought");
	}

	/** The signatures the Market (AiBazaarBot) calls - a contract with another file. */
	private static void contract() throws Exception
	{
		final Method seeds = AiManor.class.getDeclaredMethod("marketSeeds", Player.class);
		check(Modifier.isStatic(seeds.getModifiers()), "AiManor.marketSeeds is static");
		check(seeds.getReturnType() == Map.class, "AiManor.marketSeeds returns java.util.Map");
		check(seeds.getGenericReturnType().getTypeName().equals("java.util.Map<java.lang.Integer, java.lang.Integer>"), "AiManor.marketSeeds returns Map<Integer, Integer>: " + seeds.getGenericReturnType().getTypeName());
		check(!Modifier.isPrivate(seeds.getModifiers()), "AiManor.marketSeeds is visible to the package");
		final Method ask = AiManor.class.getDeclaredMethod("seedAsk", int.class);
		check(Modifier.isStatic(ask.getModifiers()) && !Modifier.isPrivate(ask.getModifiers()), "AiManor.seedAsk is static, visible to the package");
		check(ask.getReturnType() == long.class, "AiManor.seedAsk returns long");
		check(AiManor.marketSeeds(null).isEmpty(), "AiManor.marketSeeds(null) - an empty map");
	}

	/** The wiring by the text of the sources. */
	private static void wiring() throws IOException
	{
		final Path root = projectRoot();
		check(root != null, "the project root (src\\aibots\\AiManor.java) is found from the harness classes or the working folder");
		if (root == null)
		{
			return;
		}
		final Path srcDir = root.resolve("src").resolve("aibots");
		final String manor = read(srcDir.resolve("AiManor.java"));
		final Path townFile = srcDir.resolve("AiManorTown.java");
		check(Files.isRegularFile(townFile), "src\\aibots\\AiManorTown.java exists (ADR-0058: the town job split out of AiManor)");
		if (!Files.isRegularFile(townFile))
		{
			return;
		}
		final String townRaw = read(townFile);
		// The town job calls the rest of the family as AiManor.X: without the qualifier its text reads as it did inside AiManor.
		final String town = townRaw.replace("AiManor.", "");
		final String bag = read(srcDir.resolve("AiBag.java"));
		// AiBag.refine: the manor before the warehouse fallback.
		final String refine = need(bag, "AiBag", "static AiBrain.Use refine(Context c, Item item, boolean supply)");
		final int manorAt = refine.indexOf("AiManor.isManorItem(id)");
		check(manorAt >= 0, "AiBag.refine asks AiManor.isManorItem");
		check(refine.contains("return AiManor.bagUse(c.player(), item);"), "AiBag.refine returns AiManor.bagUse for a manor item");
		check(refine.contains("(c.player() != null) && AiManor.isManorItem(id)"), "AiBag.refine skips the manor without a player (harness contexts)");
		final int storeAt = refine.indexOf("return AiBrain.Use.STORE;");
		check((manorAt >= 0) && (storeAt > manorAt), "the manor is decided before the unknown item's STORE");
		check(!flat(need(bag, "AiBag", "static boolean marketGood(int itemId)")).contains("AiManor"), "AiBag.marketGood does not list the seeds (AiManor.marketSeeds does - no double lot)");
		// ADR-0058: the facade - outside the family only AiManor.* is called; the town job reads the fights through a narrow method.
		check(need(manor, "AiManor", "static AiSigns.Job pick(AiBot bot, Player me)").contains("return AiManorTown.pick(bot, me);"), "AiManor.pick delegates to AiManorTown.pick(bot, me)");
		check(!townRaw.contains("FOUGHT"), "AiManorTown does not read AiManor.FOUGHT directly");
		check(need(manor, "AiManor", "static boolean fightsKnown(Player p)").contains("FOUGHT"), "AiManor.fightsKnown reads the fights the bot remembers");
		// The one definition of a needed seed.
		check(!manor.contains("Math.abs(s.getLevel() - mob.getLevel()) > 5") && !town.contains("Math.abs(s.getLevel() - mob.getLevel()) > 5"), "seedFor: no own level rule");
		check(need(manor, "AiManor", "private static Item seedFor(Player me, Monster mob)").contains("seedFits("), "seedFor (sowing) uses seedFits");
		check(need(manor, "AiManor", "static boolean fitsFight(Player p, Seed s)").contains("seedFits("), "fitsFight (buying, taking) uses seedFits");
		check(need(manor, "AiManor", "static boolean seedNeeded(Player p, int seedId)").contains("fitsFight(p, seedId)"), "seedNeeded (the bag, the Market) uses fitsFight");
		check(!manor.contains("levels.stream()") && !town.contains("levels.stream()"), "seedsToBuy: no own level rule");
		final String bagUse = need(manor, "AiManor", "static AiBrain.Use bagUse(Player p, Item item)");
		check(bagUse.contains("seedUse(seedNeeded(p, id))") && bagUse.contains("harvesterUse(") && bagUse.contains("return AiBrain.Use.KEEP;"), "bagUse: seeds by seedNeeded, the Harvester, the crops KEEP");
		// Buying counts the warehouse.
		final String toBuy = need(town, "AiManorTown", "private static List<Seed> seedsToBuy(Player me, int castle, Map<Integer, Integer> wh)");
		check(toBuy.contains("seedsBuyCount(") && toBuy.contains("wh.getOrDefault(s.getSeedId(), 0)"), "seedsToBuy counts the bag and the warehouse");
		check(!toBuy.contains(">= SEEDS_KEEP"), "seedsToBuy: no bag-only reserve check");
		check(toBuy.contains("fightsKnown(me)"), "seedsToBuy asks AiManor.fightsKnown");
		final String visit = need(town, "AiManorTown", "private static String managerVisit(AiBot bot, Player me, Npc npc, int castleId)");
		check(visit.contains("AiSocial.warehouseCounts(me)"), "managerVisit counts the warehouse");
		check(visit.contains("harvesterToBuy(") && !visit.contains("getItemByItemId(HARVESTER) == null"), "managerVisit: the Harvester by harvesterToBuy (bag + warehouse), not the bag alone");
		check(visit.contains("seedsBuyCount(") && !visit.contains("Math.min(SEEDS_BUY, sp.getAmount())"), "managerVisit: the amount by seedsBuyCount");
		final int marketAt = visit.indexOf("seedsFromMarket(");
		final int castleAt = visit.indexOf("sp.decreaseAmount(n)");
		check((marketAt >= 0) && (castleAt > marketAt), "managerVisit: the Market's seeds before the castle's");
		check(visit.contains("AiSocial.sellToNpc(me, it, npc)") && visit.contains("keptHarvester(me)"), "managerVisit sells the extra Harvesters, keeps one");
		check(visit.contains("cropsToSell(me, castleId, Map.of())"), "managerVisit sells the crops of the bag (the warehouse's come out first)");
		final String pick = need(town, "AiManorTown", "static AiSigns.Job pick(AiBot bot, Player me)");
		check(pick.contains("cropsToSell(me, castle, wh)") && pick.contains("seedsToBuy(me, castle, wh)") && pick.contains("toTake(me, castle, wh)"), "pick sees the work in the warehouse too");
		check(pick.contains("Npc::isWarehouse") && (pick.indexOf("Npc::isWarehouse") < pick.indexOf("\"Manor Manager\"")), "pick: the warehouse stop before the manager");
		final String toTake = need(town, "AiManorTown", "private static Map<Integer, Integer> toTake(Player me, int castle, Map<Integer, Integer> wh)");
		check(toTake.contains("seedsTakeCount(") && toTake.contains("fitsFight(me, id)") && toTake.contains("HARVESTER") && toTake.contains("cp.getAmount()"), "toTake: needed seeds, the Harvesters, the crops the castle buys");
		check(toTake.contains("getTemplate(id) == null"), "toTake skips the seeds without an item template");
		check(need(town, "AiManorTown", "private static String takeOut(Player me, Npc keeper, int castle)").contains("AiSocial.withdraw("), "takeOut withdraws through AiSocial");
		final String seeds = need(manor, "AiManor", "static Map<Integer, Integer> marketSeeds(Player p)");
		check(seeds.contains("getWarehouse().getItems()") && seeds.contains("getInventory().getItems()"), "marketSeeds counts the bag and the warehouse");
		check(seeds.contains("getTemplate(id) == null") && seeds.contains("isTradeable()") && seeds.contains("SEEDS_NORM"), "marketSeeds: templates, tradeable, the norm");
		check(need(manor, "AiManor", "static long seedAsk(int itemId)").contains("getReferencePrice()"), "seedAsk prices by the item's reference price");
		final String fromMarket = need(town, "AiManorTown", "private static int seedsFromMarket(");
		check(fromMarket.contains("AiBazaar.lotsFor(") && fromMarket.contains("AiBazaar.take(") && fromMarket.contains("marketFirst("), "seedsFromMarket: AiBazaar.lotsFor / take, no dearer than the castle");
		check(fromMarket.contains("dbg(me,") && fromMarket.contains("done.add("), "seedsFromMarket writes the debug line and the done line");
	}

	/** The project root: upwards from the harness classes, then from the working folder; {@code null} = not found. */
	private static Path projectRoot()
	{
		final List<Path> starts = new ArrayList<>();
		try
		{
			starts.add(Paths.get(ManorSeedTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
		}
		catch (Exception e)
		{
			System.out.println("note: the harness classes have no file location (" + e + "), the working folder is tried");
		}
		starts.add(Paths.get(System.getProperty("user.dir")));
		for (Path start : starts)
		{
			for (Path p = start.toAbsolutePath(); p != null; p = p.getParent())
			{
				if (Files.isRegularFile(p.resolve("src").resolve("aibots").resolve("AiManor.java")))
				{
					return p;
				}
			}
		}
		return null;
	}

	/** A source as text with "\n" line ends whatever the file has. */
	private static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
	}

	/** The text of a method: from its signature to the first closing brace at one tab; "" when the signature is not found. */
	private static String body(String text, String signature)
	{
		final int from = text.indexOf(signature);
		if (from < 0)
		{
			return "";
		}
		final int to = text.indexOf("\n\t}\n", from);
		return to < 0 ? text.substring(from) : text.substring(from, to);
	}

	/** {@link #body} that must be there: a signature not found is a FAILED line, not a check that sees nothing. */
	private static String need(String text, String file, String signature)
	{
		final String found = body(text, signature);
		check(!found.isEmpty(), file + ": the method is found - " + signature);
		return found;
	}

	/** Every run of whitespace as one space. */
	private static String flat(String text)
	{
		return text.replaceAll("\\s+", " ");
	}
}
