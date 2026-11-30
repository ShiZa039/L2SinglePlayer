/*
 * Core 28.11b harness (not in the build): AiBag.refine on real item templates, the enchant scrolls of the datapack (EnchantItemData:
 * validity, chances per level, safe / blessed), the augmentation of real weapons with the life stones (AugmentationData with the user's
 * Player.ini) and AiEnchant.usefulSkill - how often a stone catches a useful skill. Run from dist/game (config/Player.ini, data/...).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.AugmentationData;
import org.l2jmobius.gameserver.data.xml.EnchantItemData;
import org.l2jmobius.gameserver.data.xml.EnchantItemGroupsData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.OptionData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.entity.item.enchant.EnchantScroll;
import org.l2jmobius.gameserver.entity.item.enums.ItemLocation;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.mechanics.options.Augmentation;

public class BagEnchantTest
{
	static int ok;
	static int fail;
	static int obj = 900_000_000;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
		}
		else
		{
			fail++;
			System.out.println("FAIL: " + what);
		}
	}

	static Item item(int id, int count)
	{
		final Item it = new Item(obj++, id);
		it.setCount(count);
		it.setItemLocation(ItemLocation.INVENTORY, 0, false);
		return it;
	}

	static AiBag.Context ctx(int grade, boolean weapon, boolean bow, boolean leader, boolean whFull, Set<Integer> keep, Set<Integer> market, Set<Integer> usable, Set<Integer> marketScrolls)
	{
		return new AiBag.Context(null, grade, weapon, bow, false, leader, whFull, keep, market, usable, marketScrolls);
	}

	static AiBrain.Use use(AiBag.Context c, Item it)
	{
		return AiBag.refine(c, it, AiBrain.isBagSupply(it.getId()));
	}

	public static void main(String[] args)
	{
		try
		{
			run();
		}
		catch (Throwable t)
		{
			t.printStackTrace();
			fail++;
		}
		System.out.println((fail == 0 ? "ALL OK" : "FAILED " + fail) + ", " + ok + " checks");
		System.exit(fail == 0 ? 0 : 1);
	}

	static void run()
	{
		PlayerConfig.load();
		org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT = new java.io.File(".");
		ThreadPool.init();
		ItemData.getInstance();
		SkillData.getInstance();
		EnchantItemGroupsData.getInstance();
		EnchantItemData.getInstance();
		OptionData.getInstance();
		AugmentationData.getInstance();
		System.out.println("Player.ini: RetailLikeAugmentation " + PlayerConfig.RETAIL_LIKE_AUGMENTATION + ", skill chance NG/mid/high/top " + PlayerConfig.AUGMENTATION_NG_SKILL_CHANCE + "/" + PlayerConfig.AUGMENTATION_MID_SKILL_CHANCE + "/" + PlayerConfig.AUGMENTATION_HIGH_SKILL_CHANCE + "/" + PlayerConfig.AUGMENTATION_TOP_SKILL_CHANCE);

		// ---------------------------------------------------------------- AiBag.refine
		final Item stoneKeep = item(8748, 1);
		final Item stoneMarket = item(8758, 1);
		final Item stoneSell = item(8728, 1);
		final Item scrollUse = item(729, 1);
		final Item scrollMarket = item(730, 1);
		final Item scrollSell = item(951, 1);
		final AiBag.Context b = ctx(3, true, false, false, false, Set.of(stoneKeep.getObjectId()), Set.of(stoneMarket.getObjectId()), Set.of(scrollUse.getObjectId()), Set.of(scrollMarket.getObjectId()));
		check(use(b, item(8616, 1)) == AiBrain.Use.SELL, "spellbook -> SELL");
		check(AiBag.isSkillBook(ItemData.getInstance().getTemplate(8616)), "Spellbook: Summon Friend is a skill book");
		check(!AiBag.isSkillBook(ItemData.getInstance().getTemplate(8176)), "Destruction Tombstone is a clan egg, not a book");
		check(use(b, item(4589, 400)) == AiBrain.Use.STORE, "dye -> STORE (unknown, warehouse)");
		check(use(b, item(6669, 3)) == AiBrain.Use.STORE, "chest key -> STORE");
		check(use(b, item(7609, 1)) == AiBrain.Use.STORE, "Proof of Catching a Fish -> STORE (unknown)");
		check(use(b, stoneKeep) == AiBrain.Use.KEEP, "life stone kept for the weapon -> KEEP");
		check(use(b, stoneMarket) == AiBrain.Use.TRADE, "life stone for the Market -> TRADE");
		check(use(b, stoneSell) == AiBrain.Use.SELL, "life stone over the Market cap -> SELL");
		check(use(b, scrollUse) == AiBrain.Use.KEEP, "usable enchant scroll -> KEEP");
		check(use(b, scrollMarket) == AiBrain.Use.STORE, "enchant scroll for the Market -> STORE");
		check(use(b, scrollSell) == AiBrain.Use.SELL, "enchant scroll over the cap -> SELL");
		check(use(b, item(8176, 2)) == AiBrain.Use.TRADE, "clan egg of a member -> TRADE");
		check(use(b, item(6029, 3)) == AiBrain.Use.KEEP, "Lunargent x3 -> KEEP (Noblesse quest)");
		check(use(b, item(6029, 50)) == AiBrain.Use.TRADE, "Lunargent x50 -> TRADE");
		check(use(b, item(6013, 30)) == AiBrain.Use.TRADE, "Moonstone Shard -> TRADE");
		check(use(b, item(1835, 9000)) == AiBrain.Use.SELL, "No grade soulshots at a B weapon -> SELL");
		check(use(b, item(1464, 9000)) == AiBrain.Use.SELL, "C soulshots at a B weapon -> SELL");
		check(use(b, item(1465, 9000)) == AiBrain.Use.KEEP, "B soulshots at a B weapon -> KEEP");
		check(use(b, item(3949, 9000)) == AiBrain.Use.SELL, "C blessed spiritshots at a B weapon -> SELL");
		check(use(b, item(17, 80000)) == AiBrain.Use.SELL, "arrows without a bow -> SELL");
		check(use(b, item(1539, 900)) == AiBrain.Use.KEEP, "Greater Healing Potion -> KEEP");
		check(use(b, item(687, 1)) == AiBrain.Use.KEEP, "quest item -> KEEP");
		final Item beginner = item(5789, 2000);
		check(use(b, beginner) == AiBrain.Use.SELL, "beginner shots at a graded weapon -> SELL (then trash: not sellable)");
		System.out.println("beginner shots: sellable " + beginner.isSellable() + ", depositable " + beginner.isDepositable(true) + ", trash " + AiBag.trash(b, beginner));
		final AiBag.Context bow = ctx(3, true, true, false, false, Set.of(), Set.of(), Set.of(), Set.of());
		check(use(bow, item(1343, 3000)) == AiBrain.Use.KEEP, "B arrows with a B bow -> KEEP");
		check(use(bow, item(1342, 3000)) == AiBrain.Use.SELL, "C arrows with a B bow -> SELL");
		final AiBag.Context bare = ctx(0, false, false, true, true, Set.of(), Set.of(), Set.of(), Set.of());
		check(use(bare, item(1464, 9000)) == AiBrain.Use.KEEP, "no weapon worn (burnt) -> the shots stay");
		check(use(bare, item(8176, 2)) == AiBrain.Use.KEEP, "clan egg of a leader -> KEEP");
		check(use(bare, item(4589, 400)) == AiBrain.Use.SELL, "dye with a full warehouse -> SELL");
		check(use(bare, item(730, 1)) == AiBrain.Use.SELL, "a scroll with a full warehouse -> SELL");
		check(AiBag.marketGood(8758) && AiBag.marketGood(8176) && AiBag.marketGood(6029) && !AiBag.marketGood(4589), "market goods");
		check((AiBag.stoneGrade(8758) == 3) && (AiBag.stoneLevel(8758) == 5) && (AiBag.stonePlayerLevel(8758) == 61) && (AiBag.stonePlayerLevel(8723) == 46) && (AiBag.stonePlayerLevel(8762) == 76), "life stone grade / level table");

		// ---------------------------------------------------------------- enchant scrolls (datapack)
		final Item tallum = item(80, 1);
		final Item damascus = item(79, 1);
		final Item dcBreast = item(365, 1);
		final Item majNeck = item(924, 1);
		final EnchantScroll ewA = EnchantItemData.getInstance().getEnchantScroll(item(729, 1));
		final EnchantScroll eaA = EnchantItemData.getInstance().getEnchantScroll(item(730, 1));
		final EnchantScroll bewA = EnchantItemData.getInstance().getEnchantScroll(item(6569, 1));
		check((ewA != null) && (eaA != null) && (bewA != null), "the datapack knows the A scrolls");
		check(ewA.isValid(tallum) && !ewA.isValid(damascus) && !ewA.isValid(dcBreast), "EW(A): Tallum yes, Damascus (B) no, DC Breastplate no");
		check(eaA.isValid(dcBreast) && eaA.isValid(majNeck) && !eaA.isValid(tallum), "EA(A): DC Breastplate and Majestic Necklace yes, the weapon no");
		check(bewA.isBlessed() && !ewA.isBlessed() && !ewA.isSafe(), "blessed / normal / not safe");
		final StringBuilder sb = new StringBuilder("enchant chance by level (weapon A / armor A / jewel A):");
		for (int lvl = 0; lvl <= AiEnchant.MAX_ENCHANT; lvl++)
		{
			tallum.setEnchantLevel(lvl);
			dcBreast.setEnchantLevel(lvl);
			majNeck.setEnchantLevel(lvl);
			sb.append(" +").append(lvl).append(" ").append(Math.round(ewA.getChance(null, tallum))).append("/").append(Math.round(eaA.getChance(null, dcBreast))).append("/").append(Math.round(eaA.getChance(null, majNeck)));
		}
		System.out.println(sb);
		tallum.setEnchantLevel(0);
		check(AiBazaarBot.isEnchantScroll(ItemData.getInstance().getTemplate(729)) && AiBazaarBot.isEnchantScroll(ItemData.getInstance().getTemplate(6569)) && !AiBazaarBot.isEnchantScroll(ItemData.getInstance().getTemplate(8616)), "isEnchantScroll");

		// ---------------------------------------------------------------- augmentation
		check(AiEnchant.augmentable(tallum) && AiEnchant.augmentable(damascus), "A / B weapons take an augmentation");
		check(!AiEnchant.augmentable(item(8973, 1)), "a Shadow weapon does not");
		check(!AiEnchant.augmentable(dcBreast), "armor does not");
		check((AiEnchant.gemId(tallum.getTemplate().getCrystalType()) == AiEnchant.GEMSTONE_C) && (AiEnchant.gemCount(tallum.getTemplate().getCrystalType()) == 20), "A: Gemstone C x20");
		check((AiEnchant.gemId(damascus.getTemplate().getCrystalType()) == AiEnchant.GEMSTONE_D) && (AiEnchant.gemCount(damascus.getTemplate().getCrystalType()) == 30), "B: Gemstone D x30");
		System.out.println("removal fee: Homunkulus " + AiEnchant.cancelPrice(item(84, 1)) + ", Damascus " + AiEnchant.cancelPrice(damascus) + ", Tallum " + AiEnchant.cancelPrice(tallum) + ", Arcana Mace " + AiEnchant.cancelPrice(item(6579, 1)));
		final int[][] cases =
		{
			// weapon id, stone base (normal / mid / high / top at level 61)
			{
				79,
				0
			},
			{
				80,
				0
			},
			{
				6579,
				0
			},
			{
				84,
				0
			}
		};
		for (int[] c : cases)
		{
			final Item w = item(c[0], 1);
			final boolean mage = w.getTemplate().isMagicWeapon();
			final StringBuilder line = new StringBuilder(w.getTemplate().getName() + (mage ? " (mage)" : " (fighter)") + ": useful / any skill per stone grade (lvl 61):");
			for (int grade = 0; grade < 4; grade++)
			{
				final int stone = AiBag.STONE_FIRST + (grade * 10) + 5;
				int useful = 0;
				int any = 0;
				final Map<String, Integer> names = new HashMap<>();
				final int n = 3000;
				for (int i = 0; i < n; i++)
				{
					final Augmentation aug = AugmentationData.getInstance().generateRandomAugmentation(AiBag.stoneLevel(stone), AiBag.stoneGrade(stone), w.getTemplate().getBodyPart(), stone, w);
					final String u = AiEnchant.usefulSkill(aug, mage);
					final String d = AiEnchant.describe(aug);
					if (u != null)
					{
						useful++;
						names.merge(u, 1, Integer::sum);
					}
					if (!d.startsWith("stats only"))
					{
						any++;
					}
				}
				line.append(" ").append(new String[]
				{
					"normal",
					"mid",
					"high",
					"top"
				}[grade]).append(" ").append((100 * useful) / n).append("% / ").append((100 * any) / n).append("%");
				if (grade == 3)
				{
					System.out.println("  top-grade useful skills seen (" + w.getTemplate().getName() + "): " + names.keySet().stream().limit(12).toList());
				}
				check(useful <= any, "useful is a subset of any skill");
			}
			System.out.println(line);
		}
	}
}
