/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 28.11b (user quiz 28.11): "enchant the weapon up to +6 when a scroll comes; the armor and the jewels to +6 too, not more. A burnt
 * weapon - buy one, ask for another, or put on another one from the warehouse or the bag; the same for a piece of the set. Life stones -
 * into the own weapon if it is of a fitting grade, try to catch a useful skill; caught - great, use it".
 * Body file: the enchant scroll and the blacksmith's augmentation through the core's own classes, the same steps as RequestEnchantItem /
 * RequestRefine / RequestRefineCancel of a player.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.data.AugmentationData;
import org.l2jmobius.gameserver.data.xml.EnchantItemData;
import org.l2jmobius.gameserver.data.xml.OptionData;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.Weapon;
import org.l2jmobius.gameserver.entity.item.enchant.EnchantResultType;
import org.l2jmobius.gameserver.entity.item.enchant.EnchantScroll;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.item.type.CrystalType;
import org.l2jmobius.gameserver.entity.item.type.WeaponType;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.mechanics.options.Augmentation;
import org.l2jmobius.gameserver.mechanics.options.OptionSkillHolder;
import org.l2jmobius.gameserver.mechanics.options.Options;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Enchanting and augmenting the bot's own gear (ARCHITECTURE 18zv).
 * <ol>
 * <li><b>Enchant</b> ({@link #tick}, from the bot's slow tick, out of a fight): an enchant scroll in the bag that fits a worn piece or its
 * copy in the bag is read by the ladder (A3, AiEnchantLadder: the weapon +16, the armor and the jewels +10, up to +3 at once, above only
 * with a copy as high, one by one; the higher copy is worn, the other is the spare - a goal of the trips, {@link AiEnchantSpare#sparesToGet}) - the
 * weapon first, then the lowest enchanted piece; one scroll every {@value #GAP_MS} ms. A failed
 * normal scroll crystallizes the piece (the core's rule), a blessed one resets it to +0; the bot puts on the best piece of its bag at once
 * and its next trip takes a piece out of the warehouse, buys one in the GM shop or crafts one ({@link #burntRecently} makes the trip
 * urgent).</li>
 * <li><b>Augment</b> (the blacksmith of a town, AiTrip SMITH, a job of {@link #augmentJob}): the worn C+ weapon without a useful skill and
 * a life stone of the bot's level - the stone and the gemstones (C / B weapon: Gemstone D x20 / x30, A / S: Gemstone C x20 / x25) give
 * a random augmentation; a useful skill ({@link #usefulSkill}: a passive or chance skill, or a lasting self buff - AiReflex puts it into the
 * auto buffs) stays; without one the next stone re-rolls it when the bot can pay the blacksmith for the removal.</li>
 * </ol>
 */
final class AiEnchant
{
	/**
	 * A3 (owner quiz 14.12 evening; was 6 - user 28.11): the highest of the limits - the weapon +16, the armor and the jewels +10, each by
	 * {@link AiEnchantLadder#max}; tools\enchant_test reads this one.
	 */
	static final int MAX_ENCHANT = AiEnchantLadder.MAX_WEAPON;
	/** One scroll at a time, like a player reading them. */
	static final long GAP_MS = 6_000;
	/** A burnt piece makes the next trip urgent for this long (the replacement). */
	static final long BURNT_URGENT_MS = 15 * 60_000;
	/** AiCraft.SmithJob.product of an augmentation job (the blacksmith's augment window, not a multisell). */
	static final int AUGMENT = -1;
	/**
	 * Adena (bag + bank) the bot keeps after paying for the removal of an augmentation: the craft goal comes first. The harness
	 * (tools\enchant_test, user's Player.ini, RetailLikeAugmentation) - a skill in ~10 % of the augmentations, a useful one in ~5 %, any
	 * stone grade: ~20 stones and removal fees (C 95-210 k, B 240-270 k, A 330-420 k, S 480 k) per useful skill.
	 */
	static final int REROLL_RESERVE = 1_000_000;
	/** Augmentations at one blacksmith visit at most (a re-roll is a removal fee each time). */
	static final int ROLLS_PER_VISIT = 2;
	/** Gemstones (core AbstractRefinePacket: C / B weapon - Gemstone D, A / S - Gemstone C). */
	static final int GEMSTONE_D = 2130;
	static final int GEMSTONE_C = 2131;

	private final AiBot _bot;
	private long _next;
	private volatile long _burntAt;
	private volatile String _burnt = "";

	AiEnchant(AiBot bot)
	{
		_bot = bot;
	}

	// ---------------------------------------------------------------- enchant

	/**
	 * A scroll the bot keeps (AiBag, AiBazaarBot, the warehouse): it fits a worn piece below its limit. A3: the ladder may wait for a spare
	 * before it reads it (AiEnchantLadder.may) - the scroll stays, it is what makes the spare a goal ({@link AiEnchantSpare#sparesToGet}).
	 */
	static boolean usableScroll(Player p, Item scroll)
	{
		final EnchantScroll t = EnchantItemData.getInstance().getEnchantScroll(scroll);
		if (t == null)
		{
			return false;
		}
		for (Item it : worn(p))
		{
			if ((it.getEnchantLevel() < AiEnchantLadder.max(kind(it))) && t.isValid(it))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * A3 (owner quiz 14.12 evening): the piece a scroll goes on - a worn piece or its copy in the bag, by the ladder (AiEnchantLadder.pick:
	 * the weapon +16, the armor and the jewels +10; up to +3 at once; above only with another copy as high; the lowest first, a tie - the
	 * worn one). {@code null} - none now.
	 */
	static Item target(Player p, EnchantScroll t)
	{
		final List<Item> items = copies(p);
		final List<AiEnchantLadder.Copy> all = records(items);
		final List<Integer> fits = new ArrayList<>();
		for (int i = 0; i < items.size(); i++)
		{
			final Item it = items.get(i);
			// ADR-0055: the hands of a cursed weapon holder are locked - a failed scroll takes the piece off and puts it on again.
			if (!t.isValid(it) || (it.isEquipped() && !AiSocial.mayChange(p, it)))
			{
				continue;
			}
			fits.add(i);
		}
		final int at = AiEnchantLadder.pick(all, fits);
		return at < 0 ? null : items.get(at);
	}

	/** A3: a piece of the ladder - gear, not stackable, not a Shadow / hero / time limited item. */
	static boolean ladderPiece(Item it)
	{
		return (it != null) && !it.isStackable() && !it.isShadowItem() && !it.isHeroItem() && !it.isTimeLimitedItem();
	}

	/** A3: weapon / armor / jewel (the gear.json slot; an item the KB does not know and not a weapon - armor). */
	static AiEnchantLadder.Kind kind(Item it)
	{
		if (it.isWeapon())
		{
			return AiEnchantLadder.Kind.WEAPON;
		}
		final AiData.Gear g = AiData.getGear(it.getId());
		return (g != null) && AiBrain.isJewel(g.slot()) ? AiEnchantLadder.Kind.JEWEL : AiEnchantLadder.Kind.ARMOR;
	}

	/** A3: the worn pieces of the ladder (a two-hand weapon or a full armor once). */
	static List<Item> worn(Player p)
	{
		final List<Item> out = new ArrayList<>();
		for (int slot = 0; slot < Inventory.PAPERDOLL_TOTALSLOTS; slot++)
		{
			final Item it = p.getInventory().getPaperdollItem(slot);
			if (ladderPiece(it) && !out.contains(it))
			{
				out.add(it);
			}
		}
		return out;
	}

	/** A3: the worn pieces of the ladder, then their copies in the bag (the same item id, not worn). */
	static List<Item> copies(Player p)
	{
		final List<Item> out = worn(p);
		final Set<Integer> ids = new HashSet<>();
		for (Item it : out)
		{
			ids.add(it.getId());
		}
		for (Item it : p.getInventory().getItems())
		{
			if (!it.isEquipped() && ids.contains(it.getId()) && ladderPiece(it))
			{
				out.add(it);
			}
		}
		return out;
	}

	static List<AiEnchantLadder.Copy> records(List<Item> items)
	{
		final List<AiEnchantLadder.Copy> out = new ArrayList<>(items.size());
		for (Item it : items)
		{
			out.add(new AiEnchantLadder.Copy(it.getId(), it.getEnchantLevel(), it.isEquipped(), kind(it)));
		}
		return out;
	}

	/** The bot's slow tick: one scroll on one worn piece when the bot is free (no fight, no siege / raid, no trade, not casting). */
	void tick(Player p)
	{
		final long now = System.currentTimeMillis();
		if ((now < _next) || p.isDead() || p.isInCombat() || _bot.isUnderAttack() || _bot.getCombat().isFighting() || p.isCastingNow() || p.isTeleporting() || p.isInStoreMode() || (p.getActiveTradeList() != null) || p.isProcessingTransaction() || p.isEnchanting() || AiSiege.busy(_bot) || AiRaid.busy(_bot))
		{
			return;
		}
		_next = now + GAP_MS;
		if (AiEnchantSpare.wearHigher(p, this)) // A3: a spare from the warehouse higher than the worn copy goes on first.
		{
			return;
		}
		for (Item scroll : new ArrayList<>(p.getInventory().getItems()))
		{
			if (scroll.isEquipped() || !AiBazaarBot.isEnchantScroll(scroll.getTemplate()))
			{
				continue;
			}
			final EnchantScroll t = EnchantItemData.getInstance().getEnchantScroll(scroll);
			final Item item = t == null ? null : target(p, t);
			if (item != null)
			{
				enchant(p, scroll, t, item);
				return;
			}
		}
	}

	/** RequestEnchantItem for the bot: the scroll is used up, the chance of the core's groups decides, a failure is the core's failure. */
	private void enchant(Player p, Item scroll, EnchantScroll t, Item item)
	{
		final String name = item.getTemplate().getName();
		final int was = item.getEnchantLevel();
		final boolean wasWorn = item.isEquipped(); // A3: a copy in the bag is enchanted too (the ladder).
		final String where = wasWorn ? "" : " (spare in the bag)";
		final double chance = t.getChance(p, item);
		if (p.getInventory().destroyItem(ItemProcessType.FEE, scroll.getObjectId(), 1, p, item) == null)
		{
			return;
		}
		final String scrollName = scroll.getTemplate().getName();
		boolean burnt = false;
		synchronized (item)
		{
			if ((item.getOwnerId() != p.getObjectId()) || !item.isEnchantable())
			{
				return;
			}
			final EnchantResultType result = t.calculateSuccess(p, item);
			if (result == EnchantResultType.ERROR)
			{
				log(scrollName + " on " + name + " +" + was + ": ERROR (the core refused) - the scroll is gone");
				return;
			}
			if (result == EnchantResultType.SUCCESS)
			{
				if (chance > 0)
				{
					item.setEnchantLevel(was + 1);
					item.updateDatabase();
				}
				if (item.isArmor() && (item.getEnchantLevel() == 4) && item.isEquipped())
				{
					final Skill bonus = item.getTemplate().getEnchant4Skill();
					if (bonus != null)
					{
						p.addSkill(bonus, false);
						p.sendSkillList();
					}
				}
				p.broadcastUserInfo();
				log(scrollName + " on " + name + where + " +" + was + " -> +" + item.getEnchantLevel() + " (chance " + Math.round(chance) + "%)");
				_bot.event("enchant", "заточил" + _bot.getPersona().g("", "а") + " " + name + " на +" + item.getEnchantLevel() + (wasWorn ? "" : " (запасную)"));
				final int max = AiEnchantLadder.max(kind(item));
				if (item.getEnchantLevel() == max)
				{
					AiSocial.say(p, ChatType.GENERAL, "+" + max + " " + name + "!");
				}
			}
			else if (t.isSafe()) // FAILURE.
			{
				log(scrollName + " on " + name + where + " +" + was + ": failed, safe scroll - stays +" + was);
				return;
			}
			else if (burn(p, item, t, scrollName, name, was, wasWorn))
			{
				burnt = true;
			}
			else
			{
				return;
			}
		}
		if (burnt)
		{
			p.broadcastUserInfo();
			_bot.equipBestNow(); // The worn piece burnt: the best of the bag goes on (its spare first - the same piece).
		}
		else if (!wasWorn)
		{
			AiEnchantSpare.wearHigher(p, this); // A3: the copy of the bag is now higher than the worn one - it goes on (the higher one is always worn).
		}
	}

	/**
	 * The failure of a normal / blessed scroll: blessed - +0 (worn again if it was worn); normal - crystals (the core's rule). @return a worn
	 * piece burnt (the caller puts on the best of the bag)
	 */
	private boolean burn(Player p, Item item, EnchantScroll t, String scrollName, String name, int was, boolean wasWorn)
	{
		final String where = wasWorn ? "" : " (spare in the bag)";
		if (wasWorn)
		{
			p.getInventory().unEquipItemInSlotAndRecord(item.getLocationSlot());
		}
		if (t.isBlessed())
		{
			item.setEnchantLevel(0);
			item.updateDatabase();
			if (wasWorn)
			{
				p.getInventory().equipItem(item);
			}
			p.broadcastUserInfo();
			log(scrollName + " on " + name + where + " +" + was + ": failed, blessed - +0" + (wasWorn ? ", worn again" : ""));
			_bot.event("enchant", "не заточил" + _bot.getPersona().g("", "а") + " " + name + " (благословлённый свиток) - теперь +0");
			if (wasWorn)
			{
				AiEnchantSpare.wearHigher(p, this); // A3: the spare is higher now - it goes on.
			}
			return false;
		}
		final ItemTemplate tpl = item.getTemplate();
		final int crystals = Math.max(1, item.getCrystalCount() - ((tpl.getCrystalCount() + 1) / 2));
		if (p.getInventory().destroyItem(ItemProcessType.DESTROY, item, p, null) == null)
		{
			log(scrollName + " on " + name + where + " +" + was + ": failed, the core could not destroy it");
			return false;
		}
		if ((tpl.getCrystalItemId() != 0) && tpl.isCrystallizable())
		{
			p.getInventory().addItem(ItemProcessType.COMPENSATE, tpl.getCrystalItemId(), crystals, p, item);
		}
		if (!wasWorn)
		{
			// A3: the spare burnt - the worn piece stays; the ladder asks for another spare (sparesToGet), no urgent trip.
			log(scrollName + " on " + name + where + " +" + was + ": FAILED - crystallized (" + crystals + " crystals); the worn copy stays, a new spare is a goal again");
			_bot.event("enchant", "сжёг" + _bot.getPersona().g("", "ла") + " запасную " + name + " +" + was + " заточкой - нужна новая запасная");
			p.broadcastUserInfo();
			return false;
		}
		_burntAt = System.currentTimeMillis();
		_burnt = name + " +" + was;
		log(scrollName + " on " + name + " +" + was + ": FAILED - crystallized (" + crystals + " crystals); the best piece of the bag goes on, the next trip replaces it");
		_bot.event("enchant", "сжёг" + _bot.getPersona().g("", "ла") + " " + name + " +" + was + " заточкой - надо замену");
		AiSocial.say(p, ChatType.GENERAL, "эх, сгорел" + (item.isWeapon() ? "о" : "") + " " + name + " +" + was + "...");
		return true;
	}

	/** A piece burnt in the last {@value #BURNT_URGENT_MS} ms - the trip for its replacement does not wait (AiTrip). */
	boolean burntRecently()
	{
		return (System.currentTimeMillis() - _burntAt) < BURNT_URGENT_MS;
	}

	String burnt()
	{
		return _burnt;
	}

	void log(String line)
	{
		AiDebugLog.log(_bot.getName(), "ENCHANT", line);
	}

	// ---------------------------------------------------------------- augment

	/** The worn weapon can take an augmentation (core AbstractRefinePacket.isValid: C+ weapon, not shadow / hero / common / time limited). */
	static boolean augmentable(Item w)
	{
		if ((w == null) || !(w.getTemplate() instanceof Weapon weapon) || w.isHeroItem() || w.isShadowItem() || w.isCommonItem() || w.isTimeLimitedItem() || w.isPvp())
		{
			return false;
		}
		final WeaponType type = weapon.getItemType();
		return (type != WeaponType.NONE) && (type != WeaponType.FISHINGROD) && !w.getTemplate().getCrystalType().isLesser(CrystalType.C);
	}

	/** The bot keeps life stones for its weapon: it takes an augmentation and has no useful skill on it yet. */
	static boolean wantsStone(Player p)
	{
		final Item w = p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		return !AiSocial.handsLocked(p) && augmentable(w) && (!w.isAugmented() || (usefulSkill(w.getAugmentation(), mage(p), lsOf(p)) == null)); // ADR-0055
	}

	private static boolean mage(Player p)
	{
		final AiBrain.Profile pr = AiSocial.profile(p);
		return (pr != null) && pr.mage();
	}

	/** Core 08.12: the life stone skills of the bot's class table (AiOutfit.lsOrder), empty - none. */
	private static List<AiOutfit.Ls> lsOf(Player p)
	{
		final AiBrain.Profile pr = AiSocial.profile(p);
		return (pr == null) || (pr.outfit() == null) ? List.of() : AiOutfit.lsOrder(pr.outfit().classKey());
	}

	/** Gemstone of the augmentation (core: C / B - Gemstone D, A / S - Gemstone C). */
	static int gemId(CrystalType grade)
	{
		return switch (grade)
		{
			case C, B -> GEMSTONE_D;
			case A, S -> GEMSTONE_C;
			default -> 0;
		};
	}

	/** Gemstones per augmentation (core: C 20, B 30, A 20, S 25). */
	static int gemCount(CrystalType grade)
	{
		return switch (grade)
		{
			case C -> 20;
			case B -> 30;
			case A -> 20;
			case S -> 25;
			default -> 0;
		};
	}

	/** The blacksmith's fee for removing an augmentation (core RequestRefineCancel). */
	static int cancelPrice(Item w)
	{
		final int c = w.getCrystalCount();
		return switch (w.getTemplate().getCrystalType())
		{
			case C -> c < 1720 ? 95_000 : c < 2452 ? 150_000 : 210_000;
			case B -> c < 1746 ? 240_000 : 270_000;
			case A -> c < 2160 ? 330_000 : c < 2824 ? 390_000 : 420_000;
			case S -> 480_000;
			default -> 0;
		};
	}

	/** The best life stone of the bag the bot may use (grade, then level), or {@code null}. */
	static Item bestStone(Player p)
	{
		Item best = null;
		for (Item it : p.getInventory().getItems())
		{
			if (AiBag.isLifeStone(it.getId()) && !it.isEquipped() && (AiBag.stonePlayerLevel(it.getId()) <= p.getLevel()) && ((best == null) || (AiBag.stoneRank(it.getId()) > AiBag.stoneRank(best.getId()))))
			{
				best = it;
			}
		}
		return best;
	}

	/**
	 * The augmentation job of a blacksmith visit (AiTrip SMITH, a trip of its own like any smith job): the worn weapon wants a stone
	 * ({@link #wantsStone}), the bag has one it may use; already augmented (no useful skill) - only when the removal is affordable. The job
	 * buys the gemstones like the special ability does (Gemstone D at a grocer, Gemstone C free for bots); {@code adena} is the removal fee.
	 * {@code null} - nothing to do.
	 */
	static AiCraft.SmithJob augmentJob(Player p)
	{
		if (!wantsStone(p))
		{
			return null;
		}
		final Item w = p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		final Item stone = bestStone(p);
		if (stone == null)
		{
			return null;
		}
		final CrystalType grade = w.getTemplate().getCrystalType();
		final int fee = w.isAugmented() ? cancelPrice(w) : 0;
		if ((fee > 0) && (p.getAdena() < (fee + REROLL_RESERVE)))
		{
			return null;
		}
		final java.util.Set<Integer> smiths = AiData.townSmiths();
		if (smiths.isEmpty())
		{
			return null;
		}
		return new AiCraft.SmithJob(false, stone.getId(), Map.of(gemId(grade), gemCount(grade)), fee, AUGMENT, smiths, "augment " + w.getTemplate().getName() + " with " + stone.getTemplate().getName() + (fee > 0 ? " (re-roll, fee " + fee + ")" : ""));
	}

	/**
	 * At the blacksmith (RequestRefineCancel + RequestRefine for the bot): an augmentation without a useful skill is removed (the fee), the
	 * stone and the gemstones make a new one; up to {@value #ROLLS_PER_VISIT} rolls while stones, gemstones and the fee last.
	 * @return what happened, for the trip's log and the bot's journal
	 */
	static String augment(Player p, Npc smith, AiBot bot)
	{
		final List<String> out = new ArrayList<>();
		final boolean mage = mage(p);
		final List<AiOutfit.Ls> ls = lsOf(p);
		for (int roll = 0; roll < ROLLS_PER_VISIT; roll++)
		{
			final Item w = p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
			if (AiSocial.handsLocked(p) || !augmentable(w)) // ADR-0055: a cursed weapon stays in the hand, the smith does not touch it.
			{
				out.add("no weapon to augment");
				break;
			}
			if (w.isAugmented())
			{
				final String has = usefulSkill(w.getAugmentation(), mage, ls);
				if (has != null)
				{
					out.add("keeps " + has);
					break;
				}
				final int fee = cancelPrice(w);
				if ((p.getAdena() < (fee + REROLL_RESERVE)) || !p.reduceAdena(ItemProcessType.FEE, fee, smith, false))
				{
					out.add("no adena for the removal (" + fee + ")");
					break;
				}
				p.getInventory().unEquipItemInSlotAndRecord(w.getLocationSlot());
				w.removeAugmentation();
				p.getInventory().equipItem(w);
				out.add("removed the old augmentation (" + fee + " adena)");
			}
			final Item stone = bestStone(p);
			if (stone == null)
			{
				out.add("no life stone");
				break;
			}
			final CrystalType grade = w.getTemplate().getCrystalType();
			final int gem = gemId(grade);
			final int gems = gemCount(grade);
			final Item gemItem = p.getInventory().getItemByItemId(gem);
			if ((gem == 0) || (gemItem == null) || (gemItem.getCount() < gems))
			{
				out.add("lacks " + gems + " gemstones " + gem);
				break;
			}
			final int stoneId = stone.getId();
			p.getInventory().unEquipItemInSlotAndRecord(w.getLocationSlot());
			if (!p.destroyItem(ItemProcessType.FEE, stone, 1, null, false) || !p.destroyItem(ItemProcessType.FEE, gemItem, gems, null, false))
			{
				p.getInventory().equipItem(w);
				out.add("the core did not take the stone / gemstones");
				break;
			}
			final Augmentation aug = AugmentationData.getInstance().generateRandomAugmentation(AiBag.stoneLevel(stoneId), AiBag.stoneGrade(stoneId), w.getTemplate().getBodyPart(), stoneId, w);
			w.setAugmentation(aug);
			p.getInventory().equipItem(w);
			p.broadcastUserInfo();
			final String skill = usefulSkill(aug, mage, ls);
			final String what = describe(aug);
			out.add(stone.getTemplate().getName() + " -> " + what + (skill != null ? " - USEFUL: " + skill : " - no useful skill"));
			bot.event("augment", "вставил" + bot.getPersona().g("", "а") + " " + stone.getTemplate().getName() + " в " + w.getTemplate().getName() + ": " + what + (skill != null ? " - поймал" + bot.getPersona().g("", "а") + " " + skill + "!" : ""));
			if (skill != null)
			{
				AiReflex.refreshAutoBuffs(p); // A lasting self buff of the augmentation joins the auto buffs (core autoplay).
				AiSocial.say(p, ChatType.GENERAL, "LS " + skill + "!");
				break;
			}
		}
		return String.join("; ", out);
	}

	/**
	 * The useful skill of an augmentation, or {@code null}: a passive skill, a chance skill, or an active one the bot casts itself (a lasting
	 * self buff - AiReflex.lastingSelfBuff), and of its kind - a mage does not want Might / Focus / critical / Guidance / Duel skills, a fighter
	 * does not want Empower / Acumen / mana / magic / Prayer skills.
	 */
	static String usefulSkill(Augmentation aug, boolean mage)
	{
		return usefulSkill(aug, mage, List.of());
	}

	/**
	 * Core 08.12 (owner quiz 08.12: an augmentation with a skill of the class's list is never rolled again): a skill of the class table's
	 * life stone list ({@code ls}: by the skill id; by the name when the id is not known) is useful first, then the rules above.
	 */
	static String usefulSkill(Augmentation aug, boolean mage, List<AiOutfit.Ls> ls)
	{
		if (aug == null)
		{
			return null;
		}
		final String listed = listedSkill(aug, ls);
		if (listed != null)
		{
			return listed;
		}
		for (Options o : options(aug))
		{
			if (o.hasPassiveSkill() && fits(o.getPassiveSkill(), mage))
			{
				return o.getPassiveSkill().getName() + " (passive)";
			}
			if (o.hasActivationSkills())
			{
				for (OptionSkillHolder h : o.getActivationSkills())
				{
					if ((h.getSkill() != null) && fits(h.getSkill(), mage))
					{
						return h.getSkill().getName() + " (chance)";
					}
				}
			}
			if (o.hasActiveSkill())
			{
				final Skill s = o.getActiveSkill();
				if ((s.getTargetType() == TargetType.SELF) && AiReflex.lastingSelfBuff(s) && fits(s, mage))
				{
					return s.getName() + " (active)";
				}
			}
		}
		return null;
	}

	/** Core 08.12: the skill of the augmentation the class's life stone list names, or {@code null}. */
	private static String listedSkill(Augmentation aug, List<AiOutfit.Ls> ls)
	{
		if (ls.isEmpty())
		{
			return null;
		}
		for (Options o : options(aug))
		{
			final List<Skill> skills = new ArrayList<>();
			if (o.hasPassiveSkill())
			{
				skills.add(o.getPassiveSkill());
			}
			if (o.hasActivationSkills())
			{
				for (OptionSkillHolder h : o.getActivationSkills())
				{
					if (h.getSkill() != null)
					{
						skills.add(h.getSkill());
					}
				}
			}
			if (o.hasActiveSkill())
			{
				skills.add(o.getActiveSkill());
			}
			for (Skill sk : skills)
			{
				for (AiOutfit.Ls l : ls)
				{
					if ((sk != null) && (((l.skill() > 0) && (sk.getId() == l.skill())) || sameSkill(sk.getName(), l.name())))
					{
						return sk.getName() + " (class list)";
					}
				}
			}
		}
		return null;
	}

	/**
	 * Core 08.12 (review): a life stone skill's name to compare - lower case, without "Item Skill: " (the datapack's) and a level at the end;
	 * an empty or unreadable name - "".
	 */
	static String skillName(String name)
	{
		final String n = name == null ? "" : name.trim().toLowerCase(Locale.ROOT).replaceFirst("^item skill:\\s*", "").replaceFirst("\\s*(lv\\.?|lvl\\.?|level)?\\s*\\d+$", "").trim();
		return n.matches(".*[a-z].*") ? n : "";
	}

	/** @return {@code true} if both names are the same life stone skill ({@link #skillName}); a name without letters matches nothing */
	static boolean sameSkill(String a, String b)
	{
		final String n = skillName(a);
		return !n.isEmpty() && n.equals(skillName(b));
	}

	private static final String[] MAGE_NOT =
	{
		"might",
		"focus",
		"critical",
		"guidance",
		"duel",
		"weight limit",
		"agility",
		"bleed",
		"stun",
		"vampiric rage"
	};
	private static final String[] FIGHTER_NOT =
	{
		"empower",
		"acumen",
		"mana",
		"magic",
		"prayer",
		"clarity",
		"recharge",
		"weight limit",
		"wild magic"
	};

	private static boolean fits(Skill s, boolean mage)
	{
		final String n = s.getName().toLowerCase(Locale.ROOT);
		for (String bad : mage ? MAGE_NOT : FIGHTER_NOT)
		{
			if (n.contains(bad))
			{
				return false;
			}
		}
		return true;
	}

	/** The two option sets of an augmentation (core Augmentation.AugmentationStatBonus: id & 0xFFFF and id >> 16). */
	private static List<Options> options(Augmentation aug)
	{
		final List<Options> out = new ArrayList<>(2);
		for (int stat : new int[]
		{
			0x0000FFFF & aug.getAugmentationId(),
			aug.getAugmentationId() >> 16
		})
		{
			final Options o = OptionData.getInstance().getOptions(stat);
			if (o != null)
			{
				out.add(o);
			}
		}
		return out;
	}

	/** The augmentation in words: its skills, or "stats". */
	static String describe(Augmentation aug)
	{
		final List<String> parts = new ArrayList<>();
		for (Options o : options(aug))
		{
			if (o.hasPassiveSkill())
			{
				parts.add(o.getPassiveSkill().getName() + " (passive)");
			}
			if (o.hasActiveSkill())
			{
				parts.add(o.getActiveSkill().getName() + " (active)");
			}
			if (o.hasActivationSkills())
			{
				for (OptionSkillHolder h : o.getActivationSkills())
				{
					if (h.getSkill() != null)
					{
						parts.add(h.getSkill().getName() + " (chance)");
					}
				}
			}
		}
		return parts.isEmpty() ? "stats only (augmentation " + aug.getAugmentationId() + ")" : String.join(", ", parts);
	}
}
